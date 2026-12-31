package com.plainbrowser.benchmark

import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.testing.support.TestAddress
import com.plainbrowser.testing.support.TestServer
import kotlin.time.Duration.Companion.milliseconds
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * That each way of [Journeys] works on the browser's own window (docs/plan/03, P3-03): the step that brings an interaction only says what is done on
 * screen. The starts are in [PerfTests]. With the fewest starts, so no number of these is one of Plain.
 */
@RunWith(AndroidJUnit4::class)
class WindowProofs {
    @get:Rule val rule = MacrobenchmarkRule()
    private val journeys by lazy { Journeys(rule, Budgets.iterations("WindowProofs")) }
    private val app = MeasuredApp("-PlainFieldSheet")

    /** Both times of a launch end, in a process that Android starts for the window: a run without one of the sections fails. */
    @Test fun launch() = journeys.start(app, listOf(Budgets.section("launchMs"), Budgets.section("searchFieldMs"))) { app.waitForStoreReady() }

    /** The same on the smallest window with a field. */
    @Test fun reference() = journeys.start(MeasuredApp(entry = TestAddress.REFERENCE), listOf(Budgets.section("launchMs"), Budgets.section("searchFieldMs")))

    @Test fun interaction() = journeys.interaction(app, emptyList(), { app.closeField() }) { openSheet() }

    @Test fun motion() = journeys.motion(app, { app.closeField() }) { openSheet() }

    @Test fun memory() = journeys.interaction(app, listOf(Metrics.memory()), { app.closeField() }) { openSheet() }

    /** The way of `linkTapToFirstPaint` with a page whose text comes late, long after the page itself has begun. `perf_rules.py` holds the two against each other. */
    @Test fun lateLinkPaint() = TestServer(lateBodies = mapOf("/paint-target" to 300.milliseconds)).use { journeys.linkPaint(app, it) }

    private fun openSheet() {
        app.tap("browserMore")
        app.waitForRest()
    }
}
