package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/** BrowserCoreTests/SuggestionPrivacyTests.swift, SuggestionPreconnectTests. */
@Timeout(60)
class SuggestionPreconnectTests {
    @Test fun preconnectSendsOneEmptyHeadRequestToTheSuggestionHost() = runBlocking<Unit> {
        val http = FakeHttp.ok(SuggestionFixtures.kagi)
        val clock = TestTimeSource()
        val client = suggestionClient(http, clock)
        need(client.preconnect(SearchEngine.google)).join()
        // Focusing again soon after does nothing: the connection is still warm.
        assertEquals(null, client.preconnect(SearchEngine.google))
        assertEquals(listOf("HEAD" to "https://suggestqueries.google.com/complete/search?client=firefox&q="), http.requests.map { it.method to it.url })

        // A suggestion request also counts as contact with that host.
        client.suggestions("swift", SearchEngine.kagi)
        assertEquals(null, client.preconnect(SearchEngine.kagi))

        clock += FixedChoices.suggestionPreconnectInterval - 1.milliseconds
        assertEquals(null, client.preconnect(SearchEngine.google))
        clock += 1.milliseconds
        need(client.preconnect(SearchEngine.google)).join()
        assertEquals(3, http.requests.size)
    }

    /** A server that is not there is no news to anybody. */
    @Test fun aFailedPreconnectIsSilent() = runBlocking<Unit> {
        val job = need(suggestionClient(FakeHttp { throw java.io.IOException("no way there") }).preconnect(SearchEngine.google))
        job.join()
        expect(!job.isCancelled)
    }
}
