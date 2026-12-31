package com.plainbrowser.core.http

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesAnswerMaxBytes
import com.plainbrowser.core.browsercore.messagesRequestTimeout
import com.plainbrowser.core.browsercore.messagesStreamMaxAge
import com.plainbrowser.core.browsercore.messagesStreamSilence
import com.plainbrowser.core.http.HttpFailure.Kind
import com.plainbrowser.core.signposts.MainThreadGuard
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal val NAME = ClientName(412, 1)
internal fun CountingServer.api(calls: Limits = ServerApi.CALLS, streams: Limits = ServerApi.STREAMS) = ServerApi(server, NAME, calls, streams)

/** The kind of the failure of [call], or null when it gave an answer. */
internal fun failure(call: suspend () -> Unit): Kind? = runBlocking(Dispatchers.Default) {
    try { call(); null } catch (error: HttpFailure) { error.kind } catch (error: IOException) { throw AssertionError("a failure without a kind", error) }
}

/** What [call] gives, where a failure is wrong. */
internal fun <T> gives(call: suspend () -> T): T = runBlocking(Dispatchers.Default) {
    try { call() } catch (error: IOException) { throw AssertionError("no answer", error) }
}

/** The iPhone's `URLSessionTransport` and `MessagesAPI.request`, and what the plan adds (01, 2.5; 05, MS-039 and MS-042). */
class ServerApiTests {
    private val session = "s".repeat(43)

    @Test fun aCallCarriesTheseHeadersAndNoOther() = CountingServer { say() }.use { server ->
        runBlocking {
            server.api().send(ApiCall("POST", "/v1/invites?a=b%20c", session, "{}".toByteArray(), idempotencyKey = "0192-key"))
            server.api().send(ApiCall("GET", "/v1/account/status"))
            server.api().send(ApiCall("POST", "/v1/queue/ack"))
        }
        val (full, bare, empty) = server.requests
        assertEquals("POST /v1/invites?a=b%20c {}", "${full.method} ${full.path} ${full.body.decodeToString()}")
        assertEquals(
            listOf(
                "accept-encoding: gzip", "authorization: Bearer $session", "connection: Keep-Alive", "content-length: 2", "content-type: application/json",
                "host: 127.0.0.1:${server.port}", "idempotency-key: 0192-key", "plain-client: android/412/1", "user-agent: Plain",
            ),
            full.headers.map { "${it.first.lowercase()}: ${it.second}" }.sorted(),
        )
        assertEquals(listOf("accept-encoding", "connection", "host", "plain-client", "user-agent"), bare.headers.map { it.first.lowercase() }.sorted())
        assertEquals("0", empty.header("Content-Length"))
        assertNull(empty.header("Content-Type"))
    }

    @Test fun theStreamAsksWithItsCursorTwice() = CountingServer { say() }.use { server ->
        runBlocking {
            server.api().stream(ApiCall.events(71, session)) { it.rest() }
            server.api().stream(ApiCall.events(72, session, caps = "one, two")) { it.rest() }
        }
        val (first, second) = server.requests
        assertEquals("GET /v1/events?after=71", "${first.method} ${first.path}")
        assertEquals(
            listOf("accept-encoding: identity", "accept: text/event-stream", "authorization: Bearer $session", "last-event-id: 71", "plain-client: android/412/1", "user-agent: Plain"),
            first.headers.map { "${it.first.lowercase()}: ${it.second}" }.filterNot { it.startsWith("host") || it.startsWith("connection") }.sorted(),
        )
        assertEquals("/v1/events?after=72 72 one, two", "${second.path} ${second.header("Last-Event-ID")} ${second.header("Plain-Caps")}")
    }

    @Test fun aPathCannotLeadAway() = CountingServer { say() }.use { other ->
        CountingServer { say() }.use { server ->
            val away = listOf(
                "//127.0.0.1:${other.port}/v1/x", "@127.0.0.1:${other.port}/v1/x", ":${other.port}/v1/x", "http://127.0.0.1:${other.port}/v1/x", "", "v1/x", "/v2/x", "/v1", "/v1/../x",
                "/v1/%2e%2e/x", "/v1/x#there", "\\\\127.0.0.1:${other.port}/v1/x", "/\\127.0.0.1:${other.port}/v1/x",
            )
            for (path in away) assertEquals(Kind.REFUSED, failure { server.api().send(ApiCall("GET", path, session)) }, path)
            assertEquals(0, server.connections.get() + other.connections.get())
        }
    }

    @Test fun whatCannotBeAHeaderIsRefusedAndNotRepeated() = CountingServer { say() }.use { server ->
        for (bad in listOf("a\r\nPlain-Caps: x", "a\u0000", "é", "a\n")) {
            assertEquals(Kind.REFUSED, failure { server.api().send(ApiCall("GET", "/v1/x", token = bad)) })
            assertEquals(Kind.REFUSED, failure { server.api().send(ApiCall("GET", "/v1/x", idempotencyKey = bad)) })
        }
        assertEquals(0, server.connections.get())
    }

    /** The server sends none, and a session must not travel with one (plan 01, 2.5). */
    @Test fun aRedirectIsNotFollowed() = CountingServer { say() }.use { other ->
        for (target in listOf("http://127.0.0.1:${other.port}/v1/x", "/v1/y")) for (status in listOf(300, 301, 302, 303, 307, 308)) {
            CountingServer { say(status, "", "Location" to target) }.use { server ->
                val answer = runBlocking { server.api().send(ApiCall("POST", "/v1/x", session, "{}".toByteArray())) }
                assertEquals("$status $target", "${answer.status} ${answer.head.header("location")}")
                assertEquals(1, server.requests.size)
            }
        }
        assertEquals(0, other.connections.get())
    }

    /** Every status is an answer, and the engine alone decides about another try. */
    @Test fun nothingIsAskedTwice() {
        for ((status, wait) in listOf(200 to null, 401 to null, 408 to null, 408 to "0", 408 to "7", 421 to null, 429 to "3", 503 to null, 503 to "0", 503 to "30")) {
            val headers = listOfNotNull(wait?.let { "Retry-After" to it }, "WWW-Authenticate" to "Basic realm=x", "Date" to "Sat, 27 Dec 2026 10:00:00 GMT")
            CountingServer { say(status, """{"error":"busy"}""", *headers.toTypedArray()) }.use { server ->
                for (call in listOf(ApiCall("GET", "/v1/x", session), ApiCall("POST", "/v1/x", session, "{}".toByteArray()))) {
                    val answer = runBlocking { server.api().send(call) }
                    assertEquals("""$status $wait {"error":"busy"}""", "${answer.status} ${answer.head.header("Retry-After")} ${answer.body.decodeToString()}")
                    assertEquals("Sat, 27 Dec 2026 10:00:00 GMT", answer.head.header("date"))
                    assertNull(answer.head.header("Plain-Held-Retry-After"))
                }
                assertEquals(2, server.requests.size, "$status $wait")
            }
        }
    }

    /** A connection may die while it rests. The library then asks once more for what only reads; what may have changed something goes out once, with a body or without. */
    @Test fun whatMayHaveChangedSomethingIsNeverSentAgain() {
        for ((method, body) in listOf("GET" to null, "HEAD" to null, "POST" to "{}", "POST" to null, "PUT" to "{}", "PATCH" to "{}", "DELETE" to null, "DELETE" to "{}")) {
            CountingServer { if (requests(seen) == 2) cut() else say() }.use { server ->
                val api = server.api()
                runBlocking { api.send(ApiCall("GET", "/v1/first")) }
                val reads = method == "GET" || method == "HEAD"
                assertEquals(if (reads) null else Kind.CONNECTION_LOST, failure { api.send(ApiCall(method, "/v1/x", session, body?.toByteArray())) }, method)
                assertEquals(if (reads) 2 else 1, server.requests.count { it.path == "/v1/x" }, method)
            }
        }
    }

    @Volatile private var count = 0
    private fun requests(seen: Seen): Int { if (seen.path == "/v1/first") count = 0; return ++count }

    @Test fun noCookieAndNoCopyIsKept() = CountingServer {
        say(200, "fresh", "Set-Cookie" to "a=b; Path=/", "ETag" to "\"1\"", "Cache-Control" to "max-age=3600", "Last-Modified" to "Sat, 26 Dec 2026 10:00:00 GMT")
    }.use { server ->
        val api = server.api()
        runBlocking { repeat(3) { assertEquals("fresh", api.send(ApiCall("GET", "/v1/x")).body.decodeToString()) } }
        assertEquals(3, server.requests.size)
        for (seen in server.requests) assertEquals(listOf("accept-encoding", "connection", "host", "plain-client", "user-agent"), seen.headers.map { it.first.lowercase() }.sorted())
    }

    @Test fun callsUseTheConnectionAgain() = CountingServer { say() }.use { server ->
        val api = server.api()
        runBlocking { repeat(5) { api.send(ApiCall(if (it % 2 == 0) "GET" else "POST", "/v1/x")) } }
        assertEquals(1, server.connections.get())
    }

    /** The library lets five calls at a time go to one host. The iPhone's HTTP/2 has no such number. */
    @Test fun noCallWaitsForAnother() {
        val together = CyclicBarrier(12)
        CountingServer { together.await(10, TimeUnit.SECONDS); say() }.use { server ->
            val api = server.api()
            runBlocking(Dispatchers.Default) { List(12) { async { api.send(ApiCall("GET", "/v1/x")).status } }.awaitAll().forEach { assertEquals(200, it) } }
        }
    }

    /** The library runs 64 calls at a time. The one that waits for a place has its time from the moment it was asked for. */
    @Test fun waitingForAPlaceCountsToo() {
        val go = Signal()
        val under = AtomicInteger()
        CountingServer { if (seen.path == "/v1/held") { under.incrementAndGet(); go.await("the held calls may end") }; say() }.use { server ->
            val client = PlainClient(ClientRules.API, server.server, ServerApi.CALLS)
            fun call(path: String) = Outgoing("GET", (server.address + path).toHttpUrl(), emptyList())
            runBlocking(Dispatchers.Default) {
                val held = List(64) { async { client.ask(call("/v1/held")) { it.code } } }
                assertTrue(until { under.get() == 64 })
                val late = async { failure { client.ask(call("/v1/late"), Limits(20.seconds, 300.milliseconds)) { it.code } } }
                val end = withTimeoutOrNull(5.seconds) { late.await() }
                go.fire()
                assertEquals(Kind.TIMED_OUT, end)
                assertTrue(held.awaitAll().all { it == 200 })
                assertEquals(200, client.ask(call("/v1/next")) { it.code })
            }
            assertEquals(0, server.requests.count { it.path == "/v1/late" })
        }
    }

    @Test fun openStreamsTakeNoPlaceFromCalls() {
        val go = Signal()
        CountingServer { if (seen.path == "/v1/x") say() else { begin(); piece("a\n"); go.await("the streams may end"); end() } }.use { server ->
            val api = server.api()
            runBlocking(Dispatchers.Default) {
                val open = AtomicInteger()
                val streams = List(70) { launch { api.stream(ApiCall.events(1, session)) { stream -> stream.line(); open.incrementAndGet(); stream.line() } } }
                until { open.get() == 70 }
                assertEquals(70, open.get(), "${open.get()} open, ${server.connections.get()} connections, ${server.requests.size} requests")
                assertEquals(200, api.send(ApiCall("GET", "/v1/x"), 10).status)
                go.fire()
                streams.joinAll()
            }
        }
    }

    // One account and the next.

    /** Over one connection the server, and whoever watches the line, would see that both accounts are on one phone. */
    @OptIn(ApiClient::class)
    @Test fun twoAccountsNeverShareAConnection() = CountingServer { say() }.use { server ->
        val sent = listOf("a", "b").map { token ->
            val api = PlainHttp.api(server.server, NAME)
            runBlocking { repeat(3) { api.send(ApiCall("GET", "/v1/x", token)) } }
            api.close()
            assertEquals(Kind.CLOSED, failure { api.send(ApiCall("GET", "/v1/x", token)) })
            assertEquals(Kind.CLOSED, failure { api.stream(ApiCall.events(1, token)) { } })
            val client = (api as ServerApi).client
            assertTrue(until { client.connections() == 0 }, "the connections are gone")
            server.requests.filter { it.header("Authorization") == "Bearer $token" }.map { it.connection }
        }
        assertEquals(listOf(listOf(1, 1, 1), listOf(2, 2, 2)), sent)
    }

    @Test fun closingEndsWhatRuns() {
        val held = List(2) { Signal() }
        val left = List(2) { Signal() }
        CountingServer {
            val at = if (seen.path == "/v1/x") 0 else { begin(); piece("a\n"); 1 }
            held[at].fire()
            if (isLeft()) left[at].fire()
        }.use { server ->
            val api = server.api()
            runBlocking(Dispatchers.Default) {
                val call = async { failure { api.send(ApiCall("GET", "/v1/x")) } }
                val stream = async { failure { api.stream(ApiCall.events(1, session)) { while (true) it.line() ?: break } } }
                held.forEach { it.await("both are under way") }
                api.close()
                assertEquals(listOf(Kind.CLOSED, Kind.CLOSED), listOf(call.await(), stream.await()))
            }
            left.forEach { it.await("the server sees that the client has gone") }
            assertTrue(until { api.client.connections() == 0 })
        }
    }

    /** What nobody has used has nothing to close, and closing costs the start nothing either. */
    @Test fun closingAnUnusedClientIsNothing() = CountingServer { say() }.use { server ->
        val api = server.api()
        api.close()
        api.close()
        assertEquals(Kind.CLOSED, failure { api.send(ApiCall("GET", "/v1/x")) })
        assertFalse(api.client.isMade)
        assertEquals(0, server.connections.get())
    }

    // Limits. The iPhone's `aDownloadStopsAtItsLimit`, on this client.

    @Test fun aDownloadStopsAtItsLimit() {
        val size = 256 * 1024
        CountingServer {
            when (seen.path) {
                "/v1/sized" -> say(200, ByteArray(size))
                "/v1/promised" -> say(200, ByteArray(0), "Content-Length" to "1001") // its body never comes
                "/v1/unsized" -> { begin(); repeat(16) { piece(ByteArray(size / 16)) }; end() }
                else -> { begin(); piece(ByteArray(1001)) } // no end
            }
        }.use { server ->
            val api = server.api()
            fun at(path: String, limit: Int) = failure { api.send(ApiCall("GET", path), limit) }
            for (path in listOf("/v1/sized", "/v1/promised", "/v1/unsized", "/v1/open")) assertEquals(Kind.TOO_LONG, at(path, 1000), path)
            for (path in listOf("/v1/sized", "/v1/unsized")) {
                assertEquals(Kind.TOO_LONG, at(path, size - 1), path)
                assertEquals(size, gives { api.send(ApiCall("GET", path), size) }.body.size, path)
            }
        }
    }

    /** A request without a limit of its own: what the answer promises is enough to refuse it, its body never comes. */
    @Test fun aPromiseThatIsTooLongIsEnough() = CountingServer { say(200, ByteArray(0), "Content-Length" to "1001") }.use { server ->
        val client = PlainClient(ClientRules.API, server.server, Limits(2.seconds, 2.seconds))
        assertEquals(Kind.TOO_LONG, failure { client.ask(Outgoing("GET", "${server.address}/v1/x".toHttpUrl(), emptyList())) { it.wholeBody(1000) } })
    }

    /** What counts is the size in memory, not on the wire. */
    @Test fun aPackedAnswerIsCountedUnpacked() {
        val packed = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(ByteArray(1_000_000)) } }.toByteArray()
        assertTrue(packed.size < 2000)
        CountingServer { say(200, packed, "Content-Encoding" to "gzip") }.use { server ->
            assertEquals(Kind.TOO_LONG, failure { server.api().send(ApiCall("GET", "/v1/x"), 999_999) })
            assertEquals(1_000_000, gives { server.api().send(ApiCall("GET", "/v1/x"), 1_000_000) }.body.size)
        }
    }

    /** What comes over the wire counts too: packed badly, an answer can be longer than what is in it. */
    @Test fun aPackedAnswerIsCountedOnTheWire() {
        val small = ByteArray(1000) { 'x'.code.toByte() }
        // Empty blocks between the bytes: valid gzip, and as long as one likes.
        val packed = ByteArrayOutputStream().also { out -> GZIPOutputStream(out, true).use { zip -> small.forEach { zip.write(it.toInt()); zip.flush() } } }.toByteArray()
        assertTrue(packed.size > 5000, "${packed.size}")
        CountingServer {
            if (seen.path == "/v1/sized") say(200, packed, "Content-Encoding" to "gzip") else { begin(200, "Content-Encoding" to "gzip"); packed.toList().chunked(500).forEach { piece(it.toByteArray()) }; end() }
        }.use { server ->
            for (path in listOf("/v1/sized", "/v1/unsized")) {
                assertEquals(Kind.TOO_LONG, failure { server.api().send(ApiCall("GET", path), packed.size - 1) }, path)
                assertArrayEquals(small, gives { server.api().send(ApiCall("GET", path), packed.size) }.body, path)
            }
            assertEquals(4, server.requests.size, "none is asked for twice")
        }
    }

    @Test fun aLargePageFits() = assertTrue(FixedChoices.messagesAnswerMaxBytes >= 500 * 64 * 1024 + 64 * 1024)

    @Test fun theLimitsAreTheIPhones() {
        assertEquals(Limits(FixedChoices.messagesRequestTimeout, FixedChoices.messagesRequestTimeout * 3), ServerApi.CALLS)
        assertEquals(Limits(FixedChoices.messagesStreamSilence, FixedChoices.messagesStreamMaxAge), ServerApi.STREAMS)
        assertEquals("20s 1m 1m 14m 30s", "${ServerApi.CALLS.idle} ${ServerApi.CALLS.whole} ${ServerApi.STREAMS.idle} ${ServerApi.STREAMS.whole}")
    }

    // Failures.

    @Test fun aCutAnswerIsNoAnswer() = CountingServer {
        when (seen.path) {
            "/v1/sized" -> { say(200, "12345".toByteArray(), "Content-Length" to "10"); cut() }
            "/v1/unsized" -> { begin(); piece("12345"); cut() }
            else -> cut()
        }
    }.use { server ->
        for (path in listOf("/v1/sized", "/v1/unsized", "/v1/silent")) assertEquals(Kind.CONNECTION_LOST, failure { server.api().send(ApiCall("POST", path)) }, path)
    }

    @Test fun nobodyThere() {
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        assertEquals(Kind.NOT_CONNECTED, failure { ServerApi(LoopbackServer.of("http://127.0.0.1:$port"), NAME).send(ApiCall("GET", "/v1/x")) })
    }

    @Test fun whatIsNoHttp() = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { listener ->
        val talk = Thread { listener.accept().use { it.getInputStream().read(); it.getOutputStream().write("220 mail ready\r\n\r\n".toByteArray()); it.getInputStream().readAllBytes() } }
        talk.isDaemon = true
        talk.start()
        assertEquals(Kind.BAD_ANSWER, failure { ServerApi(LoopbackServer.of("http://127.0.0.1:${listener.localPort}"), NAME).send(ApiCall("GET", "/v1/x")) })
    }

    // Cancelling: the iPhone's `transportCancellationAndRacesNeverStrandContinuations`, on this client.

    @Test fun aCallThatWasCancelledBeforeItBeganSendsNothing() = CountingServer { say() }.use { server ->
        val api = server.api()
        var ended = 0
        runBlocking {
            for (what in listOf<suspend () -> Unit>({ api.send(ApiCall("GET", "/v1/x")) }, { api.stream(ApiCall.events(1, session)) { it.line() } })) {
                launch { coroutineContext[kotlinx.coroutines.Job]!!.cancel(); try { what() } catch (error: CancellationException) { ended++; throw error } }.join()
            }
        }
        assertEquals("2 0", "$ended ${server.connections.get()}")
    }

    @Test fun cancellingFreesTheConnectionAndEndsNoOtherCall() {
        for (path in listOf("/v1/no-head", "/v1/half")) {
            val held = Signal()
            val left = Signal()
            val other = Signal()
            val go = Signal()
            CountingServer {
                if (seen.path == "/v1/other") { other.fire(); go.await("the other call may end"); say() } else {
                    if (seen.path == "/v1/half") { begin(); piece("half") }
                    held.fire()
                    if (isLeft()) left.fire()
                }
            }.use { server ->
                val api = server.api()
                runBlocking(Dispatchers.Default) {
                    val stays = async { api.send(ApiCall("GET", "/v1/other")).status }
                    val goes = launch { api.send(ApiCall("GET", path)) }
                    held.await("the call is under way")
                    other.await("the other one too")
                    goes.cancelAndJoin()
                    left.await("the server sees that the client has gone")
                    go.fire()
                    assertEquals(200, stays.await())
                    assertTrue(until { api.client.connections() == 1 && api.client.idleConnections() == 1 }, "only the other call's connection is kept")
                }
            }
        }
    }

    /** Whoever asked is cancelled after the last byte, and before its turn comes to take the answer. */
    @Test fun anAnswerThatIsHereIsNotLostToACancel() = CountingServer { say() }.use { server ->
        val turns = LinkedBlockingQueue<Runnable>()
        val byHand = object : CoroutineDispatcher() { override fun dispatch(context: CoroutineContext, block: Runnable) { turns += block } }
        fun turn() = checkNotNull(turns.poll(10, TimeUnit.SECONDS)) { "nothing goes on" }
        var status: Int? = null
        val asks = CoroutineScope(byHand).launch { status = server.api().send(ApiCall("GET", "/v1/x")).status }
        turn().run()
        val takes = turn()
        asks.cancel()
        takes.run()
        while (!asks.isCompleted) turn().run()
        assertEquals(200, status)
    }

    @Test fun transportCancellationAndRacesNeverStrandContinuations() = CountingServer { isLeft() }.use { server ->
        val api = server.api()
        runBlocking(Dispatchers.Default) {
            for (i in 0 until 40) {
                val calls = listOf(launch { api.send(ApiCall("GET", "/v1/x")) }, launch { api.stream(ApiCall.events(1, session)) { it.line() } })
                if (i % 2 == 0) pause(i / 8L)
                calls.forEach { it.cancelAndJoin() }
            }
        }
        // Not that the client's pool is empty: a cancel at the moment of connecting closes the socket and may leave its entry there, unused, until the next
        // call throws it out. It was so in 8 of 4,000 runs, and in each of them the server had seen every connection end.
        assertTrue(until { server.open == 0 && api.client.connections() == api.client.idleConnections() }, "every connection is closed, and none is in use")
    }

    // The main thread, and what making costs.

    @Test fun theMainThreadMakesAClientAndNothingElse() = CountingServer { say() }.use { server ->
        val used = server.api()
        gives { used.send(ApiCall("GET", "/v1/x")) }
        val isMain = ThreadLocal.withInitial { false }
        MainThreadGuard.install(isMain::get)
        isMain.set(true)
        try {
            val api = server.api()
            fun refused(call: suspend () -> Unit) = runCatching { runBlocking { call() } }.exceptionOrNull()?.message
            for (one in listOf(api, used)) {
                assertEquals("blocking work on the main thread", refused { one.send(ApiCall("GET", "/v1/x")) })
                assertEquals("blocking work on the main thread", refused { one.stream(ApiCall.events(1, session)) { } })
            }
            assertEquals("blocking work on the main thread", runCatching { api.client.idleConnections() }.exceptionOrNull()?.message)
        } finally {
            isMain.set(false)
        }
        assertEquals(1, server.requests.size)
    }

    // What may end up in a log.

    @Test fun nothingPrintsWhatIsPrivate() = CountingServer { if (seen.path == "/v1/x/anna?q=words") say(200, "private-answer") else cut() }.use { server ->
        val call = ApiCall("POST", "/v1/x/anna?q=words", session, "private-body".toByteArray(), "private-key")
        val answer = runBlocking { server.api().send(call) }
        val said = mutableListOf("$call", "$answer", "${answer.head}", "${ApiCall.events(987654321, session, "private-caps")}", "${server.server}")
        for (path in listOf("/v1/anna", "/v2/anna")) {
            val error = runCatching { runBlocking { server.api().send(ApiCall("POST", path, session, "private-body".toByteArray())) } }.exceptionOrNull()!!
            said += error.stackTraceToString()
        }
        assertEquals("ApiCall(POST /v1/x)", said[0])
        assertEquals("ApiAnswer(200, 14 bytes)", said[1])
        for (text in said) for (secret in listOf(session, "anna", "words", "private", "987654321", "127.0.0.1:")) assertFalse(secret in text, "$secret in $text")
    }

    @Test fun anAnswerIsWhatTheServerSaid() = CountingServer { say(201, byteArrayOf(0, -1, 13, 10), "X-A" to "1", "x-a" to "2") }.use { server ->
        val answer = runBlocking { server.api().send(ApiCall("PUT", "/v1/x", body = ByteArray(70_000) { it.toByte() })) }
        assertArrayEquals(byteArrayOf(0, -1, 13, 10), answer.body)
        assertEquals("201 2 null", "${answer.status} ${answer.head.header("X-A")} ${answer.head.header("X-B")}")
        assertArrayEquals(ByteArray(70_000) { it.toByte() }, server.requests.single().body)
    }

    @Test fun anAnswerWithoutABody() = CountingServer { if (seen.method == "HEAD") say(200, "123") else say(204, "") }.use { server ->
        runBlocking { for (method in listOf("HEAD", "DELETE")) assertEquals(0, server.api().send(ApiCall(method, "/v1/x")).body.size) }
    }
}
