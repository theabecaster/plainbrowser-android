package com.plainbrowser.engine.web

import com.plainbrowser.engine.web.PageLineage.Arrival
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PageLineageTests {
    private val pages = PageLineage()
    private val a = "https://a.example/story"
    private val b = "https://b.example/listed"
    private fun source(vararg headers: Pair<String, String>) = pages.sourceOf(headers.toMap()).address

    private fun commit(address: String): Arrival {
        pages.began(address)
        return pages.committed(address)
    }

    @Test fun loadsBelongToThePageOnScreenUntilTheNextOneIsThere() {
        commit(a)
        pages.began(b)
        assertEquals("https://a.example/", source("Referer" to "https://a.example/"))
        pages.ended()
        assertEquals("https://a.example/", source())
        assertEquals("https://a.example/", source("Referer" to "https://b.example/"), "B never came")
        commit(b)
        assertEquals("https://b.example/", source())
    }

    /** Seen on a phone: the first loads of a page may come before WebView tells of its commit. */
    @Test fun aLoadThatNamesThePageOnItsWayBelongsToThatOne() {
        commit(a)
        pages.began(b)
        assertEquals("https://b.example/", source("referer" to "https://b.example/listed"))
        assertEquals("https://b.example/", source("Origin" to "https://b.example"))
    }

    /** It may be of the next page, whose site has no exception. */
    @Test fun aLoadThatNamesNeitherPageIsNobodysUntilTheNextOneIsThere() {
        commit(a)
        pages.began(b)
        assertEquals("", source())
        assertEquals("", source("Referer" to "https://c.example/"), "a frame's own loads")
        pages.hop("https://a.example/next")
        assertEquals("https://a.example/", source(), "both are of one site")
        assertEquals("", source("Referer" to "https://b.example/"), "and this one is not")
        pages.began("about:blank")
        assertEquals("", source("Origin" to "null"))
    }

    /** What is chosen for the page holds for all that is in it. */
    @Test fun aFrameOfAnotherSiteIsOfThePageThatStandsStill() {
        commit(a)
        assertEquals("https://a.example/", source("Referer" to "https://b.example/", "Origin" to "https://b.example"))
    }

    /** The engine shows no redirect of a form: it goes to A, and B may come. */
    @Test fun afterAFormALoadHasToNameItsPage() {
        commit(a)
        pages.requested("https://a.example/form")
        assertEquals("", source("Referer" to "https://b.example/"))
        assertEquals("", source())
        assertEquals("https://a.example/", source("Referer" to "https://a.example/story"))
        pages.committed("https://b.example/")
        assertEquals("https://b.example/", source())
        commit(a)
        pages.began("https://a.example/next")
        assertEquals("https://a.example/", source(), "a link is no form")
    }

    @Test fun whatWasAskedCountsForItsOwnNavigationAlone() {
        commit(a)
        pages.began(b)
        pages.ended()
        assertNotNull(pages.requested("https://a.example/form"))
        assertEquals(Arrival.New, pages.committed(b), "nobody asked about this hop")
        assertEquals(Arrival.Known, commit(b))
        pages.began(b)
        pages.requested("https://a.example/form")
        assertEquals(Arrival.New, pages.committed(b), "another navigation took its place")
    }

    @Test fun aHopThatWasAskedIsNotAskedAgain() {
        pages.began(a)
        assertNull(pages.requested(a))
        pages.hop(b)
        assertEquals(Arrival.Known, pages.committed(b))
        assertEquals(Arrival.New, pages.committed(b), "the record ends with the commit")
    }

    /** The engine's thread asks about a form while the main thread goes on to something else. */
    @Test fun aRefusalCountsForItsOwnNavigationAlone() {
        fun asked(address: String) = checkNotNull(pages.requested(address))
        pages.refused(a, asked(a))
        assertEquals(Arrival.Refused, pages.committed(a))
        assertEquals(Arrival.New, pages.committed(a), "it is over with its page")

        val late = asked(a)
        pages.began(a)
        pages.refused(a, late)
        assertEquals(Arrival.Known, pages.committed(a), "the same address, asked for anew")

        val older = asked(a)
        pages.refused(b, asked(b))
        pages.refused(a, older)
        assertEquals(Arrival.Refused, pages.committed(b), "the newer refusal stands")
    }

    private fun owner(vararg headers: Pair<String, String>) = pages.pageOf(headers.toMap())?.run { origin.address to (navigation != null) }

    /** What is counted of a page is what its own document asked for. */
    @Test fun aLoadIsOfADocumentOrOfNone() {
        assertNull(owner(), "no page is there")
        commit(a)
        assertEquals("https://a.example/" to false, owner())
        assertEquals("https://a.example/" to false, owner("Referer" to a))
        assertNull(owner("Referer" to "https://frame.example/"))
        pages.began(b)
        assertNull(owner(), "either page's")
        assertEquals("https://b.example/" to true, owner("Referer" to b))
        assertEquals("https://a.example/" to false, owner("Referer" to a))
        assertNull(owner("Referer" to "https://frame.example/"))
        pages.began("https://a.example/next")
        assertEquals("https://a.example/" to true, owner())
        assertEquals("https://a.example/" to true, owner("Referer" to a))
        pages.requested("https://a.example/form")
        assertNull(owner(), "the page that comes may be of any site")
    }

    /** Told by each way, when the lineage knows it already. */
    @Test fun eachChangeOfWhatIsOnItsWayIsTold() {
        val told = mutableListOf<Int?>()
        pages.moved = { told += pages.coming?.navigation }
        pages.began(a)
        pages.began(b)
        val second = pages.coming?.navigation
        pages.hop(a)
        assertEquals(3 to second, told.size to told.last(), "a redirect too")
        pages.ended()
        pages.requested(b)
        assertEquals(5, told.size)
        pages.requested(b)
        assertEquals(5, told.size, "the request of one that is known")
        pages.committed(b)
        assertEquals(6 to null, told.size to told.last())
    }

    @Test fun eachNavigationHasItsNumber() {
        assertNull(pages.coming?.navigation)
        pages.began(a)
        val first = pages.coming?.navigation
        assertNotNull(first)
        pages.hop(b)
        assertEquals(first, pages.coming?.navigation)
        pages.began(a)
        assertNotEquals(first, pages.coming?.navigation)
        pages.committed(a)
        assertNull(pages.coming?.navigation)
    }
}
