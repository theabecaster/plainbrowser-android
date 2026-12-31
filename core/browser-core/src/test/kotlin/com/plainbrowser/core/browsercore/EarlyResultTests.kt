package com.plainbrowser.core.browsercore

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EarlyResultTests {
    @Test fun whatIsThereIsTaken() {
        val result = EarlyResult<String>()
        result.give("heron")
        assertEquals("heron", result.take(0.seconds))
        assertEquals("heron", result.take(0.seconds), "and again")
    }

    @Test fun whatComesInTimeIsWaitedFor() {
        val result = EarlyResult<String>()
        val waiter = Thread.currentThread()
        val _ = thread {
            while (waiter.state != Thread.State.TIMED_WAITING) Thread.onSpinWait()
            result.give("heron")
        }
        assertEquals("heron", result.take(10.seconds))
    }

    @Test fun whatIsLateIsNotWaitedFor() = assertNull(EarlyResult<String>().take(5.milliseconds))

    /** It is known that nothing comes: nobody waits for it. */
    @Test fun nothingIsAnAnswerToo() {
        val result = EarlyResult<String>()
        result.give(null)
        val began = System.nanoTime()
        assertNull(result.take(10.seconds))
        assertEquals(0, (System.nanoTime() - began) / 5_000_000_000)
    }

    @Test fun oneThatIsLateIsToldOnce() {
        val result = EarlyResult<String>()
        val told = mutableListOf<String?>()
        val isTold = CountDownLatch(1)
        assertNull(result.take(0.seconds))
        result.whenThere { told += it; isTold.countDown() }
        thread { result.give("heron") }.join()
        assertTrue(isTold.await(10, TimeUnit.SECONDS), "it was told")
        assertEquals(listOf<String?>("heron"), told)
        result.whenThere { told += "$it at once" }
        assertEquals(listOf<String?>("heron", "heron at once"), told)
    }
}
