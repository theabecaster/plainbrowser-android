package com.plainbrowser.core.browsercore

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.time.DurationUnit

/** 0 before, 1 after, and no corner at either end. */
fun smooth(x: Double): Double = x.coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }

/**
 * The corner's paper as it bends, seen along the crease (iOS `SplashFoldShape`). A piece of it is named by how far from the ring's centre it lies along the
 * crease's normal while flat. From [start] on, over [length], the paper turns by [angle] in all; past the bend it is straight. In dp.
 */
class SplashFoldShape(val start: Double, over: Double, val angle: Double) {
    /** Where a piece of paper is: along the normal, its height, and how far it has turned, in radians. */
    data class Place(val along: Double, val height: Double, val turned: Double)

    /** Never nothing, or it would have no slope. */
    val length = max(over, 1e-4)
    /** The bend's sums of cosine and sine over its own length, from 0 to 1. */
    private val across = DoubleArray(STEPS + 1)
    private val up = DoubleArray(STEPS + 1)

    init {
        for (i in 0 until STEPS) {
            val turned = smooth((i + 0.5) / STEPS) * angle
            across[i + 1] = across[i] + cos(turned) / STEPS
            up[i + 1] = up[i] + sin(turned) / STEPS
        }
    }

    fun place(paper: Double): Place {
        if (paper <= start) return Place(paper, 0.0, 0.0)
        val u = min((paper - start) / length, 1.0)
        val i = min((u * STEPS).toInt(), STEPS - 1)
        fun bent(sums: DoubleArray) = (sums[i] + (sums[i + 1] - sums[i]) * (u * STEPS - i)) * length
        val past = max(paper - start - length, 0.0)
        val turned = smooth(u) * angle
        return Place(start + bent(across) + past * cos(turned), bent(up) + past * sin(turned), turned)
    }

    /** The piece that stands upright: past it the sheet hangs back over the ring, its underside up. Null while none of it does. */
    val upright: Double? by lazy(LazyThreadSafetyMode.NONE) {
        if (angle <= PI / 2) return@lazy null
        var low = 0.0
        var high = 1.0
        repeat(20) { ((low + high) / 2).let { if (smooth(it) * angle < PI / 2) low = it else high = it } }
        start + length * high
    }

    private companion object { const val STEPS = 64 }
}

/** The corner's turn before the dive (iOS `SplashFold`). Lengths are in dp on the splash's own mark; times are seconds from the turn's start. */
object SplashFold {
    val duration = FixedChoices.splashFoldDuration.toDouble(DurationUnit.SECONDS)
    /** How much later the dive begins because of the fold. */
    val added = duration + FixedChoices.splashFoldSettle.toDouble(DurationUnit.SECONDS)
    /** How far the eye is, for the turn's perspective. */
    val eye = 1500 * SplashLayout.unit

    fun progress(t: Double): Double {
        val x = (t / duration).coerceIn(0.0, 1.0)
        // Exactly flat: what is solved for would be a hair more.
        if (x == 0.0) return 0.0
        fun bezier(s: Double, a: Double, b: Double) = (1 - s).let { 3 * it * it * s * a + 3 * it * s * s * b + s * s * s }
        return bezier(solve(0.0, 1.0) { bezier(it, 0.33, 0.67) < x }, 0.0, 1.0)
    }

    /** The paper is within 2 degrees of the ring: it has landed for the eye and the hand. */
    val landTime = solve(0.0, duration) { progress(it) < 0.99 }

    private inline fun solve(from: Double, to: Double, isBefore: (Double) -> Boolean): Double {
        var low = from
        var high = to
        repeat(50) { ((low + high) / 2).let { if (isBefore(it)) low = it else high = it } }
        return high
    }

    /** The bend starts near the corner's tip, so its underside shows there first, and travels to the crease, which is its middle at the end. */
    fun shape(progress: Double): SplashFoldShape {
        // Seen from above, the first of the lift hardly shows, so it is given less of the time.
        val p = progress.coerceIn(0.0, 1.0).pow(0.8)
        fun eased(x: Double) = x.coerceIn(0.0, 1.0).let { 0.55 * it + 0.45 * smooth(it) }
        val length = (92 + (46 - 92) * smooth(p / 0.55)) * (1 - smooth((p - 0.45) / 0.55))
        val settled = max(StemGeometry.creaseDistance - length / 2, SplashGeometry.bendsFrom)
        val start = settled + (StemGeometry.outer - 34 - settled) * (1 - eased(p / 0.5))
        return SplashFoldShape(start * SplashLayout.unit, length * SplashLayout.unit, PI * eased(p / 0.97))
    }

    /** How much of the resting fold's own shadow is there: all of it as the corner lands. */
    fun resting(progress: Double) = smooth((progress - 0.72) / 0.27)

    /** How dark the moving shadow is: with how much of the corner hangs over the ring, until the resting one has taken over. */
    fun cast(progress: Double, shape: SplashFoldShape): Double {
        val over = shape.upright?.let { outer - it } ?: return 0.0
        return 0.34 * (over / (24 * SplashLayout.unit)).coerceIn(0.0, 1.0) * (1 - resting(progress))
    }

    /**
     * The corner as rows across it, each the piece of paper and its place. The first [rising] of them face the viewer; the rest, from the last of those on, hang
     * over the ring, and the shadows fall between the two.
     */
    class Strip(val rows: List<Pair<Double, SplashFoldShape.Place>>, val rising: Int)

    /** [pixel]: one of the screen's, in dp. */
    fun strip(shape: SplashFoldShape, pixel: Double): Strip {
        val tip = outer + 1
        val end = shape.start + shape.length
        val papers = mutableListOf(min(SplashGeometry.bendsFrom * SplashLayout.unit - 2 * pixel, shape.start))
        for (i in 0..BEND_ROWS) papers += min(shape.start + shape.length * i / BEND_ROWS, tip)
        if (end < tip) papers += listOf((end + tip) / 2, tip)
        var rising = papers.size
        shape.upright?.takeIf { it < tip }?.let { upright ->
            rising = papers.indexOfFirst { it >= upright }.let { if (it < 0) papers.size else it }
            papers.add(rising, upright)
            rising += 1
        }
        return Strip(papers.map { it to shape.place(it) }, rising)
    }

    /** One of the pieces that the moving shadow is summed from: where its shadow falls along the normal and along the crease, half its length, its softness. */
    data class Caster(val along: Double, val aside: Double, val half: Double, val softness: Double)

    fun casters(shape: SplashFoldShape): List<Caster> {
        val n = StemGeometry.normal
        // Away from the light, for each dp of height.
        val slide = (AWAY_X * n.x + AWAY_Y * n.y) * 0.45
        val slip = (AWAY_X * -n.y + AWAY_Y * n.x) * 0.45
        val from = min(shape.upright ?: outer, outer)
        return List(CASTERS) { i ->
            val paper = from + (outer - from) * i / (CASTERS - 1)
            val place = shape.place(paper)
            val height = max(place.height, 0.0)
            Caster(place.along + height * slide, height * slip, sqrt(max(outer * outer - paper * paper, 0.0)), 1.6 + 0.42 * height)
        }
    }

    /** The underside where no light reaches it: its own free edge, darker, so it never turns grey. */
    fun deep(theme: SplashTheme): SrgbColor = theme.curl.last().let { SrgbColor(it.r * 0.42, it.g * 0.42, it.b * 0.42) }

    const val CASTERS = 14
    private const val BEND_ROWS = 48
    /** The most rows that [strip] has. */
    const val MOST_ROWS = BEND_ROWS + 5
    private const val AWAY_X = 0.35
    private const val AWAY_Y = 0.6
    private val outer = StemGeometry.outer * SplashLayout.unit
}
