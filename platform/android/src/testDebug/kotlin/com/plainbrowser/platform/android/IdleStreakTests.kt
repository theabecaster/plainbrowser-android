package com.plainbrowser.platform.android

import com.plainbrowser.platform.android.IdleStreak.Look
import org.junit.Assert.assertEquals
import org.junit.Test

/** What counts as "still running", without a phone. Times are milliseconds. */
class IdleStreakTests {
    private val streak = IdleStreak()

    private fun frames(from: Long, to: Long, every: Long = 16) = (from..to step every).forEach(streak::frame)

    @Test fun aTransitionIsNotReported() {
        frames(0, 600)
        assertEquals(Look.Quiet, streak.look(610))
        assertEquals(Look.Quiet, streak.look(5_000))
    }

    @Test fun whatRunsForTwoSecondsIsReportedAndAgainEveryTen() {
        frames(0, 1_990)
        assertEquals(Look.Quiet, streak.look(1_990))
        frames(1_990, 2_010)
        assertEquals(Look.Busy(2_005), streak.look(2_005))
        frames(2_010, 11_990)
        assertEquals(Look.Quiet, streak.look(11_990))
        frames(11_990, 12_010)
        assertEquals(Look.Busy(12_006), streak.look(12_006))
    }

    @Test fun theEndIsReportedOnceAndOnlyAfterAReport() {
        frames(0, 3_000)
        streak.look(3_000)
        assertEquals(Look.IdleAgain(2_992), streak.look(4_000))
        assertEquals(Look.Quiet, streak.look(5_000))
    }

    /** Another animation, begun before the next look, is a run of its own: the first one's end is said, and the second gets its own two seconds. */
    @Test fun aPauseEndsTheRunThoughNobodyLookedInIt() {
        frames(0, 2_100)
        assertEquals(Look.Busy(2_050), streak.look(2_050))
        frames(2_600, 4_560)
        assertEquals(Look.IdleAgain(2_096), streak.look(3_050))
        assertEquals(Look.Quiet, streak.look(4_050))
        frames(4_570, 4_640)
        assertEquals(Look.Busy(2_050), streak.look(4_650))
    }

    /** A finger that drags, and the fling it leaves, are no fault until two seconds after it. */
    @Test fun inputStartsTheClockAgain() {
        frames(0, 5_000)
        streak.input(4_000)
        assertEquals(Look.Quiet, streak.look(5_000))
        frames(5_000, 6_000)
        assertEquals(Look.Busy(2_000), streak.look(6_000))
    }

    /** The caret blinks for as long as a field has the focus, one frame each half second, as on the iPhone. */
    @Test fun aBlinkingCaretIsIdle() {
        frames(0, 20_000, every = 500)
        assertEquals(Look.Quiet, streak.look(20_000))
    }

    /** A callback that asks for a frame ten times a second is not. */
    @Test fun aSlowCallbackIsNotIdle() {
        frames(0, 3_000, every = 100)
        assertEquals(Look.Busy(3_000), streak.look(3_000))
    }
}
