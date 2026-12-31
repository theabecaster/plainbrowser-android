package com.plainbrowser.core.browsercore

import kotlin.math.ceil
import kotlin.math.floor

// Places and sizes for the rules of the layout. This module has no Android types, so not `RectF`. The numbers are dp (points on the iPhone) in
// the coordinates of the window's root view, from its left and its top.

data class LayoutPoint(val x: Double, val y: Double)

data class LayoutSize(val width: Double, val height: Double)

data class LayoutRect(val x: Double, val y: Double, val width: Double, val height: Double) {
    val minX: Double get() = x
    val minY: Double get() = y
    val maxX: Double get() = x + width
    val maxY: Double get() = y + height
    val midX: Double get() = x + width / 2
    val midY: Double get() = y + height / 2

    /** They share some area. Two that only touch do not. */
    fun intersects(other: LayoutRect): Boolean =
        swiftMax(minX, other.minX) < swiftMin(maxX, other.maxX) && swiftMax(minY, other.minY) < swiftMin(maxY, other.maxY)
}

/** A stretch of the window from its left edge: what a bar, the tab row or a pane may use. */
typealias Lane = ClosedFloatingPointRange<Double>

internal val Lane.width: Double get() = endInclusive - start

/**
 * The larger one as Swift's `max` finds it: the first one unless the second is at least as large. `kotlin.math.max` differs for what is not a number,
 * which comes of a page or a window without a size: it answers that wherever it stands.
 */
internal fun swiftMax(x: Double, y: Double): Double = if (y >= x) y else x

/** The smaller one as Swift's `min` finds it: the first one unless the second is smaller. */
internal fun swiftMin(x: Double, y: Double): Double = if (y < x) y else x

/** Between 0 and 1. */
internal fun share(value: Double): Double = swiftMin(swiftMax(value, 0.0), 1.0)

/** To a whole number, a half away from zero, as Swift rounds. Kotlin's `round` takes a half to the even one. */
internal fun rounded(value: Double): Double = if (value < 0) ceil(value - 0.5) else floor(value + 0.5)
