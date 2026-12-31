package com.plainbrowser.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The mark on a place that a help card opened (DesignSystem/PlaceMark.swift): one pulse, never a loop, and the look it found is the look it leaves. */
class PlaceMarkTests {
    private val stage = TestStage()
    private var wash = -1f
    private var scale = -1f
    private var ended = 0
    private val pulse = Pulse(stage, { wash = it }, { scale = it }) { ended++ }

    private fun pass(milliseconds: Int) = repeat(milliseconds * 120 / 1000) { stage.frame(hz(120)) }

    @Test fun itSwellsAndWashesOnceThenRests() {
        pulse.play(scales = true)
        var mostScale = 0f
        var mostWash = 0f
        while (stage.asksForFrames) {
            stage.frame(hz(120))
            mostScale = maxOf(mostScale, scale)
            mostWash = maxOf(mostWash, wash)
        }
        assertEquals(Motion.pulseScale.toFloat(), mostScale, 0.01f)
        assertEquals(1f, mostWash, 0.05f)
        assertEquals(1f, scale, 0f)
        assertEquals(0f, wash, 0f)
        assertEquals(1, ended)
        assertEquals(0, stage.running)
    }

    @Test fun oneTooWideForItOnlyWashes() {
        pulse.play(scales = false)
        while (stage.asksForFrames) {
            stage.frame(hz(120))
            assertTrue(scale == -1f || scale == 1f)
        }
        assertEquals(0f, wash, 0f)
        assertEquals(1, ended)
    }

    @Test fun withLessMovementTheTintAloneComesAndGoes() {
        stage.reducesMotion = true
        pulse.play(scales = true)
        pass(100)
        assertTrue(wash in 0.05f..1f)
        assertTrue(scale == -1f || scale == 1f)
        assertTrue("it is not over at once", stage.asksForFrames)
        while (stage.asksForFrames) stage.frame(hz(120))
        assertEquals(0f, wash, 0f)
        assertEquals(1, ended)
    }

    /** A second mark goes on from what is on the screen, and never takes the grown size for the rest. */
    @Test fun aSecondPulseKeepsTheFirstOnesRest() {
        pulse.play(scales = true)
        pass(110)
        val before = scale
        val tint = wash
        assertTrue(before > 1.005f)
        pulse.play(scales = true)
        assertEquals(before, scale, 0f)
        assertEquals(tint, wash, 0f)
        while (stage.asksForFrames) stage.frame(hz(120))
        assertEquals(1f, scale, 0f)
        assertEquals("one end for both", 1, ended)
        pulse.play(scales = true)
        pass(110)
        pulse.play(scales = false)
        while (stage.asksForFrames) stage.frame(hz(120))
        assertEquals("an earlier growth goes back", 1f, scale, 0f)
    }

    @Test fun outOfSightItIsOver() {
        pulse.play(scales = true)
        pass(60)
        stage.isShown = false
        stage.frame(hz(120))
        stage.frame(hz(120))
        assertEquals(1f, scale, 0f)
        assertEquals(0f, wash, 0f)
        assertEquals(1, ended)
        assertFalse(stage.asksForFrames)
    }

    /** In view: at least half of it, across and down. */
    @Test fun halfOfItIsEnoughToBeSeen() {
        assertTrue(PlaceSight.isSeen(width = 100f, height = 40f, seenWidth = 50f, seenHeight = 20f))
        assertFalse(PlaceSight.isSeen(100f, 40f, 49f, 40f))
        assertFalse(PlaceSight.isSeen(100f, 40f, 100f, 19f))
        assertFalse("nothing is no place", PlaceSight.isSeen(0f, 0f, 0f, 0f))
    }

    @Test fun aRowAsWideAsItsListDoesNotGrow() {
        assertTrue(PlaceSight.isTooWide(width = 60f, container = 100f, fraction = 0.6))
        assertFalse(PlaceSight.isTooWide(59f, 100f, 0.6))
        assertTrue("with nothing to compare with", PlaceSight.isTooWide(10f, 0f, 0.6))
    }

    /** Centred when it was out of view, and where it is when it was not. */
    @Test fun itIsBroughtToTheMiddle() {
        assertEquals(0f, PlaceSight.scroll(start = 10f, end = 50f, from = 0f, to = 400f), 0f)
        assertEquals("a pixel is no reason", 0f, PlaceSight.scroll(-1f, 40f, 0f, 400f), 0f)
        assertEquals(620f - 200f, PlaceSight.scroll(600f, 640f, 0f, 400f), 0f)
        assertEquals(-120f - 200f, PlaceSight.scroll(-140f, -100f, 0f, 400f), 0f)
        assertEquals("cut at the edge", 400f - 200f, PlaceSight.scroll(380f, 420f, 0f, 400f), 0f)
        assertEquals("inside a list's own margins", 500f - 250f, PlaceSight.scroll(480f, 520f, 100f, 400f), 0f)
    }
}
