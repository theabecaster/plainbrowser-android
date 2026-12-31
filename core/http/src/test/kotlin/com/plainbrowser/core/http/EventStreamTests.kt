package com.plainbrowser.core.http

import com.plainbrowser.core.http.HttpFailure.Kind
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The stream of `URLSessionTransport`: the iPhone's tests of it, and what keeps a cut apart from an end. */
class EventStreamTests {
    private val events = ApiCall.events(1, "token")
    private val type = "Content-Type" to "text/event-stream"

    /** Every line, and how the stream ended: null in order, else the failure. */
    private fun read(server: CountingServer): Pair<List<String>, Kind?> = runBlocking(Dispatchers.Default) {
        val lines = mutableListOf<String>()
        val end = try {
            server.api().stream(events) { stream ->
                assertEquals(200, stream.head.status)
                while (true) lines += (stream.line() ?: break).decodeToString()
            }
            null
        } catch (error: HttpFailure) { error.kind } catch (error: IOException) { throw AssertionError("a failure without a kind", error) }
        lines to end
    }

    @Test fun streamFramesLinesAcrossChunks() = CountingServer {
        begin(200, type)
        for (piece in listOf("event: me", "ta\ndata: {\"head\":1}", "\n\nevent: heart", "beat\ndata: {}")) piece(piece)
        end()
    }.use { server ->
        assertEquals(listOf("event: meta\n", "data: {\"head\":1}\n", "\n", "event: heartbeat\n", "data: {}") to null, read(server))
    }

    @Test fun streamHandlesCRCRLF() = CountingServer {
        begin(200, type)
        piece(": hb\r\nevent: rollover\r\ndata: {}\r")
        piece("\n\nevent: revoked\rdata: {}\r\r")
        end()
    }.use { server ->
        assertEquals(listOf(": hb\n", "event: rollover\n", "data: {}\n", "\n", "event: revoked\n", "data: {}\n", "\n") to null, read(server))
    }

    @Test fun aRefusalComesByteForByte() = CountingServer {
        begin(401, "Content-Type" to "application/json")
        piece("{\"error\":\"inval")
        piece("id_token\"}\r\n")
        end()
    }.use { server ->
        val (status, body) = runBlocking { server.api().stream(events) { it.head.status to it.rest().decodeToString() } }
        assertEquals("401 {\"error\":\"invalid_token\"}\r\n", "$status $body")
    }

    @Test fun aLineOrARefusalPastTheCapEndsTheStream() {
        val left = Signal()
        CountingServer {
            begin(if (seen.path.endsWith("=1")) 200 else 500, type)
            piece("data: kept\n")
            repeat(17) { piece(ByteArray(64 * 1024) { 'x'.code.toByte() }) }
            if (isLeft()) left.fire()
        }.use { server ->
            assertEquals(listOf("data: kept\n") to Kind.TOO_LONG, read(server))
            left.await("the connection is let go")
            assertEquals(Kind.TOO_LONG, failure { server.api().stream(ApiCall.events(2, "token")) { it.rest() } })
        }
    }

    @Test fun aLineOfTheCapsLengthPasses() = CountingServer {
        begin(200, type)
        piece(ByteArray(PlainApi.LONGEST_LINE) { 'x'.code.toByte() })
        piece("\n")
        end()
    }.use { server -> assertEquals(listOf(PlainApi.LONGEST_LINE + 1) to null, read(server).let { (lines, end) -> lines.map { it.length } to end }) }

    @Test fun aLineIsThereBeforeTheNextOneIsWritten() {
        val got = Signal()
        CountingServer {
            begin(200, type)
            piece("event: one\r")
            got.await("the first line came by itself")
            piece("\nevent: two\n")
            end()
        }.use { server ->
            val lines = runBlocking {
                server.api().stream(events) { stream ->
                    val first = stream.line()
                    got.fire()
                    listOf(first, stream.line(), stream.line()).map { it?.decodeToString() }
                }
            }
            assertEquals(listOf("event: one\n", "event: two\n", null), lines)
        }
    }

    /** Its lines say why it ended, too: the end comes while the reader waits for one. */
    @Test fun aStreamThatIsTooOldSaysSo() = CountingServer { begin(200, type); piece("one\n"); isLeft() }.use { server ->
        val api = server.api(streams = Limits(20.seconds, 300.milliseconds))
        assertEquals(Kind.TIMED_OUT, failure { api.stream(events) { while (true) it.line() ?: break } })
    }

    @Test fun aCutIsNoEnd() {
        for (part in listOf("event: one\n", "event: one\nhalf a li")) CountingServer { begin(200, type); piece(part); cut() }.use { server ->
            assertEquals(listOf("event: one\n") to Kind.CONNECTION_LOST, read(server))
        }
    }

    @Test fun whoLeavesTheStreamEndsIt() {
        for (way in listOf("returns", "throws", "is cancelled")) {
            val left = Signal()
            val got = Signal()
            CountingServer { begin(200, type); piece("event: one\n"); if (isLeft()) left.fire() }.use { server ->
                val api = server.api()
                runBlocking(Dispatchers.Default) {
                    val reader = launch {
                        try {
                            api.stream(events) { stream ->
                                assertEquals("event: one\n", stream.line()?.decodeToString())
                                got.fire()
                                when (way) { "returns" -> Unit; "throws" -> throw IOException("the reader's own"); else -> stream.line() }
                            }
                        } catch (error: IOException) { assertEquals("the reader's own", error.message) }
                    }
                    got.await("the first line")
                    if (way == "is cancelled") reader.cancelAndJoin() else reader.join()
                }
                left.await("the server sees that a reader that $way is gone")
                assertTrue(until { api.client.connections() == 0 }, way)
            }
        }
    }

    /** Lines that came together are here already when the reader is cancelled between two of them. */
    @Test fun aCancelledReaderGetsNoLineThatWaited() = CountingServer { begin(200, type); piece("one\ntwo\nthree\n"); isLeft() }.use { server ->
        val lines = mutableListOf<String?>()
        runBlocking(Dispatchers.Default) {
            launch {
                server.api().stream(events) { stream ->
                    lines += stream.line()?.decodeToString()
                    currentCoroutineContext().cancel()
                    lines += stream.line()?.decodeToString()
                }
            }.join()
        }
        assertEquals(listOf<String?>("one\n"), lines)
    }

    @Test fun anEndInOrderKeepsTheConnection() = CountingServer { if (seen.path.startsWith("/v1/events")) { begin(200, type); piece("a\n"); end() } else say() }.use { server ->
        val api = server.api()
        runBlocking {
            repeat(3) { api.stream(events) { stream -> while (true) stream.line() ?: break } }
            api.send(ApiCall("GET", "/v1/x"))
        }
        assertEquals("1 4", "${server.connections.get()} ${server.requests.size}")
    }

    /** What nobody has read stays on the server's side: the iPhone fails the stream after 4,096 lines that wait. */
    @Test fun aSlowReaderHoldsNoMemory() {
        val written = AtomicLong()
        val line = ByteArray(64 * 1024) { 'x'.code.toByte() }.also { it[it.size - 1] = '\n'.code.toByte() }
        CountingServer { begin(200, type); while (written.get() < 256L shl 20) { piece(line); written.addAndGet(line.size.toLong()) } }.use { server ->
            runBlocking {
                server.api().stream(events) { stream ->
                    repeat(3) { assertEquals(line.size, stream.line()?.size) }
                    var before = -1L
                    assertTrue(until { val now = written.get(); pause(100); (now == written.get() && now == before).also { before = now } }, "the server stops")
                    assertTrue(written.get() < 32L shl 20, "${written.get()} bytes went out unread")
                    repeat(200) { assertEquals(line.size, stream.line()?.size) }
                }
            }
        }
    }
}
