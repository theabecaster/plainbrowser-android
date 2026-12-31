package com.plainbrowser.ui.designsystem

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The large picture of a small control while a finger holds it (docs/plan/03, 2.5 item 6; Large Content Viewer in the iPhone's decisions). */
class LargeLabelTests {
    private val waits = mutableListOf<Pair<Duration, () -> Unit>>()
    private val shown = mutableListOf<String?>()
    private val pressed = mutableListOf<String>()
    private val hold = 400.milliseconds

    private inner class Control(val name: String, override val hasMenu: Boolean = false, override val isEnabled: Boolean = true) : LargeLabelled {
        override val label get() = name
        override val glyph: Glyph? get() = null
        override fun press() { pressed += name }
    }

    private val back = Control("Back", hasMenu = true)
    private val messages = Control("Messages")
    private val more = Control("More")

    private fun turns(scale: Float = 2f) = LargeLabelTurns({ time, run ->
        val item = time to run
        waits += item
        { waits -= item }
    }, hold) { shown += it?.label }.also { it.fontScale = scale }

    private fun holdOn() { val all = waits.toList(); waits.clear(); all.forEach { assertEquals(hold, it.first); it.second() } }

    @Test fun aHoldShowsItAndLiftingPresses() = turns().run {
        down(messages)
        assertEquals(emptyList<String?>(), shown)
        holdOn()
        assertEquals(listOf<String?>("Messages"), shown)
        assertTrue(isShowing)
        assertTrue("the finger's own press would be a second one", up(messages))
        assertEquals(listOf("Messages", null), shown)
        assertEquals(listOf("Messages"), pressed)
        assertFalse(isShowing)
    }

    @Test fun aTapIsTheControlsOwn() = turns().run {
        down(messages)
        assertFalse(up(messages))
        holdOn()
        assertEquals(emptyList<String?>(), shown)
        assertEquals(emptyList<String>(), pressed)
    }

    @Test fun atUsualSizesNothingShows() {
        turns(1.35f).run { down(messages); holdOn(); assertFalse(isShowing) }
        turns(1.36f).run { down(messages); holdOn(); assertTrue(isShowing) }
    }

    @Test fun aControlWithAMenuOpensThatInstead() = turns().run {
        down(back)
        holdOn()
        assertFalse(isShowing)
        assertFalse(up(back))
    }

    @Test fun itFollowsTheFingerToTheNext() = turns().run {
        down(messages)
        holdOn()
        over(messages)
        over(more)
        over(more)
        assertEquals("told once for each", listOf<String?>("Messages", "More"), shown)
        assertTrue(up(more))
        assertEquals(listOf("More"), pressed)
    }

    /** A finger may lift elsewhere than its last move said. */
    @Test fun theLiftItselfSaysWhichOne() {
        turns().run {
            down(messages)
            holdOn()
            assertTrue(up(more))
            assertEquals(listOf("More"), pressed)
            assertEquals("the label goes, and shows no other first", listOf("Messages", null), shown)
        }
        pressed.clear()
        turns().run {
            down(messages)
            holdOn()
            assertTrue(up(null))
            assertEquals("off the controls", emptyList<String>(), pressed)
        }
    }

    @Test fun overOneWithAMenuItShowsThatToo() = turns().run {
        down(messages)
        holdOn()
        over(back)
        assertEquals(listOf<String?>("Messages", "Back"), shown)
        up(back)
        assertEquals("lifting is a press, never the menu", listOf("Back"), pressed)
    }

    @Test fun offTheControlsLiftingDoesNothing() = turns().run {
        down(messages)
        holdOn()
        over(null)
        assertEquals(listOf("Messages", null), shown)
        assertTrue(isShowing)
        assertTrue(up(null))
        assertEquals(emptyList<String>(), pressed)
        assertFalse(isShowing)
    }

    @Test fun aFingerThatLeavesBeforeItShowsBeginsNothing() = turns().run {
        down(messages)
        over(more)
        holdOn()
        assertEquals(emptyList<String?>(), shown)
        assertFalse(up(more))
    }

    @Test fun aDimmedControlShowsAndDoesNothing() = turns().run {
        val forward = Control("Forward", isEnabled = false)
        down(forward)
        holdOn()
        assertEquals(listOf<String?>("Forward"), shown)
        assertTrue(up(forward))
        assertEquals(emptyList<String>(), pressed)
    }

    @Test fun aTouchThatIsTakenAwayPressesNothing() = turns().run {
        down(messages)
        cancel()
        holdOn()
        assertEquals(emptyList<String?>(), shown)
        down(messages)
        holdOn()
        cancel()
        assertEquals(listOf("Messages", null), shown)
        assertEquals(emptyList<String>(), pressed)
        assertFalse(up(messages))
    }

    @Test fun aNewFingerForgetsTheOldOne() = turns().run {
        down(messages)
        down(more)
        assertEquals(1, waits.size)
        holdOn()
        assertEquals(listOf<String?>("More"), shown)
    }
}
