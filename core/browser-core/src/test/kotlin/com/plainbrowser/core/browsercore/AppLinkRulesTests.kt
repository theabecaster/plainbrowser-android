package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.AppLinkRedirects.Hop
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** WebEngineTests/AppLinkRulesTests of the iPhone. The schemes and the gate after a no are in [OutsideLinksTests]. */
class AppLinkRulesTests {
    private val google = SearchEngine.google
    private val sources = listOf(LinkSource.OtherApp, LinkSource.Chat("c", "m"), LinkSource.Comments, LinkSource.Packages, LinkSource.FrameExit(UUID(0, 1)))
    private fun asks(link: String, source: LinkSource = LinkSource.OtherApp, engine: SearchEngine? = google) = AppLinkRules.asksFirst(source, link, engine)

    @Test fun whichLinksAreOfferedToAnApp() {
        val song = "https://open.spotify.com/track/1"
        for (source in sources + LinkSource.Card) assertTrue(asks(song, source), "$source")
        assertFalse(asks(song, LinkSource.System), "the person asked for Plain")
        for (other in listOf("spotify:track:1", "file:///etc/hosts", "content://a/b", "https://", "")) assertFalse(asks(other), other)
    }

    @Test fun plainsOwnSiteStays() {
        for (own in listOf("https://plainbrowser.com/", "https://Share.PlainBrowser.com/p/1", "https://plainbrowser.com./")) assertFalse(asks(own), own)
        for (other in listOf("https://plainbrowser.com.evil.example/", "https://notplainbrowser.com/")) assertTrue(asks(other), other)
    }

    @Test fun theSearchStays() {
        for (own in listOf("https://www.google.com/search?q=plain", "https://google.com/", "https://www.google.com", "https://WWW.google.com/?hl=es")) assertFalse(asks(own), own)
        for (other in listOf("https://www.google.com/maps/place/Paris", "https://maps.google.com/")) assertTrue(asks(other), other)
        assertTrue(asks("https://www.google.com/search?q=x", engine = SearchEngine.duckDuckGo))
        assertTrue(asks("https://www.google.com/search?q=x", engine = null))
    }

    @Test fun aTappedLinkIsOfferedWhenItLeavesTheHost() {
        fun asks(link: String, page: String? = "https://a.example/x", isPersons: Boolean = true) = AppLinkRules.asksForTapped(link, page, isPersons, google)
        assertTrue(asks("https://open.spotify.com/track/1"))
        assertTrue(asks("https://m.a.example/"), "another host of the same site")
        assertTrue(asks("https://b.example/", page = null), "a new window")
        assertTrue(asks("https://b.example/", page = "about:blank"))
        assertFalse(asks("https://A.example/y"))
        assertFalse(asks("http://a.example:8080/y"), "the host alone counts")
        assertFalse(asks("https://b.example/", isPersons = false), "a script")
        assertFalse(asks("https://plainbrowser.com/"))
        assertFalse(asks("https://www.google.com/search?q=x"))
        assertFalse(asks("market://details?id=a"))
    }

    @Test fun privateTabsAndTheSystemOfferNoRedirects() {
        for (source in sources) {
            assertTrue(AppLinkRules.offersRedirects(source, isPrivate = false), "$source")
            assertFalse(AppLinkRules.offersRedirects(source, isPrivate = true), "$source")
        }
        for (source in listOf(LinkSource.System, LinkSource.Card)) assertFalse(AppLinkRules.offersRedirects(source, isPrivate = false), "$source")
    }

    @Test fun eachRedirectIsOfferedOnce() {
        val redirects = AppLinkRedirects("https://t.example/1", closesTab = true)
        fun hop(address: String, method: String? = "GET") = redirects.hop(address, method, isSameLoad = true)
        assertEquals(Hop.Pass, hop("https://t.example/1"), "asked before the tab was made")
        assertEquals(Hop.Ask, hop("https://t.example/2"), "the path decides, not the host")
        assertEquals(Hop.Ask, hop("https://open.example/track", null))
        assertEquals(Hop.Pass, hop("https://open.example/track"))
        assertTrue(redirects.isOpen)
    }

    @Test fun atMostFive() {
        val redirects = AppLinkRedirects("https://t.example/0", closesTab = true)
        for (at in 1..5) assertEquals(Hop.Ask, redirects.hop("https://t.example/$at", "GET", isSameLoad = true), "$at")
        assertEquals(Hop.Pass, redirects.hop("https://t.example/5", "GET", isSameLoad = true))
        for (at in 6..7) assertEquals(Hop.End, redirects.hop("https://t.example/$at", "GET", isSameLoad = true), "$at")
        assertFalse(redirects.isOpen)
    }

    @Test fun aFormAnotherLoadOrAnEndCloses() {
        fun redirects() = AppLinkRedirects("https://t.example/1", closesTab = false)
        val form = redirects()
        assertEquals(Hop.End, form.hop("https://t.example/submit", "POST", isSameLoad = true))
        assertEquals(Hop.End, form.hop("https://open.example/done", "GET", isSameLoad = true), "the answer to the form")
        val other = redirects()
        assertEquals(Hop.End, other.hop("https://b.example/", "GET", isSameLoad = false))
        assertFalse(other.isOpen)
        val ended = redirects().also { it.end() }
        assertEquals(Hop.End, ended.hop("https://t.example/2", "GET", isSameLoad = true))
    }

    @Test fun aHostThatAnAppTookStaysForAMinute() {
        val time = TestTimeSource()
        val returns = AppLinkReturns(time)
        returns.took("https://open.spotify.com/track/1?si=abc")
        returns.took("mailto:a@b.c")
        time += 60.seconds - 1.milliseconds
        assertTrue("https://OPEN.spotify.com/track/1?utm=x" in returns)
        for (other in listOf("https://spotify.com/", "https://a.example/", "mailto:a@b.c", "")) assertFalse(other in returns, other)
        time += 1.milliseconds
        assertFalse("https://open.spotify.com/track/1" in returns)
        returns.took("https://b.example/")
        time += 59.seconds
        returns.took("https://b.example/")
        time += 59.seconds
        assertTrue("https://b.example/x" in returns, "the minute starts again")
    }
}
