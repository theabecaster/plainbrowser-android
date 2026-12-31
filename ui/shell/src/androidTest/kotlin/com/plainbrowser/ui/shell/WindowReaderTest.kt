package com.plainbrowser.ui.shell

import android.graphics.Insets
import android.graphics.Rect
import android.view.DisplayCutout
import android.view.WindowInsets
import android.view.WindowInsets.Type
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowLayoutInfo
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.plainbrowser.core.browsercore.LayoutFold
import com.plainbrowser.core.browsercore.LayoutRect
import com.plainbrowser.core.browsercore.LayoutSize
import com.plainbrowser.core.browsercore.WindowFacts
import com.plainbrowser.core.browsercore.WindowSides
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** What Android says of a window, read by [WindowReader] in a window of its own. The folds are made up here; `WindowOnAFoldTest` has a real hinge. */
@RunWith(AndroidJUnit4::class)
class WindowReaderTest {
    @get:Rule val folds = WindowLayoutInfoPublisherRule()

    private fun reading(folds: List<LayoutFold> = emptyList(), test: (ComponentActivity, ReadingRoot) -> Unit) {
        val (window, root) = openReading(folds)
        try { test(window, root) } finally { onMain { window.finish() } }
    }

    /** Read a second way, from the window's manager. The first layout has it all already, so nothing moves after it. */
    @Test
    fun theFirstLayoutKnowsTheWindow() = reading { window, root ->
        frames(5)
        val density = window.resources.displayMetrics.density.toDouble()
        val metrics = onMain { window.windowManager.currentWindowMetrics }
        val sides = metrics.windowInsets.getInsets(Type.systemBars() or Type.displayCutout())
        val expected = WindowFacts(
            LayoutSize(metrics.bounds.width() / density, metrics.bounds.height() / density),
            WindowSides(sides.left / density, sides.top / density, sides.right / density, sides.bottom / density),
            metrics.windowInsets.displayCutout?.boundingRects.orEmpty().map { it.over(density) },
        )
        note("window $expected")
        assertEquals(true, expected.sides.top > 0)
        assertEquals(expected, onMain { root.layouts.first() })
        assertEquals("nothing came later", setOf(expected), onMain { root.layouts.toSet() })
    }

    /** Pixels in, dp out: the bars and the cutout on each side, each cutout and each button of a caption, and no keyboard. */
    @Test
    fun insetsAreReadInDp() {
        var asked = 0
        val reader = WindowReader(2f, emptyList()) { asked += 1 }
        fun insets(keyboard: Int) = WindowInsets.Builder()
            .setInsets(Type.statusBars(), Insets.of(0, 48, 0, 0)).setInsets(Type.navigationBars(), Insets.of(0, 0, 0, 40)).setInsets(Type.ime(), Insets.of(0, 0, 0, keyboard))
            .setInsets(Type.captionBar(), Insets.of(0, 80, 0, 0)).setBoundingRects(Type.captionBar(), listOf(Rect(600, 0, 800, 80)))
            .setDisplayCutout(DisplayCutout(Insets.of(100, 0, 0, 0), Rect(0, 300, 100, 400), null, null, null)).build()
        val expected = WindowFacts(
            LayoutSize(400.0, 900.0), WindowSides(left = 50.0, top = 40.0, bottom = 20.0),
            listOf(LayoutRect(0.0, 150.0, 50.0, 50.0), LayoutRect(300.0, 0.0, 100.0, 40.0)),
        )
        reader.insets(insets(keyboard = 0))
        assertEquals(expected, reader.facts(800, 1800))
        assertEquals("one layout", 1, asked)
        reader.insets(insets(keyboard = 700))
        assertEquals("the keyboard is no news", expected, reader.facts(800, 1800))
        assertEquals(1, asked)
        reader.insets(WindowInsets.Builder().build())
        assertEquals(WindowFacts(LayoutSize(400.0, 900.0)), reader.facts(800, 1800))
        assertEquals(2, asked)
    }

    /** Each news of a fold makes one layout, and the same said again makes none. */
    @Test
    fun aFoldIsReportedOnce() = reading { window, root ->
        frames(5)
        val density = window.resources.displayMetrics.density.toDouble()
        val bounds = onMain { Rect(0, 0, root.width, root.height) }
        fun say(vararg folds: FoldingFeature): WindowLayoutInfo = TestWindowLayoutInfo(folds.toList()).also { this.folds.overrideWindowLayoutInfo(it) }
        val center = bounds.width() / 2
        val bent = FoldingFeature(bounds, center, 0, FoldingFeature.State.HALF_OPENED, FoldingFeature.Orientation.VERTICAL)
        val flat = FoldingFeature(bounds, center, 0, FoldingFeature.State.FLAT, FoldingFeature.Orientation.VERTICAL)
        val place = LayoutRect(center / density, 0.0, 0.0, bounds.height() / density)
        val before = onMain { root.layouts.size }
        for ((number, news) in listOf(arrayOf(bent) to listOf(LayoutFold(place, true)), arrayOf(flat) to listOf(LayoutFold(place, false)), emptyArray<FoldingFeature>() to emptyList()).withIndex()) {
            repeat(2) { time ->
                val told = onMain { root.told }
                say(*news.first)
                // The library's flow keeps back what is equal to the last.
                if (time == 0) eventually("told", told + 1) { root.told }
                frames(3)
                assertEquals(news.second, onMain { root.layouts.last().folds })
                assertEquals("layouts", before + number + 1, onMain { root.layouts.size })
            }
        }
    }

    /** A window made anew is given the folds that were last known, so its first layout has them. */
    @Test
    fun whatWasLastKnownCountsAtOnce() {
        val known = listOf(LayoutFold(LayoutRect(200.0, 0.0, 0.0, 900.0), true))
        reading(known) { _, root -> assertEquals(known, onMain { root.layouts.first().folds }) }
    }

    private fun Rect.over(density: Double) = LayoutRect(left / density, top / density, width() / density, height() / density)
}
