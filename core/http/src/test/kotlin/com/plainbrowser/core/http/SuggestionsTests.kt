package com.plainbrowser.core.http

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HttpLoader
import com.plainbrowser.core.browsercore.HttpRequest
import com.plainbrowser.core.browsercore.SearchEngine
import com.plainbrowser.core.browsercore.SuggestionClient
import com.plainbrowser.core.http.HttpFailure.Kind
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** suggestions: the `SuggestionClient` of :core:browser-core over the real client, against a server that stands in for the engine. */
class SuggestionsTests {
    private val tls = TestTls.shared
    private val clock = TestTimeSource()
    private val engine = SearchEngine.google
    private val answer = """["q",["swift ui","swift"]]"""

    /** What the engine's server is asked, as "GET words". */
    private val CountingServer.asked get() = requests.map { "${it.method} ${it.path.substringAfter("&q=")}" }

    /** Only the address is another: the engine's own host is never asked in a test. */
    private fun client(server: CountingServer, loader: SuggestionLoader = SuggestionFetches(tls.trust)) = SuggestionClient(
        HttpLoader { request -> loader.load(request.copy(url = server.address + "/" + request.url.substringAfter("://").substringAfter('/'), timeout = 10.seconds)) },
        CoroutineScope(Dispatchers.Default), clock, timeout = 10.seconds,
    )

    @Test fun aWordTypedDeletedAndTypedAgain() = CountingServer(tls) { say(200, answer) }.use { server ->
        val client = client(server)
        fun type(text: String) = runBlocking { client.suggestions(text, engine) }
        for (text in listOf("s", "sw", "swi", "sw", "s", "sw", "swi")) assertEquals(listOf("swift ui", "swift"), type(text))
        assertEquals(listOf("GET s", "GET sw", "GET swi"), server.asked, "each text once, what was asked before comes from memory")
        clock += FixedChoices.suggestionCacheLifetime
        type("sw")
        assertEquals("GET sw", server.asked.last(), "after ten minutes it is old")
        assertEquals(1, server.connections.get())
        for (seen in server.requests) assertEquals(mapOf("user-agent" to "Plain", "accept" to "application/json"), seen.said)
    }

    @Test fun aSixtyFifthAnswerPutsOutTheFirst() = CountingServer(tls) { say(200, answer) }.use { server ->
        val client = client(server)
        runBlocking { for (at in 0..64) client.suggestions("word $at", engine); client.suggestions("word 1", engine) }
        assertEquals(65, server.requests.size)
        runBlocking { client.suggestions("word 0", engine) }
        assertEquals(66, server.requests.size)
    }

    @Test fun openingTheBarWarmsTheConnectionOnce() = CountingServer(tls) { say(200, answer) }.use { server ->
        val client = client(server)
        runBlocking {
            client.preconnect(engine)!!.join()
            assertEquals(null, client.preconnect(engine))
            client.suggestions("s", engine)
            assertEquals(listOf("HEAD ", "GET s"), server.asked)
            assertEquals(1, server.connections.get(), "the first key press finds it warm")
            assertEquals(mapOf("user-agent" to "Plain"), server.requests.first().said)
            clock += FixedChoices.suggestionPreconnectInterval
            client.preconnect(engine)!!.join()
        }
        assertEquals(3, server.requests.size)
    }

    @Test fun whatIsHeldBackNeverGoesOut() = CountingServer(tls) { say(200, answer) }.use { server ->
        val client = client(server)
        runBlocking {
            for (text in listOf("github.com", "https://example.com/a", "localhost:8080", "192.168.1.1", "intranet/", " ")) assertEquals(emptyList<String>(), client.suggestions(text, engine), text)
            assertEquals(emptyList<String>(), client.suggestions("swift ui", engine, isPrivate = true))
            assertEquals(null, client.preconnect(engine, isPrivate = true))
        }
        assertEquals(0, server.connections.get())
    }

    @Test fun aNewKeyEndsTheRequestBefore() {
        val held = Signal()
        val left = Signal()
        CountingServer(tls) { if (seen.path.endsWith("=s")) { held.fire(); if (isLeft()) left.fire() } else say(200, answer) }.use { server ->
            val client = client(server)
            runBlocking(Dispatchers.Default) {
                val first = async { try { client.suggestions("s", engine); "answer" } catch (_: CancellationException) { "ended" } }
                held.await("the first is asked")
                assertEquals(2, client.suggestions("sw", engine).size)
                assertEquals("ended", first.await())
                left.await("the server sees that nobody waits for the first")
            }
            assertEquals(1, server.connections.get(), "the connection stays for the next")
        }
    }

    // The loader by itself.

    private fun request(url: String, method: String = "GET", vararg headers: Pair<String, String>) = HttpRequest(url, method, mapOf(*headers), 5.seconds)

    @Test fun anAnswerAsItCame() = CountingServer(tls) {
        when (seen.path) { "/latin" -> say(200, byteArrayOf(0xFC.toByte()), "Content-Type" to "text/javascript; charset=ISO-8859-1"); "/moved" -> say(302, "", "Location" to "/latin"); else -> say(500, "x", "Content-Type" to "text/plain") }
    }.use { server ->
        val loader = SuggestionFetches(tls.trust)
        val said = listOf("/latin", "/moved", "/broken").map { path -> gives { loader.load(request(server.address + path)) }.let { "${it.status} ${it.body.size} ${it.charset}" } }
        assertEquals(listOf("200 1 ISO-8859-1", "302 0 null", "500 1 null"), said)
        assertEquals(3, server.requests.size, "a redirect is not followed")
        loader.close()
        assertEquals(Kind.CLOSED, failure { loader.load(request(server.address)) })
    }

    @Test fun whatALoaderRefuses() = CountingServer { say() }.use { open ->
        CountingServer(tls) { if (seen.path == "/slow") isLeft() else say(200, ByteArray(FixedChoices.suggestionAnswerMaxBytes + 1)) }.use { server ->
            val loader = SuggestionFetches(tls.trust)
            assertEquals(Kind.TOO_LONG, failure { loader.load(request("${server.address}/x")) })
            assertEquals(Kind.TIMED_OUT, failure { withTimeoutOrNull(5.seconds) { loader.load(request("${server.address}/slow").copy(timeout = 200.milliseconds)) } })
            val before = server.requests.size
            assertEquals(Kind.REFUSED, failure { loader.load(request("${open.address}/x")) }, "plain HTTP")
            assertEquals(Kind.REFUSED, failure { loader.load(request("${server.address}/x", "POST")) })
            for (header in listOf("Cookie", "Authorization", "Plain-Client", "Referer")) assertEquals(Kind.REFUSED, failure { loader.load(request("${server.address}/x", "GET", header to "x")) }, header)
            assertEquals(Kind.REFUSED, failure { loader.load(request("nothing")) })
            assertEquals(before, server.requests.size)
            assertEquals(0, open.connections.get())
        }
    }

    @Test fun eachProfileHasItsOwnConnection() = CountingServer(tls) { say(200, answer) }.use { server ->
        val profiles = List(2) { SuggestionFetches(tls.trust) }
        repeat(2) { for (loader in profiles) gives { loader.load(request("${server.address}/x")) } }
        assertEquals(listOf(1, 2, 1, 2), server.requests.map { it.connection })
        assertTrue(profiles[0] !== profiles[1])
    }
}
