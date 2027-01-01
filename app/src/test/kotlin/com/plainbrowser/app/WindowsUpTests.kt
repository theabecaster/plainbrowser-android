package com.plainbrowser.app

import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Who may start something, and who waits for it. */
class WindowsUpTests {
    private val up = WindowsUp()
    private val window = UUID.randomUUID()
    private val went = mutableListOf<String>()

    private fun waits(name: String, of: UUID = window) = CoroutineScope(Dispatchers.Unconfined).launch {
        up.until(of)
        went += name
    }

    @Test fun whoeverComesWhileItIsAwayGoesOnWhenItIsBack() {
        val other = UUID.randomUUID()
        waits("a")
        waits("b").cancel()
        waits("other", of = other)
        assertFalse(up.isUp(window))
        up.came(window)
        assertTrue(up.isUp(window))
        waits("c")
        assertEquals(listOf("a", "c"), went)
        up.left(window)
        waits("d")
        assertEquals(listOf("a", "c"), went)
        up.came(window)
        assertEquals(listOf("a", "c", "d"), went)
    }

    @Test fun nobodyWaitsForAWindowThatHasGone() {
        up.came(window)
        up.left(window)
        waits("a")
        up.end(window)
        assertEquals(listOf("a"), went)
        assertFalse(up.isUp(window))
    }
}
