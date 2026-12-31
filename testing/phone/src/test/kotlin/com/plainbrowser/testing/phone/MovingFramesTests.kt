package com.plainbrowser.testing.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.AssumptionViolatedException
import org.junit.Test

class MovingFramesTests {
    /** A finger for the first half, a spring for the second, 10 pixels a frame. [stands]: frames in which it is where it was. [loses]: frames that never came. */
    private fun frames(stands: Set<Int> = emptySet(), loses: Set<Int> = emptySet(), unheard: Set<Int> = emptySet()) = MovingFrames().apply {
        var place = 0f
        var touch = "2:0"
        for (at in 0 until 100) {
            if (at !in stands) place += 10
            if (at == 50) touch = "1:500" else if (at < 50 && at !in unheard) touch = "2:$at"
            if (at !in loses) add(at * 16_666_667L, place, touch)
        }
    }

    private val many = (60..70).toSet()

    @Test fun oneThatMovesInEveryFrameIsFine() {
        for (isEmulator in listOf(true, false)) assertTrue(frames().checkNoneIsHeld(isEmulator))
    }

    @Test fun aHeldFrameFailsUnderTheFingerAndUnderTheSpring() {
        for (at in listOf(setOf(20), setOf(51), setOf(80), setOf(80, 81))) for (isEmulator in listOf(true, false)) {
            val fault = assertThrows("$at", AssertionError::class.java) { frames(stands = at).checkNoneIsHeld(isEmulator) }
            assertTrue("${fault.message}", "held frames" in "${fault.message}")
        }
    }

    /** The sheet's spring at its lowest point, as an emulator drew it. The same steps in one direction are a hold. */
    @Test fun aSpringMayTurnRound() {
        fun after(vararg places: Float) = MovingFrames().apply { places.forEachIndexed { at, place -> add(at * 16_666_667L, place, "1:242") } }
        assertTrue(after(146f, 135.35f, 130.2f, 130.39f, 133.53f, 139f).checkNoneIsHeld(isEmulator = true))
        for (held in listOf(after(146f, 135.35f, 130.2f, 130.01f, 126.87f, 121f), after(146f, 135.35f, 130.2f, 130.39f, 130.4f, 133.53f, 139f))) {
            assertThrows(AssertionError::class.java) { held.checkNoneIsHeld(isEmulator = true) }
        }
    }

    @Test fun oneThatWaitsForALateTouchIsNotHeld() = assertTrue(frames(stands = setOf(20), unheard = setOf(20)).checkNoneIsHeld(isEmulator = true))

    @Test fun lostFramesFailOnAPhoneAndSayNothingOnAnEmulator() {
        assertFalse(frames(loses = many).checkNoneIsHeld(isEmulator = true))
        val fault = assertThrows(AssertionError::class.java) { frames(loses = many).checkNoneIsHeld(isEmulator = false) }
        assertEquals("11 of 89 frames lost", fault.message)
        // One in fifty is allowed on both.
        for (isEmulator in listOf(true, false)) assertTrue(frames(loses = setOf(60)).checkNoneIsHeld(isEmulator))
    }

    @Test fun aHeldFrameFailsHoweverManyWereLost() {
        var runs = 0
        val fault = assertThrows(AssertionError::class.java) { MovingFrames.check(isEmulator = true, note = {}) { runs++; frames(stands = setOf(20), loses = many) } }
        assertTrue("${fault.message}", "held frames" in "${fault.message}")
        assertEquals("and is not tried again", 1, runs)
    }

    @Test fun onlyAThirdBusyRunSkips() {
        for (busy in 0..3) {
            var runs = 0
            val check = { MovingFrames.check(isEmulator = true, note = {}) { frames(loses = if (runs++ < busy) many else emptySet()) } }
            if (busy < 3) check() else assertThrows(AssumptionViolatedException::class.java) { check() }
            assertEquals(minOf(busy + 1, 3), runs)
        }
    }
}
