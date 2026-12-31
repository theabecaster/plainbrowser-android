package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RateLimiterTests {
    private val clock = TestTimeSource()
    private val limiter = RateLimiter(limit = 2, window = 2.seconds, clock = clock)

    private fun after(seconds: Int): Boolean {
        clock += seconds.seconds
        return limiter.allows()
    }

    @Test fun theTimeSlides() {
        assertEquals(listOf(true, true, false), listOf(after(0), after(1), after(0)))
        // The first is two seconds old, the second only one.
        assertEquals(listOf(true, false), listOf(after(1), after(0)))
    }

    @Test fun oneThatIsRefusedDoesNotCount() {
        assertEquals(listOf(true, true), listOf(after(0), after(0)))
        repeat(9) { assertEquals(false, limiter.allows()) }
        assertEquals(listOf(true, true, false), listOf(after(2), after(0), after(0)))
    }
}
