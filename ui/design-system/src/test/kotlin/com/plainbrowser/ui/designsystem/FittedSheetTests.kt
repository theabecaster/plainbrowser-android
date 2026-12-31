package com.plainbrowser.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** How high a sheet that fits its content stands (FittedSheetTests.swift), in dp. */
class FittedSheetTests {
    private val room = 647.0
    private fun height(content: Double?, room: Double = this.room, compact: Boolean = false, below: Double? = null) = FittedSheet.height(content, room, compact, below)

    @Test fun shortContentGetsItsOwnHeight() = assertEquals(515.0, height(515.0), 0.0)

    @Test fun longContentStopsAtTheGapUnderTheTop() {
        assertEquals(619.0, height(619.0), 0.0)
        assertEquals(619.0, height(620.0), 0.0)
        assertEquals(619.0, height(2000.0), 0.0)
    }

    @Test fun unmeasuredContentGetsAllThereIs() = assertEquals(619.0, height(null), 0.0)

    @Test fun aRoomSmallerThanTheGapGivesNothing() = assertEquals(0.0, height(100.0, room = 5.0), 0.0)

    @Test fun aLowWindowLeavesAFifthOfThePage() {
        assertEquals(647 * 0.8, height(2000.0, compact = true), 0.0)
        assertEquals(300.0, height(300.0, compact = true), 0.0)
    }

    @Test fun itEndsUnderWhatTheSystemHasAtTheTop() {
        assertEquals(400.0, height(2000.0, below = 400.0), 0.0)
        assertEquals("the gap is the nearer end", 619.0, height(2000.0, below = 640.0), 0.0)
        assertEquals(200.0, height(200.0, below = 400.0), 0.0)
        assertEquals("a low window has no such things", 647 * 0.8, height(2000.0, compact = true, below = 100.0), 0.0)
    }

    @Test fun theLowestThingInTheUpperHalfCounts() {
        val clock = 16.0..42.0
        val camera = 14.0..50.0
        assertEquals(678 - 50 - 34 - 8.0, FittedSheet.roomBelowSystemItems(678.0, 34.0, listOf(clock, camera))!!, 0.0)
        assertNull("a thing in the lower half is not over the sheet's top", FittedSheet.roomBelowSystemItems(678.0, 34.0, listOf(600.0..640.0)))
        assertNull(FittedSheet.roomBelowSystemItems(678.0, 34.0, emptyList()))
    }
}
