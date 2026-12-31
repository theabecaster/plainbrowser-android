@file:OptIn(ExperimentalMetricApi::class, ExperimentalTraceProcessorApi::class)

package com.plainbrowser.benchmark

import android.util.Log
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MemoryUsageMetric
import androidx.benchmark.macro.Metric
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.TraceMetric
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.traceprocessor.ExperimentalTraceProcessorApi
import androidx.benchmark.traceprocessor.TraceProcessor
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.testing.support.Frame
import com.plainbrowser.testing.support.Frames
import com.plainbrowser.testing.support.MainThread
import com.plainbrowser.testing.support.WorkSlice
import java.util.Locale
import org.json.JSONObject

/** `perf/budgets.json`, packed into this app: which section a metric reads, and under which name its number stands in the result file. */
internal object Budgets {
    private val whole by lazy { JSONObject(asset("budgets.json")) }
    private val metrics: JSONObject by lazy { whole.getJSONObject("metrics") }

    /** How often a class, or the one test of it that differs, measures. */
    fun iterations(test: String): Int = whole.getJSONObject("iterations").getInt(test)

    /** A file of `perf/`. */
    fun asset(name: String): String = InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { it.reader().readText() }

    /** The metrics that are the length of a section. */
    val sections: List<String> by lazy { metrics.keys().asSequence().filter { metrics.getJSONObject(it).has("section") }.toList() }

    /** One of [sections]. Nothing is measured when the section is not in the trace, and then the run fails: a length of 0 would pass every budget. */
    fun section(metric: String): Metric {
        val spec = metrics.getJSONObject(metric)
        val label = spec.getString("reads").removeSuffix("FirstMs")
        return TraceSectionMetric(spec.getString("section"), TraceSectionMetric.Mode.First, label)
    }
}

internal object Metrics {
    /** Android's own: from the start to the first drawing on screen, with the making of the process. */
    fun display(): Metric = StartupTimingMetric()

    /** Every motion: each frame against its deadline, by Macrobenchmark and by [MotionMetric]. */
    fun motion(): List<Metric> = listOf(FrameTimingMetric(), MotionMetric())

    /** The anonymous memory of the app's own process, the last value of the run. The renderers are processes of their own. */
    fun memory(): Metric = MemoryUsageMetric(MemoryUsageMetric.Mode.Last, listOf(MemoryUsageMetric.SubMetric.RssAnon))
}

/** A time that a page measured and says in its text. The library asks right after each run: what was told counts once, and a run without it is one too few. */
internal class PageReportedMetric(private val label: String) : TraceMetric() {
    private var told: Double? = null

    fun record(ms: Double) { told = ms }

    override fun getMeasurements(captureInfo: CaptureInfo, traceSession: TraceProcessor.Session): List<Measurement> =
        listOfNotNull(told?.let { Measurement(label, it) }).also { told = null }
}

/** The hitches of a motion. The whole trace must be the motion: whatever comes before it belongs into the setup. */
private class MotionMetric : TraceMetric() {
    override fun getMeasurements(captureInfo: CaptureInfo, traceSession: TraceProcessor.Session): List<Measurement> {
        val frames = traceSession.query(
            """
            SELECT expected.ts AS start, expected.ts + expected.dur AS deadline, actual.ts + actual.dur AS ready, actual.present_type AS shown
            FROM actual_frame_timeline_slice AS actual
            JOIN expected_frame_timeline_slice AS expected ON expected.upid = actual.upid AND expected.surface_frame_token = actual.surface_frame_token
            JOIN process ON process.upid = actual.upid
            WHERE process.name = '${captureInfo.targetPackageName}' AND actual.dur > 0
            """.trimIndent(),
        ).map { Frame(it.long("start"), it.long("deadline"), it.long("ready"), isShown = it.string("shown") != "Dropped Frame") }.toList()
        val hitch = Frames.hitchMsPerS(frames) ?: return emptyList()
        return listOf(
            Measurement("hitchMsPerS", hitch),
            Measurement("framePeriodMs", checkNotNull(Frames.periodMs(frames))),
            Measurement("latestFrameMs", Frames.lateness(frames).max() / 1e6),
        )
    }
}

/** From the tap on the pill to the keyboard at rest, and of that the time until it begins to rise (`perf/budgets.json`, `focusMs`). */
internal class FocusMetric : TraceMetric() {
    override fun getMeasurements(captureInfo: CaptureInfo, traceSession: TraceProcessor.Session): List<Measurement> {
        fun of(name: String) = traceSession.query(
            """
            SELECT slice.ts AS start, slice.ts + slice.dur AS rest FROM slice
            JOIN process_track ON slice.track_id = process_track.id JOIN process USING (upid)
            WHERE process.name = '${captureInfo.targetPackageName}' AND slice.dur > 0 AND slice.name = '$name' ORDER BY slice.ts LIMIT 1
            """.trimIndent(),
        ).map { it.long("start") to it.long("rest") }.firstOrNull()
        val (tap, start) = of("urlBar.keyboardStart") ?: return emptyList()
        val (rises, rest) = of("InsetsAsyncAnimation: ime") ?: return emptyList()
        return listOf(
            Measurement("focusMs", (rest - tap) / 1e6),
            Measurement("keyboardStartMs", (start - tap) / 1e6),
            // Android's own length of it: our section ends up to some frames after the motion has begun.
            Measurement("keyboardRiseMs", (rest - rises) / 1e6),
        )
    }
}

/** What kept the main thread busy besides frames, and whom it waited for (docs/plan/01, 2.3). In every run, from the first on. */
internal class MainThreadMetric : TraceMetric() {
    override fun getMeasurements(captureInfo: CaptureInfo, traceSession: TraceProcessor.Session): List<Measurement> {
        fun slices(which: String) = traceSession.query(
            """
            SELECT slice.name AS name, slice.dur AS length FROM slice
            JOIN thread_track ON slice.track_id = thread_track.id JOIN thread USING (utid) JOIN process USING (upid)
            WHERE process.name = '${captureInfo.targetPackageName}' AND thread.tid = process.pid AND slice.dur > 0 AND $which
            """.trimIndent(),
        ).map { WorkSlice(it.string("name"), it.long("length")) }.toList()
        // Which work it was: the kept logcat says it, so that nobody has to open a trace.
        for (work in slices("slice.depth < 4 AND slice.dur >= 1000000 ORDER BY slice.ts, slice.depth")) Log.i("PlainPerf", "main thread: %.1f ms %s".format(Locale.ROOT, work.length / 1e6, work.name))
        val calls = MainThread.calls(slices("slice.name = 'binder transaction'"))
        return listOf(
            Measurement("mainSliceMs", (MainThread.longest(slices("slice.depth = 0"))?.length ?: 0) / 1e6),
            Measurement("binderCalls", calls.count.toDouble()),
            Measurement("binderMs", calls.ms),
        )
    }
}
