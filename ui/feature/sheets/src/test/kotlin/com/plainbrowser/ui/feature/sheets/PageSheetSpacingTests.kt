package com.plainbrowser.ui.feature.sheets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ShellUITests/FittedSheetTests.swift, PageSheetSpacingTests: regular where it fits, closed up as far as needed, never under its minimum. */
class PageSheetSpacingTests {
    private val rows = 422
    private val gaps = 6

    /** A pixel is a dp here. */
    private val regular = PageSheetSpacing.regular(Float::toInt)
    private fun popover(room: Int) = PageSheetSpacing.of(rows, gaps, room, isPopover = true, Float::toInt)
    private fun sheet(room: Int) = PageSheetSpacing.of(rows, gaps, room, isPopover = false, Float::toInt)

    private fun noCloserThanNeeded(spacing: PageSheetSpacing, room: Int) {
        val height = spacing.height(rows, gaps)
        assertTrue("every row shows in $room", height <= room)
        assertTrue("no closer than $room needs", height + gaps > room)
    }

    @Test fun rowsThatFitKeepTheRegularSpace() {
        assertEquals(534, regular.height(rows, gaps))
        for (room in listOf(534, 1000)) assertEquals(listOf(regular, regular), listOf(popover(room), sheet(room)))
    }

    @Test fun aPopoverALittleTooLowClosesUpAsFarAsNeeded() {
        for ((room, gap) in listOf(520 to 11, 500 to 8, 475 to 4)) {
            assertEquals(gap, popover(room).gap)
            noCloserThanNeeded(popover(room), room)
        }
    }

    @Test fun aPopoverFarTooLowStopsAtTheMinimumAndScrolls() {
        assertEquals(4, popover(463).gap)
        assertEquals(popover(463), popover(200))
        assertEquals(474, popover(200).height(rows, gaps))
    }

    @Test fun aSheetClosesUpAsFarAsNeeded() {
        for ((room, gap) in listOf(525 to 11, 497 to 7, 478 to 4)) {
            assertEquals(gap to 16, sheet(room).gap to sheet(room).bottom)
            noCloserThanNeeded(sheet(room), room)
        }
    }

    /** Its last row is cut either way. */
    @Test fun aSheetThatScrollsAnywayKeepsTheRegularSpace() {
        for (room in listOf(477, 300)) assertEquals(regular, sheet(room))
    }

    @Test fun aLoneRowHasNoGapToClose() {
        assertTrue(PageSheetSpacing.of(60, 0, 50, isPopover = true, Float::toInt).gap >= 4)
        assertEquals(regular, PageSheetSpacing.of(60, 0, 50, isPopover = false, Float::toInt))
    }

    /** On a screen where a dp is no whole number of pixels: the room that the closed-up rows take to the pixel is enough, and one pixel less is not. */
    @Test fun itFitsToThePixel() {
        for (density in listOf(1.5f, 2f, 2.625f, 2.8125f, 3.5f)) {
            val pixels = { dp: Float -> (dp * density).toInt() }
            val regular = PageSheetSpacing.regular(pixels)
            val closed = PageSheetSpacing(pixels(16f), pixels(4f), regular.bottom)
            fun of(room: Int) = PageSheetSpacing.of(rows, gaps, room, isPopover = false, pixels)
            assertEquals("$density, the lowest", listOf(closed, regular), listOf(closed.height(rows, gaps), closed.height(rows, gaps) - 1).map(::of))
            val full = regular.height(rows, gaps)
            assertEquals("$density, all of it", regular, of(full))
            assertTrue("$density, a pixel less", of(full - 1).height(rows, gaps) < full)
        }
        assertEquals(PageSheetSpacing(48, 36, 48), PageSheetSpacing.of(1266, 6, 1601, isPopover = false) { (it * 3).toInt() })
    }
}
