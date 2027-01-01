package com.plainbrowser.core.http

import com.plainbrowser.core.http.HttpFailure.Kind
import java.io.IOException
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.X509TrustManager
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Redirects as the iPhone's system follows them (measured with URLSession, docs/decisions.md), under the rules of each client. */
class RedirectRunnerTests {
    private val limits = Limits(5.seconds, 10.seconds)
    private fun runner(rules: ClientRules = ClientRules.WEB_CONTENT) = RedirectRunner(PlainClient(rules, null, limits))
    private fun CountingServer.at(path: String) = "$address$path".toHttpUrl()
    private val said: (okhttp3.Response) -> String = { "${it.code} ${it.request.url.encodedPath} ${it.wholeBody(100).decodeToString()}" }

    private val any: (String) -> Boolean = { true }

    @Test fun theMethodAfterEachStatus() {
        val methods = listOf("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE")
        fun after(status: Int) = methods.joinToString(" ") { RedirectRunner.methodAfter(status, it) }
        for (status in listOf(301, 302)) assertEquals("GET HEAD GET PUT PATCH DELETE", after(status), "$status")
        assertEquals("GET GET GET GET GET GET", after(303))
        for (status in listOf(307, 308)) assertEquals("GET HEAD POST PUT PATCH DELETE", after(status), "$status")
    }

    @Test fun theBodyGoesOnWithItsMethod() {
        for ((status, method, sent) in listOf(Triple(302, "POST", "GET "), Triple(303, "PUT", "GET "), Triple(302, "PUT", "PUT body"), Triple(307, "POST", "POST body"), Triple(308, "PATCH", "PATCH body"))) {
            CountingServer { if (seen.path == "/a") say(status, "", "Location" to "/b") else say(200, "end") }.use { server ->
                assertEquals("200 /b end", runBlocking { runner().run(server.at("/a"), any, method, "body".toByteArray(), read = said) })
                assertEquals(sent, server.requests.last().let { "${it.method} ${it.body.decodeToString()}" }, "$status $method")
            }
        }
    }

    @Test fun relativeAddressesStartWhereTheAnswerCameFrom() {
        for ((location, path) in listOf("c" to "/a/c", "../c" to "/c", "?q=1" to "/a/b?q=1", "/c#there" to "/c", "./" to "/a/", "c d" to "/a/c%20d")) {
            CountingServer { if (requests() == 1) say(302, "", "Location" to location) else say(200, "end") }.use { server ->
                runBlocking { runner().run(server.at("/a/b?x=y"), any, read = said) }
                assertEquals(path, server.requests.last().path, location)
            }
        }
        CountingServer { if (requests() == 1) say(302, "", "Location" to "//127.0.0.1:${seen.header("Host")!!.substringAfter(':')}/c") else say(200, "end") }.use { server ->
            assertEquals("200 /c end", runBlocking { runner().run(server.at("/a"), any, read = said) })
        }
    }

    /** Whoever tries another way after a failure has to know whether somebody was there. */
    @Test fun aFailureBehindARedirectSaysSo() = CountingServer { if (seen.path == "/a") say(302, "", "Location" to "http://127.0.0.1:1/") else say(302, "", "Location" to "ftp://127.0.0.1/") }.use { server ->
        fun isLater(address: HttpUrl) = (runCatching { runBlocking { runner().run(address, any, read = said) } }.exceptionOrNull() as HttpFailure).run { kind to isLater }
        assertEquals(Kind.NOT_CONNECTED to true, isLater(server.at("/a")))
        assertEquals(Kind.NOT_CONNECTED to false, isLater("http://127.0.0.1:1/".toHttpUrl()))
    }

    private val count = AtomicInteger()
    private fun requests() = count.incrementAndGet()
    private fun CountingServer(answer: Exchange.() -> Unit): CountingServer { count.set(0); return CountingServer(null, answer) }

    @Test fun eachClientHasItsNumberOfHops() {
        for (rules in listOf(ClientRules.WEB_CONTENT, ClientRules.FAVICON)) CountingServer {
            val left = seen.path.drop(1).toInt()
            if (left == 0) say(200, "end") else say(302, "", "Location" to "/${left - 1}")
        }.use { server ->
            assertEquals("200 /0 end", runBlocking { runner(rules).run(server.at("/20"), any, read = said) })
            assertEquals(21, server.requests.size)
            assertEquals(Kind.TOO_MANY_REDIRECTS, failure { runner(rules).run(server.at("/21"), any, read = said) })
            assertEquals(42, server.requests.size, "the address past the limit is not asked")
        }
    }

    @Test fun whatIsNoRedirectIsTheAnswer() {
        for ((status, headers) in listOf(300 to listOf("Location" to "/b"), 304 to listOf("Location" to "/b"), 305 to listOf("Location" to "/b"), 302 to emptyList(), 302 to listOf("Location" to ""), 200 to listOf("Location" to "/b"))) {
            CountingServer { say(status, "", *headers.toTypedArray()) }.use { server ->
                assertEquals("$status /a ", gives { runner().run(server.at("/a"), any, read = said) })
                assertEquals(1, server.requests.size)
            }
        }
    }

    /** Headers are made for each address, so the second one never sees the first one's. */
    @Test fun nothingTravelsAlong() = CountingServer { say(200, "end", "Set-Cookie" to "b=2") }.use { other ->
        CountingServer { say(302, "", "Location" to "${other.address}/b", "Set-Cookie" to "a=1") }.use { server ->
            val asked = mutableListOf<HttpUrl>()
            val headers = { url: HttpUrl -> asked += url; if (url.port == server.port) listOf("Cookie" to "first", "Referer" to "http://first.test/") else emptyList() }
            assertEquals("200 /b end", runBlocking { runner().run(server.at("/a"), any, headers = headers, read = said) })
            assertEquals(listOf(server.at("/a"), other.at("/b")), asked)
            assertEquals("first", server.requests.single().header("Cookie"))
            assertEquals(setOf("user-agent", "host", "connection", "accept-encoding"), other.requests.single().headers.map { it.first.lowercase() }.toSet())
        }
    }

    @Test fun anAddressThatIsNotAllowedIsNotAsked() = CountingServer { say() }.use { other ->
        for (location in listOf("ftp://127.0.0.1:${other.port}/", "http://u:p@127.0.0.1:${other.port}/", "javascript:alert(1)", "file:///etc/hosts", "http://")) {
            CountingServer { say(302, "", "Location" to location) }.use { server ->
                assertEquals(Kind.REFUSED, failure { runner().run(server.at("/a"), any, read = said) }, location)
                assertEquals(1, server.requests.size)
            }
        }
        assertEquals(0, other.connections.get())
        // The first address is held against the rules too.
        for (rules in listOf(ClientRules.LINK_PREVIEW, ClientRules.EMBED_CHECK, ClientRules.API)) assertEquals(Kind.REFUSED, failure { runner(rules).run(other.at("/"), any, read = said) })
        assertEquals(0, other.connections.get())
    }

    /** The owner of the client may refuse more than the rules do, and is asked for the first address as for every other. */
    @Test fun theOwnerIsAskedForEveryAddress() = CountingServer { say(200, "end") }.use { other ->
        CountingServer { say(302, "", "Location" to if (seen.path == "/a") "/b" else "${other.address}/c") }.use { server ->
            for (rules in listOf(ClientRules.WEB_CONTENT, ClientRules.FAVICON)) {
                val asked = mutableListOf<String>()
                assertEquals("200 /c end", runBlocking { runner(rules).run(server.at("/a"), { asked += it; true }, read = said) })
                assertEquals(listOf("${server.address}/a", "${server.address}/b", "${other.address}/c"), asked)
                for ((refused, more) in listOf("/a" to 0, "/b" to 1, "/c" to 2)) {
                    val before = server.requests.size
                    val connections = other.connections.get()
                    assertEquals(Kind.REFUSED, failure { runner(rules).run(server.at("/a"), { !it.endsWith(refused) }, read = said) })
                    assertEquals("$more 0", "${server.requests.size - before} ${other.connections.get() - connections}", refused)
                }
            }
        }
    }

    /** Even if somebody gave the api to the runner: its token goes to its own origin and nowhere else. */
    @Test fun theApisTokenDoesNotFollow() = CountingServer { say() }.use { other ->
        CountingServer { say(302, "", "Location" to "${other.address}/v1/x") }.use { server ->
            val api = PlainClient(ClientRules.API, server.server, limits)
            assertEquals(Kind.TOO_MANY_REDIRECTS, failure { RedirectRunner(api).run(server.at("/v1/x"), any, headers = { listOf("Authorization" to "Bearer t") }, read = said) })
            assertEquals(Kind.REFUSED, failure { api.ask(Outgoing("GET", other.at("/v1/x"), listOf("Authorization" to "Bearer t"))) { } })
            assertEquals(0, other.connections.get())
        }
    }

    @Test fun oneTimeForAllHops() = CountingServer { pause(150); say(302, "", "Location" to "/a") }.use { server ->
        val slow = RedirectRunner(PlainClient(ClientRules.WEB_CONTENT, null, Limits(5.seconds, 600.milliseconds)))
        assertEquals(Kind.TIMED_OUT, failure { slow.run(server.at("/a"), any, read = said) })
        assertNull(server.requests.getOrNull(6))
    }

    /** The whole time begins when somebody asks: what comes before the first byte goes out is part of it. */
    @Test fun theFirstAddressGetsWhatIsLeft() = CountingServer { pause(400); say() }.use { server ->
        val client = PlainClient(ClientRules.WEB_CONTENT, null, Limits(5.seconds, 600.milliseconds))
        assertEquals(Kind.TIMED_OUT, failure { RedirectRunner(client).run(server.at("/a"), any, headers = { pause(400); emptyList() }) { } })
    }

    @Test fun makingTheClientCountsToo() = CountingServer { say() }.use { server ->
        val manager = TestTls.shared.trust.manager
        val slow = object : X509TrustManager by manager { override fun getAcceptedIssuers(): Array<X509Certificate> { pause(400); return manager.acceptedIssuers } }
        val client = PlainClient(ClientRules.WEB_CONTENT, null, Limits(5.seconds, 300.milliseconds), Trust(TestTls.shared.trust.sockets, slow))
        assertEquals(Kind.TIMED_OUT, failure { client.ask(Outgoing("GET", server.at("/a"), emptyList())) { } })
        assertEquals(0, server.connections.get())
    }

    /** Why the client ended the call is what counts, whatever its reader says while it is torn away. */
    @Test fun aReadersErrorHidesNoEnd() = CountingServer { say(200, "body") }.use { server ->
        fun closed(read: (okhttp3.Response) -> Unit): Kind? {
            val client = PlainClient(ClientRules.WEB_CONTENT, null, limits)
            return failure { client.ask(Outgoing("GET", server.at("/a"), emptyList())) { client.close(); read(it) } }
        }
        assertEquals(Kind.CLOSED, closed { throw IOException("the reader's own") })
        assertEquals(Kind.CLOSED, closed { it.wholeBody(1) })
        val short = PlainClient(ClientRules.WEB_CONTENT, null, Limits(5.seconds, 200.milliseconds))
        assertEquals(Kind.TIMED_OUT, failure { short.ask(Outgoing("GET", server.at("/a"), emptyList())) { pause(400); throw IOException("the reader's own") } })
    }

    /** A closed client holds no thread for a minute, and starts none to close nothing. */
    @Test fun aClosedClientKeepsNoThreads() = CountingServer { say() }.use { server ->
        val client = PlainClient(ClientRules.WEB_CONTENT, null, limits)
        gives { client.ask(Outgoing("GET", server.at("/a"), emptyList())) { it.wholeBody(10) } }
        assertEquals(1, client.connections())
        client.close()
        assertTrue(until { client.connections() == 0 && client.threadCount() == 0 }, "${client.connections()} connections, ${client.threadCount()} threads")
        client.close()
        assertEquals(0, client.threadCount())
    }

    /** A HEAD that names a length has no body to wait for, and its connection stays. */
    @Test fun aHeadKeepsItsConnection() = CountingServer { say(200, "12345") }.use { server ->
        val client = PlainClient(ClientRules.WEB_CONTENT, null, limits)
        repeat(2) { gives { client.ask(Outgoing("HEAD", server.at("/a"), emptyList())) { it.code } } }
        assertEquals(1, server.connections.get())
    }

    @Test fun aTurnEndsOnce() = runBlocking {
        val never = Turn()
        assertTrue(withTimeoutOrNull(5.seconds) { repeat(2) { never.close() }; true } == true, "closing twice does not wait for what never begins")
        assertFalse(never.begin())
        val worked = Turn()
        assertTrue(worked.begin())
        assertFalse(worked.begin())
        worked.end()
        assertTrue(withTimeoutOrNull(5.seconds) { repeat(2) { worked.close() }; true } == true)
    }

    /** A reader that has enough ends the call. The rest is not fetched to save the connection, however near it is. */
    @Test fun theRestIsNotFetched() = CountingServer { say(200, "x".repeat(100_000)) }.use { server ->
        val client = PlainClient(ClientRules.WEB_CONTENT, null, limits)
        repeat(2) { assertEquals("xxxx", gives { client.ask(Outgoing("GET", server.at("/a"), emptyList())) { it.body.source().readUtf8(4) } }) }
        assertEquals(2, server.connections.get())
    }
}
