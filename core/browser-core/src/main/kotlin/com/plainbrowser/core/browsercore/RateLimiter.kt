package com.plainbrowser.core.browsercore

import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** So many in so much time, and the time slides (iOS: `RateLimiter`). One that is refused does not count. */
class RateLimiter(private val limit: Int, private val window: Duration, private val clock: TimeSource) {
    private val recent = ArrayDeque<TimeMark>()

    fun allows(): Boolean {
        while (recent.isNotEmpty() && recent.first().elapsedNow() >= window) recent.removeFirst()
        if (recent.size >= limit) return false
        recent.addLast(clock.markNow())
        return true
    }
}
