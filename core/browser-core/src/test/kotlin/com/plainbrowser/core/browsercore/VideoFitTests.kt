package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The size and bitrate a long video is sent at. */
class VideoFitTests {
    private fun fit(seconds: Double) = checkNotNull(VideoFit.plan(seconds)) { "no fit for $seconds s" }

    private fun lengths(from: Int) = (from..815 step 10).map { it.toDouble() }

    @Test fun whateverIsPlannedFitsTheLimit() {
        for (seconds in lengths(5)) {
            val bytes = (fit(seconds).bitrate + FixedChoices.messagesVideoSoundBitrate).toDouble() * seconds / 8
            assertTrue(bytes <= FixedChoices.messagesVideoMaxBytes * FixedChoices.messagesVideoFill + 1, "$seconds s")
        }
    }

    @Test fun aLongerVideoIsNeverLargerOrFiner() {
        var last = fit(10.0)
        assertEquals(1280, last.longSide)
        for (seconds in lengths(15)) {
            val fit = fit(seconds)
            assertTrue(fit.longSide <= last.longSide, "$seconds s")
            assertTrue(fit.longSide < last.longSide || fit.bitrate <= last.bitrate, "$seconds s")
            last = fit
        }
    }

    @Test fun onlyAVideoNoSizeFitsIsRefused() {
        // Where it ends: a little over 13 and a half minutes.
        assertNotNull(VideoFit.plan(815.0))
        assertNull(VideoFit.plan(816.0))
        val hour = 3600.0
        assertNull(VideoFit.plan(hour))
        assertFalse(VideoFit.canSend(seconds = hour, bytes = 2_000_000_000))
        assertTrue(VideoFit.canSend(seconds = 600.0, bytes = 2_000_000_000))
        // Small enough already: never refused for its length.
        assertTrue(VideoFit.canSend(seconds = hour, bytes = 60_000_000))
        // A length nobody could read is not a reason either.
        assertTrue(VideoFit.canSend(seconds = null, bytes = 2_000_000_000))
    }

    /** Android's own: Kotlin's `Int` is half as wide as Swift's, so the edges are held too. */
    @Test fun theLimitAndALengthOfNothing() {
        val limit = FixedChoices.messagesVideoMaxBytes - FixedChoices.messagesSealingRoom
        assertTrue(VideoFit.canSend(seconds = 3600.0, bytes = limit))
        assertFalse(VideoFit.canSend(seconds = 3600.0, bytes = limit + 1))
        assertFalse(VideoFit.canSend(seconds = 3600.0, bytes = Long.MAX_VALUE))
        assertTrue(VideoFit.canSend(seconds = 0.0, bytes = Long.MAX_VALUE))
        assertEquals(VideoFit(longSide = 1280, bitrate = 8_000_000), VideoFit.plan(0.0))
    }
}
