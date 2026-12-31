package com.plainbrowser.testing.support

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** The arithmetic behind the numbers of a trace, on frames written by hand: 10 ms each, so that every sum is plain. */
class TraceRulesTests {
    private val ms = 1_000_000L

    /** A frame wanted at the end of period [at], ready [late] ms after that. */
    private fun frame(at: Int, late: Long = -2, isShown: Boolean = true) = Frame(at * 10 * ms, (at + 1) * 10 * ms, (at + 1) * 10 * ms + late * ms, isShown)

    @Test fun framesInTimeAreNoHitch() {
        assertEquals(0.0, Frames.hitchMsPerS(List(100) { frame(it) }))
    }

    @Test fun oneLateFrameCountsForWhatItIsLate() {
        // 100 frames of 10 ms are one second; the last ends 2 ms before its deadline.
        val frames = List(100) { frame(it, if (it == 40) 25 else -2) }
        assertEquals(25 / 0.998, Frames.hitchMsPerS(frames)!!, 1e-9)
    }

    @Test fun aMotionThatBeginsLateHasAHitch() {
        assertEquals(10.0, Frames.hitchMsPerS(List(100) { frame(it, if (it < 5) 10 else 0) })!!, 1e-9)
    }

    @Test fun aRowOfFramesEquallyLateIsOneHitch() {
        val frames = List(100) { frame(it, if (it in 40..60) 10 else 0) }
        assertEquals(10.0, Frames.hitchMsPerS(frames)!!, 1e-9)
    }

    @Test fun framesThatCatchUpAndFallBackAreTwo() {
        val lateness = mapOf(40 to 10L, 41 to 4L, 42 to 9L)
        assertEquals(15.0, Frames.hitchMsPerS(List(100) { frame(it, lateness[it] ?: 0) })!!, 1e-9)
    }

    @Test fun aFrameEarlyBeforeALateOneTakesNothingAway() {
        val frames = List(100) { frame(it, when (it) { 39 -> -9; 40 -> 5; else -> 0 }) }
        assertEquals(5.0, Frames.hitchMsPerS(frames)!!, 1e-9)
    }

    @Test fun aFrameNeverShownIsLateUntilTheNextOne() {
        val frames = List(5) { frame(it, 0, isShown = it != 2) }
        assertEquals(listOf(0L, 0L, 10 * ms, 0L, 0L), Frames.lateness(frames))
        assertEquals(listOf(0L, 0L, 20 * ms, 10 * ms, 0L), Frames.lateness(List(5) { frame(it, 0, isShown = it !in 2..3) }), "one lost frame does not take the place of another")
        assertEquals(listOf(25 * ms, 20 * ms, 10 * ms), Frames.lateness(listOf(frame(0, 25), frame(1, 11, isShown = false), frame(2, 10))), "nor does an older one that comes later")
        assertEquals(listOf(0L, 10 * ms), Frames.lateness(listOf(frame(0, 0), frame(1, 10, isShown = false))))
    }

    /**
     * From a phone, in tenths of a ms: the main thread stood still for 34 ms while the ripple of a press went on, which the system draws without it.
     * The frame that was held was wanted at 690.1 and ready at 711.7, and the next one took its place.
     */
    @Test fun aHeldFrameIsNotHiddenByWhatIsDrawnWithoutTheMainThread() {
        fun recorded(start: Long, deadline: Long, end: Long, isShown: Boolean = true) = Frame(start * ms / 10, deadline * ms / 10, end * ms / 10, isShown)
        val held = recorded(6735, 6901, 7117, isShown = false)
        val ripple = listOf(recorded(6735, 6901, 6806), recorded(6818, 6984, 6901), recorded(6902, 7067, 6985), recorded(6985, 7151, 7059))
        val next = recorded(7068, 7234, 7119)
        for (row in listOf(ripple + held + next, listOf(next, held) + ripple.reversed())) {
            assertEquals((7119 - 6901) * ms / 10, Frames.lateness(row).max())
            assertEquals(21.8 * 1000 / 38.4, Frames.hitchMsPerS(row)!!, 1e-9)
            assertEquals(8.3, Frames.periodMs(row)!!, 1e-9)
        }
        assertEquals((7117 - 6901) * ms / 10, Frames.lateness(ripple + held).max())
    }

    /** Two surfaces draw for one refresh. On a phone their deadlines were equal, or 1 to 81 ns apart. */
    @Test fun twoFramesOfOneRefreshCountOnceAndForTheLaterOne() {
        for (apart in listOf(0L, 81L, -81L)) {
            val late = List(100) { frame(it, 10) }
            val ripple = List(100) { frame(it).run { copy(deadline = deadline + apart) } }
            for (row in listOf(late + ripple, ripple + late, late.zip(ripple) { a, b -> listOf(b, a) }.flatten())) {
                assertEquals(100, Frames.lateness(row).size)
                assertEquals(10 / 1.01, Frames.hitchMsPerS(row)!!, 1e-3)
                assertEquals(10.0, Frames.periodMs(row)!!, 1e-3)
            }
        }
    }

    @Test fun oneRefreshIsNoMotion() {
        assertNull(Frames.hitchMsPerS(listOf(frame(0), frame(0, 5))))
        assertNull(Frames.periodMs(listOf(frame(0), frame(0, 5))))
    }

    @Test fun theOrderInTheTraceDoesNotMatter() {
        val frames = List(100) { frame(it, if (it == 40) 25 else 0) }
        assertEquals(25.0, Frames.hitchMsPerS(frames.sortedBy { it.start % 70 })!!, 1e-9)
        val lost = List(5) { frame(it, 0, isShown = it != 2) }
        assertEquals(Frames.lateness(lost), Frames.lateness(lost.reversed()))
    }

    @Test fun oneFrameIsNoMotion() {
        assertNull(Frames.hitchMsPerS(listOf(frame(0))))
        assertNull(Frames.hitchMsPerS(emptyList()))
        assertNull(Frames.periodMs(listOf(frame(0))))
    }

    @Test fun thePeriodIsWhatMostFramesHave() {
        val frames = List(10) { frame(it) } + List(10) { frame(it + 50) }
        assertEquals(10.0, Frames.periodMs(frames))
    }

    @Test fun theLongestWorkIsNoFrameAndNoInput() {
        val slices = listOf(
            WorkSlice("Choreographer#doFrame 12", 90 * ms), WorkSlice("deliverInputEvent src=0x1002 eventTimeNano=1", 80 * ms),
            WorkSlice("dispatchInputEvent MotionEvent", 70 * ms), WorkSlice("bindApplication", 30 * ms), WorkSlice("activityStart", 40 * ms),
        )
        assertEquals(WorkSlice("activityStart", 40 * ms), MainThread.longest(slices))
        assertNull(MainThread.longest(slices.take(3)))
    }

    @Test fun onlyACallThatWaitsCountsAsACallToAnotherProcess() {
        val slices = listOf(
            WorkSlice("binder transaction", 3 * ms), WorkSlice("binder transaction", ms / 2), WorkSlice("binder transaction async", 9 * ms),
            WorkSlice("binder reply", 9 * ms),
        )
        assertEquals(Calls(2, 3.5), MainThread.calls(slices))
        assertEquals(Calls(0, 0.0), MainThread.calls(emptyList()))
    }
}
