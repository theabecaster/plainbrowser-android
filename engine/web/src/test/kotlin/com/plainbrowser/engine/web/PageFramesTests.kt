package com.plainbrowser.engine.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** From when on a copy of the window is of what stands in it. */
class PageFramesTests {
    private val frames = PageFrames()
    private var notes = 0
    private var asked = 0

    /** @return the word that the frame is in the window */
    private fun draws() = frames.draws(note = { notes++ }, more = { asked++ })
    private fun settles() = repeat(2) { draws()!!() }

    @Test fun twoFramesInTheWindowSettleIt() {
        assertFalse(frames.isSettled)
        val first = draws()!!
        assertFalse(frames.isSettled, "drawn, and not in the window")
        first()
        assertFalse(frames.isSettled)
        assertEquals(1, asked, "a page that stands still draws no second one by itself")
        draws()!!()
        assertTrue(frames.isSettled)
        assertEquals(1 to 1, notes to asked)
    }

    /** A page that scrolls for a minute costs nothing. */
    @Test fun aFrameWithoutAChangeDoesNothing() {
        settles()
        repeat(100) { assertNull(draws()) }
        assertEquals(1, notes)
    }

    /** Until the next frame is drawn the window still shows what stood there: a page may leave in that turn. */
    @Test fun aChangeBeginsAnewWithItsFrame() {
        settles()
        assertTrue(frames.hasAll)
        frames.changes()
        assertEquals(true to false, frames.isSettled to frames.hasAll, "of what stood there before alone")
        val first = draws()!!
        assertFalse(frames.isSettled)
        first(); draws()!!()
        assertEquals(true to true, frames.isSettled to frames.hasAll)
        assertEquals(2, notes)
    }

    @Test fun aWordFromBeforeTheChangeDoesNotCount() {
        val late = List(3) { draws()!! }
        frames.changes()
        val _ = draws()
        late.forEach { it() }
        assertFalse(frames.isSettled)
        assertEquals(0, asked)
    }

    /** Android gives no word for a frame, over and over, and then it does. */
    @Test fun aWordThatNeverComesIsAskedForAgain() {
        repeat(5) { val _ = draws()!! }
        assertFalse(frames.isSettled)
        settles()
        assertTrue(frames.isSettled)
        assertEquals(1, notes)
    }

    @Test fun anotherWindowBeginsAnew() {
        settles()
        frames.clear()
        assertFalse(frames.isSettled)
        val late = List(2) { draws()!! }
        frames.clear()
        late.forEach { it() }
        assertFalse(frames.isSettled)
        settles()
        assertTrue(frames.isSettled)
        assertEquals(3, notes)
    }
}
