package com.plainbrowser.core.signposts

import java.lang.management.ManagementFactory
import kotlin.concurrent.thread
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private enum class Answer { read, unreadable }

class SignposterTests {
    private val sink = RecordingSink()

    @AfterEach fun nobodyListens() = Signposter.install(SignpostSink.None)

    @Test fun anIntervalAndAnEventReachTheSink() {
        Signposter.install(sink)
        val open = Signposter.begin(Signposts.walletRead)
        Signposter.event(Signposts.haptic, Answer.read)
        Signposter.event(Signposts.walletShow)
        Signposter.end(Signposts.walletRead, open, Answer.unreadable)
        val cookie = open.cookie
        assertEquals(
            listOf("begin wallet.read $cookie", "event haptic (read)", "event wallet.show", "end wallet.read $cookie (unreadable)"), sink.said,
        )
    }

    /** Two of the same name at the same time must stay apart in the trace. */
    @Test fun everyIntervalHasItsOwnCookie() {
        Signposter.install(sink)
        val first = Signposter.begin(Signposts.navCommit)
        val second = Signposter.begin(Signposts.navCommit)
        assertNotEquals(first.cookie, second.cookie)
    }

    @Test fun anIntervalMayEndOnAnotherThread() {
        Signposter.install(sink)
        val open = Signposter.begin(Signposts.historyLoad)
        thread { Signposter.end(Signposts.historyLoad, open) }.join()
        assertEquals("end history.load ${open.cookie}", sink.said.last())
    }

    /** A trace that starts in the middle of an interval must not see an end without its beginning. */
    @Test fun whatBeganUnrecordedEndsUnrecorded() {
        sink.isRecording = false
        Signposter.install(sink)
        val open = Signposter.begin(Signposts.launch)
        Signposter.event(Signposts.haptic)
        assertEquals(Interval.None, open)
        sink.isRecording = true
        Signposter.end(Signposts.launch, open)
        assertEquals(emptyList<String>(), sink.said)
    }

    @Test fun whatBeganRecordedEndsThoughTheTraceIsOver() {
        Signposter.install(sink)
        val open = Signposter.begin(Signposts.launch)
        sink.isRecording = false
        Signposter.end(Signposts.launch, open)
        assertEquals(2, sink.said.size)
    }

    @Test fun aMeasuredBlockEndsWhenItThrows() {
        Signposter.install(sink)
        assertEquals(3, Signposter.interval(Signposts.archiveLoad) { 3 })
        assertThrows(IllegalStateException::class.java) { Signposter.interval(Signposts.archiveLoad) { error("no") } }
        assertEquals(listOf("begin", "end", "begin", "end"), sink.said.map { it.substringBefore(' ') })
    }

    /** The hot path: marks stay in the shipped app, so without a trace they must cost nothing that a collector has to clean up. */
    @Test fun withoutATraceNothingIsAllocated() {
        sink.isRecording = false
        Signposter.install(sink)
        fun marks(times: Int) = repeat(times) {
            val open = Signposter.begin(Signposts.tabSwipe)
            Signposter.event(Signposts.haptic, Answer.read)
            Signposter.end(Signposts.tabSwipe, open, Answer.read)
        }
        val here = Thread.currentThread().id
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        fun bytes(body: () -> Unit): Long {
            val before = threads.getThreadAllocatedBytes(here)
            body()
            return threads.getThreadAllocatedBytes(here) - before
        }
        marks(1_000)
        // The best of some rounds: the machine loads and compiles classes on this thread too, once, but an object of ours comes each time.
        val rounds = List(5) { bytes { marks(100_000) } }
        assertTrue(rounds.min() < 10_000, "under a byte for ten marks, not $rounds")
        // The measure itself: one small object each time is seen.
        val kept = arrayOfNulls<Any>(1)
        assertTrue(bytes { repeat(100_000) { kept[0] = Any() } } > 100_000)
    }
}
