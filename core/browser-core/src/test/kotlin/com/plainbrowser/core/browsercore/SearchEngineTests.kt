package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.SearchEngine.TemplateProblem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/** The engines, their results pages, and an engine of one's own (BrowserCoreTests/SearchEngineTests.swift). */
class SearchEngineTests {
    @Test fun queryIsPercentEncoded() =
        assertEquals("https://www.google.com/search?q=a%26b%3Dc%20d%2Be%23f", SearchEngine.google.resultsURL("a&b=c d+e#f"))

    @Test fun resultsPagesGiveBackTheirQuery() {
        for (engine in SearchEngine.catalog) {
            assertEquals("swift & ui + more", engine.queryInResults(need(engine.resultsURL("swift & ui + more"))), engine.name)
        }
        val google = SearchEngine.google
        assertEquals("plain browser", google.queryInResults("https://google.com/search?q=plain+browser&hl=en"))
        assertEquals(null, google.queryInResults("https://www.google.com/maps?q=plain"), "another path")
        assertEquals(null, google.queryInResults("https://www.bing.com/search?q=plain"), "another engine")
        assertEquals(null, google.queryInResults("https://www.google.com/search?tbm=isch"), "no query")
        assertEquals("a b", SearchEngine.duckDuckGo.queryInResults("https://duckduckgo.com/?q=a+b&t=h_"))
    }

    @Test fun searchInputResolvesThroughEngine() =
        assertEquals("https://www.google.com/search?q=plain%20browser", AddressBarInput.of("plain browser")?.destination(SearchEngine.google))

    @Test fun urlInputIgnoresEngine() =
        assertEquals("https://example.com", AddressBarInput.of("example.com")?.destination(SearchEngine.google))

    @Test fun catalogHasTheTenEnginesWithGoogleFirstAndDefault() {
        assertEquals(
            listOf("Google", "DuckDuckGo", "Bing", "Brave Search", "Kagi", "Ecosia", "Startpage", "Yahoo", "Perplexity", "ChatGPT"),
            SearchEngine.catalog.map { it.name },
        )
        assertEquals(
            listOf("google", "duckduckgo", "bing", "brave", "kagi", "ecosia", "startpage", "yahoo", "perplexity", "chatgpt"),
            SearchEngine.catalog.map { it.id },
        )
        assertEquals(SearchEngine.google, FixedChoices.defaultSearchEngine)
        assertEquals(SearchEngine.kagi, SearchEngine.builtIn("kagi"))
        assertEquals(null, SearchEngine.builtIn("custom"))
    }

    @Test fun resultsURLs() {
        for ((engine, expected) in listOf(
            SearchEngine.google to "https://www.google.com/search?q=caf%C3%A9%20au%20lait",
            SearchEngine.duckDuckGo to "https://duckduckgo.com/?q=caf%C3%A9%20au%20lait",
            SearchEngine.bing to "https://www.bing.com/search?q=caf%C3%A9%20au%20lait",
            SearchEngine.brave to "https://search.brave.com/search?q=caf%C3%A9%20au%20lait",
            SearchEngine.kagi to "https://kagi.com/search?q=caf%C3%A9%20au%20lait",
            SearchEngine.ecosia to "https://www.ecosia.org/search?q=caf%C3%A9%20au%20lait",
            SearchEngine.startpage to "https://www.startpage.com/sp/search?query=caf%C3%A9%20au%20lait",
            SearchEngine.yahoo to "https://search.yahoo.com/search?p=caf%C3%A9%20au%20lait",
            SearchEngine.perplexity to "https://www.perplexity.ai/search?q=caf%C3%A9%20au%20lait",
            SearchEngine.chatGPT to "https://chatgpt.com/?q=caf%C3%A9%20au%20lait",
        )) assertEquals(expected, engine.resultsURL("café au lait"), engine.name)
    }

    @Test fun enginesWithoutAWorkingEndpointUseDuckDuckGoSuggestions() = assertEquals(
        listOf(
            SuggestionSource.Google, SuggestionSource.DuckDuckGo, SuggestionSource.DuckDuckGo, SuggestionSource.Brave, SuggestionSource.Kagi,
            SuggestionSource.DuckDuckGo, SuggestionSource.Startpage, SuggestionSource.DuckDuckGo, SuggestionSource.DuckDuckGo, SuggestionSource.DuckDuckGo,
        ),
        SearchEngine.catalog.map { it.suggestionSource },
    )

    @Test fun customEngineBuildsURLsAndUsesDuckDuckGoSuggestions() {
        val engine = SearchEngine.custom(" Wiki ", " https://en.wikipedia.org/w/index.php?search=%s ")
        assertEquals("Wiki", engine.name)
        assertEquals("custom", engine.id)
        expect(engine.isCustom && !SearchEngine.google.isCustom)
        assertEquals(SuggestionSource.DuckDuckGo, engine.suggestionSource)
        assertEquals("https://en.wikipedia.org/w/index.php?search=a%20b", engine.resultsURL("a b"))
    }

    @Test fun customEngineReplacesEveryPlaceholder() =
        assertEquals("https://x.example/z?q=z", SearchEngine.custom("X", "https://x.example/%s?q=%s").resultsURL("z"))

    @Test fun theWordsGoInThePathTheQueryOrTheFragment() {
        for ((template, expected) in listOf(
            "https://x.example/%s" to "https://x.example/a%2Fb%40c",
            "https://x.example?%s" to "https://x.example?a%2Fb%40c",
            "https://x.example/#q=%s" to "https://x.example/#q=a%2Fb%40c",
            "http://me:word@x.example:8080/find?q=%s" to "http://me:word@x.example:8080/find?q=a%2Fb%40c",
        )) assertEquals(expected, SearchEngine.custom("X", template).resultsURL("a/b@c"), template)
    }

    @Test fun aTypedAddressNamesItsEngine() {
        for ((typed, name, template) in listOf(
            Triple(" wiki.example/?q=%s ", "wiki.example", "https://wiki.example/?q=%s"), Triple("http://www.wiki.example/?q=%s", "wiki.example", "http://www.wiki.example/?q=%s"),
        )) SearchEngine.typed(typed).let { assertEquals(listOf(name, template, "custom"), listOf(it.name, it.template, it.id), typed) }
        for ((typed, problem) in listOf("" to TemplateProblem.NotAWebURL, "wiki.example" to TemplateProblem.MissingPlaceholder, "ftp://wiki.example/%s" to TemplateProblem.NotAWebURL, "https://" to TemplateProblem.NotAWebURL, "%s.wiki.example/?q=%s" to TemplateProblem.NotAWebURL)) {
            assertEquals(problem, assertThrows(SearchEngine.TemplateException::class.java, { SearchEngine.typed(typed) }, typed).problem, typed)
        }
    }

    @Test fun invalidCustomTemplates() {
        for ((name, template, problem) in listOf(
            Triple("Name", "https://example.com/search?q=", TemplateProblem.MissingPlaceholder),
            Triple("Name", "example.com/search?q=%s", TemplateProblem.NotAWebURL),
            Triple("Name", "ftp://example.com/?q=%s", TemplateProblem.NotAWebURL),
            Triple("Name", "javascript:alert(%s)", TemplateProblem.NotAWebURL),
            Triple("Name", "https:///?q=%s", TemplateProblem.NotAWebURL),
            Triple("Name", "https://%s/", TemplateProblem.NotAWebURL),
            Triple("Name", "https://%s.example.com/", TemplateProblem.NotAWebURL),
            Triple("Name", "https://example.%s/?q=%s", TemplateProblem.NotAWebURL),
            Triple("Name", "https://example.com%s", TemplateProblem.NotAWebURL),
            Triple("Name", "https://%s\u0301.example.com/?q=%s", TemplateProblem.NotAWebURL),
            Triple("Name", "https://%s@example.com/?q=%s", TemplateProblem.NotAWebURL),
            Triple("Name", "https://me:%s@example.com/?q=%s", TemplateProblem.NotAWebURL),
            Triple("Name", "https://example.com:%s/?q=%s", TemplateProblem.NotAWebURL),
            Triple("Name", "https://example.com:80%s/?q=%s", TemplateProblem.NotAWebURL),
            Triple("Name", "%s://example.com/?q=%s", TemplateProblem.NotAWebURL),
            Triple("Name", "http%s://example.com/?q=%s", TemplateProblem.NotAWebURL),
            Triple("  ", "https://example.com/?q=%s", TemplateProblem.EmptyName),
        )) {
            val thrown = assertThrows(SearchEngine.TemplateException::class.java, { SearchEngine.custom(name, template) }, template)
            assertEquals(problem, thrown.problem, template)
        }
    }
}
