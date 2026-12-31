package com.plainbrowser.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Test

/** The room that a sheet's content leaves for the keyboard: a whole one at a time, and never while a finger has the sheet. */
class SheetFootTests {
    private val said = mutableListOf<Int>()
    private val foot = SheetFoot { said += it }

    @Test fun itIsSetOnceForEachMoveOfTheKeyboard() {
        foot.keyboard(800)
        foot.keyboard(800)
        foot.keyboard(0)
        assertEquals(listOf(800, 0), said)
    }

    @Test fun underAFingerItWaitsAndTakesTheLast() {
        foot.keyboard(800)
        foot.isDragged = true
        foot.keyboard(0)
        foot.keyboard(700)
        assertEquals(listOf(800), said)
        foot.isDragged = false
        assertEquals(listOf(800, 700), said)
    }

    @Test fun aDragThatChangesNothingSaysNothing() {
        foot.keyboard(800)
        foot.isDragged = true
        foot.isDragged = false
        assertEquals(listOf(800), said)
    }

    /** The sheet left, under a finger or not: what the keyboard covered then is nothing to the next opening, and the content is laid out for none of it. */
    @Test fun anEndForgetsAllOfIt() {
        foot.keyboard(800)
        foot.isDragged = true
        foot.keyboard(700)
        foot.end()
        assertEquals(listOf(800), said)
        foot.keyboard(0)
        assertEquals("there is none, as there was none", listOf(800), said)
        foot.keyboard(800)
        assertEquals("and no finger holds it back", listOf(800, 800), said)
    }
}
