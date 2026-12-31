package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.OpenTabSearch.Query
import java.lang.management.ManagementFactory
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.measureTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * "Switch to Tab" and Search Tabs: which open tabs match what is typed, in which order, and how they join the address bar's rows
 * (the iPhone's docs/decisions.md, "Find an open tab").
 */
class OpenTabSearchTests {
    private val now = Instant.fromEpochSeconds(1_800_000_000)

    private fun tab(url: String, title: String? = null, ago: Int = 0) =
        OpenTabSearch.Candidate(newID(), url, title, lastActiveAt = now - ago.seconds)

    private fun found(text: String, tabs: List<OpenTabSearch.Candidate>, limit: Int = 10) =
        OpenTabSearch.matches(text, tabs, limit).map { it.candidate.url }

    @Test fun oneLetterMatchesOnlyAnAddressesFirstWord() {
        val tabs = listOf(tab("https://github.com/", "Code"), tab("https://example.com/g", "Gardening"))
        assertEquals(listOf("https://github.com/"), found("g", tabs))
        // Scheme and www are dropped, as history drops them.
        assertEquals(listOf("https://github.com/"), found("https://www.g", tabs))
    }

    @Test fun wordsMatchTitlesAndAddressesAsPrefixes() {
        val tabs = listOf(tab("https://news.example.com/a", "Café opening hours"), tab("https://shop.example.com/b", "Buy shoes"))
        assertEquals(listOf("https://news.example.com/a"), found("cafe", tabs))
        assertEquals(listOf("https://news.example.com/a"), found("CAFÉ open", tabs))
        // Every word must match, in the title or the address.
        assertEquals(listOf("https://shop.example.com/b"), found("shop shoes", tabs))
        expect(found("shop cafe", tabs).isEmpty())
        // A word is a prefix of a word, never the middle of one.
        expect(found("hoes", tabs).isEmpty())
    }

    @Test fun aTypedWordWithPunctuationIsARunOfWords() {
        val tabs = listOf(tab("https://github.com/apple/swift", "apple/swift"), tab("https://gitlab.com/apple", "x"))
        assertEquals(listOf("https://github.com/apple/swift"), found("github.com/ap", tabs))
        assertEquals(listOf("https://github.com/apple/swift"), found("com/apple/sw", tabs))
        // Out of order is not a run.
        expect(found("swift/apple", tabs).isEmpty())
    }

    @Test fun exactAddressThenAddressPrefixThenWordsThenRecency() {
        val words = tab("https://blog.example.org/github-tips", "GitHub tips", ago = 0)
        val prefixOld = tab("https://github.com/apple", "Apple on GitHub", ago = 500)
        val prefixNew = tab("https://github.com/swift", "Swift on GitHub", ago = 10)
        val exact = tab("https://github.com/", "GitHub", ago = 900)
        val tabs = listOf(words, prefixOld, prefixNew, exact)
        assertEquals(listOf(exact, prefixNew, prefixOld).map { it.url }, found("github.com", tabs))
        assertEquals(listOf(prefixNew, prefixOld, exact, words).map { it.url }, found("github", tabs))
        assertEquals(listOf(prefixNew, prefixOld).map { it.url }, found("github", tabs, limit = 2))
    }

    @Test fun nothingToSearchForMatchesNothing() {
        val tabs = listOf(tab("https://example.com/", "Example"))
        expect(found("", tabs).isEmpty())
        expect(found("   ", tabs).isEmpty())
        expect(found("-- //", tabs).isEmpty())
    }

    @Test fun theIndexFollowsATabsNewTitle() {
        val index = OpenTabSearch.Index()
        val old = tab("https://example.com/", "Old name")
        assertEquals(1, index.matches(Query("old"), listOf(old), limit = 2).size)
        val renamed = old.copy(title = "New name")
        expect(index.matches(Query("old"), listOf(renamed), limit = 2).isEmpty())
        assertEquals(1, index.matches(Query("new"), listOf(renamed), limit = 2).size)
    }

    /** A warm-up adopts only words that are current for the tabs as they are now. */
    @Test fun adoptKeepsOnlyCurrentWords() {
        val old = tab("https://example.com/", "Old name")
        val warmed = OpenTabSearch.Index.warmed(listOf(old))
        val index = OpenTabSearch.Index()
        index.adopt(warmed, current = listOf(old))
        assertEquals(1, index.matches(Query("old"), listOf(old), limit = 2).size)
        // The tab was renamed after the warm-up read it: its words are not taken.
        val renamed = old.copy(title = "New name")
        val fresh = OpenTabSearch.Index()
        fresh.adopt(warmed, current = listOf(renamed))
        assertEquals(1, fresh.matches(Query("new"), listOf(renamed), limit = 2).size)
        expect(fresh.matches(Query("old"), listOf(renamed), limit = 2).isEmpty())
    }

    /** A title that changes only in how it is encoded is folded again: SQLite cuts "ή" and "η" + a combining accent differently. */
    @Test fun aRecodedTitleIsFoldedAgain() {
        val index = OpenTabSearch.Index()
        val tab = tab("https://el.example/", "Αθήνα")
        expect(index.matches(Query("αθηνα"), listOf(tab), limit = 2).isEmpty())
        assertEquals(1, index.matches(Query("αθηνα"), listOf(tab.copy(title = "Αθη\u0301να")), limit = 2).size)
    }

    @Test fun wordsTokenizesAsciiAndUnicodeParity() {
        assertEquals(listOf("hello", "world", "2026", "cafe", "naive"), OpenTabSearch.words("Hello_World-2026! Café/naïve"))
        // ASCII letter followed by a non-ASCII combining mark drops the combining mark as FTS5 does.
        assertEquals(listOf("cafe", "resume"), OpenTabSearch.words("Cafe\u0301 RE\u0301SUME\u0301"))
        // Precomposed non-Latin letters keep their diacritics; decomposed combining marks are dropped.
        assertEquals(listOf("αθήνα", "й"), OpenTabSearch.words("Αθήνα й"))
        assertEquals(listOf("αθηνα"), OpenTabSearch.words("Αθη\u0301να"))
        assertEquals(listOf<String>(), OpenTabSearch.words(""))
        assertEquals(listOf<String>(), OpenTabSearch.words("   ---___///   "))
    }

    /**
     * The shell's keystrokes never fold: a renamed tab matches by its old words and shows as stale, a new one is left out and stale,
     * until a warm-up folds them off the main thread.
     */
    @Test fun aKeystrokeComparesOnlyFoldedWords() {
        val old = tab("https://example.com/", "Old name")
        val index = OpenTabSearch.Index()
        index.adopt(OpenTabSearch.Index.warmed(listOf(old)), current = listOf(old))
        val tabs = listOf(old.copy(title = "New name"), tab("https://example.org/", "New page"))
        assertEquals(tabs.map { it.id }, index.stale(tabs).map { it.id })
        expect(index.matches(Query("new"), tabs, limit = 5, foldsMissing = false).isEmpty())
        assertEquals(1, index.matches(Query("old"), tabs, limit = 5, foldsMissing = false).size)
        index.adopt(OpenTabSearch.Index.warmed(index.stale(tabs)), current = tabs)
        expect(index.stale(tabs).isEmpty())
        assertEquals(2, index.matches(Query("new"), tabs, limit = 5, foldsMissing = false).size)
    }

    @Test fun tabsLeadTheRowsAndTakePageRowsPlaces() {
        val tabs = OpenTabSearch.matches("git", listOf(tab("https://github.com/", "GitHub"), tab("https://gitlab.com/", "GitLab")), limit = 2)
        val suggestions = listOf(
            AddressBarSuggestion.Page("https://github.com", "GitHub", isFavorite = false),
            AddressBarSuggestion.Page("https://git-scm.com/", "Git", isFavorite = false),
            AddressBarSuggestion.Page("https://gitea.io/", "Gitea", isFavorite = false),
            AddressBarSuggestion.Page("https://gitbook.com/", "GitBook", isFavorite = false),
        ) + listOf("git tutorial", "git commands", "git reset", "git log", "git rm").map { AddressBarSuggestion.Search(it) }
        val merged = OpenTabSuggestions.merge(tabs, suggestions)
        assertEquals(2, merged.tabs.size)
        // github.com's page row goes (its tab stands for it); two page rows are left of four.
        val pages = merged.rest.filterIsInstance<AddressBarSuggestion.Page>().map { it.url }
        assertEquals(listOf("https://git-scm.com/", "https://gitea.io/"), pages)
        assertEquals(FixedChoices.maxAddressBarSuggestions, merged.tabs.size + merged.rest.size)
    }

    @Test fun withoutTabsTheRowsAreUnchanged() {
        val suggestions = listOf(AddressBarSuggestion.Search("a"), AddressBarSuggestion.Search("b"))
        assertEquals(suggestions, OpenTabSuggestions.merge(listOf(), suggestions).rest)
    }

    /** The iPhone's limits are 40 ms for the first keystroke and 8 ms for the next ones, of this thread's own CPU time: ten times that here. */
    @Tag("timing")
    @Test fun aKeystrokeOverFiveHundredTabsTakesLittleTime() {
        val tabs = (0 until 500).map { tab("https://site$it.example.com/path/$it", "Page number $it about things", ago = it) }
        val index = OpenTabSearch.Index()
        val threads = ManagementFactory.getThreadMXBean()
        fun milliseconds(text: String): Double {
            val before = threads.currentThreadCpuTime
            index.matches(Query(text), tabs, limit = 2)
            return (threads.currentThreadCpuTime - before) / 1e6
        }
        val cold = milliseconds("pa")
        val warm = listOf("pag", "page", "page n", "page nu", "site4").maxOf(::milliseconds)
        println("COST openTabSearch.cpu500 first=$cold ms then=$warm ms")
        expect(cold < 400, "$cold ms for the first keystroke")
        expect(warm < 80, "$warm ms for a later one")
    }

    /** A keystroke over many tabs stays cheap: the index folds each tab once. Counted, not timed; the times are for the report. */
    @Test fun aKeystrokeOverFiveHundredTabsIsCheap() {
        val tabs = (0 until 500).map { tab("https://site$it.example.com/path/$it", "Page number $it about things", ago = it) }
        val index = OpenTabSearch.Index()
        val cold = measureTime { index.matches(Query("pa"), tabs, limit = 2) }
        assertEquals(500, index.folds, "the first keystroke folds every tab once")
        val warm = listOf("pag", "page", "page n", "page nu", "site4").map { text ->
            measureTime { index.matches(Query(text), tabs, limit = 2) }
        }
        assertEquals(500, index.folds, "later ones only compare words")
        index.matches(Query("page"), listOf(tabs[0].copy(title = "Renamed")) + tabs.drop(1), limit = 2)
        assertEquals(501, index.folds, "a renamed tab is folded alone")
        println("COST openTabSearch.500 first=$cold then=$warm")
    }
}
