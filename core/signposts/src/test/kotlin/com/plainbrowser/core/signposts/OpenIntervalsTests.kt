package com.plainbrowser.core.signposts

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** Intervals that somebody else's moment ends: the keyboard at rest, or nothing at all. */
class OpenIntervalsTests {
    private val sink = RecordingSink()
    private val waiting = mutableListOf<Pair<Duration, () -> Unit>>()
    private val intervals = OpenIntervals { wait, then -> waiting += wait to then }
    private val said get() = sink.said.map { it.replace(Regex(" \\d+"), "") }

    @BeforeEach fun listen() = Signposter.install(sink)
    @AfterEach fun nobodyListens() = Signposter.install(SignpostSink.None)

    @Test fun itEndsWhenItsMomentComes() {
        val open = intervals.begin(Signposts.urlBarReady)
        intervals.arrived(Signposts.urlBarReady, open)
        assertEquals(listOf("begin urlBar.ready", "end urlBar.ready"), said)
        assertEquals(2.seconds, waiting.single().first)
        waiting.single().second()
        intervals.arrived(Signposts.urlBarReady, open)
        assertEquals(2, sink.said.size, "neither the time limit nor a second moment ends it again")
    }

    @Test fun aSecondOneEndsTheFirst() {
        intervals.begin(Signposts.urlBarReady)
        intervals.begin(Signposts.urlBarReady)
        assertEquals(listOf("begin urlBar.ready", "end urlBar.ready (superseded)", "begin urlBar.ready"), said)
        waiting[0].second()
        assertEquals(3, sink.said.size, "the first one's time limit leaves the second alone")
        waiting[1].second()
        assertEquals("end urlBar.ready (timedOut)", said.last())
    }

    /** The keyboard of the first tap comes to rest after a second tap: the second interval must not end there, too short. */
    @Test fun aLateMomentLeavesTheNextOneAlone() {
        val first = intervals.begin(Signposts.urlBarReady)
        val second = intervals.begin(Signposts.urlBarReady)
        intervals.arrived(Signposts.urlBarReady, first)
        assertEquals(listOf("begin urlBar.ready", "end urlBar.ready (superseded)", "begin urlBar.ready"), said)
        intervals.arrived(Signposts.urlBarReady, second)
        assertEquals("end urlBar.ready ${second.cookie}", sink.said.last())
    }

    @Test fun oneThatNobodyEndsRunsOut() {
        val open = intervals.begin(Signposts.newTabReady, 5.seconds)
        assertEquals(5.seconds, waiting.single().first)
        waiting.single().second()
        intervals.arrived(Signposts.newTabReady, open)
        assertEquals(listOf("begin tab.newReady", "end tab.newReady (timedOut)"), said)
    }

    @Test fun withoutATraceItKeepsNothing() {
        sink.isRecording = false
        assertEquals(Interval.None, intervals.begin(Signposts.urlBarReady))
        assertTrue(waiting.isEmpty())
    }
}
