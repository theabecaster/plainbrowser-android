package com.plainbrowser.platform.android

import com.plainbrowser.core.signposts.SignpostSink
import java.util.concurrent.ConcurrentHashMap

/** Stops a debug build at an interval that is ended twice or under another name, whether or not a trace is recorded. */
internal class CheckedSink(private val sink: SignpostSink) : SignpostSink {
    /** [sent]: the trace has seen it begin, so it must see it end. One that began before the recording has neither. */
    private class Open(val name: String, val sent: Boolean)

    private val intervals = ConcurrentHashMap<Int, Open>()

    /** The names of the intervals that nobody has ended yet. */
    val open: List<String> get() = intervals.values.map { it.name }.sorted()

    override val isRecording get() = true

    override fun begin(name: String, cookie: Int) {
        val sent = sink.isRecording
        intervals[cookie] = Open(name, sent)
        if (sent) sink.begin(name, cookie)
    }

    override fun end(name: String, cookie: Int, detail: String?) {
        val began = intervals.remove(cookie)
        check(began?.name == name) { if (began == null) "$name is ended a second time" else "${began.name} is ended as $name" }
        if (began?.sent == true) sink.end(name, cookie, detail)
    }

    override fun event(name: String, detail: String?) {
        if (sink.isRecording) sink.event(name, detail)
    }
}
