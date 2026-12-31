package com.plainbrowser.platform.android

import android.os.Debug
import android.os.ParcelFileDescriptor.AutoCloseInputStream
import android.os.ParcelFileDescriptor.AutoCloseOutputStream
import android.os.Process
import android.os.SystemClock
import android.os.Trace
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.signposts.Interval
import com.plainbrowser.core.signposts.MainThreadGuard
import com.plainbrowser.core.signposts.SignpostSink
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.testing.phone.PhoneShell
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What the marks leave in a real system trace, read from its bytes: Perfetto keeps each mark as the text the app wrote. */
@RunWith(AndroidJUnit4::class)
class TraceSinkTests {
    private enum class Kind { drop }

    private val shell = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val app = InstrumentationRegistry.getInstrumentation().context.packageName

    @After fun nobodyListens() = Signposter.install(SignpostSink.None)

    private fun run(command: String) = PhoneShell.bytes(shell, command)

    /** Records this app while [body] runs, and gives the trace. */
    private fun trace(body: () -> Unit): String {
        val file = "/data/misc/perfetto-traces/plain-signposts-test"
        val config = """
            buffers { size_kb: 65536 }
            data_sources { config { name: "linux.ftrace" ftrace_config { atrace_apps: "$app" } } }
            duration_ms: 60000
        """
        // Comes back with its number once it records. `Trace.isEnabled` alone is too early: the kernel's buffer still drops the first marks.
        val (output, input) = shell.executeShellCommandRw("perfetto --background-wait --txt -c - -o $file")
        AutoCloseOutputStream(input).use { it.write(config.toByteArray()) }
        val recorder = String(AutoCloseInputStream(output).use { it.readBytes() }).trim().lines().last()
        check(recorder.toIntOrNull() != null) { "Perfetto did not begin: $recorder" }
        try {
            assertTrue("this app is recorded", Trace.isEnabled())
            body()
        } finally {
            run("kill -TERM $recorder")
        }
        val limit = SystemClock.elapsedRealtime() + 30_000
        while (Regex("\\b$recorder\\b") in String(run("ps -p $recorder"))) {
            check(SystemClock.elapsedRealtime() < limit) { "Perfetto did not write its file" }
        }
        return String(run("cat $file"), Charsets.ISO_8859_1).also { run("rm -f $file") }
    }

    /** As the app installs it: a debug build puts its checks before the trace, and they hear of every interval. */
    @Test fun theInstalledSinkSendsNoEndWithoutItsBeginning() {
        installSignposts()
        val before = Signposter.begin(Signposts.launch)
        val trace = trace {
            Signposter.end(Signposts.launch, before)
            Signposter.end(Signposts.historyLoad, Signposter.begin(Signposts.historyLoad))
        }
        val pid = Process.myPid()
        assertEquals("the control: this one was recorded", 1, trace.count("F|$pid|history.load"))
        assertFalse("an end without its beginning", "|launch" in trace)
    }

    private fun String.count(mark: String) = Regex(Regex.escape(mark) + "(?![0-9])").findAll(this).count()

    @Test fun marksReachTheSystemTrace() {
        Signposter.install(TraceSink)
        val pid = Process.myPid()
        var crossing = Interval.None
        var neverEnded = Interval.None
        val before = Signposter.begin(Signposts.launch)
        assertEquals("nobody records yet", Interval.None, before)
        val trace = trace {
            Signposter.end(Signposts.launch, before)
            crossing = Signposter.begin(Signposts.historyLoad)
            thread { Signposter.end(Signposts.historyLoad, crossing, Kind.drop) }.join()
            Signposter.event(Signposts.haptic, Kind.drop)
            neverEnded = Signposter.begin(Signposts.navFinish)
        }
        Regex("[BSFE]\\|$pid[|\\w.=]*").findAll(trace).forEach { Log.d("PlainMarks", it.value) }
        assertEquals(1, trace.count("S|$pid|history.load|${crossing.cookie}"))
        assertEquals(1, trace.count("F|$pid|history.load|${crossing.cookie}"))
        assertEquals("the outcome, just before the end", 1, trace.count("B|$pid|history.load=drop"))
        assertEquals(1, trace.count("B|$pid|haptic"))
        assertEquals("its kind, inside it", 1, trace.count("B|$pid|drop"))
        assertEquals(1, trace.count("S|$pid|nav.finish|${neverEnded.cookie}"))
        assertEquals(0, trace.count("F|$pid|nav.finish"))
        assertFalse("an end without its beginning", "|launch" in trace)
    }

    /** Prints what a mark costs, for docs/perf-log.md; run it on a release build (`plain.releaseTests`). Only the allocations are judged. */
    @Test fun marksCostAlmostNothing() {
        assertFalse("somebody records", Trace.isEnabled())
        fun cost(what: String, marks: Int, body: () -> Unit): Int {
            repeat(5 * marks) { body() }
            val times = (1..9).map {
                val began = System.nanoTime()
                repeat(marks) { body() }
                (System.nanoTime() - began).toDouble() / marks
            }
            val time = times.sorted()[4]
            val objects = objectsAllocated { repeat(marks) { body() } }
            Log.i("PlainMarkCost", "%s: %.1f ns, %.4f objects".format(what, time, objects.toDouble() / marks))
            return objects
        }
        Signposter.install(TraceSink)
        var kept: Any? = null
        cost("nothing", 200_000) { kept = null }
        val objects = cost("begin and end, no trace", 200_000) {
            val open = Signposter.begin(Signposts.tabSwipe)
            Signposter.end(Signposts.tabSwipe, open, Kind.drop)
        } + cost("event, no trace", 200_000) { Signposter.event(Signposts.haptic, Kind.drop) }
        cost("a blocking entry point's guard", 200_000) { MainThreadGuard.check() }
        val control = cost("control: one object", 200_000) { kept = Any() }
        trace {
            cost("begin and end, recorded", 2_000) { Signposter.end(Signposts.tabSwipe, Signposter.begin(Signposts.tabSwipe)) }
            cost("event, recorded", 2_000) { Signposter.event(Signposts.haptic) }
        }
        assertTrue("$objects objects in 400,000 marks", objects < 2_000)
        assertTrue("the counter sees objects: $control, $kept", control >= 200_000)
    }

    /** This thread's alone, and exact. The runtime's own statistic counts whole buffers and misses single objects. */
    @Suppress("DEPRECATION")
    private fun objectsAllocated(body: () -> Unit): Int {
        Debug.startAllocCounting()
        val before = Debug.getThreadAllocCount()
        body()
        return (Debug.getThreadAllocCount() - before).also { Debug.stopAllocCounting() }
    }
}
