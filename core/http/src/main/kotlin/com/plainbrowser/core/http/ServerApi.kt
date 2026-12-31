package com.plainbrowser.core.http

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesRequestTimeout
import com.plainbrowser.core.browsercore.messagesStreamMaxAge
import com.plainbrowser.core.browsercore.messagesStreamSilence
import com.plainbrowser.core.http.HttpFailure.Kind
import java.io.IOException
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Response

/** The `api` client: `URLSessionTransport`'s sessions for calls and for the event stream, and the headers of `MessagesAPI.request`. */
internal class ServerApi(
    private val server: PlainServer, private val name: ClientName, private val calls: Limits = CALLS, private val streams: Limits = STREAMS, trust: Trust? = null,
) : PlainApi {
    val client = PlainClient(ClientRules.API, server, calls, trust)
    private val threads = Executor(client::execute).asCoroutineDispatcher()

    private fun request(call: ApiCall, stream: Boolean, limit: Int? = null): Outgoing {
        val url = (server.origin.text() + call.path).toHttpUrlOrNull()
        // Both: "/v1/../x" begins well and leads elsewhere, and ":1/v1/x" is another port.
        if (!call.path.startsWith("/v1/") || url == null || !url.encodedPath.startsWith("/v1/") || url.fragment != null) client.refuse(null)
        val headers = buildList {
            add("Plain-Client" to name.toString())
            call.token?.let { add("Authorization" to "Bearer $it") }
            call.idempotencyKey?.let { add("Idempotency-Key" to it) }
            if (call.body != null) add("Content-Type" to "application/json")
            // A packed stream may hold lines back until there is enough to pack.
            if (stream) add("Accept-Encoding" to "identity")
            addAll(call.more)
        }
        return Outgoing(call.method, url, headers, call.body, limit)
    }

    override suspend fun send(call: ApiCall, limit: Int): ApiAnswer {
        val own = call.idleLimit?.let { calls.copy(idle = it) } ?: calls
        val arrived = AtomicReference<ApiAnswer>()
        return try {
            client.ask(request(call, stream = false, limit), own) { ApiAnswer(it.head(), it.wholeBody(limit)).also(arrived::set) }
        } catch (cancelled: CancellationException) {
            // Cancelled when all of it was here already: what the server said is not lost for that.
            arrived.get() ?: throw cancelled
        }
    }

    override suspend fun <T> stream(call: ApiCall, use: suspend (ApiStream) -> T): T {
        currentCoroutineContext().ensureActive()
        val running = client.start(request(call, stream = true), streams)
        try {
            val response = running.answer(drop = Response::close) { it }
            try {
                return coroutineScope {
                    // A thread that waits for the next line hears of the end only through the call.
                    val end = launch(Dispatchers.Unconfined) { try { awaitCancellation() } finally { running.call.cancel() } }
                    try { use(Lines(running, response)) } finally { end.cancel() }
                }
            } finally {
                running.call.cancel()
                response.close()
            }
        } finally {
            running.finish()
        }
    }

    override fun close() = client.close()

    private inner class Lines(private val running: PlainClient.Running, private val response: Response) : ApiStream {
        override val head = response.head()
        private val framer = LineFramer(response.body.source(), PlainApi.LONGEST_LINE)

        override suspend fun line(): ByteArray? {
            // Lines that came together are here already, and cancelling the call does not take them away.
            currentCoroutineContext().ensureActive()
            return framer.arrived() ?: blocking(framer::next)
        }

        override suspend fun rest(): ByteArray = blocking { response.wholeBody(PlainApi.LONGEST_LINE) }

        private suspend fun <R> blocking(read: () -> R): R = try {
            withContext(threads) { read() }
        } catch (error: IOException) {
            currentCoroutineContext().ensureActive()
            throw running.failure(error, inBody = true)
        }
    }

    companion object {
        /** 20 s without a byte, 60 s in all (`timeoutIntervalForResource` is three times the request's on the iPhone). */
        val CALLS = Limits(FixedChoices.messagesRequestTimeout, FixedChoices.messagesRequestTimeout * 3)
        val STREAMS = Limits(FixedChoices.messagesStreamSilence, FixedChoices.messagesStreamMaxAge)

        private fun Response.head() = AnswerHead(code, headers::get)
    }
}
