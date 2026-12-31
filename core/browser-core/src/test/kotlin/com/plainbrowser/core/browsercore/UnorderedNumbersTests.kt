package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/**
 * A page or a window without a size gives numbers that are none. The iPhone's guards say what has to hold (`offset < bottom`), so such a number stops
 * there, and its `max` and `min` keep the other number where that one comes first. The answers are those of the Swift lines, worked out by hand.
 */
class UnorderedNumbersTests {
    private val nan = Double.NaN

    @Test fun theLargerAndTheSmallerAreSwifts() {
        expect(swiftMax(0.0, nan) == 0.0 && swiftMax(nan, 0.0).isNaN() && swiftMin(1.0, nan) == 1.0 && swiftMin(nan, 1.0).isNaN())
        expect(swiftMax(1.0, 2.0) == 2.0 && swiftMax(2.0, 1.0) == 2.0 && swiftMin(1.0, 2.0) == 1.0 && swiftMin(2.0, 1.0) == 1.0)
    }

    /** `phoneBarPill`: neither the center nor the glass moves before the bar has its sizes. */
    @Test fun theSmallPillWaitsForItsSizes() {
        fun centring(scale: Double = 0.75, rest: Double = 226.0, row: Double = 370.0) =
            ChromeGeometry.phoneBarCentring(widening = 1.0, scale = scale, restWidth = rest, rowWidth = row, restMidX = 179.0, rowMidX = 201.0)
        fun outset(scale: Double = 0.75, rest: Double = 226.0, row: Double = 370.0) =
            ChromeGeometry.phoneBarOutset(widening = 1.0, scale = scale, restWidth = rest, rowWidth = row)
        expect(centring() == 22.0 && outset() > 0)
        for (none in listOf(0.0, -1.0, nan)) {
            expect(centring(scale = none) == 0.0 && centring(rest = none) == 0.0 && centring(row = none) == 0.0, "$none")
            expect(outset(scale = none) == 0.0 && outset(rest = none) == 0.0 && outset(row = none) == 0.0, "$none")
        }
    }

    @Test fun aPageWithoutABottomDoesNotMoveTheBar() {
        val collapse = ChromeCollapse()
        collapse.scrolled(10.0, top = 0.0, bottom = nan)
        expect(collapse.scrolled(38.0, top = 0.0, bottom = nan) == ChromeCollapse.Step.None && collapse.progress == 0.0)
    }

    /** After an offset that is none, nothing is known of the way: near the end the bar stays, and a coast forgets how far it was. */
    @Test fun anOffsetThatIsNone() {
        val near = ChromeCollapse()
        near.scrolled(nan, top = 0.0, bottom = 6000.0, pageEnd = 5000.0)
        expect(near.scrolled(4990.0, top = 0.0, bottom = 6000.0, pageEnd = 5000.0) == ChromeCollapse.Step.None && near.progress == 0.0)
        val coasting = ChromeCollapse()
        coasting.settle(1.0)
        for (offset in listOf(10.0, 40.0)) coasting.scrolled(offset, top = 0.0, bottom = 5000.0, tracking = false)
        expect(coasting.downTravel == 30.0)
        for (offset in listOf(nan, 60.0)) coasting.scrolled(offset, top = 0.0, bottom = 5000.0, tracking = false)
        expect(coasting.downTravel == 0.0)
    }

    @Test fun thePagesInsetsOfAPageWithoutAPlace() {
        val phone = ChromeGeometry(viewHeight = 800.0, safeBottom = 34.0, hasButtonBar = true)
        expect(phone.collapsedInset(nan) == 0.0 && phone.hiddenInset(nan) == 0.0)
        expect(ChromeGeometry.barAlpha(nan) == 0.0 && ChromeGeometry.phoneBarCapsulesAlpha(nan) == 0.0)
    }

    @Test fun aTabRowWithoutAHeight() {
        val bar = TopChromeGeometry(width = 951.0, safeTop = 24.0, stripHeight = nan)
        expect(bar.expandedBottom == 74.0, "as without a row")
        expect(bar.stripGrowth(from = 1.0, to = 0.0) == 0.0 && bar.stripTranslation(reading = 1.0, strip = 1.0) == 0.0)
        expect(bar.strip(forBandBottom = 60.0, reading = 0.5) == 0.5 && bar.stripReveal(offset = 0.0) == 1.0)
        expect(bar.stripVisibleFraction(reading = 1.0, strip = 1.0) == 1.0)
        val whole = TopChromeGeometry(width = 951.0, safeTop = 24.0, stripHeight = 34.0)
        expect(whole.bandGrowth(from = nan, to = 0.0) == 0.0)
        for (screen in listOf(LayoutSize(nan, 800.0), LayoutSize(951.0, nan))) expect(whole.chromeShare(screen, collapsed = true) == 0.0, "$screen")
        expect(TopChromeGeometry.pushedOffset(100.0, start = 10.0, growth = nan) == 100.0)
        expect(TopChromeGeometry.pushedOffset(nan, start = 10.0, growth = 20.0).isNaN())
    }

    @Test fun aCornerWithoutASize() {
        fun corner(width: Double = 951.0, adaptedTop: Double = 24.0) =
            StatusCorner.rect(width, 81.0, safeLeft = 0.0, safeRight = 0.0, adaptedTop = adaptedTop, adaptedLeft = 0.0, adaptedRight = 123.0)
        expect(corner() != null && corner(width = nan) == null && corner(adaptedTop = nan) == null)
        expect(StatusCorner.assumedRegion(nan, safeTop = 81.0) == null && StatusCorner.assumedRegion(951.0, safeTop = nan) == null)
        val occlusion = LayoutRect(820.0, 0.0, 131.0, 81.0)
        fun region(frame: LayoutRect, safeTop: Double = 81.0) = StatusCorner.statusRegion(listOf(StatusCorner.Region(frame)), 951.0, safeTop)
        expect(region(occlusion) != null)
        expect(region(occlusion.copy(height = nan)) == null && region(occlusion.copy(y = nan)) == null && region(occlusion, safeTop = nan) == null)
    }

    @Test fun theSidePaneWithoutAWidth() {
        val bar = TopChromeGeometry(width = 951.0, safeTop = 81.0, corner = LayoutRect(828.0, 24.0, 100.0, 45.0), stripHeight = 0.0)
        val pane = LayoutRect(600.0, 0.0, 351.0, 800.0)
        fun placed(shown: LayoutRect, header: Double = 100.0) =
            SidePaneHeaderPlacement.make(bar, shown, barOverColumn = false, rightToLeft = false, headerWidth = header).arrangement
        expect(placed(pane) == SidePaneHeaderPlacement.Arrangement.StatusLine)
        expect(placed(pane, header = nan) == SidePaneHeaderPlacement.Arrangement.UnderStatusItems)
        expect(placed(pane.copy(width = nan)) == SidePaneHeaderPlacement.Arrangement.BarRow)
        expect(SidePaneDividerGeometry(0.0..1000.0).paneWidth(dividerX = nan) == 0.0)
        expect(SidebarDrag(SidebarState.Expanded).trackedWidth(nan) == 0.0)
        expect(DuoLayout.lane(0.0..100.0, avoiding = nan..nan) == 0.0..100.0)
    }

    @Test fun aSwipeWithoutASpeed() {
        expect(PostViewerSwipe.progress(translation = 100.0, height = nan) == 0.0)
        expect(PostViewerSwipe.closes(progress = 0.9, velocity = nan) && !PostViewerSwipe.closes(progress = 0.0, velocity = nan))
        expect(FramelessDip.share(nan) == 0.0)
        val push = FramelessPush(from = 0.5, to = 2.0, length = nan)
        expect(push.length == 1.0 && push.place(nan) == 0.5)
    }

    /** A finger that is nowhere is still a finger: the row does not latch under it. */
    @Test fun aTabRowUnderAFingerThatIsNowhere() {
        val tuck = StripTuck()
        tuck.follow(nan)
        expect(tuck.update(collapse = 1.0, reveal = 0.0) == 1.0 && !tuck.isLatched && tuck.fingerStrip != null)
        val carried = StripTuck()
        carried.releaseCarry = nan
        expect(carried.update(collapse = 0.5, reveal = 0.0) == 0.5)
    }
}
