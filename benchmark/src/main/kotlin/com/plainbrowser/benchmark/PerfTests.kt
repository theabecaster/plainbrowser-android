package com.plainbrowser.benchmark

import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.testing.support.TestServer
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The iPhone's `PerfTests`: one test for each journey, with its name there. `perf/budgets.json` names it, and says which step brings the ones
 * that are missing. The step that builds an interaction adds its test here, in the same change that takes `waits` off the metric.
 */
@RunWith(AndroidJUnit4::class)
class PerfTests {
    @get:Rule val rule = MacrobenchmarkRule()

    @Test fun launchDisplay() = Journeys(rule).start(MeasuredApp(), listOf(Metrics.display()))

    /** Android's own, as [launchDisplay]: the window is made anew in a process that is alive and at rest. */
    @Test fun launchWarm() = MeasuredApp().let { app -> Journeys(rule).start(app, listOf(Metrics.display()), StartupMode.WARM) { app.waitForStoreReady() } }

    /** From the finger that leaves a link until the next page's first paint, by the pages' own clock. */
    @Test fun linkTapToFirstPaint() = TestServer().use { Journeys(rule).linkPaint(MeasuredApp(), it) }

    @Test fun addressBarFocus() = TestServer().use { server ->
        val app = MeasuredApp()
        Journeys(rule).interaction(app, listOf(FocusMetric()), prepare = { app.open(server.address("/a"), title = "Page A") }) {
            app.openSearch()
            app.waitForKeyboard()
        }
    }

    /** The last letter of a page's title, with that page's row on the screen already. */
    @Test fun keystrokeToSuggestions() = TestServer().use { server ->
        val app = MeasuredApp()
        Journeys(rule).interaction(app, listOf(Budgets.section("suggestionsMs")), prepare = {
            app.open(server.address("/a"), title = "Page A")
            app.open(server.address("/b"), title = "Page B")
            app.openSearch()
            app.typeUntilRow("Plain Tes", row = "Plain Test A")
        }) {
            app.type("t")
            app.waitForRest()
        }
    }

    /**
     * One flick of a finger over a long page, from the touch until the page rests. The iPhone's test does the same on an article of Wikipedia and counts as much: the
     * hitch time of a second in motion. Ours comes from this phone, so that no network has a part in it.
     */
    @Test fun pageScrollHitches() = TestServer().use { server ->
        val app = MeasuredApp()
        Journeys(rule).motion(app, prepare = { app.open(server.address("/place/text"), title = "Place") }) { app.flick() }
    }
}
