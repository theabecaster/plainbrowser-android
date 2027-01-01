package com.plainbrowser.ui.tabgallery

import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** CardMotion.swift: what the iPhone's TabGalleryViewTests ask of it, and what its comments promise. */
class CardMotionTests {
    private val stage = TestStage()
    private var frames = 0
    private val motion = CardMotion { frames++ }
    private val card = UUID.randomUUID()

    @Test fun aCardStandsWhereItWasAndSpringsToItsPlace() {
        motion.displace(card, 1.0)
        assertEquals(1.0, motion.slotOffset(card), 0.0)
        var isOver = false
        motion.run(stage) { isOver = true }
        // The first frame takes the time alone.
        stage.frame(0.2)
        assertEquals(1.0, motion.slotOffset(card), 0.0)
        assertFalse(isOver)
        val count = stage.rest()
        assertTrue("$count frames", count in 20..90)
        assertEquals(0.0, motion.slotOffset(card), 0.0)
        assertTrue(isOver)
        assertFalse(motion.isRunning)
    }

    @Test fun aSecondChangeAddsToTheFirstWithoutAJump() {
        motion.displace(card, 1.0)
        motion.run(stage)
        repeat(6) { stage.frame() }
        val before = motion.slotOffset(card)
        stage.frame()
        val step = motion.slotOffset(card) - before
        val at = motion.slotOffset(card)
        motion.displace(card, 1.0)
        motion.run(stage)
        assertEquals(at + 1, motion.slotOffset(card), 1e-9)
        // It keeps its speed: the next step is as long as the last, and a little longer for the longer way.
        stage.frame()
        val next = motion.slotOffset(card) - at - 1
        assertTrue("$step, then $next", next < step * 0.8 && next > step * 3)
    }

    @Test fun aNewCardGrowsInAndTheScrollEasesBack() {
        motion.grow(card)
        motion.shiftScroll(120.0)
        assertEquals(0.0, motion.appearance(card), 0.0)
        assertEquals(120.0, motion.scrollShift, 0.0)
        assertTrue(motion.hasMovingCards)
        motion.run(stage)
        repeat(10) { stage.frame() }
        assertTrue(motion.appearance(card) in 0.1..0.999)
        assertTrue(motion.scrollShift in 0.1..119.0)
        stage.rest()
        assertEquals(1.0, motion.appearance(card), 0.0)
        assertEquals(0.0, motion.scrollShift, 0.0)
    }

    @Test fun aLateFrameMovesItByAThirtiethOfASecondAtMost() {
        fun after(wait: Double): Double {
            val motion = CardMotion {}
            motion.displace(card, 1.0)
            motion.run(stage)
            stage.frame()
            stage.frame(wait)
            return motion.slotOffset(card).also { motion.reset() }
        }
        assertEquals(after(1.0 / 30), after(0.5), 1e-6)
    }

    @Test fun withLessMovementEverythingIsThereAtOnce() {
        stage.reducesMotion = true
        motion.displace(card, 2.0)
        motion.grow(card)
        var isOver = false
        motion.run(stage) { isOver = true }
        assertTrue(isOver)
        assertEquals(1, frames)
        assertFalse(motion.hasMovingCards)
        assertFalse(stage.asksForFrames)
    }

    @Test fun whoWaitsIsToldOnceAlsoWhenItIsPutDown() {
        var told = 0
        motion.run(stage) { told++ }
        assertEquals("nothing to move", 1, told)
        motion.displace(card, 1.0)
        motion.run(stage) { told++ }
        motion.run(stage) { told++ }
        assertEquals(1, told)
        motion.reset()
        assertEquals(3, told)
        stage.rest()
        assertEquals(3, told)
    }

    @Test fun oneThatLeftIsForgotten() {
        motion.displace(card, 1.0)
        motion.grow(card)
        motion.forget(card)
        assertFalse(motion.hasMovingCards)
        assertEquals(1.0, motion.appearance(card), 0.0)
    }
}
