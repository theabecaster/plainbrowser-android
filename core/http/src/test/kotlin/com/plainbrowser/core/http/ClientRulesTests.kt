package com.plainbrowser.core.http

import com.plainbrowser.core.http.ClientRules.API
import com.plainbrowser.core.http.ClientRules.COMMENTS_READ
import com.plainbrowser.core.http.ClientRules.EMBED_CHECK
import com.plainbrowser.core.http.ClientRules.FAVICON
import com.plainbrowser.core.http.ClientRules.LINK_PREVIEW
import com.plainbrowser.core.http.ClientRules.REPORTS
import com.plainbrowser.core.http.ClientRules.SUGGESTIONS
import com.plainbrowser.core.http.ClientRules.TRANSFER
import com.plainbrowser.core.http.ClientRules.WEB_CONTENT
import com.plainbrowser.core.http.HttpFailure.Kind
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.UnknownServiceException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The table of docs/plan/01, 2.5, "The HTTP clients", and the exception for tests (AP-026). */
class ClientRulesTests {
    private val own = PlainServer.of("api.example.test")
    private fun ClientRules.takes(address: String, vararg headers: Pair<String, String>, server: PlainServer? = own) = try {
        check(address.toHttpUrl(), headers.toList(), server); true
    } catch (error: HttpFailure) { assertEquals(Kind.REFUSED, error.kind); false }

    private fun those(rule: (ClientRules) -> Boolean) = ClientRules.entries.filter(rule).toSet()

    @Test fun theNineClientsOfTheTable() {
        val repo = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "gradle/http-clients.tsv").exists() }
        val table = File(repo, "gradle/http-clients.tsv").readLines().filterNot { it.startsWith("#") || it.isBlank() }.map { it.substringBefore('\t') }
        assertEquals(table, ClientRules.entries.map { rule -> rule.name.lowercase().replace(Regex("_(.)")) { it.groupValues[1].uppercase() } })
    }

    @Test fun whoFollowsRedirects() = assertEquals(
        mapOf(API to 0, TRANSFER to 0, LINK_PREVIEW to 5, EMBED_CHECK to 5, WEB_CONTENT to 20, FAVICON to 20, COMMENTS_READ to 0, SUGGESTIONS to 0, REPORTS to 0),
        ClientRules.entries.associateWith { it.hops },
    )

    @Test fun onlyAnIconStaysSecure() = assertEquals(setOf(FAVICON), those { it.staysSecure })

    @Test fun plainHttpIsForWebContentAlone() {
        assertEquals(setOf(WEB_CONTENT, FAVICON), those { it.takes("http://example.test/") })
        assertEquals(setOf(WEB_CONTENT, FAVICON), those { it.takes("http://api.example.test/") })
        assertEquals(setOf(WEB_CONTENT, FAVICON), those { it.takes("http://api.example.test:443/") })
        assertEquals(setOf(WEB_CONTENT, FAVICON), those { it.takes("http://127.0.0.1:8080/") })
    }

    @Test fun onlyPlainsServerForItsClients() {
        val everywhere = ClientRules.entries.toSet() - setOf(API, COMMENTS_READ, REPORTS)
        assertEquals(ClientRules.entries.toSet(), those { it.takes("https://api.example.test/v1/x") })
        for (other in listOf("https://example.test/", "https://api.example.test:8443/", "https://api.example.test.evil.test/", "https://a.api.example.test/"))
            assertEquals(everywhere, those { it.takes(other) }, other)
        assertEquals(everywhere, those { it.takes("https://api.example.test/", server = null) })
    }

    @Test fun aNameInTheAddressIsRefused() {
        for (address in listOf("https://u@api.example.test/", "https://u:p@api.example.test/", "https://:p@api.example.test/")) assertEquals(emptySet<ClientRules>(), those { it.takes(address) }, address)
    }

    @Test fun eachClientCarriesItsOwnHeadersAndNoOther() {
        val carriers = mapOf(
            "Authorization" to setOf(API), "Idempotency-Key" to setOf(API), "Last-Event-ID" to setOf(API), "Plain-Caps" to setOf(API),
            "Plain-Client" to setOf(API, COMMENTS_READ, REPORTS), "Content-Type" to setOf(API, TRANSFER, COMMENTS_READ, REPORTS),
            "Cookie" to setOf(WEB_CONTENT), "Referer" to setOf(WEB_CONTENT, EMBED_CHECK, TRANSFER), "x-amz-checksum-sha256" to setOf(TRANSFER), "Proxy-Authorization" to setOf(TRANSFER),
            "User-Agent" to ClientRules.entries.toSet(), "Accept" to ClientRules.entries.toSet() - setOf(REPORTS, COMMENTS_READ), "Accept-Language" to setOf(LINK_PREVIEW, WEB_CONTENT, FAVICON, TRANSFER),
        )
        for ((header, clients) in carriers) for (name in listOf(header, header.uppercase())) assertEquals(clients, those { it.takes("https://api.example.test/", name to "x") }, name)
        for (name in listOf("Bad Name", "")) assertEquals(emptySet<ClientRules>(), those { it.takes("https://api.example.test/", name to "x") })
        assertEquals(emptySet<ClientRules>(), those { it.takes("https://api.example.test/", "User-Agent" to "a\nb") })
    }

    // The exception for tests.

    @Test fun theTestServerStandsInForItsClientsAndItsPortAlone() {
        val door = LoopbackServer.of("http://127.0.0.1:8080")
        val web = setOf(WEB_CONTENT, FAVICON)
        assertEquals(web + setOf(API, TRANSFER, COMMENTS_READ, REPORTS), those { it.takes("http://127.0.0.1:8080/v1/x", server = door) })
        for (other in listOf("http://127.0.0.1:8081/", "http://10.0.2.2:8080/", "http://localhost:8080/", "http://example.test:8080/", "http://127.0.0.1/"))
            assertEquals(web, those { it.takes(other, server = door) }, other)
        assertEquals(LoopbackServer.of("http://10.0.2.2:80/"), PlainServer(Origin("http", "10.0.2.2", 80)))
    }

    @Test fun noOtherAddressIsATestServer() {
        for (address in listOf(
            "http://localhost:8080", "http://example.test:8080", "http://127.0.0.1", "http://127.0.0.1:0", "http://127.0.0.1:65536", "http://127.0.0.1:080", "http://127.0.0.2:80", "http://127.1:80",
            "http://10.0.2.3:80", "http://110.0.2.2:80", "http://127x0.0.1:80", "https://127.0.0.1:80", "http://127.0.0.1:80/v1", "http://127.0.0.1:80@evil.test", "http://u@127.0.0.1:80", " http://127.0.0.1:80",
            "http://127.0.0.1:80\n", "http://[::1]:80", "",
        )) assertThrows(IllegalArgumentException::class.java, { LoopbackServer.of(address) }, address)
    }

    @Test fun aBuildsServerIsAlwaysSecure() {
        assertEquals(Origin("https", "api.dev.plainbrowser.com", 443), PlainServer.of("api.dev.plainbrowser.com").origin)
        for (host in listOf("http://api.example.test", "127.0.0.1", "10.0.2.2", "localhost", "api.example.test:80", "api.example.test/", "u@api.example.test", "API.example.test", "a..test", "-a.test", "a-.test", ""))
            assertThrows(IllegalArgumentException::class.java, { PlainServer.of(host) }, host)
    }

    @Test fun theNameTheServerTakes() {
        assertEquals("android/0/1 android/2612271234/1".replace("2612271234", "261227123"), "${ClientName(0, 1)} ${ClientName(261227123, 1)}")
        assertThrows(IllegalArgumentException::class.java) { ClientName(-1, 1) }
    }

    // One client and the next.

    @Test fun nothingGoesFromOneClientToAnother() = CountingServer { say(200, "", "Set-Cookie" to "a=b; Path=/", "ETag" to "\"1\"") }.use { server ->
        val used = those { it.testServer || it.plainHttp }
        val clients = used.map { PlainClient(it, server.server, ServerApi.CALLS) }
        runBlocking {
            for ((client, rules) in clients.zip(used)) {
                val secret = rules.carries?.firstOrNull { it in setOf("authorization", "cookie") }
                repeat(2) { client.ask(Outgoing("GET", "${server.address}/x".toHttpUrl(), listOfNotNull(secret?.to("$rules")))) { it.wholeBody(10) } }
            }
        }
        assertEquals(used.size, server.connections.get(), "each has connections of its own")
        val sent = server.requests.map { seen -> seen.connection to seen.headers.filterNot { it.first in setOf("Host", "Connection", "Accept-Encoding") }.joinToString { "${it.first}: ${it.second}" } }
        val expected = used.withIndex().flatMap { (at, rules) ->
            val line = listOfNotNull("User-Agent: Plain", "authorization: API".takeIf { rules == API }, "cookie: WEB_CONTENT".takeIf { rules == WEB_CONTENT }).joinToString()
            List(2) { at + 1 to line }
        }
        assertEquals(expected, sent)
    }

    /** The read of Site Comments as the iPhone sends it (`CommentsClient.request`), with no account in it. */
    @Test fun aReadOfCommentsSaysWhatItMust() = CountingServer { say() }.use { server ->
        val client = PlainClient(COMMENTS_READ, server.server, ServerApi.CALLS)
        val headers = listOf("Plain-Client" to "$NAME", "Content-Type" to "application/json")
        val url = "${server.address}/v1/comments/list".toHttpUrl()
        assertEquals("{}", runBlocking { client.ask(Outgoing("POST", url, headers, """{"host":"example.test"}""".toByteArray())) { it.wholeBody(100).decodeToString() } })
        val seen = server.requests.single()
        assertEquals("""POST android/412/1 application/json {"host":"example.test"}""", "${seen.method} ${seen.header("Plain-Client")} ${seen.header("Content-Type")} ${seen.body.decodeToString()}")
        assertEquals(setOf("plain-client", "content-type", "content-length", "user-agent", "host", "connection", "accept-encoding"), seen.headers.map { it.first.lowercase() }.toSet())
        assertEquals(Kind.REFUSED, failure { client.ask(Outgoing("POST", url, headers + ("Authorization" to "Bearer t"))) { } })
    }

    /** A site must not see over one connection that a private tab, a regular one and another profile are the same person. */
    @Test fun eachGroupHasItsOwnConnections() = CountingServer { say() }.use { server ->
        for (rules in listOf(WEB_CONTENT, FAVICON)) {
            val before = server.connections.get()
            val clients = GroupedClient(rules, ServerApi.CALLS)
            val groups = mutableListOf(ClientGroup.Profile("a"), ClientGroup.Private("1"), ClientGroup.Profile("b"))
            fun connection(group: ClientGroup) = gives { clients.of(group).ask(Outgoing("GET", "${server.address}/x".toHttpUrl(), emptyList())) { it.wholeBody(10) } }.let { server.requests.last().connection - before }
            repeat(2) { assertEquals(listOf(1, 2, 3), groups.map(::connection)) }
            val old = clients.of(groups[1])
            clients.close(groups[1])
            assertTrue(until { old.connections() == 0 }, "nothing of the private tabs is left")
            assertEquals(Kind.CLOSED, failure { old.ask(Outgoing("GET", "${server.address}/x".toHttpUrl(), emptyList())) { } })
            assertEquals(Kind.CLOSED, failure { clients.of(groups[1]) }, "whoever is late gets no new one")
            groups[1] = ClientGroup.Private("2")
            assertEquals(listOf(1, 4, 3), groups.map(::connection), "the next private session begins anew, the others go on")
        }
        assertEquals("Profile Private", "${ClientGroup.Profile("secret")} ${ClientGroup.Private("secret")}")
    }

    // What went wrong.

    @Test fun whatEachErrorMeans() {
        fun kind(error: IOException, inBody: Boolean = false) = HttpFailure.of(error, inBody).kind
        assertEquals(Kind.TIMED_OUT, kind(SocketTimeoutException("x")))
        assertEquals(Kind.TIMED_OUT, kind(InterruptedIOException("timeout"), inBody = true))
        for (error in listOf(UnknownHostException("secret.test"), ConnectException("secret.test/1.2.3.4:443"), NoRouteToHostException())) assertEquals(Kind.NOT_CONNECTED, kind(error))
        assertEquals(Kind.REFUSED, kind(UnknownServiceException("CLEARTEXT communication to secret.test not permitted")))
        assertEquals(Kind.NOT_SECURE, kind(SSLHandshakeException("x").apply { initCause(CertificateException()) }))
        assertEquals(Kind.NOT_SECURE, kind(SSLHandshakeException("x")))
        assertEquals(Kind.NOT_SECURE, kind(SSLPeerUnverifiedException("x")))
        for (cause in listOf(EOFException(), SocketException("reset"))) assertEquals(Kind.CONNECTION_LOST, kind(SSLHandshakeException("x").apply { initCause(cause) }))
        assertEquals(Kind.CONNECTION_LOST, kind(SSLException("closed")))
        assertEquals(Kind.CONNECTION_LOST, kind(SocketException("reset")))
        assertEquals(Kind.BAD_ANSWER, kind(ProtocolException("x")))
        assertEquals(Kind.CONNECTION_LOST, kind(ProtocolException("unexpected end of stream"), inBody = true))
        // The first address of a name was not there, the second one's certificate was wrong.
        assertEquals(Kind.NOT_SECURE, kind(ConnectException("x").apply { addSuppressed(SSLHandshakeException("x")) }))
        assertEquals(Kind.NOT_CONNECTED, kind(ConnectException("x").apply { addSuppressed(ConnectException("x")) }))
        val said = HttpFailure.of(UnknownHostException("secret.test"), inBody = false)
        assertNull(said.cause)
        assertFalse("secret" in said.stackTraceToString())
        assertEquals(said, HttpFailure.of(said, inBody = true))
    }
}
