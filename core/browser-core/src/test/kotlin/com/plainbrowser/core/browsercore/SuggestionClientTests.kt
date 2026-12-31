package com.plainbrowser.core.browsercore

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/** A fake network: records requests and answers through [handler]. */
class FakeHttp(private val handler: suspend (HttpRequest) -> HttpAnswer) : HttpLoader {
    private val seen = ArrayList<HttpRequest>()
    val requests: List<HttpRequest> get() = synchronized(seen) { seen.toList() }
    val urls get() = requests.map { it.url }
    val hosts get() = urls.map { it.removePrefix("https://").substringBefore('/') }

    override suspend fun load(request: HttpRequest): HttpAnswer {
        synchronized(seen) { seen += request }
        return handler(request)
    }

    companion object {
        fun ok(body: String, status: Int = 200, charset: String? = "utf-8") = FakeHttp { HttpAnswer(status, body.toByteArray(), charset) }
    }
}

/** A client whose requests run beside the test, on a clock the test moves. */
fun suggestionClient(
    http: HttpLoader, clock: TestTimeSource = TestTimeSource(), timeout: Duration = 1.minutes, limit: Int = FixedChoices.maxSearchSuggestions,
    cacheSize: Int = FixedChoices.suggestionCacheSize, cacheLifetime: Duration = FixedChoices.suggestionCacheLifetime,
) = SuggestionClient(http, CoroutineScope(SupervisorJob() + Dispatchers.Default), clock, timeout, limit, cacheSize, cacheLifetime)

/** BrowserCoreTests/SuggestionClientTests.swift, SuggestionClientTests. */
@Timeout(60)
@OptIn(ExperimentalCoroutinesApi::class)
class SuggestionClientTests {
    @Test fun fetchesFromTheEngineSourceAndCapsTheList() = runBlocking<Unit> {
        val http = FakeHttp.ok(SuggestionFixtures.kagi)
        val suggestions = suggestionClient(http, limit = 3).suggestions(" swift ui ", SearchEngine.kagi)
        assertEquals(listOf("swift ui tutorial", "swift ui windows", "swift uikit"), suggestions)
        assertEquals(listOf("kagi.com"), http.hosts)
    }

    /** What the request says of itself: a GET that wants JSON, and nothing that names the person. */
    @Test fun theRequestAsksForJsonAndCarriesTheDeadline() = runBlocking<Unit> {
        val http = FakeHttp.ok(SuggestionFixtures.google)
        suggestionClient(http, timeout = 900.milliseconds * 60).suggestions("swift ui", SearchEngine.google)
        val url = "https://suggestqueries.google.com/complete/search?client=firefox&q=swift%20ui"
        assertEquals(listOf(HttpRequest(url, method = "GET", headers = mapOf("Accept" to "application/json"), timeout = 54.seconds)), http.requests)
    }

    @Test fun enginesWithoutEndpointsAskDuckDuckGo() = runBlocking<Unit> {
        val http = FakeHttp.ok(SuggestionFixtures.duckDuckGo)
        val client = suggestionClient(http)
        client.suggestions("swift ui", SearchEngine.bing)
        client.suggestions("swift uikit", SearchEngine.custom("X", "https://x.example/?q=%s"))
        assertEquals(listOf("duckduckgo.com", "duckduckgo.com"), http.hosts)
    }

    @Test fun blankQueryMakesNoRequest() = runBlocking<Unit> {
        val http = FakeHttp.ok(SuggestionFixtures.google)
        expect(suggestionClient(http).suggestions("   ", SearchEngine.google).isEmpty())
        expect(http.requests.isEmpty())
    }

    @Test fun badStatusThrows() {
        for (status in listOf(503, 199, 300, 404)) {
            val client = suggestionClient(FakeHttp.ok(SuggestionFixtures.google, status))
            val thrown = assertThrows(SuggestionException.BadStatus::class.java) { runBlocking { client.suggestions("a", SearchEngine.google) } }
            assertEquals(status, thrown.status)
        }
    }

    /** The answer's own charset is used; one nobody knows is read as UTF-8, as on the iPhone. */
    @Test fun theCharsetOfTheAnswer() = runBlocking<Unit> {
        for ((charset, bytes) in listOf("iso-8859-1" to Charsets.ISO_8859_1, "x-unknown" to Charsets.UTF_8, null to Charsets.UTF_8)) {
            val http = FakeHttp { HttpAnswer(200, "[\"q\",[\"caf\u00E9\"]]".toByteArray(bytes), charset) }
            assertEquals(listOf("café"), runCatching { suggestionClient(http).suggestions("caf", SearchEngine.google) }.getOrNull(), "$charset")
        }
    }

    /** The server never answers: the error can only come from the client's own deadline. */
    @Test fun slowServerTimesOut() {
        val http = FakeHttp { awaitCancellation() }
        val client = suggestionClient(http, timeout = 50.milliseconds)
        assertThrows(SuggestionException.TimedOut::class.java) { runBlocking { client.suggestions("a", SearchEngine.google) } }
    }

    /** The loader holds its thread and answers only when the test lets it, after the call: the call can only have ended at its own deadline. */
    @Test fun deadlineHoldsEvenIfTheLoaderIgnoresCancellation() {
        val gate = CountDownLatch(1)
        val fellBack = AtomicBoolean()
        val http = FakeHttp {
            if (!gate.await(20, TimeUnit.SECONDS)) fellBack.set(true)
            HttpAnswer(200, SuggestionFixtures.google.toByteArray(), null)
        }
        val client = suggestionClient(http, timeout = 50.milliseconds)
        assertThrows(SuggestionException.TimedOut::class.java) { runBlocking { client.suggestions("a", SearchEngine.google) } }
        expect(!fellBack.get(), "the call ended before the loader's fallback answer")
        gate.countDown()
    }

    @Test fun newKeystrokeCancelsThePreviousRequest() = runBlocking<Unit> {
        val stopped = AtomicBoolean()
        val http = FakeHttp { request ->
            // The first keystroke's request is held until it is cancelled.
            if (request.url.endsWith("q=s")) try { awaitCancellation() } catch (e: CancellationException) { stopped.set(true); throw e }
            HttpAnswer(200, SuggestionFixtures.google.toByteArray(), null)
        }
        val client = suggestionClient(http)
        val apart = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val first = apart.async { client.suggestions("s", SearchEngine.google) }
        while (http.requests.isEmpty()) yield()
        assertEquals("swift ui", client.suggestions("sw", SearchEngine.google).first())
        first.join()
        expect(first.getCompletionExceptionOrNull() is CancellationException)
        expect(withTimeoutOrNull(5.seconds) { while (!stopped.get()) yield() } != null, "the request goes on")
        expect(client.cachedSuggestions("s", SearchEngine.google).isEmpty())
    }

    @Test fun callerCancellationStopsTheRequest() = runBlocking<Unit> {
        val stopped = AtomicBoolean()
        val http = FakeHttp { try { awaitCancellation() } catch (e: CancellationException) { stopped.set(true); throw e } }
        val client = suggestionClient(http)
        val task = CoroutineScope(SupervisorJob() + Dispatchers.Default).async { client.suggestions("a", SearchEngine.google) }
        while (http.requests.isEmpty()) yield()
        task.cancel()
        task.join()
        expect(withTimeoutOrNull(5.seconds) { while (!stopped.get()) yield() } != null, "the request goes on")
    }

    /** Closing the address bar ends the call that waits, as a cancellation. */
    @Test fun cancelEndsTheCall() = runBlocking<Unit> {
        val http = FakeHttp { awaitCancellation() }
        val client = suggestionClient(http)
        val task = CoroutineScope(SupervisorJob() + Dispatchers.Default).async { client.suggestions("a", SearchEngine.google) }
        while (http.requests.isEmpty()) yield()
        client.cancel()
        task.join()
        expect(task.getCompletionExceptionOrNull() is CancellationException)
    }

    /** Text that asks nobody still ends the request before it: its answer is for text that is gone. */
    @Test fun textThatStaysHereEndsTheRequestBeforeIt() = runBlocking<Unit> {
        val http = FakeHttp { awaitCancellation() }
        val client = suggestionClient(http)
        val task = CoroutineScope(SupervisorJob() + Dispatchers.Default).async { client.suggestions("github", SearchEngine.google) }
        while (http.requests.isEmpty()) yield()
        expect(client.suggestions("github.com", SearchEngine.google).isEmpty())
        expect(withTimeoutOrNull(5.seconds) { task.join() } != null, "the request goes on")
        expect(task.getCompletionExceptionOrNull() is CancellationException)
    }
}
