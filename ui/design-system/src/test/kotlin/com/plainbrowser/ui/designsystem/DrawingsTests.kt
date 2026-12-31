package com.plainbrowser.ui.designsystem

import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Test

class DrawingsTests {
    @Test fun `one is made once, and the one used longest ago goes first`() {
        val drawings = Drawings<Int, String>(2)
        val made = ArrayList<Int>()
        fun of(key: Int) = drawings.of(key) { made += key; "$key" }
        for (key in listOf(1, 2, 1, 3, 1, 2)) assertEquals("$key", of(key))
        assertEquals(listOf(1, 2, 3, 2), made)
    }

    @Test fun `one that another thread has made, or is at, is not made twice`() {
        val drawings = Drawings<Int, String>(4, wait = 10.seconds)
        drawings.ahead(1) { "ahead" }.run()
        assertEquals("ahead", drawings.of(1) { "late" })
        val began = CountDownLatch(1)
        val mayEnd = CountDownLatch(1)
        val work = drawings.ahead(2) { began.countDown(); mayEnd.await(); "ahead" }
        val other = thread { work.run() }
        began.await()
        // It ends only once the one who wants the drawing is waiting for it.
        val waits = Thread.currentThread()
        thread { while (waits.state != Thread.State.TIMED_WAITING) Thread.onSpinWait(); mayEnd.countDown() }
        assertEquals("waited for", "ahead", drawings.of(2) { "late" })
        other.join()
    }

    @Test fun `one that no thread came to is made at once, and not again afterwards`() {
        val drawings = Drawings<Int, String>(4)
        val made = ArrayList<String>()
        val work = drawings.ahead(1) { made += "x"; "it" }
        assertEquals("it", drawings.of(1) { "another" })
        work.run()
        assertEquals(listOf("x"), made)
    }

    /** Somebody left the mark on the thread that lays the bar out: it is no reason to end the app, and it stays for whoever asks for it. */
    @Test(timeout = 10_000) fun `an interrupted thread makes its own, and stays interrupted`() {
        val drawings = Drawings<Int, String>(4)
        val never = CountDownLatch(1)
        val began = CountDownLatch(1)
        val stuck = drawings.ahead(1) { began.countDown(); never.await(); "never" }
        val _ = thread(isDaemon = true) { stuck.run() }
        began.await()
        Thread.currentThread().interrupt()
        val drawn = drawings.of(1) { "own" }
        assertEquals("the mark", true, Thread.interrupted())
        assertEquals("own", drawn)
        assertEquals("and kept", "own", drawings.of(1) { "another" })
    }

    @Test(timeout = 10_000) fun `a thread that is stuck, or fails, holds nobody up`() {
        val drawings = Drawings<Int, String>(4)
        val never = CountDownLatch(1)
        val began = CountDownLatch(1)
        val stuck = drawings.ahead(1) { began.countDown(); never.await(); "never" }
        val _ = thread(isDaemon = true) { stuck.run() }
        began.await()
        assertEquals("own", drawings.of(1) { "own" })
        assertEquals("and kept", "own", drawings.of(1) { "another" })
        drawings.ahead(2) { error("no memory") }.run()
        assertEquals("own", drawings.of(2) { "own" })
    }
}
