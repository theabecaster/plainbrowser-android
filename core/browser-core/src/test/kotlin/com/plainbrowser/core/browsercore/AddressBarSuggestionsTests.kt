package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** BrowserCoreTests/RankingTests.swift, AddressBarSuggestionsTests. */
class AddressBarSuggestionsTests {
    private fun merge(
        query: String, history: List<PageCandidate> = emptyList(), favorites: List<PageCandidate> = emptyList(),
        saved: List<PageCandidate> = emptyList(), searches: List<String> = emptyList(),
    ) = AddressBarSuggestions.merge(query, history, favorites, saved, searches)

    private fun row(url: String, title: String? = null, favorite: Boolean = false, saved: Boolean = false) =
        AddressBarSuggestion.Page(url, title, favorite, saved)

    @Test fun topHitComesFirstThenPagesThenSearches() {
        val result = merge(
            "git",
            history = listOf(page("https://news.example/git-tips", "Git tips", 50.0), page("https://github.com/", "GitHub", 10.0)),
            searches = listOf("git", "github", "gitlab"),
        )
        assertEquals(listOf(
            row("https://github.com/", "GitHub"), row("https://news.example/git-tips", "Git tips"),
            AddressBarSuggestion.Search("github"), AddressBarSuggestion.Search("gitlab"),
        ), result)
    }

    @Test fun typedSchemeAndWwwStillFindTheTopHit() {
        val result = merge("https://www.Swift.org/doc", listOf(page("https://other.example", null, 99.0), page("https://www.swift.org/documentation/", null, 1.0)))
        assertEquals(row("https://www.swift.org/documentation/"), result.first())
    }

    @Test fun duplicatesMergeAcrossSchemeWwwSlashAndFragment() {
        val result = merge(
            "apple",
            history = listOf(page("http://www.apple.com/", "Apple", 3.0), page("https://apple.com#top", null, 7.0)),
            favorites = listOf(page("https://apple.com", "Apple (fav)", favorite = true)),
        )
        assertEquals(listOf(row("https://apple.com", "Apple (fav)", favorite = true)), result)
    }

    /** What merges takes the best of each: the title that is there, the stronger numbers, every mark. */
    @Test fun aMergedPageKeepsTheBestOfEach() {
        val ranked = AddressBarSuggestions.ranked(listOf(
            page("https://a.example/x", "", 3.0), page("http://www.a.example/x/", "Title", 7.0, saved = true),
            page("https://a.example/x#y", "Later", null, favorite = true, adaptive = 2.0), page("https://a.example/x", null, 5.0, adaptive = 1.0),
        ))
        assertEquals(listOf(page("https://a.example/x", "Title", 7.0, favorite = true, saved = true, adaptive = 2.0)), ranked.map { it.candidate })
    }

    @Test fun favoritesRankAboveHistory() {
        val result = merge("news", listOf(page("https://a.example/news", null, 100.0)), listOf(page("https://b.example/news", favorite = true)))
        assertEquals(listOf("https://b.example/news", "https://a.example/news"), result.pageURLs())
    }

    /** Favorites, then unread saved pages, then history by frecency; what is equal stays in the order it came. */
    @Test fun theOrderOfPages() {
        val result = AddressBarSuggestions.merge(
            "zzz",
            history = listOf(page("https://h1.example", null, 1.0), page("https://h2.example", null, 9.0), page("https://h0.example"), page("https://h3.example", null, 9.0)),
            favorites = listOf(page("https://f1.example", favorite = true), page("https://f2.example", null, -4.0, favorite = true)),
            saved = listOf(page("https://s1.example", saved = true), page("https://s2.example", null, 2.0, saved = true)),
            searches = emptyList(), maxPages = 20, maxTotal = 20,
        )
        assertEquals(listOf("f2", "f1", "s2", "s1", "h2", "h3", "h1", "h0").map { "https://$it.example" }, result.pageURLs())
    }

    @Test fun pagesAndTotalAreCapped() {
        val history = (0 until 10).map { page("https://site$it.example/q", null, it.toDouble()) }
        val searches = (0 until 10).map { "q $it" }
        val result = AddressBarSuggestions.merge("q", history, emptyList(), searches = searches, maxPages = 3, maxTotal = 5)
        // Highest frecency first.
        assertEquals(listOf(
            row("https://site9.example/q"), row("https://site8.example/q"), row("https://site7.example/q"),
            AddressBarSuggestion.Search("q 0"), AddressBarSuggestion.Search("q 1"),
        ), result)
        assertEquals(2, AddressBarSuggestions.merge("q", history, emptyList(), searches = searches, maxPages = 3, maxTotal = 2).size)
        expect(AddressBarSuggestions.merge("q", history, emptyList(), searches = searches, maxTotal = 0).isEmpty())
    }

    @Test fun searchesAreDedupedIgnoringCaseAndTheTypedText() = assertEquals(
        listOf(AddressBarSuggestion.Search("Swift UI"), AddressBarSuggestion.Search("swiftly")),
        merge("Swift", searches = listOf("swift", "Swift UI", "swift ui", " ", "swiftly")),
    )

    @Test fun blankQueryHasNoSuggestions() = expect(merge("  ", listOf(page("https://a.example")), searches = listOf("a")).isEmpty())

    /** Swift's `hasPrefix`, on which the rows and the completion lean. */
    @Test fun aBeginningEndsWhereACharacterDoes() {
        expect("caf\u00E9".beginsWith("cafe\u0301"))
        expect("cafe\u0301 noir".beginsWith("caf\u00E9"))
        expect(!"cafe\u0301".beginsWith("cafe"))
        expect("caf\u00E9s".withoutStart("cafe\u0301") == "s" && "cafe\u0301s".withoutStart("caf\u00E9") == "s" && "\u00E9".withoutStart("e\u0301") == "")
        expect("cafe".beginsWith("cafe") && "cafes".beginsWith("cafe") && "cafe".beginsWith(""))
    }
}
