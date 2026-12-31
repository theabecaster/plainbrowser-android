package com.plainbrowser.spike.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class FramelessTest {
    /** Where a line of the page is on the glass: the view's edge, and its place in the page less what has been scrolled. */
    private fun line(top: Int, scrolled: Int) = top + 5_000 - scrolled

    @Test fun `no line moves on the way in, wherever the page stands`() {
        for (scrolled in listOf(0, 1, 60, 148, 149, 150, 9_000)) {
            val change = TopChange.entering(149, scrolled)
            assertEquals(line(149, scrolled), line(change.top, scrolled + change.scroll), "at $scrolled")
            assertEquals(true, scrolled + change.scroll >= 0, "at $scrolled")
        }
    }

    @Test fun `in the middle the view goes up to the glass's edge`() = assertEquals(0, TopChange.entering(149, 9_000).top)
    @Test fun `at its start the page stays below the clock's place`() = assertEquals(149, TopChange.entering(149, 0).top)
    @Test fun `a page pulled past its start counts as at its start`() = assertEquals(149, TopChange.entering(149, -30).top)

    @Test fun `no line moves on the way back, also when the page went on meanwhile`() {
        for (top in listOf(0, 89, 149)) {
            val change = TopChange.leaving(149, top)
            assertEquals(149, change.top)
            assertEquals(line(top, 700), line(change.top, 700 + change.scroll), "from $top")
        }
    }

    @Test fun `without a clock nothing changes at the top`() {
        assertEquals(0, TopChange.entering(0, 700).scroll)
        assertEquals(0, TopChange.leaving(0, 0).scroll)
    }

    @Test fun `an edge below the clock's place is a fault`() {
        assertThrows(IllegalArgumentException::class.java) { TopChange.leaving(149, 150) }
    }
}
