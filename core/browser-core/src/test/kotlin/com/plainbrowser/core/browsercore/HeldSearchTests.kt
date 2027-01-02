package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** When the search comes over a new tab's start screen (iOS tests it through the whole browser: `StartMakingShellTests`). */
class HeldSearchTests {
    private val now = 5.hours
    private val delay = FixedChoices.newTabSheetDelay

    @Test fun nothingWaitsUnlessItIsHeld() {
        val search = HeldSearch()
        assertFalse(search.isWaiting(now))
        assertNull(search.made(now))
        assertFalse(search.isWaiting(now))
        assertFalse(search.bring(now))
    }

    /** However late that frame is. */
    @Test fun itWaitsForTheFirstFrameAndThenForTheDelay() {
        val search = HeldSearch()
        search.hold()
        assertTrue(search.isWaiting(now + 1.hours))
        assertEquals(now + delay, search.made(now))
        assertTrue(search.isWaiting(now + delay - 1.milliseconds))
        assertFalse(search.isWaiting(now + delay))
        assertFalse(search.bring(now + delay), "it has come by itself")
    }

    @Test fun whatAsksForItBringsItOnce() {
        val search = HeldSearch()
        search.hold()
        search.made(now)
        assertTrue(search.bring(now + 100.milliseconds))
        assertFalse(search.isWaiting(now + 100.milliseconds))
        assertFalse(search.bring(now + 100.milliseconds), "the next tap is a tap")
    }

    @Test fun aKeyBeforeTheFirstFrameCounts() {
        val search = HeldSearch()
        search.hold()
        assertTrue(search.bring(now))
        assertNull(search.made(now), "the frame that comes now holds nothing back")
        assertFalse(search.isWaiting(now))
    }

    @Test fun aSecondFrameDoesNotBeginTheWaitAgain() {
        val search = HeldSearch()
        search.hold()
        search.made(now)
        assertNull(search.made(now + 400.milliseconds))
        assertFalse(search.isWaiting(now + delay))
    }

    @Test fun theNextTabWaitsForItsOwnFrame() {
        val search = HeldSearch()
        search.hold()
        search.made(now)
        search.hold()
        assertTrue(search.isWaiting(now + 1.hours))
        assertEquals(now + 1.hours + delay, search.made(now + 1.hours))
    }
}
