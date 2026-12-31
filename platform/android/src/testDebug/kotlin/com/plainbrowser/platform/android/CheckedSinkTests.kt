package com.plainbrowser.platform.android

import com.plainbrowser.core.signposts.SignpostSink
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

/** The mistakes that a debug build stops. */
class CheckedSinkTests {
    private val sink = CheckedSink(SignpostSink.None)

    @Before fun listen() = Signposter.install(sink)
    @After fun nobodyListens() = Signposter.install(SignpostSink.None)

    @Test fun itChecksWithoutATrace() = assertEquals(true, sink.isRecording)

    /** It is told of every interval, so it must know itself which of them the trace has seen. */
    @Test fun theTraceGetsNoEndWithoutItsBeginning() {
        val trace = Trace()
        Signposter.install(CheckedSink(trace))
        val before = Signposter.begin(Signposts.launch)
        trace.isRecording = true
        Signposter.end(Signposts.launch, before)
        val inside = Signposter.begin(Signposts.navCommit)
        trace.isRecording = false
        Signposter.end(Signposts.navCommit, inside)
        assertEquals(listOf("begin nav.commit", "end nav.commit"), trace.said)
    }

    private class Trace : SignpostSink {
        override var isRecording = false
        val said = mutableListOf<String>()
        override fun begin(name: String, cookie: Int) { said += "begin $name" }
        override fun end(name: String, cookie: Int, detail: String?) { said += "end $name" }
        override fun event(name: String, detail: String?) { said += "event $name" }
    }

    @Test fun anIntervalEndsOnce() {
        val open = Signposter.begin(Signposts.launch)
        Signposter.end(Signposts.launch, open)
        assertThrows(IllegalStateException::class.java) { Signposter.end(Signposts.launch, open) }
    }

    @Test fun anIntervalEndsUnderItsOwnName() {
        val open = Signposter.begin(Signposts.launch)
        assertThrows(IllegalStateException::class.java) { Signposter.end(Signposts.launchFirstFrame, open) }
    }

    @Test fun whatNobodyEndedIsNamed() {
        val launch = Signposter.begin(Signposts.launch)
        Signposter.begin(Signposts.navCommit)
        Signposter.end(Signposts.launch, launch)
        assertEquals(listOf("nav.commit"), sink.open)
    }
}
