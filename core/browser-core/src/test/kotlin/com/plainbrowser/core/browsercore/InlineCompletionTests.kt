package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The rest of an address, drawn selected after what was typed (BrowserCoreTests/InlineCompletionTests.swift). */
class InlineCompletionTests {
    /** The completion as the shell makes it: from the rows `merge` gives for [typed]. */
    private fun complete(
        typed: String, history: List<PageCandidate>, favorites: List<PageCandidate> = emptyList(), tabs: List<String> = emptyList(),
    ): InlineCompletion? {
        val rows = AddressBarSuggestions.merge(typed, history, favorites, searches = listOf("$typed search"))
        return InlineCompletion.make(typed, rows.pageURLs(), tabs)
    }

    private fun suffix(
        typed: String, history: List<PageCandidate>, favorites: List<PageCandidate> = emptyList(), tabs: List<String> = emptyList(),
    ) = complete(typed, history, favorites, tabs)?.suffix

    private val github = listOf(page("https://github.com/apple/swift", frecency = 90.0), page("https://github.com/", frecency = 5.0))

    // Hosts first

    @Test fun completesTheSiteFromTheFirstLetter() {
        assertEquals("ithub.com", suffix("g", github))
        assertEquals("hub.com", suffix("git", github))
        assertEquals("m", suffix("github.co", github))
    }

    @Test fun completesTheRootEvenWhenOnlyDeeperPagesWereVisited() {
        val completion = complete("git", listOf(page("https://www.github.com/apple/swift?tab=readme#top", frecency = 9.0)))
        assertEquals("hub.com", completion?.suffix)
        assertEquals("https://www.github.com/", completion?.url)
    }

    @Test fun schemesAndWwwAreSetAsideLikeSafari() {
        val example = listOf(page("https://www.example.com/", frecency = 3.0))
        for (typed in listOf("exa", "www.exa", "https://exa", "https://www.exa")) assertEquals("mple.com", suffix(typed, example), typed)
        assertEquals("https://www.example.com", complete("https://www.exa", example)?.text)
        assertEquals("https://www.example.com/", complete("exa", example)?.url)
    }

    /** What Return opens is what the field reads: never http for a typed https, never a host without www. for a typed www. */
    @Test fun aTypedSchemeOrWwwMustBeThePages() {
        val plain = listOf(page("http://example.com/", frecency = 3.0))
        assertEquals(null, suffix("https://exa", plain))
        assertEquals("mple.com", suffix("http://exa", plain))
        assertEquals("mple.com", suffix("HTTP://exa", plain))
        assertEquals(null, suffix("www.exa", plain))
        assertEquals("mple.com", suffix("exa", plain))
    }

    @Test fun aPathMatchesLetterForLetter() {
        val docs = listOf(page("https://site.example/DocsPage", frecency = 3.0))
        assertEquals("Page", suffix("site.example/Docs", docs))
        assertEquals("Page", suffix("SITE.example/Docs", docs))
        assertEquals(null, suffix("site.example/docs", docs))
        val completion = InlineCompletion("site.example/D", "ocsPage", "https://site.example/DocsPage")
        assertEquals("csPage", completion.narrowed("site.example/Do")?.suffix)
        assertEquals(null, completion.narrowed("site.example/DO"))
        val host = InlineCompletion("https://www.Ex", "ample.com", "https://www.example.com/")
        assertEquals("mple.com", host.narrowed("https://www.ExA")?.suffix)
    }

    @Test fun keepsTheTypedCase() {
        val completion = complete("GitH", github)
        assertEquals("GitHub.com", completion?.text)
        assertEquals("GitH", completion?.typed)
    }

    @Test fun aPortIsPartOfTheHost() = assertEquals("00", suffix("localhost:30", listOf(page("http://localhost:3000/app", frecency = 2.0))))

    @Test fun subdomainsCompleteOnlyFromTheirOwnStart() {
        val mail = listOf(page("https://mail.google.com/mail/u/0/", frecency = 8.0))
        assertEquals("oogle.com", suffix("mail.g", mail))
        assertEquals(null, suffix("goo", mail))
    }

    @Test fun rankedByFrecencyWithFavoritesFirst() {
        val history = listOf(page("https://gitlab.com/", frecency = 2.0), page("https://github.com/", frecency = 40.0))
        assertEquals("hub.com", suffix("git", history))
        assertEquals("lab.com", suffix("git", history, favorites = listOf(page("https://gitlab.com/", favorite = true))))
    }

    @Test fun aPageThatMatchesOnlyByTitleOrPathCompletesNothing() =
        assertEquals(null, suffix("git", listOf(page("https://news.example/git-tips", frecency = 50.0))))

    /** The top row is the adaptive pick (a deep page): the field would disagree with it. */
    @Test fun aDeepPagePickedForThisTextCompletesNothingWhileTheTextIsAHost() {
        val history = listOf(page("https://github.com/", frecency = 50.0), page("https://github.com/apple/swift", frecency = 1.0, adaptive = 2.0))
        assertEquals(null, suffix("git", history))
    }

    // Paths

    @Test fun aPathCompletesOnlyOnceTheTextReachesIt() {
        val history = listOf(
            page("https://github.com/", frecency = 50.0), page("https://github.com/apple/swift", frecency = 10.0),
            page("https://github.com/apple/swift-testing", frecency = 20.0),
        )
        assertEquals("ple/swift-testing", suffix("github.com/ap", history))
        assertEquals("apple/swift-testing", suffix("github.com/", history))
    }

    @Test fun aTextThatIsAlreadyAPageCompletesNothing() {
        val history = listOf(page("https://github.com/apple/swift", frecency = 10.0), page("https://github.com/apple/swift-testing", frecency = 20.0))
        assertEquals(null, suffix("github.com/apple/swift", history))
        assertEquals(null, suffix("github.com", listOf(page("https://github.com/", frecency = 1.0))))
        assertEquals(null, suffix("https://www.github.com", listOf(page("https://github.com/", frecency = 1.0))))
    }

    @Test fun neverIntoAQueryString() {
        val history = listOf(page("https://shop.example/items?id=42", frecency = 9.0))
        assertEquals(null, suffix("shop.example/it", history))
        assertEquals(null, suffix("shop.example/items?", history))
        assertEquals("p.example", suffix("sho", history))
    }

    @Test fun neverFromASearch() {
        // A search engine's results page, even one with its query in the path's place.
        val searches = listOf(page("https://www.google.com/search?q=private+thing", frecency = 99.0))
        assertEquals(null, suffix("google.com/s", searches))
        assertEquals("gle.com", suffix("goo", searches))
        // The engines' suggestions are never a source: only page rows are.
        assertEquals(null, suffix("how", emptyList()))
        // Text with a space is a search, never an address to complete.
        for (typed in listOf("git hub", "git ", " git")) assertEquals(null, suffix(typed, github), typed)
    }

    @Test fun resultsPagesOfEveryEngineAreLeftOut() {
        val custom = SearchEngine.custom("Find", "https://find.example/search/%s")
        for ((engine, results, typed) in listOf(
            Triple(SearchEngine.google, "https://www.google.com/search?q=secret%20words", "google.com/"),
            Triple(SearchEngine.duckDuckGo, "https://duckduckgo.com/?q=secret%20words", "duckduckgo.com/"),
            Triple(SearchEngine.bing, "https://www.bing.com/search?q=secret%20words", "bing.com/"),
            Triple(SearchEngine.brave, "https://search.brave.com/search?q=secret%20words", "search.brave.com/"),
            Triple(SearchEngine.kagi, "https://kagi.com/search?q=secret%20words", "kagi.com/"),
            Triple(SearchEngine.ecosia, "https://www.ecosia.org/search?q=secret%20words", "ecosia.org/"),
            Triple(SearchEngine.startpage, "https://www.startpage.com/sp/search?query=secret%20words", "startpage.com/"),
            Triple(SearchEngine.yahoo, "https://search.yahoo.com/search?p=secret%20words", "search.yahoo.com/"),
            Triple(SearchEngine.perplexity, "https://www.perplexity.ai/search?q=secret%20words", "perplexity.ai/"),
            Triple(SearchEngine.chatGPT, "https://chatgpt.com/?q=secret%20words", "chatgpt.com/"),
            Triple(custom, "https://find.example/search/secret%20words", "find.example/"),
        )) {
            assertEquals(results, engine.resultsURL("secret words"), engine.name)
            // The host and a slash: past the host, so the page itself would be the completion.
            assertEquals(null, InlineCompletion.make(typed, listOf(results), engines = listOf(engine)), engine.name)
        }
        // The custom engine's results are a path, with no query string: only the engine check keeps them out.
        val page = "https://find.example/search/secret"
        assertEquals("search/secret", InlineCompletion.make("find.example/", listOf(page), engines = emptyList())?.suffix)
        assertEquals(null, InlineCompletion.make("find.example/", listOf(page), engines = listOf(custom)))
        assertEquals("bout", InlineCompletion.make("find.example/a", listOf("https://find.example/about"), engines = listOf(custom))?.suffix)
    }

    @Test fun aTemplateInAnotherScriptIsReadAsItsPagesAre() {
        val custom = SearchEngine.custom("Find", "https://find.example/検索/%s")
        val results = need(custom.resultsURL("secret"))
        assertEquals("https://find.example/%E6%A4%9C%E7%B4%A2/secret", results)
        assertEquals("%E6%A4%9C%E7%B4%A2/secret", InlineCompletion.make("find.example/", listOf(results), engines = emptyList())?.suffix)
        assertEquals(null, InlineCompletion.make("find.example/", listOf(results), engines = listOf(custom)))
    }

    @Test fun aQueryInTheHostIsNeverCompleted() {
        val custom = SearchEngine.custom("Find", "https://%s.search.example/")
        assertEquals("https://secret.search.example/", custom.resultsURL("secret"))
        assertEquals(null, InlineCompletion.make("sec", listOf("https://secret.search.example/"), engines = listOf(custom)))
        assertEquals("ample", InlineCompletion.make("search.ex", listOf("https://search.example/"), engines = listOf(custom))?.suffix)
    }

    @Test fun neverOpensAFragmentTheFieldDoesNotShow() {
        val completion = InlineCompletion.make("site.example/gu", listOf("https://site.example/guide#install"))
        assertEquals("ide", completion?.suffix)
        assertEquals("https://site.example/guide", completion?.url)
    }

    @Test fun onlyWebPages() {
        assertEquals(null, InlineCompletion.make("fil", listOf("file:///Users/me/file.html")))
        assertEquals(null, InlineCompletion.make("abo", listOf("about:blank")))
    }

    // Open tabs

    @Test fun anOpenTabCompletesWhenNoPageRowDoes() {
        val completion = complete("exa", emptyList(), tabs = listOf("https://example.com/"))
        assertEquals("mple.com", completion?.suffix)
        assertEquals("https://example.com/", completion?.url)
    }

    @Test fun theTopPageRowWinsOverATab() = assertEquals("hub.com", suffix("git", github, tabs = listOf("https://gitlab.com/")))

    @Test fun aTabOnADeepPageCompletesNothingWhileTheTextIsAHost() {
        assertEquals(null, suffix("exa", emptyList(), tabs = listOf("https://example.com/a/b")))
        assertEquals("/b", suffix("example.com/a", emptyList(), tabs = listOf("https://example.com/a/b")))
    }

    /** The shell passes no tabs in a private field. */
    @Test fun noTabsMeansNoTabCompletion() = assertEquals(null, InlineCompletion.make("exa", emptyList(), emptyList()))

    // Text the field can't complete

    @Test fun rightToLeftTextIsNeverCompleted() {
        expect(InlineCompletion.hasRightToLeftText("שלום"))
        expect(InlineCompletion.hasRightToLeftText("مرحبا"))
        expect(InlineCompletion.hasRightToLeftText("git\u200F"))
        expect(!InlineCompletion.hasRightToLeftText("github.com/日本"))
        // The edges of each range, and one letter that takes two characters in Kotlin (Adlam).
        for (point in listOf(0x590, 0x8FF, 0xFB1D, 0xFDFF, 0xFE70, 0xFEFF, 0x10800, 0x10FFF, 0x1E800, 0x1E900, 0x1EFFF, 0x202B, 0x202E, 0x2067)) {
            expect(InlineCompletion.hasRightToLeftText("a" + Character.toString(point)), point.toString(16))
        }
        for (point in listOf(0x58F, 0x900, 0xFB1C, 0xFE00, 0xFE6F, 0xFF00, 0x107FF, 0x11000, 0x1E7FF, 0x1F000, 0x200E, 0x202A, 0x2066, 0x2068)) {
            expect(!InlineCompletion.hasRightToLeftText("a" + Character.toString(point)), point.toString(16))
        }
        assertEquals(null, suffix("ש", listOf(page("https://xn--4dbrk0ce.example/", frecency = 3.0))))
        assertEquals(null, InlineCompletion.make("git\u200F", listOf("https://github.com/")))
    }

    @Test fun emptyOrOnlyASchemeCompletesNothing() {
        for (typed in listOf("", "https://", "www.")) assertEquals(null, suffix(typed, github), typed)
    }

    @Test fun nonASCIITextNeverCutsAnAddressInTheWrongPlace() {
        // The Kelvin sign lowercases to "k": the cut must still fall where the typed text ends.
        assertEquals("i.com", InlineCompletion.make("\u212Aag", listOf("https://kagi.com/"))?.suffix)
        // An international host completes as it is read.
        assertEquals("ü.example", InlineCompletion.make("ü", listOf("https://xn--tdaa.example/"))?.suffix)
    }

    /** No iPhone twin: its tests ask [InlineCompletion.hasRightToLeftText] alone. */
    @Test fun aHostInHebrewIsNotCompleted() {
        assertEquals(null, InlineCompletion.make("\u05D9", listOf("https://xn--4dbrk0ce.example/")))
    }

    /** No iPhone twin. The field and the row nearest it always name the same page. */
    @Test fun onlyTheTopPageRowCompletes() {
        assertEquals(null, InlineCompletion.make("git", listOf("https://news.example/git", "https://github.com/")))
        assertEquals("hub.com", InlineCompletion.make("git", listOf("https://github.com/", "https://news.example/git"))?.suffix)
        assertEquals("hub.com", InlineCompletion.make("git", listOf("https://news.example/git"), listOf("https://other.example/", "https://github.com/"))?.suffix)
    }

    // Narrowing as the user types on

    private val completion = InlineCompletion("git", "hub.com", "https://github.com/")

    @Test fun typingAlongTheCompletionNarrowsIt() {
        assertEquals("ub.com", completion.narrowed("gith")?.suffix)
        assertEquals("ub.com", completion.narrowed("gitH")?.suffix)
        assertEquals("m", completion.narrowed("github.co")?.suffix)
        assertEquals("https://github.com/", completion.narrowed("gith")?.url)
        assertEquals("gitH", completion.narrowed("gitH")?.typed)
    }

    @Test fun typingOffTheCompletionOrToItsEndEndsIt() {
        for (typed in listOf("gitl", "github.com", "git", "gi", "xgith", "git h")) assertEquals(null, completion.narrowed(typed), typed)
    }

    @Test fun theTopRowAndTheCompletionNameTheSamePage() {
        val history = listOf(
            page("https://gitlab.com/", frecency = 30.0), page("https://github.com/explore", frecency = 90.0),
            page("https://example.org/git", frecency = 100.0),
        )
        for ((typed, key) in listOf(
            "g" to "github.com", "gi" to "github.com", "git" to "github.com", "gith" to "github.com", "gitl" to "gitlab.com",
            "github.com/e" to "github.com/explore",
        )) {
            val rows = AddressBarSuggestions.merge(typed, history, emptyList(), searches = emptyList())
            assertEquals(key, AddressBarSuggestions.addressKey(rows.pageURLs().first()), typed)
            assertEquals(key, complete(typed, history)?.key, typed)
        }
    }
}
