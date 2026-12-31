package com.plainbrowser.ui.designsystem

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The finger whose long press opened a menu, by its places on the screen; it counts as moved past 10. */
class HeldFingerTests {
    private val held = HeldFinger(slop = 10f).apply { down(3, 100f, 100f); opens() }

    @Test fun oneThatOnlyLiftsChoosesNothing() {
        assertFalse(held.moves(3, 105f, 95f))
        assertFalse(held.lifts(3, 106f, 95f))
    }

    /** The menu came as the finger rested, so the first that is heard of it afterwards may be on a row. */
    @Test fun theFirstMoveCountsFromThePress() {
        assertTrue(held.moves(3, 100f, 160f))
        assertTrue("and back at the button it still points", held.moves(3, 100f, 100f))
        assertTrue(held.lifts(3, 100f, 160f))
    }

    @Test fun aLiftElsewhereIsAMoveToo() = assertTrue(held.lifts(3, 100f, 160f))

    @Test fun aSecondFingerEndsIt() {
        held.moves(3, 100f, 160f)
        held.end()
        assertFalse(held.moves(3, 100f, 200f))
        assertFalse(held.moves(4, 100f, 200f))
        assertFalse(held.lifts(4, 100f, 200f))
    }

    @Test fun anotherFingerIsNotIt() {
        assertFalse(held.moves(4, 100f, 160f))
        assertFalse(held.lifts(4, 100f, 160f))
    }

    @Test fun eachPressBeginsAnew() {
        held.lifts(3, 100f, 160f)
        assertFalse("it is up", held.moves(3, 100f, 200f))
        held.down(3, 100f, 200f)
        held.opens()
        assertFalse(held.moves(3, 100f, 205f))
    }

    /** The hold is the opening's that it made: a menu that takes its place by itself gets none of it. */
    @Test fun itEndsWithItsOpening() {
        held.moves(3, 100f, 160f)
        held.closes()
        held.opens()
        assertFalse(held.moves(3, 100f, 160f))
        assertFalse(held.lifts(3, 100f, 160f))
    }

    /** The last menu may still be on its way out as a finger comes down for the next. */
    @Test fun theEndOfAnEarlierOneIsNotItsEnd() {
        held.lifts(3, 100f, 100f)
        held.down(3, 100f, 100f)
        held.closes()
        assertFalse("no menu is its own yet", held.moves(3, 100f, 160f))
        held.opens()
        assertTrue(held.moves(3, 100f, 160f))
    }
}
