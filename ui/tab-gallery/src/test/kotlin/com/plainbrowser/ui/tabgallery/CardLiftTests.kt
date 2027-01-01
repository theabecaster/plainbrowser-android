package com.plainbrowser.ui.tabgallery

import com.plainbrowser.core.browsercore.HapticKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The swipe up that closes a card (TabGalleryLayoutTests.swift, CardSwipeTests). */
class CardLiftTests {
    private val stage = TestStage()
    private val height = 560.0
    private fun closes(offset: Double, speed: Double) = CardSwipe.closes(offset, speed, height)

    @Test fun aCardClosesByItsWayOrItsSpeed() {
        assertFalse("small and slow", closes(-60.0, -100.0))
        assertFalse(closes(-150.0, 0.0))
        assertTrue("past two fifths", closes(-230.0, 0.0))
        assertTrue("a flick, however short", closes(-20.0, -900.0))
        assertTrue("where it would have come to", closes(-180.0, -490.0))
        assertFalse("flicked back down", closes(-300.0, 500.0))
        assertTrue("slowly down, and still far up", closes(-300.0, 200.0))
    }

    @Test fun aThumbsArcIsALiftAndDownwardItTakesMore() {
        assertTrue(CardSwipe.isLift(across = 10.0, down = -6.0))
        assertFalse(CardSwipe.isLift(across = 10.0, down = -5.0))
        assertTrue(CardSwipe.isLift(across = -10.0, down = 11.0))
        assertFalse(CardSwipe.isLift(across = -10.0, down = 9.0))
    }

    @Test fun downwardACardGivesLessAndLess() {
        assertEquals(-100.0, CardSwipe.offset(-100.0, height), 0.0)
        val down = CardSwipe.offset(100.0, height)
        assertTrue("$down", down in 1.0..99.0)
        assertTrue(CardSwipe.offset(10_000.0, height) < height)
        for (way in listOf(-80.0, 0.0, 40.0, 300.0)) assertEquals(way, CardSwipe.way(CardSwipe.offset(way, height), height), 1e-6)
    }

    @Test fun itDoesNotJumpAsItIsTakenAndIsSoonUnderTheFinger() {
        val lift = CardLift(height) {}
        lift.begin(-8.0)
        assertEquals(0.0, lift.offset, 0.0)
        val _ = lift.drag(-14.0)
        assertEquals(-10.0, lift.offset, 1e-6)
        val _ = lift.drag(-20.0)
        assertEquals(-20.0, lift.offset, 1e-6)
    }

    @Test fun theLineIsFeltOnceEachWay() {
        val lift = CardLift(height) {}
        lift.begin(0.0)
        assertNull(lift.drag(-223.0))
        assertEquals(HapticKind.Threshold, lift.drag(-225.0))
        assertNull(lift.drag(-400.0))
        assertNull("a finger that rests on the line", lift.drag(-216.0))
        assertEquals(HapticKind.Selection, lift.drag(-213.0))
    }

    @Test fun aCardThatIsKeptSpringsBackAndCanBeCaughtOnItsWay() {
        var back = 0
        var frames = 0
        val lift = CardLift(height) { frames++ }
        lift.begin(0.0)
        val _ = lift.drag(-300.0)
        assertFalse(lift.letGo(speed = 600.0))
        assertEquals("it was past the line", HapticKind.Selection, lift.goBack(600.0, stage) { back++ })
        repeat(6) { stage.frame() }
        assertEquals(6, frames)
        val at = lift.offset
        assertTrue("$at", at in -299.0..-20.0)
        lift.begin(-8.0)
        assertEquals("caught where it shows", at, lift.offset, 1e-6)
        stage.rest()
        assertEquals(at, lift.offset, 1e-6)
        assertEquals(0, back)
        val _ = lift.goBack(0.0, stage) { back++ }
        stage.rest()
        assertEquals(0.0, lift.offset, 0.0)
        assertEquals(1, back)
    }

    @Test fun aCardThatClosesIsThrownFromWhereItIsAsFastAsTheFingerWas() {
        val lift = CardLift(height) {}
        lift.begin(0.0)
        val _ = lift.drag(-120.0)
        assertTrue(lift.letGo(speed = -900.0))
        assertEquals(-900.0, lift.speed, 0.0)
        assertEquals(-120.0, lift.offset, 1e-6)
        val _ = lift.goBack(0.0, stage) {}
        assertEquals("another way out is not that flick", 0.0, lift.speed, 0.0)
    }
}
