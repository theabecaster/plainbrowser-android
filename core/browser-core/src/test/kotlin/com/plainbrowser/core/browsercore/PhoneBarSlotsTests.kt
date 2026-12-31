package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.BarButtonKind.Back
import com.plainbrowser.core.browsercore.BarButtonKind.Forward
import com.plainbrowser.core.browsercore.BarButtonKind.Messages
import com.plainbrowser.core.browsercore.BarButtonKind.More
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The phone bar's row. iOS has no test of its own for it: the sizes are those of BrowserViewController.swift and ButtonBar.swift at the pin. */
class PhoneBarSlotsTests {
    private fun page(width: Double, vararg shown: BarButtonKind) = PhoneBarSlots(BarSpan(0.0, width), shown.toSet(), isBesidePill = false)

    @Test fun onAPageTheIPhonesSizes() {
        // The width of the iPhone 17.
        val bar = page(402.0, Back, Messages, More)
        assertEquals(BarSpan(12.0, 378.0), bar.row)
        assertEquals(BarSpan(12.0, 44.0), bar.leadingCapsule)
        assertEquals(BarSpan(62.0, 234.0), bar.pill)
        assertEquals(BarSpan(302.0, 88.0), bar.trailingCapsule)
        assertEquals(BarSpan(302.0, 44.0), bar.button(Messages))
        assertEquals(BarSpan(346.0, 44.0), bar.button(More))
        assertEquals(null, bar.button(Forward))
    }

    @Test fun backAndMoreNeverMoveAndThePillGivesTheRoom() {
        val few = page(448.0, Back, More)
        for (shown in listOf(setOf(Back, More), setOf(Back, Forward, More), setOf(Back, Messages, More), setOf(Back, Forward, Messages, More))) {
            val bar = PhoneBarSlots(BarSpan(0.0, 448.0), shown, isBesidePill = false)
            assertEquals(few.button(Back), bar.button(Back))
            assertEquals(few.button(More), bar.button(More))
            assertEquals(few.pill.width - 44 * (shown.size - 2), bar.pill.width)
        }
    }

    /** On a narrow phone with nothing to go back to. */
    @Test fun forwardAloneStandsInBacksPlace() = assertEquals(page(360.0, Back, More).button(Back), page(360.0, Forward, More).button(Forward))

    @Test fun besideThePillOnTheStartScreen() {
        val bar = PhoneBarSlots(BarSpan(0.0, 402.0), setOf(Messages, More), isBesidePill = true)
        assertEquals(null, bar.leadingCapsule)
        assertEquals(BarSpan(294.0, 96.0), bar.trailingCapsule)
        assertEquals(BarSpan(12.0, 276.0), bar.pill)
        assertEquals(BarSpan(342.0, 48.0), bar.button(More))
    }

    @Test fun theRowStaysInAHandsReachAndInItsLane() {
        assertEquals(BarSpan(130.0, 640.0), page(900.0, Back, More).row)
        // A cutout at the leading side and three buttons at the trailing one.
        val bar = PhoneBarSlots(BarSpan(40.0, 500.0), setOf(Back, More), isBesidePill = false)
        assertEquals(BarSpan(52.0, 476.0), bar.row)
        assertEquals(0.0, page(10.0, Back, More).pill.width)
    }

    @Test fun aFingerHas48AndNoTwoButtonsShareAPoint() {
        for (shown in listOf(setOf(Back, More), setOf(Back, Forward, Messages, More))) for (isBeside in listOf(false, true)) {
            val bar = PhoneBarSlots(BarSpan(0.0, 360.0), shown, isBeside)
            val touches = shown.map { bar.touch(it)!! }.sortedBy { it.start }
            assertTrue(touches.all { it.width >= 48 }, "$touches")
            assertTrue(touches.zipWithNext().all { (a, b) -> a.end <= b.start + 1e-9 }, "$touches")
            for (kind in shown) assertTrue(bar.touch(kind)!!.start <= bar.button(kind)!!.start + 4 && bar.touch(kind)!!.end >= bar.button(kind)!!.end - 4)
            assertTrue(touches.none { it.start < bar.pill.end && it.end > bar.pill.start }, "never over the pill")
        }
    }

    /** From the smallest display setting to the finest phones: at most densities an edge falls between two pixels. */
    @Test fun onWholePixelsAtEveryDensityThePartsKeepTheirRoom() {
        for (dpi in listOf(320, 360, 390, 420, 450, 480, 500, 510, 560, 600, 640)) for (lane in listOf(320.0, 360.0, 384.0, 411.4, 448.0)) {
            val density = dpi / 160f
            for (shown in listOf(setOf(More), setOf(Back, More), setOf(Back, Forward, More), setOf(Back, Forward, Messages, More))) for (isBeside in listOf(false, true)) {
                val bar = PhoneBarSlots(BarSpan(0.0, lane), shown, isBeside)
                val at = "$dpi dpi, $lane dp, $shown, beside: $isBeside"
                val parts = listOfNotNull(bar.leadingCapsule, bar.pill, bar.trailingCapsule)
                for ((a, b) in parts.zipWithNext()) {
                    assertEquals((b.start - a.end) * density, (b.firstPixel(density) - a.lastPixel(density)).toDouble(), 1.0, at)
                    assertTrue(b.firstPixel(density) > a.lastPixel(density), at)
                }
                val touches = shown.map { bar.touch(it)!! }.sortedBy { it.start }
                assertTrue(touches.zipWithNext().all { (a, b) -> a.lastPixel(density) <= b.firstPixel(density) }, at)
                assertTrue(touches.all { it.lastPixel(density) - it.firstPixel(density) >= 48 * density - 1 }, at)
                assertTrue(parts.first().firstPixel(density) >= 0 && parts.last().lastPixel(density) <= Math.ceil(lane * density), at)
            }
        }
    }
}
