package com.plainbrowser.ui.designsystem

import android.os.PowerManager
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a view asks of the display, and when paper may move. What needs a phone is in `MotionOnThePhoneTest`. */
class MotionPolicyTests {
    private var rate = View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT
    private var written = 0
    private val vote = FrameRateVote({ rate }, { rate = it; written++ })

    @Test fun `a view asks for the high rate until its last motion is over`() {
        vote.ask()
        assertEquals(View.REQUESTED_FRAME_RATE_CATEGORY_HIGH, rate, 0f)
        vote.ask()
        vote.takeBack()
        assertEquals("one still runs", View.REQUESTED_FRAME_RATE_CATEGORY_HIGH, rate, 0f)
        vote.takeBack()
        assertTrue("the default is not a number", rate.isNaN())
        assertEquals(2, written)
    }

    @Test fun `a rate of the view's own comes back`() {
        rate = 30f
        repeat(2) {
            vote.ask()
            vote.takeBack()
            assertEquals(30f, rate, 0f)
        }
    }

    @Test fun `paper steps aside for less movement, Battery Saver and heat`() {
        fun plays(reduces: Boolean = false, saves: Boolean = false, heat: Int = PowerManager.THERMAL_STATUS_NONE) = MotionPolicy.playsPaper(reduces, saves, heat)
        assertTrue(plays())
        assertTrue(plays(heat = PowerManager.THERMAL_STATUS_MODERATE))
        assertFalse(plays(heat = PowerManager.THERMAL_STATUS_SEVERE))
        assertFalse(plays(heat = PowerManager.THERMAL_STATUS_CRITICAL))
        assertFalse(plays(reduces = true))
        assertFalse(plays(saves = true))
    }
}
