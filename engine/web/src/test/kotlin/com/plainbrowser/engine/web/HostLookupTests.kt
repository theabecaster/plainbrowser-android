package com.plainbrowser.engine.web

import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HostLookupTests {
    @Test fun onlyWhatIsThereComesBack() = runBlocking {
        val asked = AtomicInteger()
        val lookup = HostLookup {
            asked.incrementAndGet()
            it.startsWith("there")
        }
        assertEquals(setOf("there.example", "there.org"), lookup.resolving(listOf("there.example", "gone.example", "there.org", "there.example"), 30.seconds))
        assertEquals(3, asked.get(), "each name once")
        assertEquals(emptySet<String>(), lookup.resolving(emptyList(), 30.seconds))
    }

    /** Each waits for the other: one after the other would never end. */
    @Test fun allAreAskedAtOnce() = runBlocking {
        val both = CyclicBarrier(2)
        assertEquals(setOf("a.example", "b.example"), HostLookup { both.await() >= 0 }.resolving(listOf("a.example", "b.example"), 30.seconds))
    }

    @Test fun whoAnswersLateIsNotThereAndHoldsNobodyUp() = runBlocking {
        val end = CountDownLatch(1)
        try {
            assertEquals(setOf("quick.example"), HostLookup { host -> if (host == "slow.example") end.await(); true }.resolving(listOf("slow.example", "quick.example"), 200.milliseconds))
        } finally { end.countDown() }
    }
}
