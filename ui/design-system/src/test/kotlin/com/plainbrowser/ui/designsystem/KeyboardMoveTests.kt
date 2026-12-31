package com.plainbrowser.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sheet's way with the keyboard. The bars of the system move on their own, at the same time, and are nothing to it. */
class KeyboardMoveTests {
    private val move = KeyboardMove<String>()

    @Test fun itGoesFromWhereItWasToItsNewPlace() {
        move.begins("keyboard", from = 500f)
        move.starts("keyboard", to = 100f)
        assertTrue(move.isMoving)
        assertEquals(300f, move.at(listOf("bars", "keyboard")) { if (it == "keyboard") 0.5f else 1f }!!, 0f)
        assertTrue(move.ends("keyboard"))
        assertFalse(move.isMoving)
    }

    @Test fun theBarsMoveEndsNothing() {
        move.begins("keyboard", from = 500f)
        move.starts("keyboard", to = 100f)
        move.starts("bars", to = 700f)
        assertFalse(move.ends("bars"))
        assertEquals(300f, move.at(listOf("keyboard")) { 0.5f }!!, 0f)
        assertNull("without the keyboard in it nothing moves", move.at(listOf("bars")) { 0.5f })
    }

    /** The keyboard turns round: the old move's end comes after the new one's beginning. */
    @Test fun aNewMoveTakesItsPlace() {
        move.begins("up", from = 500f)
        move.starts("up", to = 100f)
        move.begins("down", from = 300f)
        assertFalse(move.ends("up"))
        move.starts("down", to = 500f)
        assertEquals(400f, move.at(listOf("up", "down")) { 0.5f }!!, 0f)
        assertTrue(move.ends("down"))
    }

    @Test fun afterItsEndNothingOfItCounts() {
        move.begins("keyboard", from = 500f)
        move.end()
        move.starts("keyboard", to = 100f)
        assertNull(move.at(listOf("keyboard")) { 0.5f })
        assertFalse(move.ends("keyboard"))
    }
}
