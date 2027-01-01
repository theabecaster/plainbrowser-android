package com.plainbrowser.core.browsercore

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/** BrowserCoreTests/SuggestionPrivacyTests.swift, SuggestionClientPrivacyTests. */
@Timeout(60)
class SuggestionClientPrivacyTests {
    @Test fun urlLikeInputMakesNoRequest() = runBlocking<Unit> {
        val http = FakeHttp.ok(SuggestionFixtures.google)
        val client = suggestionClient(http)
        for (text in listOf("github.com", "https://example.com/a", "localhost:8080", "192.168.1.1", "intranet/", "nas\uDB40\uDC61:8080/login?token=abc",
            "ana@example.com", "4242 4242 4242")) {
            expect(client.suggestions(text, SearchEngine.google).isEmpty(), text)
        }
        expect(http.requests.isEmpty())
    }

    /** What the answer to `ana` holds stays hidden once the text goes on as an e-mail address. */
    @Test fun aKeptAnswerIsNotShownForPersonalText() = runBlocking<Unit> {
        val client = suggestionClient(FakeHttp.ok("""["ana",["ana maria","ana@example.com"]]"""))
        client.suggestions("ana", SearchEngine.google)
        assertEquals(listOf("ana@example.com"), client.cachedSuggestions("ana", SearchEngine.google).filter { '@' in it })
        assertEquals(emptyList<String>(), client.cachedSuggestions("ana@", SearchEngine.google))
    }

    @Test fun privateTabsGetNoRemoteSuggestions() = runBlocking<Unit> {
        val http = FakeHttp.ok(SuggestionFixtures.google)
        val client = suggestionClient(http)
        expect(client.suggestions("swift ui", SearchEngine.google, isPrivate = true).isEmpty())
        assertEquals(null, client.preconnect(SearchEngine.google, isPrivate = true))
        expect(http.requests.isEmpty())

        // A normal tab's answer is cached, and a private tab still sees none of it.
        client.suggestions("swift ui", SearchEngine.google)
        expect(client.cachedSuggestions("swift ui", SearchEngine.google).isNotEmpty())
        expect(client.cachedSuggestions("swift ui", SearchEngine.google, isPrivate = true).isEmpty())
        expect(client.suggestions("swift ui", SearchEngine.google, isPrivate = true).isEmpty())
    }
}
