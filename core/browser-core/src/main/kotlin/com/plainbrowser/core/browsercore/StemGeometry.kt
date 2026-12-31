package com.plainbrowser.core.browsercore

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * The Stem mark's shapes in the icon's 1024 canvas, y down (iOS `StemGeometry`). Every drawing of the mark takes its proportions from here, so each
 * lands exactly on the icon.
 */
object StemGeometry {
    val center = LayoutPoint(540.0, 488.0)
    const val outer = 300.0
    const val inner = 212.0
    /** The direction of the crease's normal, in degrees, and its distance from the centre. */
    const val creaseAngle = -45.0
    const val creaseDistance = 222.0
    const val stemWidth = 88.0
    /** How far the stem drops below the ring. */
    const val stemDrop = 20.0
    const val footRadius = 14.0
    const val web = 14.0
    const val sunRadius = 58.0

    /** Ring, stem and its drop. */
    val box = LayoutRect(center.x - outer, center.y - outer, 2 * outer, 2 * outer + stemDrop)
    /** Width over height of the box. */
    val aspect = box.width / box.height

    val horizonY = center.y + inner * 0.26
    val sunCenter = LayoutPoint(center.x - inner * 0.14, horizonY)

    /** Points out of the ring, to the top right. */
    val normal = LayoutPoint(cos(creaseAngle * PI / 180), sin(creaseAngle * PI / 180))
    /** Along the crease. */
    private val axis = LayoutPoint(-normal.y, normal.x)
    val creasePoint = center + normal * creaseDistance

    /** The corner that the fold removes, flat, where it was before folding. */
    val cap: List<LayoutPoint> = cut(circle(center, outer), keepsOutside = true)
    /** The cap mirrored over the crease: where the folded corner lies. */
    val flap: List<LayoutPoint> = cap.map { p ->
        val foot = creasePoint + axis * ((p.x - creasePoint.x) * axis.x + (p.y - creasePoint.y) * axis.y)
        foot * 2.0 - p
    }
    /** The ring without the cap, the stem, the small web between them, and the window. Filled non-zero: the window runs the other way round. */
    val paper: List<List<LayoutPoint>> =
        listOf(oriented(cut(circle(center, outer), keepsOutside = false), 1), oriented(stem(), 1), oriented(web(), 1), oriented(circle(center, inner), -1))

    /** Hangs from the ring's left tangent, a band's width wide, with a near-square foot. */
    private fun stem(): List<LayoutPoint> {
        val left = center.x - outer
        val right = left + stemWidth
        val foot = center.y + outer + stemDrop
        val upper = listOf(LayoutPoint(left, center.y), LayoutPoint(right, center.y))
        return upper + corner(LayoutPoint(right, foot), from = upper[1], to = LayoutPoint(left, foot)) +
            corner(LayoutPoint(left, foot), from = LayoutPoint(right, foot), to = upper[0])
    }

    /** The paper in the inside corner between the stem and the ring. */
    private fun web(): List<LayoutPoint> {
        val x = center.x - outer + stemWidth
        val y = center.y + sqrt(outer * outer - (x - center.x) * (x - center.x))
        val end = atan2(y - center.y, x - center.x) - web / outer
        val a = LayoutPoint(x, y + web)
        val b = LayoutPoint(center.x + outer * cos(end), center.y + outer * sin(end))
        return List(17) { k ->
            val t = k / 16.0
            a * ((1 - t) * (1 - t)) + LayoutPoint(x, y) * (2 * (1 - t) * t) + b * (t * t)
        } + LayoutPoint(x - 6, y - 6)
    }

    /** Points of a circle: a polygon that differs from it by less than a hundredth of a pixel at the sizes the mark is drawn in. */
    fun circle(center: LayoutPoint, radius: Double): List<LayoutPoint> = List(360) { k ->
        val t = 2 * PI * k / 360
        LayoutPoint(center.x + radius * cos(t), center.y + radius * sin(t))
    }

    /** The part of an outline on one side of the crease, or of a line beside it that is [distance] from the centre. */
    fun cut(points: List<LayoutPoint>, keepsOutside: Boolean, distance: Double = creaseDistance): List<LayoutPoint> = buildList {
        val on = center + normal * distance
        fun side(p: LayoutPoint) = (p.x - on.x) * normal.x + (p.y - on.y) * normal.y
        for ((i, a) in points.withIndex()) {
            val b = points[(i + 1) % points.size]
            val sideA = side(a)
            val sideB = side(b)
            val keepsA = (sideA >= 0) == keepsOutside
            if (keepsA) add(a)
            if (keepsA != ((sideB >= 0) == keepsOutside)) add(a + (b - a) * (sideA / (sideA - sideB)))
        }
    }

    /** The corner [p] of the foot, rounded. */
    private fun corner(p: LayoutPoint, from: LayoutPoint, to: LayoutPoint): List<LayoutPoint> {
        val u = (from - p).unit()
        val w = (to - p).unit()
        val angle = acos((u.x * w.x + u.y * w.y).coerceIn(-1.0, 1.0))
        val d = footRadius / tan(angle / 2)
        val middle = p + (u + w).unit() * (footRadius / sin(angle / 2))
        val start = p + u * d - middle
        val end = p + w * d - middle
        val first = atan2(start.y, start.x)
        val turn = atan2(end.y, end.x) - first
        return List(21) { k ->
            val t = first + turn * k / 20
            LayoutPoint(middle.x + footRadius * cos(t), middle.y + footRadius * sin(t))
        }
    }

    private fun oriented(points: List<LayoutPoint>, sign: Int): List<LayoutPoint> {
        val area = points.indices.sumOf { i ->
            val b = points[(i + 1) % points.size]
            points[i].x * b.y - b.x * points[i].y
        }
        return if (area * sign > 0) points else points.reversed()
    }
}

private operator fun LayoutPoint.plus(other: LayoutPoint) = LayoutPoint(x + other.x, y + other.y)
private operator fun LayoutPoint.minus(other: LayoutPoint) = LayoutPoint(x - other.x, y - other.y)
private operator fun LayoutPoint.times(k: Double) = LayoutPoint(x * k, y * k)
private fun LayoutPoint.unit(): LayoutPoint = this * (1 / hypot(x, y))
