package com.plainbrowser.core.browsercore

import kotlin.math.abs
import kotlin.math.roundToInt

/** The page menu's zoom: one step in or out of [FixedChoices.pageZoomSteps], and its percentage. */
object PageZoom {
    const val ACTUAL_SIZE = 1.0

    /** Closer than this to a step is that step. */
    private const val TOLERANCE = 0.001

    /** The next step above [zoom], or null at the largest. */
    fun zoomedIn(zoom: Double): Double? = FixedChoices.pageZoomSteps.firstOrNull { it > zoom + TOLERANCE }

    /** The next step below [zoom], or null at the smallest. */
    fun zoomedOut(zoom: Double): Double? = FixedChoices.pageZoomSteps.lastOrNull { it < zoom - TOLERANCE }

    /** The whole percentage that the page menu shows ("115%"). */
    fun percent(zoom: Double): Int = (zoom * 100).roundToInt()

    /** The nearest step, for a stored value from before a change of steps. */
    fun nearestStep(zoom: Double): Double = FixedChoices.pageZoomSteps.minBy { abs(it - zoom) }
}
