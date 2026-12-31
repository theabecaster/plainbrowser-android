package com.plainbrowser.core.browsercore

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/** BrowserCoreTests/SuggestionPrivacyTests.swift, SuggestionCacheTests. */
@Timeout(60)
class SuggestionCacheTests {
    private val http = FakeHttp.ok(SuggestionFixtures.google)

    @Test fun repeatedQueryIsAnsweredFromTheCache() = runBlocking<Unit> {
        val client = suggestionClient(http)
        val first = client.suggestions("swift ui", SearchEngine.google)
        assertEquals(first, client.suggestions("Swift UI ", SearchEngine.google))
        assertEquals(1, http.requests.size)
        // Another engine's source is a separate entry.
        client.suggestions("swift ui", SearchEngine.kagi)
        assertEquals(2, http.requests.size)
    }

    @Test fun longestCachedPrefixFillsInWhileTyping() = runBlocking<Unit> {
        val client = suggestionClient(http)
        expect(client.cachedSuggestions("swift ui c", SearchEngine.google).isEmpty())
        client.suggestions("swift ui", SearchEngine.google)
        // "swift ui" is cached; "swift ui c" keeps the suggestions that still start with it.
        assertEquals(listOf("swift ui components"), client.cachedSuggestions("swift ui c", SearchEngine.google))
        assertEquals("swift ui", client.cachedSuggestions("swift ui", SearchEngine.google).first())
        expect(client.cachedSuggestions("swift uz", SearchEngine.google).isEmpty())
        assertEquals(1, http.requests.size)
    }

    /** The longest cached prefix alone answers, even when a shorter one would have more; another source's never does. */
    @Test fun onlyTheLongestPrefixOfTheSameSourceAnswers() = runBlocking<Unit> {
        val answers = mapOf("s" to "swift uz", "sw" to "swan")
        val http = FakeHttp { request -> HttpAnswer(200, "[\"\",[\"${answers.getValue(request.url.substringAfter("q=").substringBefore('&'))}\"]]".toByteArray(), null) }
        val client = suggestionClient(http)
        client.suggestions("s", SearchEngine.google)
        assertEquals(listOf("swift uz"), client.cachedSuggestions("swi", SearchEngine.google))
        client.suggestions("sw", SearchEngine.google)
        expect(client.cachedSuggestions("swi", SearchEngine.google).isEmpty())
        assertEquals(listOf("swan"), client.cachedSuggestions("SWA", SearchEngine.google))
        expect(client.cachedSuggestions("swa", SearchEngine.kagi).isEmpty())
    }

    @Test fun leastRecentlyUsedEntriesAreEvicted() = runBlocking<Unit> {
        val client = suggestionClient(http, cacheSize = 2)
        client.suggestions("a", SearchEngine.google)
        client.suggestions("b", SearchEngine.google)
        client.suggestions("a", SearchEngine.google) // hit; "b" is now the oldest
        client.suggestions("c", SearchEngine.google) // evicts "b"
        assertEquals(3, http.requests.size)
        client.suggestions("a", SearchEngine.google)
        assertEquals(3, http.requests.size)
        client.suggestions("b", SearchEngine.google)
        assertEquals(4, http.requests.size)
    }

    @Test fun staleEntriesAreAskedAgain() = runBlocking<Unit> {
        val client = suggestionClient(http, cacheLifetime = Duration.ZERO)
        client.suggestions("a", SearchEngine.google)
        client.suggestions("a", SearchEngine.google)
        assertEquals(2, http.requests.size)
    }

    /** Ten minutes, counted from the answer and not from the last use. */
    @Test fun anAnswerLastsTenMinutes() = runBlocking<Unit> {
        val clock = TestTimeSource()
        val client = suggestionClient(http, clock)
        client.suggestions("a", SearchEngine.google)
        clock += 10.minutes - 1.milliseconds
        client.suggestions("a", SearchEngine.google)
        assertEquals(1, http.requests.size)
        clock += 1.milliseconds
        expect(client.cachedSuggestions("a", SearchEngine.google).isEmpty())
        client.suggestions("a", SearchEngine.google)
        assertEquals(2, http.requests.size)
    }

    @Test fun failuresAreNotCached() = runBlocking<Unit> {
        val http = FakeHttp.ok("", status = 503)
        val client = suggestionClient(http)
        repeat(2) { expect(runCatching { client.suggestions("a", SearchEngine.google) }.isFailure) }
        assertEquals(2, http.requests.size)
    }
}
