package com.plainbrowser.ui.shell

import com.plainbrowser.core.browsercore.AddressBarSuggestion
import com.plainbrowser.core.browsercore.OpenTabSearch
import java.util.UUID
import kotlin.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The rows, and the completion that they give the field (iOS: `rows(tabs:suggestions:leading:)` and `queryChanged`). */
class FoundRowsTests {
    private class Field(override var written: String = "") : InlineCompletionField {
        override var isComposingForeign = false
        override val isCaretAtEnd = true
        override var canDrawCompletion = true
        var drawn: String? = null
        override fun drawCompletion(suffix: String?) { drawn = suffix }
        override fun replaceText(with: String) { written = with }
    }

    private val field = Field()
    private val completions = InlineCompletionController(field) {}

    private fun type(text: String) {
        field.written = text.dropLast(1)
        completions.willChange(field.written, field.written.length, field.written.length, isKeystroke = true)
        field.written = text
        val _ = completions.textDidChange()
    }

    private fun page(url: String) = AddressBarSuggestion.Page(url, null, isFavorite = false)
    private fun tab(url: String) = OpenTabSearch.Match(OpenTabSearch.Candidate(UUID.randomUUID(), url, "A tab", Instant.fromEpochSeconds(0)), OpenTabSearch.Strength.Words)

    private fun rows(typed: String, tabs: List<String> = emptyList(), pages: List<String> = emptyList(), isPrivate: Boolean = false) =
        FoundRows(typed, tabs.map(::tab), pages.map(::page) + AddressBarSuggestion.Search("$typed words")).rows(completions, isPrivate).map {
            when (it) {
                is SearchRow.DefaultBrowser, is SearchRow.Closed, is SearchRow.Hint -> error("only under an empty field: $it")
                is SearchRow.OpenTab -> "tab ${it.tab.url}"
                is SearchRow.Suggested -> it.address ?: "search"
            }
        }

    @Test fun `the tabs come first and take the places of their pages`() {
        type("her")
        assertEquals(
            listOf("tab https://news.example/heron", "https://stork.example/her", "search"),
            rows("her", tabs = listOf("https://news.example/heron"), pages = listOf("https://news.example/heron", "https://stork.example/her")),
        )
        assertNull(field.drawn)
    }

    @Test fun `the page of the completion goes nearest the field`() {
        type("her")
        assertEquals(
            listOf("https://heron.example/", "tab https://news.example/herons", "search"),
            rows("her", tabs = listOf("https://news.example/herons"), pages = listOf("https://heron.example/")),
        )
        assertEquals("on.example", field.drawn)
    }

    /** Its tab stands in the page's place with another scheme: Return would open what no row says. */
    @Test fun `a completion that is not the first row falls`() {
        type("her")
        assertEquals(
            listOf("tab https://news.example/herons", "tab http://heron.example/", "search"),
            rows("her", tabs = listOf("https://news.example/herons", "http://heron.example/"), pages = listOf("https://heron.example/")),
        )
        assertNull(field.drawn)
    }

    /** A page that is open in a private tab alone is offered as a row and never written into the field. */
    @Test fun `a private field completes no tab`() {
        type("her")
        val tabs = listOf("https://heron.example/")
        rows("her", tabs, isPrivate = true)
        assertNull(field.drawn)
        rows("her", tabs)
        assertEquals("the control", "on.example", field.drawn)
    }

    @Test fun `without room for the completion the rows keep their order`() {
        field.canDrawCompletion = false
        type("her")
        assertEquals(
            listOf("tab https://news.example/herons", "https://heron.example/", "search"),
            rows("her", tabs = listOf("https://news.example/herons"), pages = listOf("https://heron.example/")),
        )
    }
}
