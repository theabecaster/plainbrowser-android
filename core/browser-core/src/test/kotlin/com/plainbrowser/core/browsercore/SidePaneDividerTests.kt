package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/**
 * The side pane's divider on the model: which rests fit which screen, the lines that close the
 * pane or hand it the whole width, what a release does at each speed, the haptics on the way, and
 * the layout with a width and with the whole width (docs/research/resizable-pane.md).
 */
class SidePaneDividerTests {
    private val statusBar = 24.0
    private val landscape = LayoutRect(x = 0.0, y = statusBar, width = 951.0, height = 669.0 - statusBar)
    private val portrait = LayoutRect(x = 0.0, y = statusBar, width = 669.0, height = 951.0 - statusBar)
    private val fold = LayoutRect(x = 455.5, y = 0.0, width = 40.0, height = 669.0)

    private fun layout(
        area: LayoutRect = landscape, width: SidePaneWidth = SidePaneWidth.Narrow, takesOver: Boolean = false, tabLayout: TabLayout = TabLayout.Above,
        panes: Int = 1, active: Boolean = false
    ): DuoLayout =
        DuoLayout(DuoLayoutInput(
            pageArea = area, isRegularWidth = true, isRegularHeight = true, tabLayout = tabLayout, requestedSidebar = SidebarState.Rail,
            paneCount = panes, tabCount = 3, division = fold, isDivisionActive = active, sidePaneOpen = true,
            sidePaneWidth = width, sidePaneTakesOver = takesOver
        ))

    // MARK: Rests

    @Test fun innerLandscapeRestsAtNarrowAndHalf() {
        val geometry = SidePaneDividerGeometry(span = 0.0..951.0)
        expect(geometry.rests.map { it.width } == listOf(SidePaneWidth.Narrow, SidePaneWidth.Half), "two thirds would leave the page 317 pt")
        expect(geometry.rests.map { it.paneWidth } == listOf(285.0, 476.0))
        expect(geometry.closeLine == 125.0)
        expect(geometry.takeOverLine == 951.0 - 187.5)
    }

    @Test fun innerPortraitRestsAtNarrowOnly() {
        val geometry = SidePaneDividerGeometry(span = 0.0..669.0)
        expect(geometry.rests.map { it.width } == listOf(SidePaneWidth.Narrow), "half would leave the page 334 pt")
        expect(geometry.rests[0].paneWidth == 250.0)
        // Half asked for shows Narrow here, and the request stays for the rotation back.
        expect(geometry.rest(SidePaneWidth.Half).width == SidePaneWidth.Narrow)
        expect(SidePaneDividerGeometry(span = 0.0..951.0).rest(SidePaneWidth.Half).width == SidePaneWidth.Half)
    }

    @Test fun wideIPadWindowsRestAtAllThree() {
        val geometry = SidePaneDividerGeometry(span = 0.0..1366.0)
        expect(geometry.rests.map { it.width } == listOf(SidePaneWidth.Narrow, SidePaneWidth.Half, SidePaneWidth.Wide))
        expect(geometry.rests.map { it.paneWidth } == listOf(410.0, 683.0, 911.0))
        // An 11-inch iPad in portrait: Narrow and Half.
        expect(SidePaneDividerGeometry(span = 0.0..834.0).rests.map { it.width } == listOf(SidePaneWidth.Narrow, SidePaneWidth.Half))
        // The narrowest window the pane shows in (640 pt, a rail beside it): Narrow alone.
        expect(SidePaneDividerGeometry(span = 52.0..640.0).rests.map { it.width } == listOf(SidePaneWidth.Narrow))
    }

    @Test fun restsKeepClearOfEachOther() {
        // 760 pt: half (380) is only 130 pt past narrow (250, since 30% is 228) and leaves 380.
        val geometry = SidePaneDividerGeometry(span = 0.0..760.0)
        expect(geometry.rests.map { it.width } == listOf(SidePaneWidth.Narrow, SidePaneWidth.Half))
        for ((before, after) in geometry.rests.zipWithNext()) {
            expect(after.paneWidth - before.paneWidth >= 64.0)
        }
    }

    // MARK: Layout

    @Test fun theLayoutTakesTheWindowsWidth() {
        val half = layout(width = SidePaneWidth.Half)
        expect(half.sidePaneColumn == LayoutRect(x = 475.0, y = statusBar, width = 476.0, height = landscape.height))
        expect(half.paneFrames[0].width == 475.0)
        expect(half.chromeLane == 0.0..475.0, "the bar stays over the page")
        expect(half.sidePaneDivider != null)
        expect(layout(area = portrait, width = SidePaneWidth.Half).sidePaneColumn?.width == 250.0, "portrait shows Narrow")
    }

    @Test fun takingOverKeepsThePagesFrameOutOfSight() {
        val full = layout(width = SidePaneWidth.Half, takesOver = true)
        expect(full.sidePaneTakesOver)
        expect(full.sidePaneColumn == landscape, "the pane has the pages' whole span")
        expect(full.paneFrames[0].width == 475.0, "the page keeps its frame for coming back: no relayout")
        expect(full.sidePaneDockWidth == 476.0)
        expect(full.chromeLane == 0.0..951.0, "the bar spans the pane")
    }

    @Test fun takingOverBesideARail() {
        val full = layout(takesOver = true, tabLayout = TabLayout.Left)
        expect(full.sidePaneColumn?.minX == 52.0, "the rail stays")
        expect(full.sidePaneColumn?.maxX == 951.0)
    }

    @Test fun aSplitRestsOnTheSplitLine() {
        val split = layout(width = SidePaneWidth.Narrow, panes = 2)
        expect(split.sidePaneCoversSecondPane)
        expect(split.sidePaneDivider?.rests?.size == 1)
        expect(split.sidePaneDivider?.rests?.first()?.paneWidth == split.paneFrames[1].width)
        val full = layout(panes = 2, active = false)
        expect(full.sidePaneDividerTakesOverPossible)
        expect(layout(takesOver = true, panes = 2).sidePaneColumn == landscape)
    }

    @Test fun bookPoseHasNoDivider() {
        val book = layout(width = SidePaneWidth.Half, takesOver = true, active = true)
        expect(book.sidePaneDivider == null, "the fold divides the page from the pane")
        expect(!book.sidePaneTakesOver, "and the pane keeps its side of it")
        expect(book.sidePaneColumn?.minX == fold.maxX)
    }

    // MARK: Releases

    /** A drag from [from] that has gone [by] points, in steps, as a finger moves. */
    private fun drag(from: Double = 285.0, by: Double, span: ClosedFloatingPointRange<Double> = 0.0..951.0): SidePaneDividerDrag {
        val drag = SidePaneDividerDrag(geometry = SidePaneDividerGeometry(span = span), startWidth = from)
        val steps = 20
        for (step in 1..steps) drag.move(travel = by * step / steps)
        return drag
    }

    @Test fun aSlowReleaseSettlesOnTheNearestRest() {
        expect(drag(by = -60.0).outcome(velocity = 0.0) == SidePaneDividerOutcome.Rest(SidePaneWidth.Narrow), "60 pt wider stays Narrow")
        expect(drag(by = -130.0).outcome(velocity = 0.0) == SidePaneDividerOutcome.Rest(SidePaneWidth.Half), "past the middle goes to Half")
        expect(drag(by = 100.0).outcome(velocity = 0.0) == SidePaneDividerOutcome.Rest(SidePaneWidth.Narrow), "185 pt wide springs back")
        // The projection carries a slow push a little further.
        expect(drag(by = -70.0).outcome(velocity = 300.0) == SidePaneDividerOutcome.Rest(SidePaneWidth.Half))
    }

    @Test fun aFlickGoesToTheNextRest() {
        expect(drag(by = -20.0).outcome(velocity = 800.0) == SidePaneDividerOutcome.Rest(SidePaneWidth.Half))
        expect(drag(from = 476.0, by = 20.0).outcome(velocity = -800.0) == SidePaneDividerOutcome.Rest(SidePaneWidth.Narrow))
        // From Half outward fast, but not past the last rest: it stays at the last rest...
        expect(drag(from = 476.0, by = 0.0).outcome(velocity = 800.0) == SidePaneDividerOutcome.Rest(SidePaneWidth.Half))
        // ...and past it, it takes the whole width.
        expect(drag(from = 476.0, by = -30.0).outcome(velocity = 800.0) == SidePaneDividerOutcome.TakeOver)
        // From Narrow toward the edge fast: it closes.
        expect(drag(by = 30.0).outcome(velocity = -800.0) == SidePaneDividerOutcome.Close)
        expect(drag(by = 30.0).outcome(velocity = -550.0) == SidePaneDividerOutcome.Rest(SidePaneWidth.Narrow),
                "a flick under 600 pt/s only goes to a rest")
    }

    @Test fun pastTheLinesLettingGoClosesOrTakesOver() {
        val closing = drag(by = 170.0)
        expect(closing.isCloseArmed)
        expect(closing.outcome(velocity = 0.0) == SidePaneDividerOutcome.Close)
        expect(closing.outcome(velocity = 900.0) == SidePaneDividerOutcome.Close, "armed, a throw back does not undo it: the latch does")
        val taking = drag(by = -600.0)
        expect(taking.isTakeOverArmed)
        expect(taking.outcome(velocity = 0.0) == SidePaneDividerOutcome.TakeOver)
    }

    @Test fun fromTheWholeWidthTheDragGivesThePageBack() {
        val back = drag(from = 951.0, by = 500.0)
        expect(!back.isTakeOverArmed)
        expect(back.outcome(velocity = 0.0) == SidePaneDividerOutcome.Rest(SidePaneWidth.Half))
        val stays = drag(from = 951.0, by = 100.0)
        expect(stays.isTakeOverArmed, "still past the line")
        expect(stays.outcome(velocity = 0.0) == SidePaneDividerOutcome.TakeOver)
    }

    // MARK: Haptics

    @Test fun ticksAtEachRestAndTheThresholdAtEachLine() {
        val drag = SidePaneDividerDrag(geometry = SidePaneDividerGeometry(span = 0.0..951.0), startWidth = 285.0)
        val played = mutableListOf<HapticKind>()
        for (travel in 0 downTo -700 step 5) drag.move(travel = travel.toDouble())?.let { played += it }
        expect(played == listOf(HapticKind.Selection, HapticKind.Threshold), "a tick passing Half, then the take-over line")
        for (travel in -700..0 step 5) drag.move(travel = travel.toDouble())?.let { played += it }
        expect(played == listOf(HapticKind.Selection, HapticKind.Threshold, HapticKind.Selection, HapticKind.Selection),
                "back: the line disarms (a tick), then Half; it stops on Narrow without passing it")
        expect(drag.releaseHaptic(SidePaneDividerOutcome.Rest(SidePaneWidth.Narrow)) == null, "settling on a rest is silent")
    }

    @Test fun aFingerRestingOnARestNeverChatters() {
        val drag = SidePaneDividerDrag(geometry = SidePaneDividerGeometry(span = 0.0..951.0), startWidth = 285.0)
        val played = mutableListOf<HapticKind>()
        // Hover around Half (476): 191 pt of travel, 2 pt either way.
        for (travel in listOf(-189.0, -191.0, -193.0, -190.0, -192.0, -189.0, -193.0)) drag.move(travel = travel)?.let { played += it }
        expect(played.isEmpty())
        drag.move(travel = -200.0)?.let { played += it }
        expect(played == listOf(HapticKind.Selection))
    }

    @Test fun leavingTheStartingRestIsNotPassingIt() {
        val drag = SidePaneDividerDrag(geometry = SidePaneDividerGeometry(span = 0.0..951.0), startWidth = 285.0)
        val played = mutableListOf<HapticKind>()
        for (travel in 0..150 step 5) drag.move(travel = travel.toDouble())?.let { played += it }
        expect(played.isEmpty(), "narrower than Narrow, short of the close line: silent")
        for (travel in 150 downTo -40 step 5) drag.move(travel = travel.toDouble())?.let { played += it }
        expect(played == listOf(HapticKind.Selection), "back over Narrow from the other side: one tick")
    }

    @Test fun aFlickThatClosesWithoutArmingTaps() {
        val flick = drag(by = 30.0)
        expect(flick.releaseHaptic(SidePaneDividerOutcome.Close) == HapticKind.Tap)
        expect(drag(by = 170.0).releaseHaptic(SidePaneDividerOutcome.Close) == null, "the threshold already spoke")
    }

    // MARK: Steps (VoiceOver, keys)

    @Test fun stepsGoThroughTheRestsThenTheWholeWidth() {
        val geometry = SidePaneDividerGeometry(span = 0.0..951.0)
        val wider = SidePaneDividerStep.step(from = SidePaneWidth.Narrow, takesOver = false, wider = true, geometry = geometry)
        expect(wider?.width == SidePaneWidth.Half && !wider.takesOver)
        val full = SidePaneDividerStep.step(from = SidePaneWidth.Half, takesOver = false, wider = true, geometry = geometry)
        expect(full?.width == SidePaneWidth.Half && full.takesOver)
        expect(SidePaneDividerStep.step(from = SidePaneWidth.Half, takesOver = true, wider = true, geometry = geometry) == null)
        val back = SidePaneDividerStep.step(from = SidePaneWidth.Half, takesOver = true, wider = false, geometry = geometry)
        expect(back?.width == SidePaneWidth.Half && !back.takesOver)
        expect(SidePaneDividerStep.step(from = SidePaneWidth.Narrow, takesOver = false, wider = false, geometry = geometry) == null,
                "stepping never closes the pane")
    }
}

/** A divider that can hand the pane the whole width. */
private val DuoLayout.sidePaneDividerTakesOverPossible: Boolean get() = sidePaneDivider != null
