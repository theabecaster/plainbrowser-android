package com.plainbrowser.testing.support

/** One frame of the app in a trace: when it began, when the system wanted it, and when it was ready. Nanoseconds of the trace's clock. */
data class Frame(val start: Long, val deadline: Long, val end: Long, val isShown: Boolean = true)

/** What the frames of one motion say (docs/plan/01, 2.13). `:benchmark` reads them from a trace; the arithmetic is here, where a test needs no phone. */
object Frames {
    /** Deadlines closer than this are of one refresh. Two surfaces that draw for the same one had deadlines up to 81 ns apart on a phone. */
    private const val ONE_REFRESH = 1_000_000L

    private class Refresh(val deadline: Long, val late: Long)

    /** The refreshes that frames were wanted for, each as late as the latest of its frames. */
    private fun refreshes(frames: List<Frame>): List<Refresh> = buildList {
        for (frame in frames.sortedBy { it.deadline }) {
            val late = shownAt(frame, frames) - frame.deadline
            val same = lastOrNull()?.takeIf { frame.deadline - it.deadline < ONE_REFRESH }
            if (same == null) add(Refresh(frame.deadline, late)) else set(lastIndex, Refresh(same.deadline, maxOf(same.late, late)))
        }
    }

    /**
     * A frame that never came lasts until the first that took its place, and that one was ready after it: what the system draws alone, a ripple,
     * goes on in time while the main thread stands still.
     */
    private fun shownAt(frame: Frame, frames: List<Frame>): Long = if (frame.isShown) frame.end else
        frames.filter { it.isShown && it.deadline >= frame.deadline && it.end >= frame.end }.minOfOrNull { it.end } ?: frame.end

    /** How long after its deadline the picture of each refresh was ready, in their order; below 0 is in time. */
    fun lateness(frames: List<Frame>): List<Long> = refreshes(frames).map { it.late }

    /**
     * Milliseconds of hitch in a second of motion, or null for less than two refreshes. One counts for what it is later than the one before
     * it: a row that is equally late moves evenly, and only its first one was seen.
     */
    fun hitchMsPerS(frames: List<Frame>): Double? {
        val late = lateness(frames).map { it.coerceAtLeast(0) }
        if (late.size < 2) return null
        val hitch = (listOf(0L) + late).zipWithNext { before, now -> (now - before).coerceAtLeast(0) }.sum()
        return hitch * 1000.0 / (frames.maxOf { it.end } - frames.minOf { it.start })
    }

    /** The time between two refreshes that most of them have: the refresh rate in use. */
    fun periodMs(frames: List<Frame>): Double? {
        val apart = refreshes(frames).map { it.deadline }.zipWithNext { a, b -> b - a }.sorted()
        return apart.getOrNull(apart.size / 2)?.let { it / 1e6 }
    }
}

/** A piece of work on the main thread. */
data class WorkSlice(val name: String, val length: Long)

/** Calls to other processes that the main thread waited for. */
data class Calls(val count: Int, val ms: Double)

/** The check of plan 01, 2.3: how long the main thread was busy with anything but a frame, and what it asked of other processes. */
object MainThread {
    /** A frame and the finger that moves it are judged by [Frames]. */
    private val motion = listOf("Choreographer#", "deliverInputEvent", "dispatchInputEvent")

    /** [outermost]: the slices of the main thread that lie in no other one. */
    fun longest(outermost: List<WorkSlice>): WorkSlice? = outermost.filter { slice -> motion.none(slice.name::startsWith) }.maxByOrNull { it.length }

    /** A call that waits for no answer costs the main thread nothing. */
    fun calls(slices: List<WorkSlice>): Calls = slices.filter { it.name == "binder transaction" }.let { all -> Calls(all.size, all.sumOf { it.length } / 1e6) }
}
