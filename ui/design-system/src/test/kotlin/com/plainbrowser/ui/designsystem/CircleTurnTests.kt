package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.HapticKind
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The circle that says a round button is on (ShellUITests/OnCircleTests.swift). */
class CircleTurnTests {
    private val stage = TestStage()
    private val later = TestLater(stage)
    private val felt = mutableListOf<HapticKind>()
    private var frames = 0
    private val turn = CircleTurn(stage, later, { felt += it }) { frames++ }

    /** A press in a target of 48 with a glyph of 20, and the turn it asks for. */
    private fun tap(on: Boolean, isFelt: Boolean = true, x: Float = 4f, y: Float = -3f) {
        turn.pressed(x, y, isFelt)
        turn.pressEnded()
        turn.setOn(on, animated = true, reach = REACH)
    }

    private fun rest() = later.pass(1.seconds)

    @Test fun atRestItIsWholeOrNotThere() {
        assertEquals(0f, turn.share, 0f)
        turn.setOn(true, animated = false, reach = REACH)
        assertEquals(1f, turn.share, 0f)
        assertEquals(1f, turn.onInk, 0f)
        assertEquals(0f, turn.offInk, 0f)
        assertFalse(stage.asksForFrames)
        turn.setOn(false, animated = false, reach = REACH)
        assertEquals(0f, turn.share, 0f)
        assertEquals(1f, turn.offInk, 0f)
    }

    /** Every part of a turn takes the same spring, from where it stood to where it rests, and never goes back on its way. */
    @Test fun aTurnGoesFromWhereItStoodToWhereItRests() {
        for (on in listOf(true, false)) {
            tap(on)
            assertEquals("the first frame is the look it leaves", if (on) 0f else 1f, turn.share, 0f)
            val shares = mutableListOf(turn.share)
            while (stage.asksForFrames) {
                stage.frame(hz(120))
                shares += turn.share
            }
            assertEquals(if (on) 1f else 0f, shares.last(), 0f)
            assertTrue(shares.size > 20)
            assertTrue(shares.zipWithNext().all { (a, b) -> if (on) b >= a else b <= a })
        }
        assertEquals(0, stage.running)
    }

    /** Out of the glyph's own ink, not from beside it, however far off the finger is. */
    @Test fun itGrowsFromTheFinger() {
        tap(true, x = 4f, y = -3f)
        assertEquals(4f, turn.originX, 0f)
        assertEquals(-3f, turn.originY, 0f)
        rest()
        tap(false, x = -5f)
        rest()
        assertEquals("back to where it came from", 4f, turn.originX, 0f)
        tap(true, x = 20f, y = -20f)
        assertEquals(6f, turn.originX, 0f)
        assertEquals(-6f, turn.originY, 0f)
        rest()
        tap(false)
        rest()
        turn.setOn(true, animated = true, reach = REACH)
        assertEquals("with no finger from the middle", 0f, turn.originX, 0f)
    }

    @Test fun aTurnBackGoesOnFromWhatIsSeenToTheSamePoint() {
        tap(true, x = 4f)
        later.pass(80.milliseconds)
        val share = turn.share
        assertTrue(share in 0.1f..0.9f)
        tap(false, x = -5f)
        assertEquals(share, turn.share, 0f)
        later.pass(30.milliseconds)
        tap(true, x = -6f)
        assertEquals("it still turns", 4f, turn.originX, 0f)
        rest()
        assertEquals(1f, turn.share, 0f)
    }

    /** One haptic for a tap: on, the commit; off, the lighter tick; a quick second tap takes the first one's place. */
    @Test fun onlyATapIsFeltAndOnce() {
        tap(true)
        assertEquals(HapticKind.Tap, turn.pendingHaptic)
        tap(false)
        assertEquals("the turn back, not both", HapticKind.Selection, turn.pendingHaptic)
        turn.setOn(true, animated = true, reach = REACH)
        assertNull("it turned by itself", turn.pendingHaptic)
        tap(false, isFelt = false)
        assertNull("the pointer", turn.pendingHaptic)
        tap(false)
        assertNull("nothing turned", turn.pendingHaptic)
        turn.setOn(true, animated = true, reach = REACH)
        assertEquals("the same state again does not use the press up", HapticKind.Tap, turn.pendingHaptic)
        turn.pressed(0f, 0f, isFelt = true)
        turn.pressCancelled()
        turn.setOn(false, animated = true, reach = REACH)
        assertNull("a finger that slid away", turn.pendingHaptic)
        turn.pressed(0f, 0f, isFelt = true)
        turn.setOn(true, animated = false, reach = REACH)
        assertNull("nothing seen to turn", turn.pendingHaptic)
        rest()
        assertEquals(emptyList<HapticKind>(), felt)
    }

    @Test fun aTapThatWasRefusedLendsItsPressToNothing() {
        turn.pressed(4f, 0f, isFelt = true)
        later.pass(5.seconds)
        turn.pressEnded()
        later.pass(1.seconds)
        turn.setOn(true, animated = true, reach = REACH)
        assertNull(turn.pendingHaptic)
        assertEquals(0f, turn.originX, 0f)
        rest()
        turn.pressed(4f, 0f, isFelt = true)
        later.pass(5.seconds)
        turn.pressEnded()
        later.pass(900.milliseconds)
        turn.setOn(false, animated = true, reach = REACH)
        assertEquals("however long the finger was down", HapticKind.Selection, turn.pendingHaptic)
    }

    /** Its moment is the circle's own, and soon enough to be the tap's answer. */
    @Test fun theHapticIsWhereTheCirclePassesTheGlyph() {
        val reached = Motion.optionTurn.value(ToggleCircle.SIDE / 2.0, 0.0, Motion.optionTurnFelt.inWholeNanoseconds / 1e9)
        assertTrue(abs(reached - ToggleCircle.SIDE / 4) < 0.1)
        tap(true)
        later.pass(Motion.optionTurnFelt - 1.milliseconds)
        assertEquals(emptyList<HapticKind>(), felt)
        later.pass(2.milliseconds)
        assertEquals(listOf(HapticKind.Tap), felt)
        assertNull(turn.pendingHaptic)
        assertTrue(Motion.optionTurnFelt <= 120.milliseconds)
    }

    @Test fun withLessMovementTheCircleIsWholeAndTheLooksFade() {
        stage.reducesMotion = true
        turn.settle()
        tap(true)
        assertEquals(1f, turn.share, 0f)
        assertEquals(0f, turn.onInk, 0f)
        assertEquals(1f, turn.offInk, 0f)
        later.pass(100.milliseconds)
        assertEquals("about half way", 0.5f, turn.onInk, 0.2f)
        assertEquals(1f - turn.onInk, turn.offInk, 1e-6f)
        val ink = turn.onInk
        tap(false)
        assertEquals("from what is on the screen", ink, turn.onInk, 0f)
        rest()
        assertEquals(0f, turn.onInk, 0f)
        assertEquals(1f, turn.offInk, 0f)
        assertFalse(stage.asksForFrames)
        stage.reducesMotion = false
        turn.settle()
        assertEquals("the outline alone", 0f, turn.share, 0f)
        assertEquals(1f, turn.onInk, 0f)
    }

    /** The setting can change with nobody there to tell the button. */
    @Test fun aTurnAsksForTheSettingItself() {
        stage.reducesMotion = true
        tap(true)
        assertEquals(1f, turn.share, 0f)
        assertEquals(0f, turn.onInk, 0f)
        rest()
        stage.reducesMotion = false
        tap(false)
        assertEquals("the circle, whole, goes back", 1f, turn.share, 0f)
        later.pass(100.milliseconds)
        assertTrue(turn.share in 0.05f..0.95f)
        rest()
        assertEquals(0f, turn.share, 0f)
    }

    @Test fun outOfSightItStandsWhereItWasGoing() {
        tap(true)
        stage.isShown = false
        stage.frame(hz(60))
        assertEquals(1f, turn.share, 0f)
        assertFalse(stage.asksForFrames)
        later.pass(1.seconds)
        assertEquals("nothing seen, nothing felt", emptyList<HapticKind>(), felt)
        turn.pressed(0f, 0f, isFelt = true)
        turn.setOn(false, animated = true, reach = REACH)
        assertEquals(0f, turn.share, 0f)
        assertNull(turn.pendingHaptic)
    }

    @Test fun aNudgeSwellsOnceAndRests() {
        turn.setOn(true, animated = false, reach = REACH)
        turn.nudge()
        var most = 0f
        var at = 0L
        val from = stage.time
        while (stage.asksForFrames) {
            stage.frame(hz(120))
            if (turn.swell > most) { most = turn.swell; at = stage.time - from }
        }
        assertEquals(1.45f, most, 0.01f)
        assertEquals(0.4, at / 0.7e9, 0.02)
        assertEquals(1f, turn.swell, 0f)
        stage.reducesMotion = true
        turn.nudge()
        var least = 1f
        while (stage.asksForFrames) {
            stage.frame(hz(120))
            assertEquals(1f, turn.swell, 0f)
            least = minOf(least, turn.dim)
        }
        assertEquals(0.35f, least, 0.01f)
        assertEquals(1f, turn.dim, 0f)
    }

    /** The disc and both glyphs keep clear room in the least target there is. */
    @Test fun theDiscStaysInItsTarget() {
        assertTrue(ToggleCircle.SIDE <= Metrics.controlSize)
        assertEquals(10f, ToggleCircle.radius(share = 0.5f, side = 40f), 0f)
        assertEquals(0.9f, ToggleCircle.scale(share = 0.5f, onScale = 0.8f), 1e-6f)
        assertEquals("on, the filled glyph has its own size", 0.8f, ToggleCircle.scale(share = 1f, onScale = 0.8f), 1e-6f)
        assertEquals("off, the outline has its own", 1f, ToggleCircle.scale(share = 0f, onScale = 0.8f), 1e-6f)
        assertEquals("two bubbles", 0.8f, ToggleCircle.bubbles(17f), 1e-6f)
        assertEquals("two larger bubbles", 0.72f, ToggleCircle.bubbles(21f), 1e-6f)
    }

    private companion object { const val REACH = 6f }

    /** Turned back in the middle it begins from the circle on the screen and from rest, as the iPhone's (`values(from:to:)` in OnCircle.swift). */
    @Test fun turnedBackItNeverGoesOnTheOldWay() {
        for (on in listOf(true, false)) {
            turn.setOn(!on, animated = false, reach = REACH)
            tap(on)
            repeat(10) { stage.frame(hz(120)) }
            val from = turn.share
            assertTrue("in the middle: $from", from in 0.1f..0.9f)
            val began = stage.time
            tap(!on)
            val goal = if (on) 0f else 1f
            repeat(20) {
                val before = turn.share
                stage.frame(hz(120))
                assertTrue("frame $it: $before, then ${turn.share}", if (on) turn.share <= before else turn.share >= before)
                assertEquals(from + (goal - from) * Motion.optionTurn.value(1.0, 0.0, (stage.time - began) / 1e9), turn.share.toDouble(), 1e-4)
            }
            rest()
        }
    }
}
