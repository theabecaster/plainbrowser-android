package com.plainbrowser.core.browsercore

import kotlin.math.abs
import org.junit.jupiter.api.Test

class ChromeGeometryTests {
    // iPhone 17: 874 pt tall, 34 pt home indicator.
    private val phone = ChromeGeometry(viewHeight = 874.0, safeBottom = 34.0, hasButtonBar = true)
    // iPhone SE: no home indicator.
    private val se = ChromeGeometry(viewHeight = 667.0, safeBottom = 0.0, hasButtonBar = true)
    // Duo outer screen: buttons in the vertical bar, only the pill at the bottom.
    private val duo = ChromeGeometry(viewHeight = 678.0, safeBottom = 34.0, hasButtonBar = false)

    @Test fun restsAboveTheHomeIndicatorOrAMarginAboveAPlainEdge() {
        expect(phone.restBottom == 840.0)
        expect(se.restBottom == 659.0)
        expect(duo.restBottom == 644.0)
    }

    @Test fun pillSitsOnTheButtonBarOnlyWhenThereIsOne() {
        expect(phone.pillRestBottom == 786.0)
        expect(duo.pillRestBottom == duo.restBottom)
    }

    @Test fun expandedPillHasNoTransform() {
        val move = phone.pillTransform(progress = 0.0)
        expect(move.translationY == 0.0)
        expect(move.scale == 1.0)
    }

    @Test fun collapsedPillEndsAtTheCollapsedBottom() {
        for (geometry in listOf(phone, se, duo)) {
            val move = geometry.pillTransform(progress = 1.0)
            val restCenter = geometry.pillRestBottom - 48.0 / 2.0
            val bottom = restCenter + move.translationY + 48.0 * move.scale / 2.0
            expect(abs(bottom - geometry.collapsedBottom) < 0.001)
            expect(move.scale == 0.75)
        }
    }

    // The phone bar on an iPhone 17 upright: a 370 pt row 16 pt in, Back's capsule and the gap
    // (50 pt) before the pill, Tabs and More and the gap (94 pt) after it.
    private class PhoneBarPill(val left: Double, val right: Double, val centring: Double, val outset: Double)

    private fun phoneBarPill(progress: Double, rest: Double = 226.0, row: Double = 370.0, restMidX: Double = 179.0): PhoneBarPill {
        val scale = phone.pillScale(progress = progress)
        val widening = ChromeGeometry.phoneBarWidening(progress = progress)
        val centring = ChromeGeometry.phoneBarCentring(widening, scale, restWidth = rest, rowWidth = row, restMidX = restMidX, rowMidX = 201.0)
        val outset = ChromeGeometry.phoneBarOutset(widening = widening, scale = scale, restWidth = rest, rowWidth = row)
        val half = (rest / 2.0 + outset) * scale
        val mid = restMidX + centring
        return PhoneBarPill(left = mid - half, right = mid + half, centring = centring, outset = outset)
    }

    @Test fun phoneBarPillRestsUntouchedAndEndsAcrossTheRow() {
        val rest = phoneBarPill(0.0)
        expect(rest.centring == 0.0 && rest.outset == 0.0)
        val pill = phoneBarPill(1.0)
        // The small pill spans the row at the compact scale, about the row's centre.
        expect(abs((pill.right - pill.left) - 370.0 * 0.75) < 0.001)
        expect(abs((pill.left + pill.right) / 2.0 - 201.0) < 0.001)
        // Past the pill (hiding) it stays as it is.
        expect(phoneBarPill(1.5).outset == pill.outset)
    }

    @Test fun phoneBarPillHoldsItsPlaceWhileTheCapsulesShow() {
        // The capsules are in sight below `phoneBarCapsulesGone`: the drawn pill keeps the place
        // it had between them, so it never lies over one, and never shrinks first to grow later.
        var p = 0.0
        while (p < (1.0 / 3.0)) {
            val pill = phoneBarPill(p)
            expect(abs(pill.left - 66.0) < 0.001 && abs(pill.right - 292.0) < 0.001, "at $p")
            expect(ChromeGeometry.phoneBarCapsulesAlpha(progress = p) > 0.0)
            p += 0.01
        }
        expect(ChromeGeometry.phoneBarCapsulesAlpha(progress = (1.0 / 3.0)) == 0.0)
    }

    @Test fun phoneBarPillWidthMovesOneWayAndNeverSteps() {
        for ((rest, row, restMidX) in listOf(Triple(226.0, 370.0, 179.0), Triple(520.0, 640.0, 300.0), Triple(180.0, 343.0, 170.0))) {
            val grows = row * 0.75 >= rest
            var last = phoneBarPill(0.0, rest = rest, row = row, restMidX = restMidX)
            for (step in 1..1000) {
                val pill = phoneBarPill(step.toDouble() / 1000.0, rest = rest, row = row, restMidX = restMidX)
                val width = pill.right - pill.left
                val lastWidth = last.right - last.left
                // One way only: wider all along where the row is wider, else narrower all along.
                expect(if (grows) width >= lastWidth - 0.0001 else width <= lastWidth + 0.0001)
                // A thousandth of the collapse (0.06 pt of scroll) moves an edge well under a point.
                expect(abs(pill.left - last.left) < 0.5 && abs(pill.right - last.right) < 0.5)
                last = pill
            }
        }
    }

    /**
     * The finger's widening keeps the pill's edges at most about three times the finger's pace:
     * on the iPhone 17 the right edge travels 90 pt while the finger travels the last two
     * thirds of the 56 pt collapse (it was all in the last 40% before, up to 6.4 times the
     * finger: 30 pt a frame on a slow drag).
     */
    @Test fun phoneBarPillEdgesKeepCloseToTheFinger() {
        // The simulator's iPhone 17: the pill 190 pt wide about x 157, the row 378 pt.
        fun pill(p: Double) = phoneBarPill(p, rest = 190.0, row = 378.0, restMidX = 157.0)
        val distance = 56.0
        expect(abs(pill(1.0).right - pill(0.0).right - 90.75) < 0.01)
        var last = pill(0.0)
        var fastest = 0.0
        for (step in 1..2000) {
            val p = step.toDouble() / 2000.0
            val pill = pill(p)
            val scroll = distance / 2000.0
            fastest = maxOf(fastest, abs(pill.right - last.right) / scroll, abs(pill.left - last.left) / scroll)
            last = pill
        }
        expect(fastest < 3.2, "fastest edge $fastest pt per point of scroll")
    }

    @Test fun trapezoidIsSmoothAndEndsAtItsEnds() {
        expect(ChromeGeometry.trapezoid(0.0, ends = 1.0 / 6.0) == 0.0)
        expect(abs(ChromeGeometry.trapezoid(1.0, ends = 1.0 / 6.0) - 1.0) < 0.000001)
        var last = 0.0
        var lastSlope = 0.0
        for (step in 1..1000) {
            val t = step.toDouble() / 1000.0
            val value = ChromeGeometry.trapezoid(t, ends = 1.0 / 6.0)
            val slope = (value - last) * 1000.0
            expect(value >= last)
            // Its speed never jumps, and peaks at 1.2.
            expect(abs(slope - lastSlope) < 0.02 || step == 1)
            expect(slope <= 1.2 + 0.001)
            last = value
            lastSlope = slope
        }
    }

    @Test fun collapsedPillClearsTheHomeIndicator() {
        expect(phone.collapsedBottom == 856.0)
        expect(se.collapsedBottom == se.restBottom)
    }

    @Test fun collapsedInsetIsTheCollapsedChromeAndSmallerThanTheExpanded() {
        for (geometry in listOf(phone, se, duo)) {
            val collapsed = geometry.collapsedInset(pageBottom = geometry.viewHeight)
            val expanded = geometry.expandedInset(pageBottom = geometry.viewHeight)
            expect(collapsed == geometry.viewHeight - geometry.collapsedTop)
            expect(expanded > collapsed)
        }
    }

    @Test fun obscuredInsetFollowsTheRestingBar() {
        for (geometry in listOf(phone, se, duo)) {
            val bottom = geometry.viewHeight
            // Expanded, the inset reaches the pill's top: nothing under the bar is hidden.
            expect(geometry.obscuredInset(pageBottom = bottom, rest = ChromeRest.Expanded) == bottom - geometry.expandedTop)
            expect(geometry.obscuredInset(pageBottom = bottom, rest = ChromeRest.Pill) == geometry.collapsedInset(pageBottom = bottom))
            expect(geometry.obscuredInset(pageBottom = bottom, rest = ChromeRest.Hidden) == geometry.hiddenInset(pageBottom = bottom))
        }
        // iPhone 17: the expanded pill and bar cover 136 pt of the page, the collapsed pill 54 pt,
        // the hidden bar only the home-indicator zone.
        expect(phone.obscuredInset(pageBottom = 874.0, rest = ChromeRest.Expanded) == 136.0)
        expect(phone.obscuredInset(pageBottom = 874.0, rest = ChromeRest.Pill) == 54.0)
        expect(phone.obscuredInset(pageBottom = 874.0, rest = ChromeRest.Hidden) == 34.0)
        // No home indicator: a 16 pt edge strip.
        expect(se.obscuredInset(pageBottom = 667.0, rest = ChromeRest.Hidden) == 16.0)
    }

    @Test fun hiddenInsetIsTheSmallestAndTheViewportSpansHiddenToExpanded() {
        for (geometry in listOf(phone, se, duo)) {
            val bottom = geometry.viewHeight
            val hidden = geometry.hiddenInset(pageBottom = bottom)
            expect(hidden < geometry.collapsedInset(pageBottom = bottom))
            expect(hidden < geometry.expandedInset(pageBottom = bottom))
        }
    }

    @Test fun hiddenPillSinksPastTheEdgeAndFades() {
        for (geometry in listOf(phone, se, duo)) {
            val move = geometry.pillTransform(progress = 2.0)
            val restCenter = geometry.pillRestBottom - 48.0 / 2.0
            val top = restCenter + move.translationY - 48.0 * move.scale / 2.0
            expect(abs(top - geometry.viewHeight - 12.0) < 0.001)
            // Off screen well before the spring's tail: by 85% of the way.
            val early = geometry.pillTransform(progress = 1.85)
            expect(restCenter + early.translationY - 48.0 * early.scale / 2.0 > geometry.viewHeight)
            expect(move.scale == 0.75)
        }
        expect(ChromeGeometry.pillAlpha(progress = 1.0) == 1.0)
        expect(ChromeGeometry.pillAlpha(progress = 1.5) == 0.5)
        expect(ChromeGeometry.pillAlpha(progress = 2.0) == 0.0)
        expect(ChromeGeometry.pillAlpha(progress = 0.0) == 1.0)
    }

    @Test fun glassMergesOnlyBelowTheRestingGap() {
        expect(ChromeGeometry.glassMergeSpacing < ChromeGeometry.gap)
        expect(ChromeGeometry.glassMergeSpacing == 4.0 && ChromeGeometry.gap == 6.0)
    }

    @Test fun buttonBarLeavesPastTheEdgeAndFadesFirst() {
        expect(phone.barTranslation(progress = 0.0) == 0.0)
        expect(phone.barTranslation(progress = 1.0) == 82.0)
        expect(ChromeGeometry.barAlpha(progress = 0.0) == 1.0)
        expect(ChromeGeometry.barAlpha(progress = 0.6) == 0.0)
        expect(ChromeGeometry.barAlpha(progress = 1.0) == 0.0)
    }
}
