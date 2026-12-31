package com.plainbrowser.platform.android

import android.os.Trace
import android.util.Log
import com.plainbrowser.core.signposts.QueueFailures
import com.plainbrowser.core.signposts.SignpostSink
import com.plainbrowser.core.signposts.ReadFailures
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.WriteFailures

/**
 * Marks as sections of Android's system trace, which Macrobenchmark and Perfetto read by name. Android's own API: at our lowest Android
 * `androidx.tracing` only passes these calls on (docs/decisions.md, "Signposts").
 *
 * An interval is an async section, because it may end on another thread. An event is a section that ends at once: the system trace has no
 * other form for one moment. A detail is a section too, inside an event ("drop") and at the end of an interval ("wallet.read=unreadable"):
 * the names themselves stay exact, or no tool would find them.
 */
internal object TraceSink : SignpostSink {
    /** Android refuses a section with a longer name. */
    private const val longest = 127

    override val isRecording get() = Trace.isEnabled()

    override fun begin(name: String, cookie: Int) = Trace.beginAsyncSection(name, cookie)

    override fun end(name: String, cookie: Int, detail: String?) {
        if (detail != null) event("$name=$detail", null)
        Trace.endAsyncSection(name, cookie)
    }

    override fun event(name: String, detail: String?) {
        Trace.beginSection(name.take(longest))
        if (detail != null) event(detail, null)
        Trace.endSection()
    }
}

/** The first line of every process of the app: marks before it are lost. Needs no `Context`. */
fun installSignposts() {
    Signposter.install(checked(TraceSink))
    WriteFailures.install { line, failed -> Log.println(if (failed) Log.ERROR else Log.DEBUG, "PlainWriteFailure", line) }
    ReadFailures.install { line, _ -> Log.println(Log.ERROR, "PlainReadFailure", line) }
    QueueFailures.install { line, _ -> Log.println(Log.ERROR, "PlainQueueFailure", line) }
}
