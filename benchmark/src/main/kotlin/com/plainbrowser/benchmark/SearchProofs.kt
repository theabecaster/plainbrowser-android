package com.plainbrowser.benchmark

import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.testing.support.TestServer
import kotlin.time.Duration.Companion.milliseconds
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The frames of the search with ten rows and the keyboard (docs/plan/06: SP-7, SP-10), each motion alone. `scripts/lib/perf_rules.py` judges them.
 * What stands in the rows is the measured build's own (`SearchStandIn`) until P3-09 has what comes before typing.
 */
@RunWith(AndroidJUnit4::class)
class SearchProofs {
    @get:Rule val rule = MacrobenchmarkRule()
    private val journeys by lazy { Journeys(rule, Budgets.iterations("SearchProofs")) }

    /** A later opening: it has been open once before in this process. */
    @Test fun open() = opening(app())

    /**
     * A person's first search after an installation: the store of finished drawing programs is emptied before each run, and nothing has opened yet. The launch shows
     * the search too, but without the motion.
     */
    @Test fun openFirst() = first { it.waitForSearchDrawings() }

    /** The same by someone who is quicker than the drawings that Plain makes ahead (`SearchAhead`): all is made in the motion. */
    @Test fun openAtOnce() = first { }

    private fun first(waits: (MeasuredApp) -> Unit) = TestServer().use { server ->
        val app = app()
        journeys.motion(app, prepare = {
            app.open(server.address("/place/text"), title = "Place")
            waits(app)
        }, isFirst = true) { app.openSearch() }
    }

    /** One hold of the main thread in the middle of the opening. `perf.py` says how long: four frames of the run without it. */
    @Test fun openHeld() = opening(app("search.holdMs" to checkNotNull(InstrumentationRegistry.getArguments().getString("plainHoldMs")) { "plainHoldMs is missing" }))

    private fun opening(app: MeasuredApp) = TestServer().use { server ->
        journeys.motion(app, prepare = {
            app.open(server.address("/place/text"), title = "Place")
            app.openSearch()
            app.closeSearch()
        }) { app.openSearch() }
    }

    /** The page's own bytes come while the search is on its way: what the engine then tells the browser falls into the motion. */
    @Test fun openWhileAPageLoads() = TestServer().use { server ->
        val app = app()
        journeys.motion(app, prepare = {
            app.open(server.address("/place/text"), title = "Place")
            app.enter(server.address("/held"))
        }) {
            server.releaseHeld(after = COMES_AFTER)
            app.openSearch()
        }
    }

    @Test fun close() = TestServer().use { server ->
        val app = app()
        journeys.motion(app, prepare = {
            app.open(server.address("/place/text"), title = "Place")
            app.openSearch()
        }) { app.closeSearch() }
    }

    /** The finger sets the pace here, and no frame of ours may come later than its touch asks for. */
    @Test fun drag() = TestServer().use { server ->
        val app = app()
        journeys.motion(app, prepare = {
            app.open(server.address("/place/text"), title = "Place")
            app.openSearch()
        }) { app.pullSearchDown() }
    }

    private fun app(vararg more: Pair<String, String>) = MeasuredApp(extras = mapOf("search.rows" to "10", *more))

    private companion object {
        /** From before the tap: that, and a part of the 0.28 s of the motion. */
        val COMES_AFTER = 200.milliseconds
    }
}
