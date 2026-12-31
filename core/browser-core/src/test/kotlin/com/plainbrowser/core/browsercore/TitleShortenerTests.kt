package com.plainbrowser.core.browsercore

import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Short titles: the rules. */
class TitleShortenerTests {
    private class Entry(val title: String, val host: String, val ideal: String, val rules: String, val isRoot: Boolean) {
        val short = TitleShortener.shorten(title, host, isRoot)
    }

    private val corpus = need(javaClass.getResource("/short-titles.txt")).readText().lines().filter { it.isNotEmpty() && it[0] != '#' }.map { line ->
        val parts = line.split('\t')
        check(parts.size == 4 || parts.size == 5 && parts[4] == "root") { line }
        Entry(parts[0], parts[1], parts[2], parts[3], parts.size == 5)
    }

    /** Every row gives what it gave when the rules were tuned. */
    @Test fun corpusIsLocked() {
        assertEquals(130, corpus.size)
        for (entry in corpus) assertEquals(entry.rules, entry.short.core, entry.title)
    }

    /** The rules alone write what a person would for most titles, and never make one longer. */
    @Test fun corpusScore() {
        for (entry in corpus) {
            expect(entry.short.core.characterCount() <= entry.title.characterCount(), entry.title)
            expect(entry.short.core.isNotEmpty())
        }
        val exact = corpus.count { it.short.core == it.ideal }
        val shortened = corpus.count { it.short.core.characterCount() < it.title.characterCount() }
        expect(exact * 100 >= corpus.size * 78, "exact $exact of ${corpus.size}")
        expect(shortened * 100 >= corpus.size * 80, "shortened $shortened of ${corpus.size}")
    }

    @Test fun siteNameComesOffAndIsKept() {
        val short = TitleShortener.shorten("Swift (programming language) - Wikipedia", host = "en.wikipedia.org")
        assertEquals(ShortTitle("Swift (programming language)", "Wikipedia"), short)
        assertEquals(listOf("Swift (programming language)"), short.candidates("Swift (programming language) - Wikipedia"))
    }

    @Test fun storePrefixAndProductLine() {
        val title = "Amazon.com: Apple AirPods Pro (2nd Generation) Wireless Ear Buds with USB-C Charging, Up to 2X More"
        val short = TitleShortener.shorten(title, url = "https://www.amazon.com/dp/B0D1XD1ZV3")
        assertEquals("Apple AirPods Pro (2nd Generation) Wireless Ear Buds", short.core)
        assertEquals("Amazon", short.site)
        assertEquals(listOf("Apple AirPods Pro (2nd Generation) Wireless Ear Buds – Amazon", short.core), short.candidates(title))
    }

    @Test fun frontPageIsTheSiteName() {
        assertEquals("Reddit", TitleShortener.shorten("Reddit - Dive into anything", url = "https://www.reddit.com/").core)
        // Not the front page: the slogan stays.
        assertEquals("Dive into anything", TitleShortener.shorten("Reddit - Dive into anything", url = "https://www.reddit.com/r/swift").core)
        // Another page titled only "Home".
        assertEquals(ShortTitle("GitHub", null), TitleShortener.shorten("Home | GitHub", host = "github.com"))
    }

    @Test fun oneWordLabelIsNotTheName() {
        val title = "Shop: Apple AirPods Pro (2nd Generation) Wireless Ear Buds with USB-C Charging, Up to 2X More : Electronics"
        assertEquals("Shop: Apple AirPods Pro (2nd Generation) Wireless Ear Buds", TitleShortener.shorten(title, host = "localhost").core)
    }

    @Test fun numberInFrontIsNotATag() {
        assertEquals("1984 – George Orwell", TitleShortener.shorten("1984 - George Orwell - Wikipedia", host = "en.wikipedia.org").core)
        val question = "ios - Cell not resizing after rotation - Stack Overflow"
        assertEquals("Cell not resizing after rotation", TitleShortener.shorten(question, host = "stackoverflow.com").core)
    }

    @Test fun unreadCountAndWhitespace() {
        assertEquals("Inbox Mail", TitleShortener.normalized("(12)  Inbox\n\u200BMail"))
        assertEquals("2024 Olympics", TitleShortener.normalized("(3) 2024 Olympics"))
    }

    @Test fun titleThatIsOnlyTheSite() {
        val short = TitleShortener.shorten("YouTube", host = "m.youtube.com")
        assertEquals(ShortTitle("YouTube", null), short)
        assertEquals(emptyList<String>(), short.candidates("YouTube"))
    }

    @Test fun noHost() {
        assertEquals("Notes", TitleShortener.shorten("Notes | Draft", host = null).core)
        assertEquals("", TitleShortener.shorten("   ", host = null).core)
    }

    @Test fun abbreviatedSiteNames() {
        expect(SiteName("www.nytimes.com").matches("The New York Times"))
        expect(SiteName("www.wsj.com").matches("The Wall Street Journal"))
        expect(!SiteName("www.apple.com").matches("Banana Bread Recipe"))
        expect(!SiteName("x.com").matches("Xbox"))
        expect(SiteName("x.com").matches("X"))
    }

    // Android's own.

    /** The end of a site's name is looked for at the end only: a page can write any title, and every row asks. */
    @Test fun aLongTitleCostsWhatItsLengthDoes() {
        val memory = ManagementFactory.getThreadMXBean() as ThreadMXBean
        for (piece in listOf(".", ".a", ". ", " on ", " at ", "(", " (", ": ", ", ", " | ", "/", "#", "e\u0301")) {
            val title = "Story | Amazon" + piece.repeat(50_000 / piece.length) + "com"
            val before = memory.currentThreadAllocatedBytes
            TitleShortener.shorten(title, host = "amazon.com")
            val perSign = (memory.currentThreadAllocatedBytes - before) / title.length
            println("COST smallRules.longTitle '$piece' bytesPerSign=$perSign")
            expect(perSign < 2_000, "'$piece': $perSign bytes for each sign")
        }
        assertEquals("Amazon" + ".".repeat(49_999), TitleShortener.shorten("Story | Amazon" + ".".repeat(50_000) + "com", host = "amazon.com").site)
    }

    @Test fun theEndOfASitesName() {
        val site = SiteName("amazon.com")
        for ((name, shown) in listOf("Amazon.com" to "Amazon", "Amazon.co.uk" to "Amazon", "Amazon.info.uk" to "Amazon", "Amazon.museum" to "Amazon.museum", "Amazon.a.co" to "Amazon.a", "BBC.com" to "BBC.com", "Amazon.co.uk.fr" to "Amazon.co"))
            assertEquals(shown, site.displayName(name))
    }
}
