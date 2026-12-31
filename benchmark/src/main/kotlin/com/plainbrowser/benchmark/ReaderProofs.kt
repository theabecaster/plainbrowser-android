package com.plainbrowser.benchmark

import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.LaunchArguments
import com.plainbrowser.testing.support.TestAddress
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Proves the readers on the reference window, which does work of a known length when it is told to (`MadeUpWork` in `:app`; F5.2). These tests only measure;
 * whether the numbers are the known ones is judged by `scripts/lib/perf_rules.py`, on the result file, as every number is.
 */
@RunWith(AndroidJUnit4::class)
class ReaderProofs {
    @get:Rule val rule = MacrobenchmarkRule()
    private val journeys by lazy { Journeys(rule, Budgets.iterations("ReaderProofs")) }

    /** Every metric that reads a section reads its own made-up one; and what Macrobenchmark starts with arrives whole. */
    @Test fun sections() = sections(journeys)

    /** The same with the fewest starts: whether the whole chain works on this phone. */
    @Test fun trial() = sections(Journeys(rule, Budgets.iterations("ReaderProofs#trial")))

    private fun sections(journeys: Journeys) {
        val arguments = arrayOf("-PlainIntroSeen", "a b, c\"%20'\\\$HOME;end#é日👧", "-PlainHardwareProbe")
        val app = window(*arguments, extras = mapOf("reference.sections" to "yes"))
        journeys.start(app, Budgets.sections.map(Budgets::section)) {
            checkNotNull(app.waitForValue("referenceSections") { it == "10" }) { "the made-up sections did not end" }
            assertEquals(LaunchArguments.write(app.all), app.value("referenceArguments"))
        }
    }

    @Test fun display() = journeys.start(window(), listOf(Metrics.display()))

    @Test fun displayLate() = journeys.start(window(extras = mapOf("reference.drawAfterMs" to "300")), listOf(Metrics.display()))

    @Test fun motion() = move(window(extras = mapOf("reference.motion" to "yes")))

    /** One hold of the main thread. `perf.py` says how long: four frames of the run without it. */
    @Test fun motionHeld() {
        val hold = checkNotNull(InstrumentationRegistry.getArguments().getString("plainHoldMs")) { "plainHoldMs is missing" }
        move(window(extras = mapOf("reference.motion" to "yes", "reference.holdMs" to hold)))
    }

    private fun move(app: MeasuredApp) = journeys.motion(app) {
        app.tap("referenceMove")
        checkNotNull(app.waitForValue("referenceRested") { true }) { "the window did not come to rest" }
    }

    private fun window(vararg arguments: String, extras: Map<String, String> = emptyMap()) = MeasuredApp(*arguments, extras = extras, entry = TestAddress.REFERENCE)
}
