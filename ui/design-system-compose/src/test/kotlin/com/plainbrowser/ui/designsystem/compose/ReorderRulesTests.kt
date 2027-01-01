package com.plainbrowser.ui.designsystem.compose

import org.junit.Assert.assertEquals
import org.junit.Test

class ReorderRulesTests {
    /** The handle's widths in the iPhone's pictures, in points, at four sizes of body text. */
    @Test fun theSignsOfARowGrowAsOnTheIPhone() {
        for ((body, width) in listOf(17f to 21.6f, 23f to 29.3f, 40f to 31.6f, 53f to 42f)) assertEquals("at $body", width, 21.6f * EditSigns.scale(body, body >= 28), 0.5f)
        for ((body, line) in listOf(17f to 1.4f, 23f to 1.9f, 40f to 2.6f, 53f to 3.5f)) assertEquals("at $body", line, 1.4f * EditSigns.line(body, body >= 28), 0.1f)
    }

    private fun rows(vararg heights: Float): List<RowPlace> {
        var top = 0f
        return heights.mapIndexed { at, height -> RowPlace(at, top, height).also { top += height } }
    }

    /** The list may be read anew while a finger holds the row: it keeps the row above it, or the nearest that is left. */
    @Test fun aHeldRowStaysBehindTheRowAboveIt() {
        fun behind(rows: String, held: Char, after: String) = ReorderRules.behind(rows.toList(), held, after.toList()) { it }.joinToString("")
        assertEquals("BCAD", behind("ABCD", 'A', "CB"))
        assertEquals("a new one on top moves it along", "EBCAD", behind("EABCD", 'A', "CB"))
        assertEquals("the row above it has gone", "BAD", behind("ABD", 'A', "CB"))
        assertEquals("all of them have", "ADE", behind("DAE", 'A', "CB"))
        assertEquals("it has gone itself", "BCD", behind("BCD", 'A', "CB"))
    }

    @Test fun aRowPassesAnotherAtItsMiddle() {
        val rows = rows(60f, 60f, 60f, 60f)
        for ((top, place) in listOf(0f to 0, 30f to 0, 31f to 1, 90f to 1, 91f to 2, 500f to 3, -40f to 0)) assertEquals("first at $top", place, ReorderRules.place(rows, rows[0], top))
        for ((top, place) in listOf(180f to 3, 150f to 3, 149f to 2, 89f to 1, 29f to 0, -500f to 0)) assertEquals("last at $top", place, ReorderRules.place(rows, rows[3], top))
    }

    /** A low row held over a high one: after the swap the finger has not moved, and the rows stay. */
    @Test fun rowsOfTwoHeightsDoNotSwapToAndFro() {
        for (top in 0..140) {
            val before = rows(40f, 100f)
            val to = ReorderRules.place(before, before[0], top.toFloat())
            val after = if (to == 0) before[0] else RowPlace(1, 100f, 40f)
            val now = if (to == 0) before else listOf(RowPlace(0, 0f, 100f), after)
            assertEquals("at $top", to, ReorderRules.place(now, after, top.toFloat()))
        }
    }

    @Test fun theListScrollsOnlyUnderARowOverItsEdge() {
        fun scroll(top: Float) = ReorderRules.scroll(top, 60f, 0f, 600f, 0.01f, 900f)
        assertEquals(0f, scroll(0f), 0f)
        assertEquals(0f, scroll(540f), 0f)
        assertEquals(-4.5f, scroll(-15f), 0.001f)
        assertEquals(9f, scroll(900f), 0.001f)
        assertEquals(-9f, scroll(-900f), 0.001f)
    }
}
