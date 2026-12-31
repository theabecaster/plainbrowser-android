package com.plainbrowser.engine.messages

import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.http.ApiStream
import com.plainbrowser.core.http.HttpFailure
import com.plainbrowser.core.messagescore.EventStreamParser
import com.plainbrowser.core.messagescore.StreamEvent
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Waits before the next connect. [atLeast]: what no good news may shorten. */
fun interface ReconnectWait { suspend fun wait(time: Duration, atLeast: Duration) }

/**
 * One run of the live stream (`runStream` of the iPhone; docs/messages-api.md §6): from the moment Plain comes to the front until it leaves, or until
 * the server says that there is nothing to wait for. There is never more than one connection, and before each the queue is read to its head: what the
 * stream missed comes from there.
 */
internal class LiveStream(
    private val calls: ServerCalls, private val receivers: suspend () -> QueueReceiver, private val host: Host, private val clock: () -> Duration, random: () -> Double, private val waits: ReconnectWait,
) {
    /** The session it runs for. What is asked with it is for the queue. */
    interface Host : AccountCalls {
        val token: String
        /** What a question is asked under ([SessionState.number]). */
        val number: Long
        /** The server has taken the token. */
        fun opened()
        /** The server wants neither the stream nor its queue before that. */
        fun named(wait: Duration)
        fun show(state: ConnectionState)
        /** What a refusal means for the session. False: this run is over. */
        suspend fun refused(number: Long, error: ServerError.Refused): After
        /** The server ended the stream, and the session may be over: it is asked. */
        suspend fun revoked(): After
    }

    /** Whether the stream goes on. [wait]: what the server asked for. */
    class After(val goesOn: Boolean, val wait: Duration? = null)

    private sealed interface End {
        /** Cut, or closed with no word. [up]: null when it did not begin. */
        class Dropped(val up: Duration?, val wait: Duration? = null) : End
        data object Flooded : End
        class Renewed(val up: Duration) : End
        data object Stopped : End
        data object Revoked : End
    }

    private val pace = ReconnectPace(random)
    private var isAgain = false
    private lateinit var receiver: QueueReceiver

    suspend fun run() {
        host.show(ConnectionState.CONNECTING)
        receiver = opened()
        while (isAnew()) rest(null)
    }

    /** One stream after another beside their acknowledgements. True: those say that the queue began anew, so the stream waits behind a place that never comes. */
    private suspend fun isAnew(): Boolean = coroutineScope {
        var isOver = false
        val streams = launch { go(); isOver = true }
        val acks = launch { if (stored(false) { receiver.acknowledge(host) }) streams.cancel() }
        streams.join()
        acks.cancel()
        !isOver
    }

    private suspend fun opened(): QueueReceiver {
        while (true) {
            stored(null) { receivers() }?.let { return it }
            rest(null)
        }
    }

    /** After something without which nothing goes on. */
    private suspend fun rest(wait: Duration?) {
        host.show(ConnectionState.OFFLINE)
        pause(pace.failed(wait), wait)
        host.show(ConnectionState.CONNECTING)
    }

    private suspend fun go() {
        while (true) {
            val drained = stored(Drained.Failed(null)) { receiver.drain(host) }
            if (drained is Drained.Failed) {
                rest(drained.wait)
                continue
            }
            var end = connect()
            if (end == End.Revoked) end = host.revoked().let { if (it.goesOn) End.Dropped(null, it.wait) else End.Stopped }
            // Whoever stops is not about to connect, nor is whoever was ended while the connection broke.
            if (end == End.Stopped) return
            currentCoroutineContext().ensureActive()
            host.show(ConnectionState.CONNECTING)
            when (end) {
                End.Stopped, End.Revoked -> return
                End.Flooded -> pause(pace.flooded(), null)
                is End.Renewed -> pause(pace.renewed(end.up), null)
                is End.Dropped -> pause(if (end.up == null) pace.failed(end.wait) else pace.dropped(end.up), end.wait)
            }
        }
    }

    private suspend fun pause(time: Duration, atLeast: Duration?) { if (time > Duration.ZERO) waits.wait(time, atLeast ?: Duration.ZERO) }

    /** The disk may refuse, and that is no reason to end the app: the queue brings it all again. */
    private suspend fun <T> stored(otherwise: T, body: suspend () -> T): T {
        val result = try {
            body()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            otherwise
        }
        // Whoever has left Plain meanwhile has cancelled this run, and a receiver may have finished its work all the same.
        currentCoroutineContext().ensureActive()
        return result
    }

    private suspend fun connect(): End {
        val cursor = stored(null) { receiver.cursor() } ?: return End.Dropped(null)
        val call = ApiCall.events(cursor.toLong(), host.token)
        val number = host.number
        var since: Duration? = null
        return try {
            calls.stream(call) { stream ->
                if (stream.head.status == 200) {
                    val begun = clock().also { since = it }
                    host.opened()
                    // Before the first row, and nothing else is told meanwhile.
                    stored(Unit) { receiver.connected(isAgain) }
                    isAgain = true
                    read(stream, begun)
                } else refused(number, calls.refusal(call, stream))
            }
        } catch (failure: HttpFailure) {
            calls.note(call, failure)
            End.Dropped(since?.let { clock() - it })
        } catch (_: ServerError) {
            // Nothing may be sent any more.
            End.Stopped
        }
    }

    private suspend fun refused(number: Long, error: ServerError.Refused): End {
        error.wait?.let(host::named)
        // The place that this phone asked from is behind the end of its queue.
        if (error.code == "ack_ahead") stored(Unit) { receiver.restart() }
        val after = host.refused(number, error)
        return if (after.goesOn) End.Dropped(null, listOfNotNull(error.wait, after.wait).maxOrNull()) else End.Stopped
    }

    private suspend fun read(stream: ApiStream, begun: Duration): End {
        fun up() = clock() - begun
        val parser = EventStreamParser()
        var bytes = 0L
        while (true) {
            val line = stream.line() ?: return End.Dropped(up())
            bytes += line.size
            if (bytes > MOST) return End.Flooded
            for (event in parser.feed(line)) when (event) {
                is StreamEvent.Row -> if (!stored(false) { receiver.take(host, event.row) }) return End.Dropped(up())
                StreamEvent.Rollover, is StreamEvent.Resync -> return End.Renewed(up())
                is StreamEvent.Replaced -> return End.Stopped
                StreamEvent.Revoked -> return End.Revoked
                // The next row would step over it, and be acknowledged with it.
                is StreamEvent.Malformed -> if (event.name == StreamEvent.ROW) return End.Dropped(up())
                StreamEvent.Heartbeat, is StreamEvent.Unknown -> Unit
                is StreamEvent.Meta, is StreamEvent.Typing, is StreamEvent.Read, is StreamEvent.Settings, is StreamEvent.History,
                is StreamEvent.Profile, is StreamEvent.Join, is StreamEvent.JoinEnded -> stored(Unit) { receiver.told(event) }
            }
            if (parser.failed) return End.Dropped(up())
        }
    }

    companion object {
        /**
         * What one stream may bring in its 14 minutes. 800 of the largest rows fit, or some 10,000 ordinary messages; whoever gets more connects
         * again and reads the rest as pages. Without it a server that sends without an end would keep the radio and the processor busy.
         */
        const val MOST = 16L shl 20
    }
}
