package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.BlockedLoad
import com.plainbrowser.core.browsercore.BlockedTracker
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.LoadFailure
import java.lang.ref.WeakReference
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PageTrackerCountTests {
    private val a = "https://www.a.example/story"
    private val b = "https://b.example/next"
    private val ofA = mapOf("Referer" to "https://www.a.example/")
    private val ofB = mapOf("Referer" to "https://b.example/")

    private val time = FakeTime()
    private var clock = Instant.fromEpochMilliseconds(0)
    private val besides = mutableListOf<() -> Unit>()
    private val judged = mutableListOf<Int>()
    private val told = mutableListOf<TrackersOfPage>()

    /** What the profile's record is told: the tracker, its page's host and when it was stopped. */
    private val recorded = mutableListOf<Triple<String, String, Long>>()
    private var records = 0

    private val lineage = PageLineage()

    /** `https://t1.example/x` is of the tracker t1.example; an address with "clean" is of none. */
    private val count = PageTrackerCount<String>(lineage, isPrivate = false, time, { besides += it }, { it() }, { loads, _ ->
        judged += loads.size
        loads.map { load -> load.address.substringAfter("//").substringBefore('/').takeIf { "clean" !in it }?.let { BlockedTracker(it.substringAfter("www."), it) } }
    }, { clock }, { told += it }) { of ->
        records++
        recorded += of.trackers.map { (tracker, at) -> Triple(tracker, of.host, at.toEpochMilliseconds()) }
    }

    private val now get() = told.last().all.hosts.keys.sorted()
    private fun stops(tracker: String, headers: Map<String, String> = ofA) { lineage.pageOf(headers)?.let { count.stopped(BlockedLoad("https://$tracker/x", "script"), it) } }
    private fun commits(address: String, page: String? = address, stays: Boolean? = true) {
        count.committed(address, page)
        val _ = lineage.committed(address)
        count.judged(stays)
    }
    private fun goesTo(address: String) = lineage.began(address)
    private fun answers() {
        time.pass(FixedChoices.blockedLoadBatchDelay)
        while (besides.isNotEmpty()) besides.removeAt(0)()
    }

    @Test fun aBurstIsJudgedOnceAndEachTrackerIsNewOnce() {
        commits(a)
        repeat(2) { stops("t1.example") }
        stops("www.t1.example")
        time.pass(FixedChoices.blockedLoadBatchDelay - 1.milliseconds)
        assertEquals(0, besides.size)
        stops("t2.example")
        clock = Instant.fromEpochMilliseconds(7)
        answers()
        assertEquals(listOf(3), judged, "the same address counts once")
        assertEquals(listOf("t1.example", "t2.example"), recorded.map { it.first })
        stops("t2.example")
        stops("www.t2.example")
        stops("t3.example")
        answers()
        assertEquals(listOf("t1.example", "t2.example", "t3.example"), recorded.map { it.first })
        assertEquals(listOf("t1.example", "t2.example", "t3.example"), now)
        stops("www.t3.example")
        answers()
        assertEquals(2, records, "a host more of a tracker that the page had is nothing for the record")
    }

    private fun at(milliseconds: Long) { clock = Instant.fromEpochMilliseconds(milliseconds) }

    /** A clear of the report after that has taken it too. */
    @Test fun theTimeIsThatOfTheStopAndNotOfTheBatchNorOfTheAnswer() {
        commits(a)
        stops("t1.example")
        at(5)
        time.pass(FixedChoices.blockedLoadBatchDelay)
        at(9)
        answers()
        assertEquals(listOf(Triple("t1.example", "www.a.example", 0L)), recorded)
    }

    /** A clear between the two takes the first alone. */
    @Test fun eachTrackerOfABatchHasItsOwnTime() {
        commits(a)
        stops("t1.example")
        at(3)
        stops("t2.example")
        at(6)
        stops("www.t2.example")
        at(9)
        answers()
        assertEquals(listOf(Triple("t1.example", "www.a.example", 0L), Triple("t2.example", "www.a.example", 6L)), recorded, "of one that was stopped twice the last time")
    }

    /** The report is cleared while the page is in the engine's cache, and then the person goes back to it. */
    @Test fun whatWaitedWhenThePageWentKeepsItsTime() {
        commits(a)
        stops("t1.example")
        at(5)
        commits(b)
        answers()
        at(9)
        commits(a)
        answers()
        assertEquals(listOf(Triple("t1.example", "www.a.example", 0L)), recorded)
    }

    /** The one for the record does not ask whether the page is still there. */
    @Test fun whatIsJudgedAfterItsPageWentIsRecordedOnceAndNotShown() {
        commits(a)
        stops("t1.example")
        time.pass(FixedChoices.blockedLoadBatchDelay)
        commits(b)
        answers()
        assertEquals(emptyList<String>(), now)
        assertEquals(listOf(Triple("t1.example", "www.a.example", 0L)), recorded)
        commits(a)
        answers()
        assertEquals(listOf("t1.example"), now)
        assertEquals(1, recorded.size)
    }

    /** An engine's thread has learned whose its load is, and comes to count it only when another navigation has begun. */
    @Test fun aLateWordOfAnOlderNavigationLeavesWhatTheNewerOneHas() {
        val c = "https://c.example/"
        commits(a)
        goesTo(b)
        val late = Thread { stops("t2.example", ofB) }
        synchronized(count) {
            late.start()
            while (late.state != Thread.State.BLOCKED) Thread.onSpinWait()
            goesTo(c)
            stops("t3.example", mapOf("Referer" to c))
        }
        late.join()
        commits(c)
        answers()
        assertEquals(listOf("t3.example"), now)
    }

    @Test fun whatIsNoTrackerSaysNothing() {
        commits(a)
        stops("clean.example")
        answers()
        assertEquals(1, told.size)
    }

    @Test fun aFramesOwnLoadsAreNotThePages() {
        commits(a)
        stops("t1.example", mapOf("Referer" to "https://frame.example/"))
        stops("t2.example", mapOf("Origin" to "null"))
        stops("t3.example", emptyMap())
        answers()
        assertEquals(listOf("t3.example"), now)
    }

    @Test fun aPageHasALimit() {
        commits(a)
        repeat(FixedChoices.blockedLoadsPerPage + 5) { stops("t$it.example") }
        answers()
        assertEquals(FixedChoices.blockedLoadsPerPage, told.last().all.count)
    }

    @Test fun theNextPageBeginsWithNothingAndALateAnswerIsNotItsOwn() {
        commits(a)
        stops("t1.example")
        time.pass(FixedChoices.blockedLoadBatchDelay)
        goesTo(b)
        commits(b)
        answers()
        assertEquals(emptyList<String>(), now)
        assertEquals("b.example", told.last().page.host)
    }

    /** The next page is there, and the lineage has not heard of it yet. */
    @Test fun aLastLoadOfThePageBeforeIsNotCountedForTheNext() {
        commits(a)
        goesTo(b)
        count.committed(b, b)
        stops("t1.example", ofA)
        val _ = lineage.committed(b)
        count.judged(true)
        answers()
        assertEquals(emptyList<String>(), now)
    }

    /** The engine tells of a page after its first loads. */
    @Test fun whatTheNextPageAsksBeforeItIsThereIsItsOwn() {
        commits(a)
        goesTo(b)
        stops("t1.example", ofA)
        stops("t2.example", ofB)
        answers()
        assertEquals(listOf("t1.example"), now)
        commits(b)
        assertEquals(emptyList<String>(), now)
        answers()
        assertEquals(listOf("t2.example"), now)
    }

    @Test fun aNavigationThatComesToNothingGivesBackWhatWasOfThisSite() {
        commits(a)
        goesTo("https://www.a.example/file")
        stops("t1.example")
        lineage.ended()
        answers()
        assertEquals(listOf("t1.example"), now)
        goesTo(b)
        stops("t2.example", ofB)
        lineage.ended()
        answers()
        assertEquals(listOf("t1.example"), now)
    }

    /** A redirect of a form that nobody was told of: the page is of another site than the one that was asked. */
    @Test fun whatWasOfAnotherSiteThanThePageThatCameIsNobodys() {
        commits(a)
        goesTo(b)
        stops("t2.example", ofB)
        commits("https://c.example/")
        answers()
        assertEquals(emptyList<String>(), now)
    }

    @Test fun aPageFromTheCacheGoesOnWhereItWas() {
        commits(a)
        stops("t1.example")
        answers()
        stops("t2.example")
        commits(b)
        commits(a)
        assertEquals(listOf("t1.example"), now)
        answers()
        assertEquals(listOf("t1.example", "t2.example"), now, "what had waited")
        stops("t1.example")
        answers()
        assertEquals(listOf("t1.example", "t2.example"), recorded.map { it.first }, "and nothing twice")
    }

    /** Nobody may ever come back to a page. */
    @Test fun whatWaitsWhenItsPageGoesIsJudgedThen() {
        commits(a)
        stops("t1.example")
        commits(b)
        assertEquals(1, besides.size)
        answers()
        assertEquals(listOf("t1.example"), recorded.map { it.first })
        assertEquals(emptyList<String>(), now)
    }

    /** The new load of the same site takes the place of the one that had begun to ask for things. */
    @Test fun aNavigationThatAnotherOneReplacesGivesBackWhatWasOfThisSite() {
        commits(a)
        goesTo("https://www.a.example/file")
        stops("t1.example")
        goesTo(b)
        commits(b)
        answers()
        assertEquals(listOf("t1.example"), recorded.map { it.first })
    }

    @Test fun aPageThatTheRulesAreAskedAboutWaitsForTheAnswer() {
        commits(a, stays = null)
        stops("t1.example")
        answers()
        assertEquals(0 to 0, recorded.size to told.last().all.count)
        at(5)
        count.judged(true)
        answers()
        assertEquals(listOf("t1.example"), now)
        assertEquals(listOf(Triple("t1.example", "www.a.example", 0L)), recorded)
    }

    /** It may be one that the rules refuse. */
    @Test fun aPageThatGoesBeforeTheAnswerCountsNothing() {
        commits(a, stays = null)
        stops("t1.example")
        commits(b, stays = null)
        stops("t2.example", ofB)
        count.close()
        answers()
        assertEquals(0 to 0, judged.size to recorded.size)
    }

    /** The rules may let it stay by the time it comes back. */
    @Test fun whatWasStoppedOnAPageWhileItWasRefusedNeverCounts() {
        commits(a, stays = null)
        stops("t1.example")
        count.judged(false)
        stops("t2.example")
        commits(b)
        commits(a)
        stops("t3.example")
        answers()
        assertEquals(listOf("t3.example"), now)
        assertEquals(listOf("t3.example"), recorded.map { it.first })
    }

    /** The commit comes to the main thread while an engine's thread has begun the next navigation and not told of it yet. */
    @Test fun aPageThatComesInTheMiddleOfAChangeHasNothingOfTheOlderNavigation() {
        commits(a)
        goesTo(b)
        stops("t2.example", ofB)
        lineage.moved = { count.committed(b, b) }
        goesTo(b)
        lineage.moved = {}
        val _ = lineage.committed(b)
        count.judged(true)
        answers()
        assertEquals(emptyList<String>(), now)
    }

    /** What a busy thread of each kind holds after the end, and whether the page can still be reached from there. */
    private fun leaves(isPrivate: Boolean): Pair<List<() -> Unit>, WeakReference<Any>> {
        val page = Any()
        val held = mutableListOf<() -> Unit>()
        val lineage = PageLineage()
        val count = PageTrackerCount<String>(lineage, isPrivate, time, { held += it }, { held += it }, { loads, _ ->
            judged += loads.size
            loads.map { null }
        }, show = { page.hashCode() }, record = { page.hashCode() })
        count.committed(a, a)
        val _ = lineage.committed(a)
        count.judged(true)
        lineage.pageOf(ofA)?.let { count.stopped(BlockedLoad("https://t1.example/x", "script"), it) }
        held.removeAt(0)()
        time.pass(FixedChoices.blockedLoadBatchDelay)
        lineage.pageOf(ofA)?.let { count.stopped(BlockedLoad("https://t2.example/x", "script"), it) }
        count.close()
        return held to WeakReference(page)
    }

    @Test fun ofAPrivateTabNobodyHoldsAnythingAfterItsEnd() {
        for (isPrivate in listOf(true, false)) {
            val (held, page) = leaves(isPrivate)
            assertEquals(if (isPrivate) 2 else 3, held.size)
            repeat(if (isPrivate) 100 else 3) {
                if (page.get() == null) return@repeat
                System.gc()
                Thread.sleep(10)
            }
            assertEquals(isPrivate, page.get() == null)
            judged.clear()
            held.toList().forEach { it() }
            assertEquals(if (isPrivate) 0 else 2, judged.size)
        }
    }

    /** The thread has taken its work and has not begun with it. */
    @Test fun aPrivateTabThatEndsJustBeforeItsLoadsAreJudgedHasNoneJudged() {
        for (isPrivate in listOf(true, false)) {
            judged.clear()
            val held = mutableListOf<() -> Unit>()
            val lineage = PageLineage()
            val count = PageTrackerCount<String>(lineage, isPrivate, time, { held += it }, { it() }, { loads, _ ->
                judged += loads.size
                loads.map { null }
            }, show = {}, record = {})
            count.committed(a, a)
            val _ = lineage.committed(a)
            count.judged(true)
            lineage.pageOf(ofA)?.let { count.stopped(BlockedLoad("https://t1.example/x", "script"), it) }
            time.pass(FixedChoices.blockedLoadBatchDelay)
            val busy = Thread(held.single())
            synchronized(count) {
                busy.start()
                while (busy.state != Thread.State.BLOCKED) Thread.onSpinWait()
                count.close()
            }
            busy.join()
            assertEquals(if (isPrivate) 0 else 1, judged.size)
        }
    }

    /** Opened all the same it is another load, which counts. */
    @Test fun aRefusedPageCountsNothing() {
        commits(a, stays = null)
        stops("t1.example")
        count.judged(false)
        stops("t2.example")
        answers()
        commits(b)
        answers()
        commits(a, page = "opened anyway")
        assertEquals(0 to 0, recorded.size to told.last().all.count)
        stops("t1.example")
        answers()
        assertEquals(listOf("t1.example"), now)
    }

    /** The rules may be others by the time a page comes back from the engine's cache. */
    @Test fun aPageFromTheCacheIsAskedAboutAgain() {
        commits(a)
        stops("t1.example")
        answers()
        stops("t2.example")
        commits(b)
        commits(a, stays = null)
        assertEquals(emptyList<String>(), now)
        count.judged(false)
        answers()
        assertEquals(emptyList<String>(), now)
        assertEquals(listOf("t1.example"), recorded.map { it.first })
    }

    @Test fun aCountIsOfTheSiteThatAScreenNames() {
        commits(a)
        stops("t1.example")
        answers()
        goesTo(b)
        for (address in listOf("https://www.a.example/other", "https://www.a.example/")) assertEquals(1, told.last().on(PageState(address))?.count)
        for (address in listOf(b, "http://www.a.example/", "https://a.example/", "about:blank", null)) assertEquals(null, told.last().on(PageState(address)))
        val same = PageState("https://www.a.example/other")
        for (state in listOf(same.copy(isOnItsWay = true), same.copy(failure = PageFailure("https://www.a.example/other", LoadFailure.TimedOut, isOverPage = true, number = 1)))) assertEquals(null, told.last().on(state), "they are of the page before")
    }

    @Test fun aPageThatTheEngineLetGoOfBeginsAnew() {
        commits(a)
        stops("t1.example")
        answers()
        commits(b)
        count.gone(a)
        commits(a)
        assertEquals(emptyList<String>(), now)
        commits(a, page = "another load of it")
        assertEquals(emptyList<String>(), now)
    }

    @Test fun onlySoManyPagesAreKept() {
        commits(a)
        stops("t1.example")
        answers()
        repeat(FixedChoices.trackerPagesKept - 1) { commits(b, "page $it") }
        commits(a)
        assertEquals(listOf("t1.example"), now)
        repeat(FixedChoices.trackerPagesKept) { commits(b, "later $it") }
        commits(a)
        assertEquals(emptyList<String>(), now)
    }

    /** The person has closed the tab, and its profile keeps the record. */
    @Test fun afterItsEndNothingIsShownAndTheLastOnesAreRecorded() {
        commits(a)
        stops("t1.example")
        time.pass(FixedChoices.blockedLoadBatchDelay)
        stops("t2.example")
        count.close()
        assertEquals(0, time.waits)
        val before = told.size
        answers()
        assertEquals(before, told.size)
        assertEquals(listOf("t1.example", "t2.example"), recorded.map { it.first })
        stops("t3.example")
        assertEquals(0, time.waits + besides.size)
    }
}
