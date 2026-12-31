package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.PagePopups.Outcome
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Pop-ups that a page opens without a tap (Swift: `PagePopupsTests`): what happens to each, and when the notice says so. */
class PagePopupsTests {
    private val now = 5.hours

    private fun PagePopups.held(at: kotlin.time.Duration = now) = refused(siteAllows = false, now = at)

    @Test fun theFirstHeldBackIsToldAndTheRestAreCountedQuietly() {
        val page = PagePopups()
        assertEquals(Outcome.Tell(1), page.held())
        page.didTell()
        assertEquals(Outcome.Hold(2), page.held())
        assertEquals(Outcome.Hold(3), page.held())
        assertEquals(3, page.held)
        assertEquals(0, page.opened)
    }

    @Test fun aNoticeThatCouldNotShowIsAskedForAgain() {
        val page = PagePopups()
        assertEquals(Outcome.Tell(1), page.held())
        // Not shown, because another tab was on screen: the next one asks again.
        assertEquals(Outcome.Tell(2), page.held())
    }

    @Test fun theNoticeComesBackOnlyAfterATapOnThePage() {
        val page = PagePopups()
        page.userTapped(now)
        page.held()
        page.didTell()
        assertEquals(Outcome.Hold(2), page.held())
        page.userTapped(now)
        assertEquals(Outcome.Tell(3), page.held())
        page.didTell()
        assertEquals(Outcome.Hold(4), page.held())
    }

    @Test fun aTapLongAgoOrATimerNeverBringsTheNoticeBack() {
        val page = PagePopups()
        page.held()
        page.didTell()
        page.userTapped(now)
        val later = now + FixedChoices.popupRetellAfterTap + 1.seconds
        assertEquals(Outcome.Hold(2), page.held(later), "too long after the tap")
        assertEquals(Outcome.Hold(3), page.held(later))
    }

    @Test fun anAllowedSiteOpensUpToTheCapThenIsHeldBack() {
        val page = PagePopups()
        repeat(3) { assertEquals(Outcome.Open, page.refused(siteAllows = true, now = now)) }
        assertEquals(Outcome.Tell(1), page.refused(siteAllows = true, now = now))
        assertEquals(3, page.opened)
    }

    @Test fun aRunawayPageIsDroppedPastTheCount() {
        val page = PagePopups()
        page.didTell()
        repeat(100) { assertEquals(Outcome.Hold(it + 1), page.held()) }
        assertEquals(Outcome.Drop, page.held())
        assertEquals(100, page.held)
    }

    @Test fun theNoticeSaysHowManyInPlainWords() {
        assertEquals("Pop-up blocked", english(PagePopups.notice(1)))
        assertEquals("3 pop-ups blocked", english(PagePopups.notice(3)))
    }

    @Test fun siteSettingsShowsPopupsOnlyWhenTheSiteTriedOrIsAllowed() {
        expect(!PagePopups.showsSiteSetting(isAllowed = false, heldOnPage = 0))
        expect(PagePopups.showsSiteSetting(isAllowed = false, heldOnPage = 1))
        expect(PagePopups.showsSiteSetting(isAllowed = true, heldOnPage = 0))
    }

    @Test fun theCapsStaySmall() {
        // A sign-in or a payment needs one; no allow buys a stream of tabs.
        expect(FixedChoices.popupsOpenedPerPage in 1..5)
        expect(FixedChoices.popupsNeedATap)
    }

    // Android's own

    /** The last moment after a tap still counts. */
    @Test fun aTapCountsForFiveSeconds() {
        for ((wait, outcome) in listOf(5.seconds to Outcome.Tell(2), 5.seconds + 1.milliseconds to Outcome.Hold(2))) {
            val page = PagePopups()
            page.held()
            page.didTell()
            page.userTapped(now)
            assertEquals(outcome, page.held(now + wait), "$wait")
        }
    }
}
