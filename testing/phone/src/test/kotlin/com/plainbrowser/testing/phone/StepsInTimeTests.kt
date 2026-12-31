package com.plainbrowser.testing.phone

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StepsInTimeTests {
    /** 100 pixels in 200 ms at one speed, seen at these times. */
    private fun seen(vararg at: Int, place: (Int) -> Float = { (it / 2f).coerceIn(0f, 100f) }) = StepsInTime(fastest = 600.0).apply {
        for (ms in at) add(ms * 1_000_000L, place(ms))
    }

    private val inTime = IntArray(20) { it * 16 }

    @Test fun framesInTimeAreRight() = assertTrue(seen(*inTime).checkNoJump())

    @Test fun aStallIsNoJumpAndSaysNothing() = assertFalse(seen(0, 16, 32, 180, 196, 212).checkNoJump())

    @Test fun aStallAtRestIsNothing() = assertTrue(seen(*inTime, 900).checkNoJump())

    @Test fun aJumpIsAFault() {
        assertThrows(AssertionError::class.java) { seen(*inTime) { if (it < 100) 0f else 100f }.checkNoJump() }
        // With a stall somewhere else too.
        assertThrows(AssertionError::class.java) { seen(0, 16, 32, 180, 196, 212) { if (it < 200) 0f else 100f }.checkNoJump() }
    }

    @Test fun whatStandsIsAFault() { assertThrows(AssertionError::class.java) { seen(*inTime) { 0f }.checkNoJump() } }
}
