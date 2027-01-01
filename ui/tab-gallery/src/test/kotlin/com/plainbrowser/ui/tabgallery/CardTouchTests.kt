package com.plainbrowser.ui.tabgallery

import com.plainbrowser.ui.tabgallery.CardTouch.Turn
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whose a touch is and what it does (LiftGestureRecognizer.swift). */
class CardTouchTests {
    private val touch = CardTouch(slop = 8f)
    private val card = UUID.randomUUID()

    private fun begin(holds: Boolean = false) = touch.begin(pointer = 0, x = 100f, y = 500f, card, holds)

    @Test fun aFingerThatGoesUpLiftsItsCard() {
        begin()
        assertTrue(touch.mayLift(card))
        assertNull("not yet", touch.held)
        assertFalse(touch.move(100f, 493f))
        assertEquals(Turn.Undecided, touch.turn)
        assertTrue(touch.move(100f, 490f))
        assertEquals(card, touch.held)
        assertEquals(-10f, touch.way, 0f)
        assertFalse("decided once", touch.move(160f, 490f))
        assertEquals(Turn.Lifts, touch.turn)
    }

    @Test fun oneThatGoesSidewaysScrolls() {
        begin()
        assertTrue(touch.move(120f, 500f))
        assertEquals(Turn.Scrolls, touch.turn)
        assertTrue(touch.holdsScroll)
        assertNull(touch.held)
        assertFalse("its card may come and go", touch.mayLift(card))
    }

    @Test fun aSecondFingerMakesItNoLiftWhicheverLeavesFirst() {
        for (holds in listOf(false, true)) for (firstLeaves in listOf(false, true)) {
            begin(holds)
            touch.secondFinger()
            if (firstLeaves) touch.goOn(pointer = 1, x = 300f, y = 400f)
            val x = if (firstLeaves) 300f else 100f
            val y = if (firstLeaves) 400f else 500f
            assertFalse("from where it is", touch.move(x, y - 7f))
            assertTrue(touch.move(x, y - 100f))
            assertEquals(Turn.Lifts, touch.turn)
            assertNull("first leaves: $firstLeaves, holds: $holds", touch.held)
        }
    }

    @Test fun theFingerThatIsLeftScrollsOn() {
        begin()
        touch.secondFinger()
        touch.goOn(pointer = 1, x = 300f, y = 400f)
        assertEquals(1, touch.pointer)
        assertTrue(touch.move(280f, 400f))
        assertEquals(Turn.Scrolls, touch.turn)
        touch.goOn(pointer = 0, x = 50f, y = 400f)
        assertEquals("the scroll does not jump", 50f, touch.x, 0f)
        assertEquals(Turn.Scrolls, touch.turn)
    }

    @Test fun aCardThatIsLiftedStaysWithItsFinger() {
        begin()
        assertTrue(touch.move(100f, 400f))
        touch.secondFinger()
        assertEquals(card, touch.held)
        assertEquals(0, touch.pointer)
    }

    @Test fun aHeldTabThatGoesAwayLeavesTheFingerWithNothing() {
        begin()
        touch.tabGone(card)
        assertEquals("only what is held", Turn.Undecided, touch.turn)
        assertTrue(touch.move(100f, 400f))
        touch.tabGone(UUID.randomUUID())
        assertEquals(card, touch.held)
        touch.tabGone(card)
        assertNull(touch.held)
        assertFalse(touch.move(100f, 200f))
        assertEquals(Turn.Over, touch.turn)
        assertTrue("until it is up", touch.isDown)
    }

    @Test fun theNextTouchKnowsNothingOfTheLast() {
        begin(holds = true)
        assertEquals(Turn.Holds, touch.turn)
        touch.isBeside = true
        touch.end()
        assertFalse(touch.isDown || touch.isBeside || touch.holdsScroll || touch.mayLift(card))
        touch.begin(pointer = 3, x = 10f, y = 20f, card = null, holds = false)
        assertEquals(3, touch.pointer)
        assertEquals(0f, touch.way, 0f)
        assertTrue(touch.move(10f, 0f))
        assertNull(touch.held)
    }
}
