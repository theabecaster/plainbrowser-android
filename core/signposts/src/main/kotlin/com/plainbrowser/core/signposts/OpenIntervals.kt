package com.plainbrowser.core.signposts

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Intervals that begin in one call and end when the system says the interaction is done (a tap, then the keyboard at rest). One for each
 * name at a time. On the main thread only. [after] runs something there later.
 */
class OpenIntervals(private val after: (Duration, () -> Unit) -> Unit) {
    private enum class Unmet { superseded, timedOut }

    private val open = HashMap<String, Interval>()

    /**
     * Begins [name], until [arrived]. One that is still open ends first ("superseded"). One whose moment never comes ends after [limit]
     * ("timedOut"), so that it never stretches over a later interaction. [arrived] wants the interval back.
     */
    fun begin(name: Signpost, limit: Duration = 2.seconds): Interval {
        open.remove(name.text)?.let { Signposter.end(name, it, Unmet.superseded) }
        val interval = Signposter.begin(name)
        if (interval == Interval.None) return interval
        open[name.text] = interval
        after(limit) { if (open.remove(name.text, interval)) Signposter.end(name, interval, Unmet.timedOut) }
        return interval
    }

    /** The moment that [interval] waited for. A late one, whose interval is over, leaves the next one of that name alone. */
    fun arrived(name: Signpost, interval: Interval) {
        if (open.remove(name.text, interval)) Signposter.end(name, interval)
    }
}
