package com.plainbrowser.engine.web

import com.plainbrowser.engine.web.PageLineage.Arrival
import java.util.concurrent.CompletableFuture
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.ZERO
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue
import kotlin.time.toJavaDuration
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTimeout
import org.junit.jupiter.api.Assertions.assertTrue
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

    /** The engine's thread asks for a page that the person has stopped: nobody tells of the end of that one. */
    @Test fun aRequestThatComesAfterTheStopTakesNothingFromThePage() {
        commit(a)
        pages.began(b)
        pages.ended()
        assertNull(pages.requested(b))
        assertEquals("https://a.example/", source("Referer" to "https://a.example/"))
        assertEquals("https://a.example/", source(), "nothing is on its way")
        assertNotNull(pages.requested(b), "the next one is another navigation")
        assertEquals("", source())
    }

    @Test fun itTakesNothingFromTheLoadInItsPlaceEither() {
        commit(a)
        pages.began(b)
        pages.began("https://c.example/")
        assertNull(pages.requested(b))
        assertEquals("https://c.example/", pages.coming?.origin?.address)
        assertNull(pages.requested("https://c.example/"))
    }

    /** What nobody tells of begins with its request, also right after a stop: a form, what has had its request, and where a redirect led. */
    @Test fun onlyAMissingRequestIsLate() {
        commit(a)
        pages.began(b)
        pages.ended()
        assertNotNull(pages.requested(b, isForm = true))
        pages.ended()
        commit(a)
        pages.began(b)
        assertNull(pages.requested(b))
        pages.ended()
        assertNotNull(pages.requested(b))
        pages.ended()
        commit(a)
        pages.began("https://c.example/")
        assertNull(pages.requested("https://c.example/"))
        pages.hop(b)
        pages.ended()
        assertNotNull(pages.requested(b))
    }

    /** Only the request tells of a step in the list, a reload, or a page that loads itself. */
    @Test fun whereTheListGoesNothingIsLate() {
        commit(a)
        pages.began(b)
        pages.ended()
        pages.moves(b)
        assertNotNull(pages.requested(b))
        pages.ended()
        commit(a)
        pages.began(b)
        pages.ended()
        pages.began(b)
        assertNull(pages.requested(b))
        pages.ended()
        assertNotNull(pages.requested(b), "begun once more, it had its request")
    }

    /** The one before was called off, and its request came all the same. */
    @Test fun aReloadIsAskedAboutAnew() {
        commit(a)
        assertNotNull(pages.requested(a))
        assertNull(pages.requested(a))
        pages.moves(a)
        assertNotNull(pages.requested(a))
    }

    /** Only its request told of it, so none of it is still to come. */
    @Test fun whatHadItsRequestIsNotLate() {
        commit(a)
        assertNotNull(pages.requested(a))
        pages.ended()
        assertNotNull(pages.requested(a))
    }

    @Test fun nothingIsLateForever() {
        val pages = PageLineage(limit = ZERO)
        pages.began(b)
        pages.ended()
        assertNotNull(pages.requested(b))
        val others = PageLineage(limit = 10.seconds)
        others.began(b)
        others.ended()
        val _ = others.committed(a)
        assertNotNull(others.requested(b), "another page has come since")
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

    /**
     * What happens to a load that is stopped but on a site of [allowed], and which pages it was judged for. [meanwhile] runs once it is known that the next page would let it through, which is
     * the last thing before the wait.
     */
    private fun early(vararg headers: Pair<String, String>, allowed: Set<String> = setOf("b.example"), of: PageLineage = pages, meanwhile: () -> Unit = {}): Pair<Boolean, List<String>> {
        val judged = ArrayList<String>()
        val stops = of.stops(headers.toMap(), { it.host in allowed }) { page ->
            judged += page.address
            (page.host !in allowed).also { if (!it) meanwhile() }
        }
        return stops to judged
    }

    @Test fun anEarlyLoadWaitsForItsPage() {
        commit(a)
        pages.began(b)
        assertEquals(false to listOf("", "https://b.example/"), early { pages.committed(b) })
        pages.began(a)
        pages.hop(b)
        assertEquals(false, early { pages.committed(b) }.first, "after a redirect")
        pages.requested("https://b.example/form")
        assertEquals(false, early { pages.committed("https://b.example/sent") }.first, "after a form")
        commit(a)
        pages.began(b)
        assertEquals(false, early { pages.committed(b); pages.began(a) }.first, "its page is there, whatever comes next")
    }

    @Test fun anEarlyLoadStaysStoppedWithoutItsPage() {
        commit(a)
        pages.began(b)
        assertEquals(true, early { pages.ended() }.first, "none came")
        pages.began(b)
        assertEquals(true, early { pages.began(b); pages.committed(b) }.first, "the page of a later navigation")
        commit(a)
        pages.requested(b)
        assertEquals(true, early { pages.committed("https://c.example/") }.first, "a form went on to another site")
        commit(a)
        pages.began(b)
        assertEquals(true, early { pages.hop("https://c.example/"); pages.committed("https://c.example/") }.first, "so did a link")
    }

    /** Each has the address of the page that was waited for. */
    @Test fun onlyAPageThatTrulyCameLetsALoadGo() {
        commit(a)
        pages.began(b)
        assertEquals(true, early { pages.committed(b, isPage = false) }.first, "an error page")
        commit(a)
        pages.requested(b)
        assertEquals(true, early { pages.refused(b, checkNotNull(pages.coming?.navigation)); pages.committed(b) }.first, "the empty answer to what was refused")
        commit(a)
        pages.opens(b) { false }
        assertEquals(false, early { pages.committed(b) }.first, "the control")
    }

    /** A view that hears of its navigations by their first requests. */
    @Test fun aSecondNavigationToOneAddressIsANewOne() {
        commit(a)
        assertEquals(false, pages.opens(b) { false })
        assertEquals(true, early { pages.opens(b) { false }; pages.committed(b) }.first)
        commit(a)
        assertEquals(true, pages.opens(b) { it == b })
        assertEquals(Arrival.Refused, pages.committed(b))
        pages.opens(a) { pages.began(b); true }
        assertEquals(Arrival.Known, pages.committed(b), "a late answer is of the navigation before")
    }

    @Test fun anInterruptedLoadStaysStopped() {
        commit(a)
        pages.began(b)
        val stopped = early { Thread.currentThread().interrupt() }.first
        assertTrue(Thread.interrupted(), "whoever interrupted it still finds it so")
        assertEquals(true, stopped)
    }

    /** What a view's last requests say comes after its end. */
    @Test fun nobodyWaitsInAViewThatIsOver() = assertTimeout(10.seconds.toJavaDuration()) {
        for (late in listOf<(PageLineage) -> Unit>({ it.began(b) }, { it.hop(b) }, { it.requested(b) }, { it.opens(b) { false } })) {
            val slow = PageLineage(30.seconds)
            slow.began(b)
            assertEquals(true, early(of = slow) { slow.close() }.first)
            late(slow)
            assertNull(slow.coming)
            assertEquals(true, early(of = slow).first)
        }
    }

    /** The pages that are told of a stopped load. [first] runs while it is judged for the first time, [then] once the next page would let it through. */
    private fun counted(first: () -> Unit, then: () -> Unit): Pair<Boolean, List<String>> {
        val told = ArrayList<String>()
        var isFirst = true
        val stops = pages.stops(emptyMap(), { it.host == "b.example" }, { told += it.origin.address }) { page ->
            if (isFirst) first()
            isFirst = false
            (page.host != "b.example").also { if (!it) then() }
        }
        return stops to told
    }

    @Test fun aLoadCountsOnceForItsOwnPageAndOnlyIfItStaysStopped() {
        commit(a)
        pages.began(b)
        assertEquals(false to emptyList<String>(), counted({ pages.committed(b) }, {}), "it went out")
        commit(a)
        assertEquals(true to listOf("https://a.example/"), counted({ commit(b) }, {}), "the next page came while it was judged")
        commit(a)
        pages.began(b)
        assertEquals(true to emptyList<String>(), counted({}, { pages.ended() }), "nobody's")
    }

    /** Else the 30 seconds pass. */
    @Test fun aLoadThatWaitsGoesOnAtOnceWhenItsPageIsThereOrNoneComes() = assertTimeout(10.seconds.toJavaDuration()) {
        for ((end, stops) in listOf<Pair<(PageLineage) -> Unit, Boolean>>({ it: PageLineage -> val _ = it.committed(b) } to false, { it: PageLineage -> it.ended() } to true, { it: PageLineage -> it.close() } to true)) {
            val slow = PageLineage(30.seconds)
            slow.began(b)
            val said = CompletableFuture<Boolean>()
            val load = thread(isDaemon = true) { said.complete(early(of = slow).first) }
            while (load.state != Thread.State.TIMED_WAITING && !said.isDone) Thread.onSpinWait()
            end(slow)
            assertEquals(stops, said.get())
        }
    }

    @Test fun theWaitForAPageHasOneEndForAllItsLoads() {
        val limit = 300.milliseconds
        val some = PageLineage(limit)
        fun time() = measureTimedValue { early(of = some).first }.also { assertEquals(true, it.value) }.duration
        repeat(2) { round ->
            some.began(b)
            time().let { assertTrue(it >= limit, "round $round: it took $it") }
            time().let { assertTrue(it < limit / 2, "round $round: the one after it took $it") }
        }
    }

    /** Else the 30 seconds pass. */
    @Test fun onlyAnExceptionOfTheNextPageIsWaitedFor() = assertTimeout(10.seconds.toJavaDuration()) {
        val slow = PageLineage(30.seconds)
        slow.began(a)
        val _ = slow.committed(a)
        assertEquals(true to listOf("https://a.example/"), early(of = slow), "no other page is on its way")
        slow.began(b)
        assertEquals(true to listOf(""), early(of = slow, allowed = emptySet()), "no exception")
        assertEquals(true to listOf(""), early(of = slow, allowed = setOf("a.example")), "one of the page before")
        assertEquals(true to listOf(""), early("Referer" to "https://c.example/", of = slow), "a frame's own load")
        assertEquals(true to listOf(""), early("Origin" to "null", of = slow), "a frame that has no site")
        assertEquals(true to listOf("https://a.example/"), early("Referer" to "https://a.example/", of = slow), "the page before says that it is its own")
        assertEquals(false to listOf("https://b.example/"), early("Referer" to "https://b.example/", of = slow), "and this one says whose it is")
        assertEquals(true, slow.stops(emptyMap(), { true }) { true }, "the exception is for something else")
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
        pages.requested(b, isForm = true)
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
