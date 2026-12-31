package com.plainbrowser.testing.phone

import kotlin.math.abs

/**
 * Something that a spring moves, frame by frame, judged by the time of each frame: after a stall it is right to be far on, and with frames in time it is a jump.
 *
 * @param fastest that it can go, in pixels a second
 */
class StepsInTime(private val fastest: Double) {
    private val times = mutableListOf<Long>()
    private val places = mutableListOf<Float>()

    /** @param time of the frame, in nanoseconds; the first one is from before the motion */
    fun add(time: Long, place: Float) {
        times += time
        places += place
    }

    val says get() = places.indices.joinToString(prefix = "[", postfix = "]") { "${(times[it] - times[0]) / 1_000_000} ms: ${places[it]}" }

    /**
     * Fails at a jump, however busy the machine is.
     *
     * @return false when a stall inside the motion was so long that a jump would hide in it
     */
    fun checkNoJump(): Boolean {
        val waits = times.zipWithNext { a, b -> b - a }
        val steps = places.zipWithNext { a, b -> abs(b - a) }
        for ((at, step) in steps.withIndex()) {
            // The place may be read before the frame moves it, and is then that of the frame before.
            val time = waits[at] + (waits.getOrNull(at - 1) ?: waits[at])
            if (step > fastest * time / 1e9 + ROUNDING) throw AssertionError("it jumped by $step in ${time / 1_000_000} ms: $says")
        }
        val moving = steps.indices.filter { steps[it] > 0 }
        if (moving.isEmpty()) throw AssertionError("it never moved: $says")
        return (maxOf(0, moving.first() - 1)..moving.last()).none { waits[it] > STALL }
    }

    private companion object {
        const val ROUNDING = 2
        const val STALL = 50_000_000L
    }
}
