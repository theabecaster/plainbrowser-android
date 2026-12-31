package com.plainbrowser.core.http

import com.plainbrowser.core.http.HttpFailure.Kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** As against the real server: HTTPS, and HTTP/2 on one connection. */
class Http2Tests {
    private val tls = TestTls.shared
    private fun api(server: CountingServer) = ServerApi(server.server, NAME, trust = tls.trust)

    @Test fun theStreamAndTheCallsShareOneConnection() = CountingServer(tls) {
        if (seen.path.startsWith("/v1/events")) { begin(200, "Content-Type" to "text/event-stream"); piece(": hb\n"); isLeft() } else say(200, seen.body)
    }.use { server ->
        val api = api(server)
        runBlocking(Dispatchers.Default) {
            api.stream(ApiCall.events(1, "token")) { stream ->
                assertEquals(": hb\n", stream.line()?.decodeToString())
                val answers = List(20) { async { api.send(ApiCall("POST", "/v1/x", body = "$it".toByteArray())).body.decodeToString() } }
                assertEquals((0 until 20).map { "$it" }, answers.map { it.await() })
            }
            api.send(ApiCall("GET", "/v1/x"))
        }
        assertEquals("1 22", "${server.connections.get()} ${server.requests.size}")
        assertTrue(server.requests.all { it.header("Plain-Client") == "android/412/1" && it.header(":scheme") == "https" && it.header("user-agent") == "Plain" })
    }

    @Test fun cancellingOneCallEndsNoOther() {
        val held = Signal()
        val other = Signal()
        val left = Signal()
        val go = Signal()
        CountingServer(tls) {
            if (seen.path == "/v1/other") { other.fire(); go.await("the other call may end"); say() } else { begin(); piece("half"); held.fire(); if (isLeft()) left.fire() }
        }.use { server ->
            val api = api(server)
            runBlocking(Dispatchers.Default) {
                api.stream(ApiCall.events(1, "token")) { stream ->
                    val stays = async { api.send(ApiCall("GET", "/v1/other")).status }
                    held.await("the stream is open")
                    other.await("the call is under way")
                    val goes = launch { api.send(ApiCall("GET", "/v1/x")) }
                    assertTrue(until { server.requests.any { it.path == "/v1/x" } })
                    goes.cancelAndJoin()
                    left.await("the server sees that one has gone")
                    go.fire()
                    assertEquals(200, stays.await())
                }
                assertEquals(200, api.send(ApiCall("GET", "/v1/other")).status)
            }
            assertEquals(1, server.connections.get())
        }
    }

    @Test fun aCutStreamIsNoEnd() = CountingServer(tls) { begin(200); piece("one\n"); if (seen.path.endsWith("=1")) cut() else end() }.use { server ->
        for ((cursor, end) in listOf(1L to Kind.CONNECTION_LOST, 2L to null)) {
            var lines = 0
            assertEquals(end, failure { api(server).stream(ApiCall.events(cursor, "token")) { stream -> while (stream.line() != null) lines++ } })
            assertEquals(1, lines)
        }
    }

    @Test fun aServerThatCannotProveItself() = CountingServer(tls) { say() }.use { server ->
        assertEquals(Kind.NOT_SECURE, failure { ServerApi(server.server, NAME).send(ApiCall("GET", "/v1/x", "token")) })
        val elsewhere = ServerApi(PlainServer(Origin("https", "127.0.0.1", server.port)), NAME, trust = tls.trust) // the certificate names localhost
        assertEquals(Kind.NOT_SECURE, failure { elsewhere.send(ApiCall("GET", "/v1/x", "token")) })
        assertEquals(0, server.requests.size)
    }

    /** From HTTPS to plain HTTP: only a picture or a download of a page goes there, never its icon, as on the iPhone. */
    @Test fun aHopThatGivesUpHttps() = CountingServer { say(200, "open") }.use { open ->
        CountingServer(tls) { say(302, "", "Location" to "${open.address}/x") }.use { secure ->
            for ((rules, answer) in listOf(ClientRules.LINK_PREVIEW to null, ClientRules.EMBED_CHECK to null, ClientRules.WEB_CONTENT to "open", ClientRules.FAVICON to null)) {
                val before = open.connections.get()
                var said: String? = null
                val kind = failure {
                    said = RedirectRunner(PlainClient(rules, null, ServerApi.CALLS, tls.trust)).run("${secure.address}/a".toHttpUrl(), { true }) { it.wholeBody(10).decodeToString() }
                }
                assertEquals("$answer ${if (answer == null) Kind.REFUSED else null}", "$said $kind", "$rules")
                assertEquals(if (answer == null) 0 else 1, open.connections.get() - before, "$rules")
            }
        }
    }
}
