package com.plainbrowser.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The iPhone's constraints on the start page's column, as arithmetic. One pixel is one dp here, but where a case says otherwise. */
class StartPlacesTests {
    private val whole = 136
    private val least = 58

    private fun places(top: Int = 50, bottom: Int = 650, lowest: Int = 700, rest: Int = 200, density: Float = 1f) = StartPlaces(top, bottom, lowest, rest, density)

    @Test fun withRoomItStandsInTheMiddleOfWhatIsFree() {
        val places = places()
        assertEquals(132, places.markWidth)
        assertEquals(whole, places.markHeight)
        assertEquals(350, (places.columnTop + places.columnBottom) / 2)
        assertEquals(200 + whole, places.columnBottom - places.columnTop)
        assertEquals(0, places.hidden)
    }

    /** The bar is higher than what is kept free for the favorites. */
    @Test fun itLeavesTheMiddleBeforeItGoesUnderTheBar() {
        val places = places(lowest = 450)
        assertEquals(whole, places.markHeight)
        assertEquals(450, places.columnBottom)
        assertEquals(0, places.hidden)
    }

    @Test fun inALowWindowTheMarkGivesWayFirst() {
        val places = places(top = 20, bottom = 320, lowest = 336)
        assertEquals(100, places.markHeight)
        assertEquals(97, places.markWidth)
        assertEquals(36, places.columnTop)
        assertEquals(336, places.columnBottom)
    }

    @Test fun theMarkNeverGetsSmallerAndTheRestIsScrolledTo() {
        val places = places(top = 20, bottom = 220, lowest = 236)
        assertEquals(least, places.markHeight)
        assertEquals(56, places.markWidth)
        assertEquals(36, places.columnTop)
        assertEquals(36 + 200 + least - 236, places.hidden)
    }

    @Test fun theMarkShrinksOnePixelForEachOneLost() {
        val first = 66
        var last = whole
        for (lowest in first + 200 + whole downTo first + 200 + least) {
            val places = places(lowest = lowest, bottom = lowest)
            assertEquals(0, places.hidden)
            assertTrue(last - places.markHeight in 0..1)
            last = places.markHeight
        }
        assertEquals(least, last)
    }

    @Test fun theSizesFollowTheScreen() {
        val places = places(top = 100, bottom = 1901, lowest = 2000, rest = 600, density = 3f)
        assertEquals(396, places.markWidth)
        assertEquals(1000, (places.columnTop + places.columnBottom) / 2)
        assertEquals(148, places(top = 100, bottom = 300, lowest = 300, rest = 600, density = 3f).columnTop)
    }
}
