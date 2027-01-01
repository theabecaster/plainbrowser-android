package com.plainbrowser.ui.designsystem.compose

import org.junit.Assert.assertEquals
import org.junit.Test

class SwipeRulesTests {
    private fun rest(at: Float, speed: Float = 0f, button: Float = 200f) = SwipeRules.rest(at, speed, width = 1000f, button)

    @Test fun aRowRestsWhereTheFingerLeftItsButton() {
        for (side in listOf(1f, -1f)) {
            assertEquals(SwipeRest.Closed, rest(side * 99))
            assertEquals(SwipeRest.Open, rest(side * 100))
            assertEquals(SwipeRest.Open, rest(side * 599))
            assertEquals(SwipeRest.Acts, rest(side * 600))
        }
        assertEquals(SwipeRest.Closed, rest(0f, 5000f))
    }

    @Test fun aThrowOpensOrClosesAndNeverActs() {
        for (side in listOf(1f, -1f)) {
            assertEquals(SwipeRest.Open, rest(side * 20, side * 9000))
            assertEquals(SwipeRest.Closed, rest(side * 300, side * -3000))
            assertEquals("on its way back", SwipeRest.Closed, rest(side * 700, side * -9000))
        }
    }

    @Test fun aSideWithoutAnActionStaysShut() {
        for (at in listOf(50f, -700f)) assertEquals(SwipeRest.Closed, rest(at, button = 0f))
        assertEquals(0f, SwipeRules.held(80f, 1000f, hasStart = false, hasEnd = true), 0f)
        assertEquals(-80f, SwipeRules.held(-80f, 1000f, hasStart = false, hasEnd = true), 0f)
        assertEquals(-1000f, SwipeRules.held(-1200f, 1000f, hasStart = true, hasEnd = true), 0f)
        assertEquals(0f, SwipeRules.held(-80f, 1000f, hasStart = true, hasEnd = false), 0f)
    }
}
