package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.pagesBackstopWait
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PageDecisionsTests {
    private val a = "https://a.example/story"
    private val b = "https://b.example/next"
    private val listed = "https://listed.example/"

    private val time = FakeTime()
    private val asked = mutableListOf<String>()
    private val rules = object : PageRules {
        override var hasAny = true
        var fails = false
        var isAwaited = false
        override fun stops(address: String): Boolean? {
            if (isAwaited) return null
            asked += address
            check(!fails)
            return address == listed
        }
    }
    private val log = mutableListOf<String>()
    private var isCovered = false
    private var isLeaving = false
    private var mayStillCome = false
    private var silenced = 0
    private var allowed = 0
    private val judged = mutableListOf<Boolean?>()
    private val besides = mutableListOf<() -> Unit>()
    private val decisions = PageDecisions(rules, time, { besides += it }, { it() }, object : PageDecisions.Page {
        override fun cover(isOn: Boolean) { isCovered = isOn }
        override fun stopLoading() { log += "stops loading" }
        override fun allowed() { allowed++ }
        override fun judged(stays: Boolean?) { judged += stays }
        override fun sendsNothing() { silenced++ }
        override val isLeaving get() = this@PageDecisionsTests.isLeaving
        override val mayStillCome get() = this@PageDecisionsTests.mayStillCome
        override fun refused(address: String, isThere: Boolean) { log += "refused $address, there $isThere" }
    })

    private fun answer() { while (besides.isNotEmpty()) besides.removeAt(0)() }
    private fun load(address: String) = decisions.load(address) { log += "goes to $address" }

    @Test fun withoutRulesALoadGoesAtOnceAndNothingIsAsked() {
        rules.hasAny = false
        load(listed)
        assertEquals(listOf("goes to $listed"), log)
        assertFalse(decisions.request(listed))
        assertFalse(decisions.link(listed, isRedirect = true))
        decisions.committed("https://else.example/")
        assertFalse(isCovered)
        assertEquals(0, asked.size + besides.size + time.waits)
    }

    /** A late request of the one before, and then its own. */
    @Test fun whatWasRefusedIsRefusedAgain() {
        decisions.moves(listed)
        assertTrue(decisions.request(listed))
        assertTrue(decisions.request(listed))
        assertEquals(listOf(listed), asked)
        load(a)
        answer()
        assertFalse(decisions.request(a))
    }

    @Test fun aLoadThatIsTakenBackDoesNotGo() {
        load(a)
        assertFalse(decisions.link(b, isRedirect = false))
        decisions.takesBack()
        answer()
        assertEquals(emptyList<String>(), log)
        assertEquals("https://b.example/", decisions.lineage.coming?.origin?.address)
    }

    /** A load that waits on the engine's thread is for a page that truly came (`PageLineage.stops`). */
    @Test fun anErrorPageLetsNoLoadGo() {
        for (hasFailed in listOf(true, false)) {
            load(a)
            answer()
            decisions.committed(a)
            load(b)
            answer()
            val stops = decisions.lineage.stops(emptyMap(), { it.host == "b.example" }) { page -> (page.host != "b.example").also { if (!it) decisions.committed(b, hasFailed = hasFailed) } }
            assertEquals(hasFailed, stops)
        }
    }

    /** So a load that waits for it on the engine's thread goes on at once (`PageLineage.stops`). */
    @Test fun noPageIsOnItsWayOnceTheTabIsOverOrItsProcessGone() {
        for (end in listOf<() -> Unit>({ decisions.command() }, { decisions.stop() }, { decisions.close() })) {
            load(b)
            answer()
            assertEquals("https://b.example/", decisions.lineage.coming?.origin?.address)
            end()
            assertNull(decisions.lineage.coming)
        }
        decisions.request(b)
        assertNull(decisions.lineage.coming, "its last request comes late")
    }

    /** A page behind its cover is not told to history before the rules let it stay. */
    @Test fun aPageThatNobodyShowedIsAskedAboutUntilTheAnswer() {
        decisions.committed(a)
        assertTrue(decisions.isAsking)
        answer()
        assertFalse(decisions.isAsking)
        decisions.committed(listed)
        answer()
        assertTrue(decisions.isRefused)
        assertFalse(decisions.isAsking)
        assertEquals(1, allowed)
        assertEquals(listOf("stops loading", "refused $listed, there true"), log)
        assertEquals(listOf(null, true, null, false), judged)
    }

    /** One word for each page at its commit, and the person's own when they wait no longer. */
    @Test fun itIsToldWhetherAPageStays() {
        decisions.committed(a)
        decisions.stop()
        answer()
        assertEquals(listOf(null, true), judged)
        load(b)
        answer()
        decisions.committed(b)
        assertTrue(decisions.request(listed))
        decisions.committed(listed)
        rules.hasAny = false
        decisions.committed(a)
        assertEquals(listOf(null, true, true, false, true), judged)
    }

    @Test fun aLoadWaitsForItsAnswer() {
        load(a)
        assertEquals(emptyList<String>(), log)
        answer()
        load(listed)
        answer()
        assertEquals(listOf("goes to $a", "refused $listed, there false"), log)
    }

    @Test fun theLoadBeforeAStoppedOneIsStoppedToo() {
        mayStillCome = true
        load(listed)
        answer()
        assertEquals(listOf("stops loading", "refused $listed, there false"), log)
    }

    @Test fun ofTwoLoadsTheNewerOneGoes() {
        load(a)
        load(b)
        answer()
        assertEquals(listOf("goes to $b"), log)
    }

    /** The page before may still come or fail in that moment. What the person asked for is not lost with it. */
    @Test fun aWaitingLoadOutlivesTheEndOfTheOneBefore() {
        load(a)
        answer()
        load(b)
        decisions.committed(a)
        decisions.ended()
        answer()
        assertEquals(listOf("goes to $a", "goes to $b"), log)
        assertFalse(isCovered)
    }

    @Test fun aCommandTakesAWaitingLoadBack() {
        for (command in listOf<() -> Unit>({ decisions.command() }, { decisions.stop() }, { decisions.close() })) {
            load(a)
            command()
            answer()
        }
        assertEquals(emptyList<String>(), log)
    }

    @Test fun aLinkAndARedirectAreAskedOnTheSpot() {
        assertFalse(decisions.link(a, isRedirect = false))
        assertTrue(decisions.link(listed, isRedirect = true))
        assertEquals(listOf("refused $listed, there false"), log)
    }

    /** Its empty answer is a page of the history: nothing of it is told before it is there. */
    @Test fun aRefusedRequestIsOverWithItsEmptyPage() {
        assertTrue(decisions.request(listed))
        assertEquals(emptyList<String>(), log)
        assertEquals(1, silenced, "the form went to nobody")
        decisions.committed(listed)
        assertEquals(listOf("stops loading", "refused $listed, there true"), log)
        assertTrue(isCovered && decisions.isRefused)
        decisions.committed(a)
        answer()
        assertFalse(isCovered)
        assertFalse(decisions.isRefused)
    }

    @Test fun whatWasAskedOnTheWayIsNotAskedAtTheCommit() {
        load(a)
        answer()
        assertFalse(decisions.request(a))
        decisions.committed(a)
        assertEquals(listOf(a), asked)
        assertFalse(isCovered)
    }

    /** The older load ends in the moment in which the app has asked for the next one and the engine has not begun with it. */
    @Test fun theEndOfAnOlderLoadLeavesTheNewerOnesRecord() {
        load(a)
        answer()
        isLeaving = true
        decisions.ended()
        assertFalse(decisions.request(a))
        assertEquals(listOf(a), asked)
        isLeaving = false
        decisions.ended()
        decisions.request(a)
        assertEquals(listOf(a, a), asked, "its own end ends its record")
    }

    /** A form that its server sent on, with 307 or 308. */
    @Test fun aHopThatNobodyShowedIsAskedUnderACover() {
        decisions.request(a)
        decisions.committed(listed)
        assertTrue(isCovered)
        answer()
        assertEquals(listOf("stops loading", "refused $listed, there true"), log)
        time.pass(FixedChoices.pagesBackstopWait)
        assertTrue(isCovered, "the end of the wait lifts no cover of a refused page")
        decisions.stop()
        assertTrue(isCovered)

        decisions.request(a)
        decisions.committed(b)
        assertTrue(isCovered)
        answer()
        assertFalse(isCovered)
    }

    /** Back that shows a page at once must not lay a cover over it. */
    @Test fun aPageThatWasKeptShowsAtOnceAndIsAskedAllTheSame() {
        decisions.committed(a, isHistory = true)
        assertFalse(isCovered)
        answer()
        assertEquals(listOf(a), asked)
        decisions.committed(listed, isHistory = true)
        assertFalse(isCovered)
        answer()
        assertTrue(isCovered)
    }

    @Test fun theCoverWaitsNoLongerThanItMayAndALateAnswerCounts() {
        decisions.request(a)
        decisions.committed(listed)
        time.pass(FixedChoices.pagesBackstopWait)
        assertFalse(isCovered)
        assertEquals(1, allowed, "the page says that it may be seen")
        answer()
        assertTrue(isCovered)
        assertEquals(2, log.size)
        assertEquals(1, allowed)
    }

    @Test fun aStopShowsThePageThatIsStillAskedAbout() {
        decisions.request(a)
        decisions.committed(b)
        assertTrue(isCovered)
        decisions.stop()
        assertFalse(isCovered)
        assertEquals(1, allowed, "and the page says so")
    }

    @Test fun aNewPageAStopAndAClosedTabDropTheQuestion() {
        for (end in listOf<() -> Unit>({ load(b); answer(); decisions.committed(b) }, { decisions.stop() }, { decisions.close() })) {
            decisions.request(a)
            decisions.committed(listed)
            val question = besides.removeAt(0)
            end()
            log.clear()
            question()
            assertEquals(emptyList<String>(), log)
            time.pass(FixedChoices.pagesBackstopWait)
            assertEquals(0, time.waits)
        }
    }

    /** A page that nobody could ask about in time is refused when the person has gone on already, as by Back. */
    private fun refusedWhileLeaving() {
        log.clear()
        isLeaving = false
        decisions.request(a)
        decisions.committed(listed)
        decisions.command()
        isLeaving = true
        answer()
        assertTrue(isCovered && decisions.isRefused, "it is refused all the same")
        assertEquals(emptyList<String>(), log, "the newer navigation goes on")
    }

    @Test fun aRefusalOfThePageBeforeLeavesTheNewerNavigationAlone() {
        refusedWhileLeaving()
        isLeaving = false
        decisions.committed(b, isHistory = true)
        answer()
        decisions.ended()
        assertFalse(isCovered)
        assertEquals(emptyList<String>(), log)
    }

    /** The engine's error page took its place, and nobody has heard of that so far. */
    @Test fun aRefusalOfAPageThatHasGoneIsForNobody() {
        for (isLate in listOf(false, true)) {
            decisions.committed(listed)
            isLeaving = true
            if (!isLate) answer()
            decisions.pageHasGone()
            answer()
            isLeaving = false
            assertFalse(decisions.isRefused)
            decisions.stop()
            decisions.ended()
            assertFalse(isCovered)
            assertEquals(emptyList<String>(), log)
        }
    }

    @Test fun itIsToldWhenTheNewerNavigationComesToNothing() {
        refusedWhileLeaving()
        decisions.ended()
        assertEquals(emptyList<String>(), log, "still another one is on its way")
        isLeaving = false
        repeat(2) { decisions.ended() }
        assertEquals(listOf("stops loading", "refused $listed, there true"), log)

        refusedWhileLeaving()
        decisions.stop()
        assertEquals(listOf("refused $listed, there true"), log)
        assertTrue(isCovered)
    }

    /** The engine asks about a form, and before the answer the person wants the same address. */
    @Test fun anOlderAnswerOfTheEnginesThreadIsNotTheNewerLoads() {
        val slow = object : PageRules {
            override val hasAny = true
            var meanwhile = {}
            override fun stops(address: String) = true.also { meanwhile() }
        }
        val pages = mutableListOf<String>()
        val decisions = PageDecisions(slow, time, {}, { it() }, object : PageDecisions.Page {
            override fun cover(isOn: Boolean) = Unit
            override fun stopLoading() = Unit
            override fun sendsNothing() { pages += "sends nothing" }
            override val isLeaving = false
            override fun refused(address: String, isThere: Boolean) { pages += address }
        })
        slow.meanwhile = { decisions.command(); decisions.lineage.began(listed) }
        assertTrue(decisions.request(listed))
        decisions.committed(listed)
        assertEquals(emptyList<String>(), pages)
    }

    /** On the main thread, while the rules are read: that is no answer, and whoever comes next asks. */
    @Test fun anAddressNobodyCouldAnswerForIsAskedAboutAgain() {
        rules.isAwaited = true
        assertFalse(decisions.link(listed, isRedirect = false))
        rules.isAwaited = false
        assertTrue(decisions.request(listed), "its first request is refused")
        decisions.committed(listed)
        assertTrue(decisions.isRefused)
        rules.isAwaited = true
        assertFalse(decisions.link(a, isRedirect = false))
        assertFalse(decisions.link(listed, isRedirect = true))
        rules.isAwaited = false
        decisions.committed(listed)
        assertTrue(decisions.isAsking, "a redirect has no request of its own, so its page is asked about")
        answer()
        assertTrue(decisions.isRefused)
        assertEquals(listOf(listed, listed), asked)
    }

    @Test fun rulesThatFailStopNothing() {
        rules.fails = true
        load(listed)
        answer()
        assertFalse(decisions.link(listed, isRedirect = false))
        assertEquals(listOf("goes to $listed"), log)
    }
}
