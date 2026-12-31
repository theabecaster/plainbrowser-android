package com.plainbrowser.ui.shell

import android.app.Activity
import android.graphics.Rect
import android.view.WindowInsets
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import com.plainbrowser.core.browsercore.LayoutFold
import com.plainbrowser.core.browsercore.LayoutRect
import com.plainbrowser.core.browsercore.LayoutSize
import com.plainbrowser.core.browsercore.WindowFacts
import com.plainbrowser.core.browsercore.WindowInput
import com.plainbrowser.core.browsercore.WindowSides
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * The one place that turns what Android says of a window into dp for the layout rule: the root view hands on its insets, its size and the window's folds
 * (docs/plan/01, 2.16). What it says is decided in [WindowInput] and [WindowFacts].
 *
 * @param folds what was last known of this window
 * @param ask the root view's `requestLayout`
 */
class WindowReader(private val density: Float, folds: List<LayoutFold>, ask: () -> Unit) {
    private val input = WindowInput(folds, ask)

    fun insets(insets: WindowInsets) {
        // The keyboard is not asked for: see WindowFacts.
        val sides = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val cutouts = insets.displayCutout?.boundingRects.orEmpty()
        // Of a desktop window's caption only its buttons are in the way.
        val buttons = insets.getBoundingRects(WindowInsets.Type.captionBar())
        input.covered(
            WindowSides(sides.left.dp(density), sides.top.dp(density), sides.right.dp(density), sides.bottom.dp(density)), (cutouts + buttons).map { it.dp(density) },
        )
    }

    fun folds(folds: List<LayoutFold>) = input.folded(folds)

    /** The window as it is for the layout that begins, in pixels. */
    fun facts(width: Int, height: Int): WindowFacts {
        val size = LayoutSize(width.dp(density), height.dp(density))
        if (size != input.facts.size) input.sized(size)
        return input.facts
    }

    companion object {
        /**
         * The folds in the window of [activity], from its start on and for as long as somebody listens. Whether a fold separates is the library's word alone: a
         * bending screen whose fold has a width is called occluding when it lies flat, too, and hides nothing.
         */
        fun folds(activity: Activity): Flow<List<LayoutFold>> {
            val density = activity.resources.displayMetrics.density
            return WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).map { info ->
                info.displayFeatures.filterIsInstance<FoldingFeature>().map { LayoutFold(it.bounds.dp(density), it.isSeparating) }
            }
        }
    }
}

private fun Int.dp(density: Float) = this / density.toDouble()
private fun Rect.dp(density: Float) = LayoutRect(left.dp(density), top.dp(density), width().dp(density), height().dp(density))
