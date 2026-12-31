package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.LaunchHoldRules.Reason
import com.plainbrowser.core.browsercore.LaunchHoldRules.Step
import com.plainbrowser.core.browsercore.LaunchSaveRules.Choice
import com.plainbrowser.core.browsercore.LaunchSaveRules.choose
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/** docs/state-rules.md, "Launch and return". */
class LaunchRulesTests {
    private val now = TestClock().now

    private fun hint(awayFor: Duration) = LaunchHint(newID(), newID(), url = "https://example.com", leftAt = now - awayFor)

    @Test fun noTabOpensToSearch() = assertEquals(OpeningScreen.Search, LaunchRules.opening(null, now))

    @Test fun shortAbsenceOpensTheLastTab() {
        assertEquals(OpeningScreen.LastTab, LaunchRules.opening(hint(0.seconds), now))
        assertEquals(OpeningScreen.LastTab, LaunchRules.opening(hint(4.hours - 1.seconds), now))
    }

    @Test fun longAbsenceOpensSearchOverTheLastTab() {
        assertEquals(OpeningScreen.SearchOverLastTab, LaunchRules.opening(hint(4.hours), now))
        assertEquals(OpeningScreen.SearchOverLastTab, LaunchRules.opening(hint(9.days), now))
    }

    @Test fun clockGoingBackwardsIsAShortAbsence() =
        assertEquals(OpeningScreen.LastTab, LaunchRules.opening(hint(-1.hours), now))

    @Test fun returnAfterAShortAbsenceChangesNothing() =
        assertEquals(null, LaunchRules.onReturn(now - 10.minutes, now, showsPage = true, isOccupied = false))

    @Test fun returnAfterALongAbsence() {
        val leftAt = now - 5.hours
        assertEquals(OpeningScreen.SearchOverLastTab, LaunchRules.onReturn(leftAt, now, showsPage = true, isOccupied = false))
        assertEquals(OpeningScreen.Search, LaunchRules.onReturn(leftAt, now, showsPage = false, isOccupied = false))
        // The gallery, a sheet, the open field or a busy page: left alone.
        assertEquals(null, LaunchRules.onReturn(leftAt, now, showsPage = true, isOccupied = true))
    }

    /** Android's own: the names the trace sections carry are the iPhone's. */
    @Test fun theNamesAreTheIPhones() =
        assertEquals(listOf("search", "lastTab", "searchOverLastTab"), OpeningScreen.entries.map { it.label })
}

/**
 * New Tab always adds a tab and the tab stays (docs/state-rules.md, principle 7); only the window's untouched fallback on screen is
 * taken instead (principle 1).
 */
class NewTabRuleTests {
    @ParameterizedTest @ValueSource(booleans = [false, true])
    fun newTabAddsATabOverAnyTabButTheFallback(isPrivate: Boolean) =
        // A page, an empty tab the user made, or nothing on screen: null.
        assertEquals(NewTabRule.AddTab, NewTabRule.newTab(isPrivate, fallbackOnScreenIsPrivate = null))

    @ParameterizedTest @ValueSource(booleans = [false, true])
    fun newTabOverItsModesFallbackTakesItInsteadOfAddingAnother(isPrivate: Boolean) =
        assertEquals(NewTabRule.TakeFallback, NewTabRule.newTab(isPrivate, fallbackOnScreenIsPrivate = isPrivate))

    @ParameterizedTest @ValueSource(booleans = [false, true])
    fun newTabOverTheOtherModesFallbackAddsItsTabAndLetsTheFallbackGo(isPrivate: Boolean) =
        assertEquals(NewTabRule.AddTabAndDropFallback, NewTabRule.newTab(isPrivate, fallbackOnScreenIsPrivate = !isPrivate))
}

/** A picture is taken only of a page that has painted (fix-relaunch-white): rounds that left during a slow load saved a white picture. */
class LaunchSaveRulesTests {
    @Test fun aPaintedPageIsPictured() {
        assertEquals(Choice.Snapshot, choose(shows = true, painted = true, holdUp = false, sameAsRemembered = true))
        assertEquals(Choice.Snapshot, choose(shows = true, painted = true, holdUp = false, sameAsRemembered = false))
    }

    @Test fun whileThePictureHoldsItStays() {
        // Eased or not, the hold is up: the remembered picture, never the pale one or a snapshot.
        assertEquals(Choice.Keep, choose(shows = true, painted = false, holdUp = true, sameAsRemembered = true))
        assertEquals(Choice.Keep, choose(shows = true, painted = true, holdUp = true, sameAsRemembered = true))
    }

    /** b93 round 2: left after the picture went but before the page painted. */
    @Test fun unpaintedWithNoHoldKeepsTheLastGoodPicture() =
        assertEquals(Choice.Keep, choose(shows = true, painted = false, holdUp = false, sameAsRemembered = true))

    @Test fun anotherAddressUnpaintedRemembersNoPicture() {
        assertEquals(Choice.HintOnly, choose(shows = true, painted = false, holdUp = false, sameAsRemembered = false))
        assertEquals(Choice.HintOnly, choose(shows = true, painted = false, holdUp = true, sameAsRemembered = false))
    }

    @Test fun privateSplitOrNoPageRemembersNothing() {
        assertEquals(Choice.Clear, choose(shows = false, painted = true, holdUp = false, sameAsRemembered = true))
        assertEquals(Choice.Clear, choose(shows = false, painted = false, holdUp = true, sameAsRemembered = false))
    }
}

/** The remembered page's picture never gives way to a blank page (fix-relaunch-white): before, it went after 3 s whatever was under it. */
class LaunchHoldRulesTests {
    private fun step(
        held: Duration, restoredFor: Duration?, hasBegun: Boolean = false, isLoading: Boolean = false, hasPainted: Boolean = false,
        failed: Boolean = false, stopped: Boolean = false, askedFor: Duration? = null, loadEndedFor: Duration? = null,
    ) = LaunchHoldRules.step(
        LaunchHoldRules.State(held, restoredFor, hasBegun, isLoading, hasPainted, failed, stopped, askedFor, loadEndedFor))

    @Test fun pastThreeSecondsWithNothingPaintedItHolds() {
        // b91's relaunch: 3 s up, the session back, the load not begun yet (the pill said Reload).
        assertEquals(Step.Hold, step(3200.milliseconds, 500.milliseconds))
        // A page that answers after 5 s: still coming.
        assertEquals(Step.Hold, step(6.seconds, 5.seconds, hasBegun = true, isLoading = true))
        // A running load has no limit: at 40 s it is still coming.
        assertEquals(Step.Hold, step(40.seconds, 39.seconds, hasBegun = true, isLoading = true))
        // A live page between its loads (finished, not painted yet): its finish's paint ends it.
        assertEquals(Step.Hold, step(4.seconds, 3.seconds, hasBegun = true))
        // The session slow to come back.
        assertEquals(Step.Hold, step(8.seconds, null))
    }

    @Test fun aLoadThatNeverBeginsIsStartedThenGivenUp() {
        val start = FixedChoices.launchHoldStartAfter
        val limit = FixedChoices.launchHoldNeverStarted
        assertEquals(Step.Hold, step(1.seconds, start - 100.milliseconds))
        assertEquals(Step.StartLoad, step(3.seconds, start))
        // Asked: it waits for the start, then the error state with Reload.
        assertEquals(Step.Hold, step(4.seconds, start + 1.seconds, askedFor = 1.seconds))
        assertEquals(Step.Drop(Reason.NeverStarted), step(14.seconds, start + limit, askedFor = limit))
        // Asked, and it began: no limit any more.
        assertEquals(Step.Hold, step(40.seconds, 39.seconds, hasBegun = true, isLoading = true, askedFor = 37.seconds))
        // A session that never comes back.
        assertEquals(Step.Drop(Reason.NeverStarted), step(limit, null))
    }

    @Test fun itLeavesOnPaintOrFailure() {
        assertEquals(
            Step.Drop(Reason.Painted), step(400.milliseconds, 100.milliseconds, hasBegun = true, isLoading = true, hasPainted = true))
        assertEquals(Step.Drop(Reason.Failed), step(70.seconds, 69.seconds, hasBegun = true, failed = true))
        // Stopped before it painted: the picture stays (eased) with Reload in the bar.
        val stopped = LaunchHoldRules.State(2.seconds, 1.seconds, hasBegun = true, isLoading = false, hasPainted = false, stopped = true)
        assertEquals(Step.Hold, LaunchHoldRules.step(stopped))
        expect(LaunchHoldRules.isEased(stopped))
    }

    @Test fun itEasesBackAfterTheFirstMoments() {
        fun at(held: Duration) = LaunchHoldRules.State(held, Duration.ZERO, hasBegun = true, isLoading = true, hasPainted = false)
        expect(!LaunchHoldRules.isEased(at(2900.milliseconds)))
        expect(LaunchHoldRules.isEased(at(3.seconds)))
        expect(LaunchHoldRules.isEased(at(40.seconds)))
    }

    /**
     * A load that ended with no paint seen lets the picture go (2026-12-17: the probe missed a page that had drawn, and the picture,
     * taking every touch, froze it for good).
     */
    @Test fun aLoadThatEndedWithNoPaintSeenLetsGo() {
        val after = FixedChoices.launchHoldAfterLoad
        fun ended(ago: Duration?, loading: Boolean = false, stopped: Boolean = false) =
            step(30.seconds, 29.seconds, hasBegun = true, isLoading = loading, stopped = stopped, loadEndedFor = ago)
        assertEquals(Step.Hold, ended(after - 100.milliseconds))
        assertEquals(Step.Drop(Reason.Loaded), ended(after))
        assertEquals(Step.Drop(Reason.Loaded), ended(60.seconds))
        // Still loading: the load ends it (its paint, its failure), not this.
        assertEquals(Step.Hold, ended(null, loading = true))
        // Stopped by the person: the picture stays, eased, with Reload (a touch ends it).
        assertEquals(Step.Hold, ended(60.seconds, stopped = true))
        // Painted or failed come first.
        assertEquals(
            Step.Drop(Reason.Painted), step(30.seconds, 29.seconds, hasBegun = true, hasPainted = true, loadEndedFor = 60.seconds))
    }
}
