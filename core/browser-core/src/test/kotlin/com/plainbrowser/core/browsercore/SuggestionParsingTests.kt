package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/** BrowserCoreTests/SuggestionClientTests.swift, SuggestionParsingTests. */
class SuggestionParsingTests {
    private fun SuggestionSource.parse(body: String) = parse(body.toByteArray())

    @Test fun recordedResponsesParse() {
        for ((source, body, expected) in listOf(
            Triple(SuggestionSource.Google, SuggestionFixtures.google, 10 to "swift ui documentation"),
            Triple(SuggestionSource.DuckDuckGo, SuggestionFixtures.duckDuckGo, 8 to "swift ui tutorial"),
            Triple(SuggestionSource.Brave, SuggestionFixtures.brave, 8 to "swiftui tutorial"),
            Triple(SuggestionSource.Kagi, SuggestionFixtures.kagi, 10 to "swift ui windows"),
        )) {
            val suggestions = source.parse(body)
            assertEquals(expected, suggestions.size to suggestions[1], source.name)
        }
    }

    @Test fun startpageDuplicatesAreDropped() = assertEquals(listOf("swift ui"), SuggestionSource.Startpage.parse(SuggestionFixtures.startpage))

    @Test fun unicodeSurvives() =
        assertEquals(listOf("café", "café au lait", "café de flore"), SuggestionSource.Google.parse(SuggestionFixtures.googleUnicode))

    @Test fun latin1BodyIsDecodedWithItsCharset() {
        val body = "[\"caf\u00E9\",[\"caf\u00E9 noir\"]]".toByteArray(Charsets.ISO_8859_1)
        for (name in listOf("iso-8859-1", "ISO-8859-1", "latin1")) assertEquals(listOf("café noir"), SuggestionSource.Google.parse(body, name), name)
    }

    @Test fun blanksAreSkipped() =
        assertEquals(listOf("a", "b"), SuggestionSource.DuckDuckGo.parse("""["q",["  ", "a", 3, "A ", null, "b"]]"""))

    @Test fun malformedBodiesThrow() {
        for (body in listOf("""{"q": []}""", """["q"]""", "<html>", "", """["q", "not a list"]""")) {
            assertThrows(SuggestionException.UnexpectedFormat::class.java, { SuggestionSource.DuckDuckGo.parse(body) }, body)
        }
    }

    @Test fun endpoints() {
        for ((source, expected) in listOf(
            SuggestionSource.Google to "https://suggestqueries.google.com/complete/search?client=firefox&q=a%2Bb%26c%20d",
            SuggestionSource.DuckDuckGo to "https://duckduckgo.com/ac/?q=a%2Bb%26c%20d&type=list",
            SuggestionSource.Brave to "https://search.brave.com/api/suggest?q=a%2Bb%26c%20d",
            SuggestionSource.Kagi to "https://kagi.com/api/autosuggest?q=a%2Bb%26c%20d",
            SuggestionSource.Startpage to "https://www.startpage.com/osuggestions?q=a%2Bb%26c%20d",
        )) assertEquals(expected, source.endpoint("a+b&c d"))
    }
}
