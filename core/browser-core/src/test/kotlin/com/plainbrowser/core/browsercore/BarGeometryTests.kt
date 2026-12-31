package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/** Numbers of the two bars and the side pane's divider that the iPhone's tests leave open, on Android's windows. */
class BarGeometryTests {
    /** A tablet with a status bar of 24 across the width: the row is 26 to 70, the tabs 74 to 108. */
    private val tablet = TopChromeGeometry(width = 1200.0, safeTop = 24.0, stripHeight = 34.0)

    @Test fun thePillStopsGrowingInAWideWindow() {
        val row = tablet.rowFrames(0.0..1200.0, leadingCapsule = 100.0, trailingCapsule = 100.0)
        expect(row.pill == LayoutRect(320.0, 26.0, 560.0, 44.0), "${row.pill}")
        expect(row.leadingCapsule.x == 12.0 && row.trailingCapsule.maxX == 1188.0)
    }

    /** The tab row is never further out than the bar over it. */
    @Test fun theTabRowGoesWithTheBand() {
        expect(tablet.expandedBandBottom == 112.0 && tablet.rowBandBottom == 74.0 && tablet.collapsedBandBottom == 54.0)
        expect(tablet.bandTranslation(reading = 0.0, strip = 1.0) == -38.0)
        for (strip in listOf(0.0, 0.5, 1.0)) expect(tablet.bandTranslation(reading = 1.0, strip = strip) == -58.0, "$strip")
        expect(tablet.bandTranslation(reading = 0.5, strip = 0.0) == -29.0)
    }

    /** A hidden bar's strip takes the edge that the system keeps for its own gestures, where that is the widest. */
    @Test fun theStripOfAHiddenBar() {
        fun top(safeBottom: Double, edge: Double) =
            ChromeGeometry(viewHeight = 800.0, safeBottom = safeBottom, hasButtonBar = true, framelessEdge = edge).hiddenTop
        expect(top(safeBottom = 0.0, edge = 0.0) == 784.0 && top(safeBottom = 0.0, edge = 24.0) == 776.0)
        expect(top(safeBottom = 34.0, edge = 24.0) == 766.0 && top(safeBottom = 24.0, edge = 40.0) == 760.0)
    }

    /** A page that ends above the bar still has two different insets, so the engine hears of each change. */
    @Test fun thePagesInsetIsAlwaysLargerUnderTheWholeBar() {
        val phone = ChromeGeometry(viewHeight = 800.0, safeBottom = 34.0, hasButtonBar = false)
        expect(phone.collapsedInset(pageBottom = 700.0) == 0.0 && phone.expandedInset(pageBottom = 700.0) == 1.0)
        expect(phone.expandedInset(pageBottom = 800.0) == 82.0)
    }

    /** Once the finger is off, a page that coasts on leaves a bar that is out where it is. */
    @Test fun aCoastDoesNotMoveTheBar() {
        val collapse = ChromeCollapse()
        for (offset in listOf(100.0, 130.0, 160.0)) {
            expect(collapse.scrolled(offset, top = 0.0, bottom = 5000.0, tracking = false) == ChromeCollapse.Step.None && collapse.progress == 0.0)
        }
    }

    /** 1000 wide the pane rests at 300 and 500. */
    @Test fun oneFrameOverARestAndALineSaysTheLine() {
        val divider = SidePaneDividerGeometry(0.0..1000.0)
        expect(divider.rests.map { it.paneWidth } == listOf(300.0, 500.0))
        expect(SidePaneDividerDrag(divider, startWidth = 300.0).move(-700.0) == HapticKind.Threshold)
        expect(SidePaneDividerDrag(divider, startWidth = 500.0).move(500.0) == HapticKind.Threshold)
        expect(SidePaneDividerDrag(divider, startWidth = 300.0).move(-300.0) == HapticKind.Selection, "a rest alone ticks")
    }

    /** A flick goes to the next rest where the throw alone would fall back: 300 and 0.18 s at 500 are 390, and the middle is 400. */
    @Test fun aFlickReachesTheNextRest() {
        val drag = SidePaneDividerDrag(SidePaneDividerGeometry(0.0..1000.0), startWidth = 300.0)
        expect(drag.outcome(velocity = 500.0) == SidePaneDividerOutcome.Rest(SidePaneWidth.Half))
        expect(drag.outcome(velocity = 499.0) == SidePaneDividerOutcome.Rest(SidePaneWidth.Narrow))
    }
}
