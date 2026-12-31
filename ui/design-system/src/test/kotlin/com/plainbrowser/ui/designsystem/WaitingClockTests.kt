package com.plainbrowser.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one waiting rhythm: someone types, an answer is on its way (docs/plan/03, TD-118; MotionKinds.swift, "Waiting"). */
class WaitingClockTests {
    private val stage = TestStage()

    private class Wait(override val stage: TestStage) : WaitingClock.Wait {
        var beats = mutableListOf<Double>()
        override fun beat(seconds: Double) { beats += seconds }
        override fun rest() { beats += Double.NaN }
    }

    private val period = Motion.typingDotPeriod.inWholeNanoseconds / 1e9
    private val stagger = Motion.typingDotStagger.inWholeNanoseconds / 1e9
    private val rise = Motion.typingDotActive.inWholeNanoseconds / 2e9

    @Test fun aDotRisesAndFallsThenRests() {
        assertEquals(0.0, WaitingRhythm.dot(0, 0.0), 1e-9)
        assertEquals(1.0, WaitingRhythm.dot(0, rise), 1e-9)
        assertEquals("ease in and out", 0.5, WaitingRhythm.dot(0, rise / 2), 1e-9)
        assertTrue(WaitingRhythm.dot(0, rise / 4) < 0.25)
        assertEquals("and down as it came", WaitingRhythm.dot(0, rise * 0.6), WaitingRhythm.dot(0, rise * 1.4), 1e-9)
        assertEquals(0.0, WaitingRhythm.dot(0, rise * 2), 1e-9)
        assertEquals(0.0, WaitingRhythm.dot(0, period * 0.9), 1e-9)
        assertEquals(1.0, WaitingRhythm.dot(0, period + rise), 1e-9)
    }

    @Test fun theDotsFollowOneAnother() {
        for (dot in 0..2) assertEquals(1.0, WaitingRhythm.dot(dot, stagger * dot + rise), 1e-9)
        assertEquals("the last waits for its turn", 0.0, WaitingRhythm.dot(2, stagger), 0.0)
        assertEquals("the wave ends before the next begins", 0.0, WaitingRhythm.dot(2, period - 1e-6), 1e-3)
    }

    @Test fun anAnswerBreathesOnceAPeriod() {
        assertEquals(1.0, WaitingRhythm.breath(0.0), 1e-9)
        assertEquals(Motion.answerWaitRest, WaitingRhythm.breath(period / 2), 1e-9)
        assertEquals((1 + Motion.answerWaitRest) / 2, WaitingRhythm.breath(period / 4), 1e-9)
        assertEquals(1.0, WaitingRhythm.breath(period), 1e-9)
        assertEquals(WaitingRhythm.breath(period * 0.3), WaitingRhythm.breath(period * 0.7), 1e-9)
    }

    @Test fun aDotsInkRunsFromRestToFull() {
        assertEquals(Motion.typingDotRest, WaitingRhythm.ink(0.0), 1e-9)
        assertEquals(1.0, WaitingRhythm.ink(1.0), 1e-9)
    }

    /** Two waits on one screen beat as one: the later joins in the middle of a wave. */
    @Test fun oneClockForAllThatWait() {
        val clock = WaitingClock()
        val first = Wait(stage)
        val second = Wait(stage)
        clock.start(first)
        repeat(30) { stage.frame(hz(60)) }
        clock.start(second)
        repeat(3) { stage.frame(hz(60)) }
        assertEquals(first.beats.takeLast(3), second.beats.takeLast(3))
        assertEquals(33.0 / 60, first.beats.last(), 1e-6)
        clock.stop(first)
        val count = first.beats.size
        stage.frame(hz(60))
        assertEquals(count, first.beats.size)
        clock.stop(second)
        stage.frame(hz(60))
        assertFalse("nobody waits, nothing runs", stage.asksForFrames)
        clock.start(first)
        stage.frame(hz(60))
        assertEquals("a new wait begins a new wave", 1.0 / 60, first.beats.last(), 1e-6)
    }

    /** Dots need no more than 60 frames a second, whatever else moves on a faster display. */
    @Test fun aFasterDisplaySkips() {
        for (rate in listOf(60, 72, 75, 90, 120, 144)) {
            val stage = TestStage()
            val clock = WaitingClock()
            val wait = Wait(stage)
            clock.start(wait)
            repeat(rate * 10) { stage.frame(hz(rate)) }
            assertTrue("$rate Hz: ${wait.beats.size} beats in ten seconds", wait.beats.size in 595..601)
            val steps = wait.beats.zipWithNext { a, b -> b - a }
            assertTrue("$rate Hz: evenly, ${steps.max()}", steps.max() < 1.0 / 60 + 1.0 / rate)
        }
    }

    /** Its frames come a quarter of a millisecond early, as those of some displays do. */
    @Test fun aDisplayALittleFastLosesNoBeat() {
        val clock = WaitingClock()
        val wait = Wait(stage)
        clock.start(wait)
        repeat(100) { stage.frame(hz(60) - 250_000) }
        assertEquals(100, wait.beats.size)
    }

    /** Between two beats a fast display is not woken for nothing. */
    @Test fun aFasterDisplayIsNotAskedForFramesInBetween() {
        val clock = WaitingClock()
        clock.start(Wait(stage))
        repeat(120) { stage.frame(hz(120)) }
        assertTrue("${stage.framesGiven} frames for 60 beats", stage.framesGiven in 58..62)
    }

    /** After a stall it goes on at its pace, and does not catch up. */
    @Test fun afterAStallItDoesNotCatchUp() {
        val clock = WaitingClock()
        val wait = Wait(stage)
        clock.start(wait)
        stage.frame(hz(120))
        stage.frame(1_000_000_000)
        val before = wait.beats.size
        repeat(12) { stage.frame(hz(120)) }
        assertEquals(6, wait.beats.size - before)
    }

    @Test fun oneThatComesBackAtOnceAsksForNoSecondFrame() {
        val clock = WaitingClock()
        val wait = Wait(stage)
        clock.start(wait)
        clock.stop(wait)
        clock.start(wait)
        assertEquals(1, stage.framesAsked)
    }

    @Test fun startedTwiceItBeatsOnce() {
        val clock = WaitingClock()
        val wait = Wait(stage)
        clock.start(wait)
        clock.start(wait)
        stage.frame(hz(60))
        assertEquals(1, wait.beats.size)
    }

    @Test fun oneThatIsNotSeenStopsAndNobodyElseDoes() {
        val clock = WaitingClock()
        val seen = Wait(stage)
        val hidden = Wait(TestStage().also { it.time = stage.time })
        clock.start(seen)
        clock.start(hidden)
        stage.frame(hz(60))
        hidden.stage.isShown = false
        repeat(2) { stage.frame(hz(60)) }
        assertEquals(1, hidden.beats.size)
        assertEquals(3, seen.beats.size)
        assertTrue(stage.asksForFrames)
        stage.isShown = false
        repeat(2) { stage.frame(hz(60)) }
        assertFalse("nothing seen, no frame asked for", stage.asksForFrames)
        assertFalse(clock.beats(seen))
    }

    @Test fun withLessMovementItStandsStill() {
        stage.reducesMotion = true
        val clock = WaitingClock()
        val wait = Wait(stage)
        clock.start(wait)
        assertTrue(wait.beats.single().isNaN())
        assertFalse(stage.asksForFrames)
        stage.reducesMotion = false
        clock.start(wait)
        stage.frame(hz(60))
        stage.reducesMotion = true
        stage.frame(hz(60))
        assertTrue("the setting changed on the way", wait.beats.last().isNaN())
        assertFalse(stage.asksForFrames)
    }
}
