package com.plainbrowser.core.browsercore

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The hole the launch dives through, in the icon's canvas (iOS `SplashGeometry`): the ring's window without the part the fold lies over. All of it is
 * known in closed form, so the renderer draws its edge sharp at any zoom.
 */
object SplashGeometry {
    private val center = StemGeometry.center
    private val normal = StemGeometry.normal
    /** The centre of the circle whose edge is the fold's inner edge: the ring's, mirrored over the crease. */
    private val mirrored = LayoutPoint(center.x + normal.x * 2 * StemGeometry.creaseDistance, center.y + normal.y * 2 * StemGeometry.creaseDistance)

    fun flapContains(q: LayoutPoint): Boolean {
        val along = (q.x - center.x) * normal.x + (q.y - center.y) * normal.y
        return along <= StemGeometry.creaseDistance && hypot(q.x - mirrored.x, q.y - mirrored.y) <= StemGeometry.outer
    }

    /** Inside the window and clear of the fold. */
    fun opens(q: LayoutPoint): Boolean = hypot(q.x - center.x, q.y - center.y) < StemGeometry.inner && !flapContains(q)

    /** The fold's nearest point to the ring's centre, along the normal. */
    const val flapReach = 2 * StemGeometry.creaseDistance - StemGeometry.outer

    /** What the plain views cut out of the field as it opens: a circle in the middle of the ring's band, cut straight under the fold (iOS `SplashIrisArt`). */
    val fieldHole = StemGeometry.cut(
        StemGeometry.circle(StemGeometry.center, (StemGeometry.inner + StemGeometry.outer) / 2), keepsOutside = false, (flapReach + StemGeometry.creaseDistance) / 2 + 7,
    )

    /**
     * The largest circle in the opening: it touches the window's far side and the fold's edge. The hole grows around its centre, so the fold leaves
     * the screen as surely as the ring does.
     */
    const val pivotRadius = (StemGeometry.inner + flapReach) / 2
    val pivot = LayoutPoint(
        center.x + normal.x * (flapReach - StemGeometry.inner) / 2, center.y + normal.y * (flapReach - StemGeometry.inner) / 2
    )

    /** Where the corner's paper may bend, along the normal: just outside the window's edge, so the window stays a circle that nothing moves. */
    const val bendsFrom = StemGeometry.inner + 2.5

    /** From the pivot to the opening's edge, in evenly spaced directions from x toward y. */
    val extent = DoubleArray(180) { i ->
        val angle = 2 * PI * i / 180
        val window = crossing(center, StemGeometry.inner, cos(angle), sin(angle), far = true) ?: 0.0
        min(window, crossing(mirrored, StemGeometry.outer, cos(angle), sin(angle), far = false) ?: Double.POSITIVE_INFINITY)
    }

    /** Where a ray from the pivot crosses a circle: the farther or the nearer crossing, null if it misses. */
    private fun crossing(middle: LayoutPoint, radius: Double, dx: Double, dy: Double, far: Boolean): Double? {
        val x = pivot.x - middle.x
        val y = pivot.y - middle.y
        val b = x * dx + y * dy
        val disc = b * b - (x * x + y * y - radius * radius)
        if (disc < 0) return null
        return (if (far) -b + sqrt(disc) else -b - sqrt(disc)).takeIf { it > 0 }
    }

    /** The scale at which the opening, grown around [pivot], has left a window of [size] in every direction. [unit]: dp for one unit of the canvas. */
    internal fun clearingScale(pivot: LayoutPoint, size: LayoutSize, unit: Double): Double {
        var most = 1.0
        for ((i, reach) in extent.withIndex()) {
            val angle = 2 * PI * i / extent.size
            most = max(most, edgeDistance(pivot, size, cos(angle), sin(angle)) / (reach * unit))
        }
        // Past the exact fit, so the edge's soft shadow has left too.
        return most * 1.08
    }

    /** From a point inside a window of [size] to its edge along a direction. */
    internal fun edgeDistance(from: LayoutPoint, size: LayoutSize, dx: Double, dy: Double): Double {
        val x = if (dx > 0) (size.width - from.x) / dx else if (dx < 0) -from.x / dx else Double.POSITIVE_INFINITY
        val y = if (dy > 0) (size.height - from.y) / dy else if (dy < 0) -from.y / dy else Double.POSITIVE_INFINITY
        return max(min(x, y), 0.0)
    }
}

/**
 * Where the splash's pieces are in a window of [size], in dp (iOS `SplashLayout`). The mark is centred on whole pixels and its pictures are placed
 * from its corner in whole pixels. So the pictures depend only on the density and are drawn before the window has a size.
 */
data class SplashLayout(val size: LayoutSize, val scale: Double) {
    private val origin = LayoutPoint(
        rounded((size.width - StemGeometry.box.width * unit) / 2 * scale) / scale, rounded((size.height - StemGeometry.box.height * unit) / 2 * scale) / scale
    )
    val markRect = LayoutRect(origin.x, origin.y, StemGeometry.box.width * unit, StemGeometry.box.height * unit)
    val tileRect = placed(tileFrame(scale))
    val viewRect = placed(viewFrame(scale))
    /** The ring's centre, and the opening's. */
    val center = placed(StemGeometry.center)
    val pivot = placed(SplashGeometry.pivot)
    /** The scale at which the opening has left the window. */
    val zoomEnd = SplashGeometry.clearingScale(pivot, size, unit)

    private fun placed(rect: LayoutRect) = rect.copy(x = rect.x + origin.x, y = rect.y + origin.y)
    private fun placed(q: LayoutPoint) = point(q).let { LayoutPoint(it.x + origin.x, it.y + origin.y) }

    companion object {
        /** Space around the mark in its picture, for its shadow on the field. */
        private const val tileMargin = 32.0
        /** The dawn goes this far under the ring, in units of the canvas, so that no edge of it shows while it comes nearer. */
        private const val viewOverscan = 60.0
        /** What the dawn is drawn in, in the canvas: cut where the ring's paper can bend, for past the crease it is folded away and the field shows. */
        val viewOutline =
            StemGeometry.cut(StemGeometry.circle(StemGeometry.center, StemGeometry.inner + viewOverscan), keepsOutside = false, SplashGeometry.bendsFrom)
        /** The ring's paper from there on, as it lies flat. */
        val corner = StemGeometry.cut(StemGeometry.circle(StemGeometry.center, StemGeometry.outer), keepsOutside = true, SplashGeometry.bendsFrom)

        /** dp for one unit of the canvas. */
        val unit = FixedChoices.splashMarkWidth / StemGeometry.box.width
        val holeRadius = StemGeometry.inner * unit

        /** A place in the canvas, from the mark's corner. */
        fun point(q: LayoutPoint) = LayoutPoint((q.x - StemGeometry.box.minX) * unit, (q.y - StemGeometry.box.minY) * unit)

        /** The mark's picture, from the mark's corner. */
        fun tileFrame(scale: Double) = whole(
            -tileMargin, -tileMargin, StemGeometry.box.width * unit + tileMargin, StemGeometry.box.height * unit + tileMargin, scale
        )

        /** The dawn's picture, from the mark's corner. */
        fun viewFrame(scale: Double): LayoutRect {
            val c = point(StemGeometry.center)
            val r = (StemGeometry.inner + viewOverscan) * unit
            return whole(c.x - r, c.y - r, c.x + r, c.y + r, scale)
        }

        /** The corner's picture as it lies flat, from the mark's corner: [corner] and two dp around it. */
        fun capFrame(scale: Double): LayoutRect {
            val from = point(LayoutPoint(corner.minOf { it.x }, corner.minOf { it.y }))
            val to = point(LayoutPoint(corner.maxOf { it.x }, corner.maxOf { it.y }))
            return whole(from.x - 2, from.y - 2, to.x + 2, to.y + 2, scale)
        }

        /** Grown to whole pixels. */
        private fun whole(left: Double, top: Double, right: Double, bottom: Double, scale: Double): LayoutRect {
            val x = floor(left * scale) / scale
            val y = floor(top * scale) / scale
            return LayoutRect(x, y, ceil(right * scale) / scale - x, ceil(bottom * scale) / scale - y)
        }
    }
}
