package com.plainbrowser.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The part of the window that a sheet may stand in, in pixels: a window of 1000 by 800, a card from 600 on, a low window below 480. */
class SheetRoomTests {
    private fun room(width: Int = 1000, left: Int = 0, top: Int = 0, right: Int = 0, bottom: Int = 0, clear: SheetRoom.Part? = null, height: Int = 800) =
        SheetRoom(width, height, SheetRoom.Part(left, top, width - right, height - bottom), clear, cardFrom = 600f, lowBelow = 480f)

    @Test fun aCutoutOnOneSideMovesIt() {
        val low = room(width = 500, left = 90, top = 30)
        assertFalse(low.isCard)
        assertEquals(listOf(90, 410, 30), listOf(low.left, low.width, low.top))
        assertEquals("as wide as it may be", 90, low.start(410))
        val right = room(width = 500, right = 90)
        assertEquals("in a high window the other side keeps its room", listOf(0, 410), listOf(right.left, right.width))
        val card = room(left = 90, right = 10, bottom = 40)
        assertTrue(card.isCard)
        assertEquals("in the middle of what is free", 90 + (900 - 540) / 2, card.start(540))
        assertEquals(760, card.bottom)
    }

    /** A phone on its side is wide enough for a card, and has no height for one. */
    @Test fun aLowWindowHasNoCard() {
        val low = room(height = 479)
        assertTrue(low.isLow)
        assertFalse(low.isCard)
        assertEquals("nothing at its sides: all of it", listOf(0, 1000), listOf(low.left, low.width))
        val high = room(height = 480)
        assertFalse(high.isLow)
        assertTrue(high.isCard)
    }

    /** The camera on one side, or the navigation buttons on the other: the wider one counts for both, and the sheet stands in the middle. */
    @Test fun aLowWindowHasTheSameRoomOnBothSides() {
        for (low in listOf(room(left = 90, bottom = 24, height = 400), room(left = 40, right = 90, bottom = 24, height = 400)))
            assertEquals(listOf(90, 820, 24), listOf(low.left, low.width, low.under))
        val half = room(left = 90, height = 400, clear = SheetRoom.Part(520, 0, 1000, 400))
        assertEquals("beside a fold the camera is on the other half", listOf(520, 480), listOf(half.left, half.width))
        val narrow = room(width = 150, left = 90, height = 400)
        assertEquals("never less than nothing", 0, narrow.width)
    }

    /** What the window's end keeps, a bar or a deeper cutout, is one measure for the sheet's height and for the content's foot. */
    @Test fun whatTheWindowKeepsAtItsEnd() {
        assertEquals(90, room(width = 500, bottom = 90).under)
        assertEquals("a card ends over it", 0, room(bottom = 90).under)
    }

    /** Held like a book: one half, and never over the fold. */
    @Test fun besideAFoldItStandsOnOneHalf() {
        val half = room(top = 30, right = 50, clear = SheetRoom.Part(520, 0, 1000, 800))
        assertFalse("a half is no wide window", half.isCard)
        assertEquals(listOf(520, 430, 30), listOf(half.left, half.width, half.top))
        val other = room(left = 50, clear = SheetRoom.Part(0, 0, 480, 800))
        assertEquals(listOf(50, 430), listOf(other.left, other.width))
    }

    /** Folded like a laptop, on a table: the lower half. */
    @Test fun underAFoldItStaysBelow() {
        val low = room(top = 30, bottom = 40, clear = SheetRoom.Part(0, 420, 1000, 800))
        assertTrue(low.isCard)
        assertEquals(listOf(420, 760), listOf(low.top, low.bottom))
    }

    @Test fun aPartOutsideTheWindowLeavesNothingAndBreaksNothing() = assertEquals(0, room(clear = SheetRoom.Part(1200, 0, 1500, 800)).width)
}
