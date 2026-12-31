package com.plainbrowser.platform.android

/**
 * How long frames have run without a pause. The rule of the iPhone's idle probe: what still runs after two seconds is past any transition
 * of Plain's, and is said again every ten. Times are milliseconds of one clock.
 */
internal class IdleStreak {
    sealed interface Look {
        data object Quiet : Look
        /** Frames have run for [age] since they began, or since the last input. */
        data class Busy(val age: Long) : Look
        /** What was reported has stopped, [age] after it began. */
        data class IdleAgain(val age: Long) : Look
    }

    private var began = NEVER
    private var last = NEVER
    private var lastInput = NEVER
    private var reported = NEVER
    /** How long a run took that was reported and is over, until a look has said so. */
    private var ended = NEVER

    @Synchronized fun frame(now: Long) {
        if (isOver(now)) close()
        if (last == NEVER) began = now
        last = now
    }

    @Synchronized fun input(now: Long) { lastInput = now }

    @Synchronized fun look(now: Long): Look {
        if (isOver(now)) close()
        if (ended != NEVER) return Look.IdleAgain(ended).also { ended = NEVER }
        if (last == NEVER) return Look.Quiet
        val age = now - maxOf(began, lastInput)
        if (age < REPORT_AGE || reported != NEVER && now - reported < REPEAT_EVERY) return Look.Quiet
        reported = now
        return Look.Busy(age)
    }

    private fun isOver(now: Long) = last != NEVER && now - last > PAUSE

    /** A pause ends the run and its report: the next frame begins a run of its own. */
    private fun close() {
        if (reported != NEVER) ended = last - began
        last = NEVER
        reported = NEVER
    }

    private companion object {
        const val NEVER = Long.MIN_VALUE
        const val REPORT_AGE = 2_000L
        const val REPEAT_EVERY = 10_000L
        /** Shorter than the caret's half second, longer than a slow frame. */
        const val PAUSE = 250L
    }
}
