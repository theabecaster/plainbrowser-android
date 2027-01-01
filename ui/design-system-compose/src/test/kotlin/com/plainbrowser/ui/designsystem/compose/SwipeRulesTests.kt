package com.plainbrowser.ui.designsystem.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeRulesTests {
    private fun rest(at: Float, speed: Float = 0f, button: Float = 200f) = SwipeRules.rest(at, speed, width = 1000f, button)
    private fun held(pulled: Float, width: Float = 370f, button: Float = 85f, dp: Float = 1f, hasStart: Boolean = true, hasEnd: Boolean = true) =
        SwipeRules.held(pulled, width, button, dp, hasStart, hasEnd)

    @Test fun aRowRestsWhereTheFingerLeftItsButton() {
        for (side in listOf(1f, -1f)) {
            assertEquals(SwipeRest.Closed, rest(side * 99))
            assertEquals(SwipeRest.Open, rest(side * 100))
            assertEquals(SwipeRest.Open, rest(side * 499))
        }
        assertEquals(SwipeRest.Acts, rest(500f))
        assertEquals("the end's line lies further out", SwipeRest.Open, rest(-919f))
        assertEquals(SwipeRest.Acts, rest(-920f))
        assertEquals(SwipeRest.Closed, rest(0f, 5000f))
        for (side in listOf(1f, -1f)) {
            assertEquals("a shut row", SwipeRest.Open, SwipeRules.rest(side * 20, 0f, 1000f, 200f, opensFrom = 20f))
            assertEquals(SwipeRest.Closed, SwipeRules.rest(side * 19, 0f, 1000f, 200f, opensFrom = 20f))
        }
    }

    @Test fun whatLiesPastTheLineIsKnownBeforeTheLift() {
        fun isPast(at: Float) = SwipeRules.isPast(at, 1000f, 200f)
        assertEquals(listOf(false, true, false, true), listOf(499f, 500f, -919f, -920f).map(::isPast))
    }

    @Test fun aRowWithoutAWidthDoesNothing() {
        for (at in listOf(800f, -800f)) assertEquals(SwipeRest.Closed, SwipeRules.rest(at, 0f, width = 0f, button = 200f))
    }

    @Test fun anEndWithoutALineOnlyOpens() {
        for (at in listOf(-500f, -850f, -1000f)) for (speed in listOf(0f, -9000f)) assertEquals(SwipeRest.Open, SwipeRules.rest(at, speed, 1000f, 200f, endActsFrom = null))
    }

    @Test fun aThrowOpensOrClosesAndNeverActs() {
        for (side in listOf(1f, -1f)) {
            assertEquals(SwipeRest.Open, rest(side * 20, side * 9000))
            assertEquals(SwipeRest.Closed, rest(side * 300, side * -3000))
            assertEquals("on its way back", SwipeRest.Closed, rest(side * 950, side * -9000))
        }
    }

    /** As wide as half of the row: what stands open must not act at the next touch. */
    @Test fun aWideButtonMovesTheLine() {
        assertEquals(SwipeRest.Open, rest(510f, button = 510f))
        assertEquals(SwipeRest.Open, rest(637f, button = 510f))
        assertEquals(SwipeRest.Acts, rest(638f, button = 510f))
        assertEquals("nor does it resist there", 637f, held(637f, width = 1000f, button = 510f), 0f)
    }

    @Test fun aRowGivesWayLessPastTheLine() {
        assertEquals(185f, held(185f), 0f)
        assertEquals(199f, held(212f), 1f)
        assertEquals(215f, held(287f), 1f)
        assertEquals("on a screen of three pixels a dp", 3 * 215f, held(3 * 287f, width = 3 * 370f, button = 3 * 85f, dp = 3f), 3f)
        assertEquals("the end follows the finger", -287f, held(-287f), 0f)
        assertTrue("never out of its card", held(5000f, width = 90f, button = 0f) <= 90f)
    }

    @Test fun aSideWithoutAnActionStaysShut() {
        for (at in listOf(50f, -700f)) assertEquals(SwipeRest.Closed, rest(at, button = 0f))
        assertEquals(0f, held(80f, hasStart = false), 0f)
        assertEquals(-80f, held(-80f, hasStart = false), 0f)
        assertEquals(-370f, held(-1200f), 0f)
        assertEquals(0f, held(-80f, hasEnd = false), 0f)
    }
}
