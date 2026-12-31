@file:OptIn(ExperimentalBenchmarkConfigApi::class, ExperimentalMacrobenchmarkApi::class, ExperimentalPerfettoCaptureApi::class)

package com.plainbrowser.benchmark

import androidx.benchmark.ExperimentalBenchmarkConfigApi
import androidx.benchmark.ExperimentalConfig
import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMacrobenchmarkApi
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.Metric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.benchmark.perfetto.ExperimentalPerfettoCaptureApi
import androidx.benchmark.perfetto.PerfettoConfig
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.testing.phone.PhoneShell
import com.plainbrowser.testing.support.OwnProfile
import com.plainbrowser.testing.support.TestServer

/**
 * How Plain is compiled for a measurement: with the Baseline Profile that is in its APK, as a store's installation does it. Not with Macrobenchmark's own warm-up, which
 * fails at the renderer of a WebView (`SourceRules`). `-e plainWithoutProfile true` measures an installation that compiled
 * nothing, the worst there is. Earlier rows of `docs/perf-log.md`, where Plain was warmed up by hand, are not compared with either.
 */
private object Compiled {
    private val without = InstrumentationRegistry.getArguments().getString("plainWithoutProfile") == "true"
    val mode: CompilationMode = if (without) CompilationMode.None() else CompilationMode.Partial(BaselineProfileMode.Require)

    /** The profiles of the libraries are in every APK, so `Require` is content without ours. Android itself says which of Plain's methods it has compiled. */
    fun check() {
        if (without) return
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val _ = PhoneShell.ask(automation, "pm dump-profiles --dump-classes-and-methods ${MeasuredApp.ID}")
        val said = PhoneShell.ask(automation, OwnProfile.question(MeasuredApp.ID))
        check(OwnProfile.isIn(said)) { "Plain was compiled without its own profile (scripts/profile.sh): '${said.trim()}' lines name ${OwnProfile.MARK}" }
    }
}

/** One way to measure for each family of metrics (03, P3-03). A step brings only what is done on screen. */
internal class Journeys(private val rule: MacrobenchmarkRule, private val iterations: Int = Budgets.iterations("PerfTests")) {
    /** Starts: before a cold one the process is ended, before a warm one only the window. [act] is what the start is waited for, beyond its first drawing. */
    fun start(app: MeasuredApp, metrics: List<Metric>, mode: StartupMode = StartupMode.COLD, act: MacrobenchmarkScope.() -> Unit = {}) = measure(metrics, mode, {}) {
        app.start(this)
        act()
    }

    /** An interaction or the state after one: Plain is started anew, outside the trace, for each. [act] must wait until the section has ended. */
    fun interaction(app: MeasuredApp, metrics: List<Metric>, prepare: MacrobenchmarkScope.() -> Unit = {}, act: MacrobenchmarkScope.() -> Unit) =
        measure(metrics, null, { ready(app, prepare) }, act)

    /**
     * The iPhone's link paint: the start page notes when the finger leaves its link, the target page says how long after that its first paint was. Once there and back before
     * it is measured, as on the iPhone, whose first round does not count.
     */
    fun linkPaint(app: MeasuredApp, server: TestServer) {
        val metric = PageReportedMetric("linkPaintMs")
        var before = ""
        fun follow() = app.follow("Open Paint Target").let { app.paint(after = before) }.also { before = it }
        interaction(app, listOf(metric), prepare = {
            app.open(server.address("/paint-start"), title = "Paint Start")
            val _ = follow()
            app.follow("Back to Paint Start")
            app.waitForText("Paint Start")
        }) {
            // "Paint <ms> <how> <tap>". Only the browser's own entry is a paint; the page's stand-in for it ("raf") is something else.
            val (_, ms, how) = follow().split(' ')
            check(how == "fcp") { "no first paint from the browser: $before" }
            metric.record(ms.toDouble())
        }
    }

    /**
     * A motion: nothing but the motion may be in [act], which waits until it rests. The whole trace is judged.
     *
     * @param isFirst the store of finished drawing programs is empty, as after an installation. Else [prepare] plays the motion once before, or the number mixes both.
     */
    fun motion(app: MeasuredApp, prepare: MacrobenchmarkScope.() -> Unit = {}, isFirst: Boolean = false, act: MacrobenchmarkScope.() -> Unit) =
        measure(Metrics.motion(), null, { ready(app, prepare, isFirst) }, act)

    private fun MacrobenchmarkScope.ready(app: MeasuredApp, prepare: MacrobenchmarkScope.() -> Unit, isFirst: Boolean = false) {
        killProcess()
        if (isFirst) {
            // The app empties it itself, in a process that must not live on.
            dropShaderCache()
            killProcess()
        }
        app.start(this)
        app.waitForStoreReady()
        prepare()
        device.waitForIdle()
    }

    private fun measure(metrics: List<Metric>, startup: StartupMode?, setup: MacrobenchmarkScope.() -> Unit, act: MacrobenchmarkScope.() -> Unit) {
        var isChecked = false
        rule.measureRepeated(MeasuredApp.ID, metrics + MainThreadMetric(), iterations, ExperimentalConfig(PerfettoConfig.Text(Budgets.asset("trace-config.txtpb"))), Compiled.mode, startup, {
            if (!isChecked) Compiled.check()
            isChecked = true
            setup()
        }, act)
    }
}
