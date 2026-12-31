package com.plainbrowser.testing.phone

import android.view.MotionEvent
import kotlin.math.abs
import org.junit.Assume.assumeTrue

/** What the display got of something that a finger pushes and a spring then moves, frame by frame. */
class MovingFrames {
    private val times = mutableListOf<Long>()
    private val places = mutableListOf<Float>()
    private val heard = mutableListOf<String>()

    val lastTime get() = times.lastOrNull()

    /**
     * @param time of the frame, in nanoseconds
     * @param place where it is drawn, in pixels
     * @param touch the last one that the window heard of, "action:y"
     */
    fun add(time: Long, place: Float, touch: String) {
        times += time
        places += place
        heard += touch
    }

    /**
     * Fails where a frame was held: it stands between two that move the same way, for one frame or for a few. Under the slop, at the end and between two fingers it rests for
     * longer, and under a finger of which the window heard nothing new it is right to stand: the test sent its touch too late.
     *
     * @return false when so many frames were lost that they say nothing: a busy Mac takes them from its emulator. On a phone that fails.
     */
    fun checkNoneIsHeld(isEmulator: Boolean): Boolean {
        val steps = places.zipWithNext { a, b -> abs(b - a) }
        val held = mutableListOf<IntRange>()
        val unheard = mutableListOf<IntRange>()
        var at = 0
        while (at < steps.size) {
            if (steps[at] >= STILL) { at++; continue }
            var end = at
            while (end + 1 < steps.size && steps[end + 1] < STILL) end++
            // A spring that overshoots turns round, and one step there may be as short as none.
            val turns = end == at && at > 0 && at < steps.lastIndex && (places[at] - places[at - 1]) * (places[at + 2] - places[at + 1]) < 0
            if (!turns && at > 0 && end < steps.lastIndex && steps[at - 1] > MOVES && steps[end + 1] > MOVES && end - at < FEW) {
                if ((at..end).any { heard[it + 1] != heard[it] || heard[it].startsWith("${MotionEvent.ACTION_UP}:") }) held += at..end else unheard += at..end
            }
            at = end + 1
        }
        val beat = times.zipWithNext { a, b -> b - a }.sorted().let { it[it.size / 2] }
        val lost = times.zipWithNext { a, b -> (b - a + beat / 2) / beat - 1 }.sum()
        fun named(which: List<IntRange>) = which.map { "$it (${(times[it.first + 1] - times.first()) / 1_000_000} ms)" }
        says = "${times.size} frames of ${beat / 1000} us, $lost lost, held ${named(held)}, still without a touch ${named(unheard)}"
        // First of all: one that is held is a fault however busy the machine is.
        if (held.isNotEmpty()) throw AssertionError("held frames: $says; about each: ${held.map { range -> (range.first - 1..range.last + 2).map { "${places[it]} at ${heard[it]}" } }}")
        if (lost <= times.size / 50) return true
        if (!isEmulator) throw AssertionError("$lost of ${times.size} frames lost")
        return false
    }

    /** The numbers of the last look, for a person to read. */
    var says = ""
        private set

    companion object {
        private const val STILL = 0.5f
        private const val MOVES = 3
        private const val FEW = 6
        const val TRIES = 3

        /** Skips a test only when the machine was too busy each time. */
        fun check(isEmulator: Boolean, note: (String) -> Unit, run: () -> MovingFrames) {
            repeat(TRIES) {
                val frames = run()
                val counts = try { frames.checkNoneIsHeld(isEmulator) } finally { note(frames.says) }
                if (counts) return
                note("too busy")
            }
            assumeTrue("the machine was too busy $TRIES times", false)
        }
    }
}
