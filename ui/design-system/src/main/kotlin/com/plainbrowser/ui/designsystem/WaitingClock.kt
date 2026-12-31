package com.plainbrowser.ui.designsystem

import android.view.Choreographer
import android.view.View

/** The one waiting rhythm (MotionKinds.swift, "Waiting"; docs/plan/03, TD-118), by the seconds since the wait began. */
object WaitingRhythm {
    private val period = Motion.typingDotPeriod.inWholeNanoseconds / 1e9
    private val stagger = Motion.typingDotStagger.inWholeNanoseconds / 1e9
    private val rise = Motion.typingDotActive.inWholeNanoseconds / 2e9
    private val breathPeriod = Motion.answerWaitPeriod.inWholeNanoseconds / 1e9

    /** How far up dot [index] of the three is, 0 to 1: up and down in its turn, then at rest. Its lift is this much of [Motion.typingDotLift],
     * and what holds the dots must leave them that room over them, or not clip. */
    fun dot(index: Int, seconds: Double): Double {
        val own = seconds - stagger * index
        if (own <= 0) return 0.0
        val at = own % period
        return when {
            at < rise -> Curve.EaseInOut.at(at / rise)
            at < rise * 2 -> 1 - Curve.EaseInOut.at(at / rise - 1)
            else -> 0.0
        }
    }

    /** The opacity of a dot that is [up] so far. */
    fun ink(up: Double) = Motion.typingDotRest + (1 - Motion.typingDotRest) * up

    /** The opacity of an answer that is being taken: out and in once a period. */
    fun breath(seconds: Double): Double {
        val at = seconds % breathPeriod / breathPeriod * 2
        val out = if (at < 1) Curve.EaseInOut.at(at) else 1 - Curve.EaseInOut.at(at - 1)
        return 1 - (1 - Motion.answerWaitRest) * out
    }
}

/**
 * The one clock of all that waits on a screen, so that typing dots and an answer on its way beat as one. It runs while something that waits is seen, at 60
 * frames a second at most, and never where the person asked for less movement: then what waits stands still.
 *
 * What goes out of sight is dropped with the next beat; it starts again as it comes back ([View.onVisibilityAggregated]). Main thread only.
 */
class WaitingClock internal constructor() {
    interface Wait {
        val stage: MotionStage
        /** Sets the look for this long after the first wait began ([WaitingRhythm]). Nothing that needs a layout. */
        fun beat(seconds: Double)
        /** Stands still, at [Motion.typingDotStill]. */
        fun rest()
    }

    private val waits = ArrayList<Wait>()
    private var asked: FrameClock? = null
    private var start = 0L
    /** When the next beat is due. */
    private var due = 0L
    private val frame = Choreographer.FrameCallback(::tick)

    fun beats(wait: Wait) = wait in waits

    /** Once is enough; another call changes nothing. */
    fun start(wait: Wait) {
        if (wait.stage.reducesMotion) {
            waits -= wait
            return wait.rest()
        }
        if (wait in waits || !wait.stage.isShown) return
        if (waits.isEmpty()) {
            start = wait.stage.clock.now()
            due = start
        }
        waits += wait
        ask(0)
    }

    fun stop(wait: Wait) { waits -= wait }

    private fun ask(wait: Long) {
        // A frame that was asked for is never taken back, and one is enough.
        if (asked != null) return
        asked = (waits.firstOrNull() ?: return).stage.clock.also { if (wait > 0) it.requestAfter(wait, frame) else it.request(frame) }
    }

    private fun tick(time: Long) {
        asked = null
        // A frame that comes a hair early is the one that was meant, and the next beat is a whole one from there. So is it after a stall.
        if (time >= due - HAIR) {
            due = if (time <= due + HAIR || time > due + BEAT) time + BEAT else due + BEAT
            beat(maxOf(time - start, 0) / 1e9)
        }
        ask(due - time - AHEAD)
    }

    private fun beat(seconds: Double) {
        // From the end, since a wait may go: no copy of the list for a frame.
        var at = waits.size - 1
        while (at >= 0) {
            val wait = waits[at]
            when {
                !wait.stage.isShown -> waits.removeAt(at)
                wait.stage.reducesMotion -> {
                    waits.removeAt(at)
                    wait.rest()
                }
                else -> wait.beat(seconds)
            }
            at = minOf(at, waits.size) - 1
        }
    }

    companion object {
        val shared by lazy(LazyThreadSafetyMode.NONE) { WaitingClock() }
        private const val BEAT = 1_000_000_000L / 60
        /** Displays do not beat to the nanosecond. */
        private const val HAIR = 500_000L
        /** A frame is asked for this long before it is due: less than one of 120 Hz, and enough for the display to get ready. */
        private const val AHEAD = 5_000_000L
    }
}
