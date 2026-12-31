package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.SplashGeometry
import com.plainbrowser.core.browsercore.SplashLayout
import com.plainbrowser.core.browsercore.SplashTheme
import com.plainbrowser.core.browsercore.SrgbColor
import com.plainbrowser.core.browsercore.StemGeometry
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.time.DurationUnit

internal fun smooth(x: Double): Double = x.coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }

/** The dive's numbers at any time, as the shaders take them (iOS `SplashTimeline`). Four floats for each of [names]. */
internal class PaperDive(private val layout: SplashLayout, private val theme: SplashTheme) {
    /** [t]: seconds from the dive's start, below 0 for the still mark. */
    fun numbers(t: Double): FloatArray {
        val still = t < 0
        val time = max(t, 0.0)
        val r0 = SplashLayout.holeRadius
        val u = SplashLayout.unit
        val n = StemGeometry.normal
        val k = ((time - curlStart) / (curlEnd - curlStart)).coerceIn(0.0, 1.0)
        val progress = 1 - (1 - k).pow(3)
        val amount = if (still) 0.0 else smooth((time - curlStart) / 0.06)
        val zoom = if (still) 1.0 else zoom(time)
        val p = r0 + foldReach * progress
        val roll = (1.0 + 0.8 * progress) / zoom.pow(0.6)
        val wrap = (100 + 72 * progress) * PI / 180
        val rolled = p - r0
        val phi = min(rolled / roll, wrap)
        val tail = rolled - roll * phi
        val outer = max(p, p - (roll * sin(phi) + tail * cos(phi)))
        val opening = r0 + amount * (p - roll * sin(min(phi, PI / 2)) - r0)
        return floats(
            layout.size.width / 2, layout.size.height / 2, layout.size.width, layout.size.height,
            layout.center.x, layout.center.y, r0, 0.0,
            layout.pivot.x, layout.pivot.y, zoom, 500.0,
            p, roll, wrap, amount,
            n.x, n.y, StemGeometry.creaseDistance * u, StemGeometry.outer * u,
            layout.tileRect.x, layout.tileRect.y, layout.tileRect.width, layout.tileRect.height,
            layout.viewRect.x, layout.viewRect.y, layout.viewRect.width, layout.viewRect.height,
            if (still) 1.0 else 1 - smooth(time / 0.12), if (still) 1.0 else 1 + 0.3 * smooth(time / 0.22), if (still) 0.0 else depth(time), if (still) 1.0 else 0.0,
            2.2, 3.0, 6.0, opening,
            outer, 0.24 * amount, max(rolled, 0.001), 0.0,
            *theme.curl.flatMap { it.parts() }.toDoubleArray(),
            *theme.flapShade.parts().toDoubleArray(),
            layout.markRect.x, layout.markRect.y, layout.scale / PaperTexture.side, 1 - smooth((zoom - 1.2) / 2.3),
        )
    }

    private fun zoom(t: Double) = exp(ln(max(layout.zoomEnd, 1.0)) * smooth((t - diveStart) / (duration - diveStart)))

    private fun depth(t: Double): Double {
        val u = ((t - diveStart) / (depthOut - diveStart)).coerceIn(0.0, 1.0)
        return smooth(t / 0.10) * (1 - u * u)
    }

    companion object {
        val names = listOf("view", "hole", "cam", "curl", "flap", "tile", "vtile", "shade", "depth", "lip", "back0", "back1", "back2", "back3", "shadeColor", "grain")
        val duration = FixedChoices.splashDive.toDouble(DurationUnit.SECONDS)
        const val curlStart = 0.02
        const val curlEnd = 0.26
        const val diveStart = 0.10
        const val foldReach = 8.0
        val depthOut = diveStart + (duration - diveStart) * 0.5
    }
}

/** The corner's turn (iOS `SplashFold`). */
internal object PaperFold {
    val names = listOf("view", "rect", "peel", "curl", "shade", "tile", "hole")
    val duration = FixedChoices.splashFoldDuration.toDouble(DurationUnit.SECONDS)
    /** How much later the dive starts because of the fold. */
    val added = duration + FixedChoices.splashFoldSettle.toDouble(DurationUnit.SECONDS)
    const val grid = 48

    fun progress(t: Double): Double {
        val x = (t / duration).coerceIn(0.0, 1.0)
        fun bezier(s: Double, a: Double, b: Double) = (1 - s).let { 3 * it * it * s * a + 3 * it * s * s * b + s * s * s }
        return bezier(solve(0.0, 1.0) { bezier(it, 0.33, 0.67) < x }, 0.0, 1.0)
    }

    private val landTime = solve(0.0, duration) { progress(it) < 0.99 }

    private inline fun solve(from: Double, to: Double, isBefore: (Double) -> Boolean): Double {
        var lo = from
        var hi = to
        repeat(50) { ((lo + hi) / 2).let { if (isBefore(it)) lo = it else hi = it } }
        return hi
    }

    /** [t]: seconds from the turn's start. */
    fun numbers(t: Double, layout: SplashLayout): FloatArray {
        val u = SplashLayout.unit
        val n = StemGeometry.normal
        val progress = progress(t)
        val cap = SplashLayout.capFrame(layout.scale)
        return floats(
            layout.size.width / 2, layout.size.height / 2, layout.size.width, layout.size.height,
            layout.markRect.x + cap.x, layout.markRect.y + cap.y, cap.width, cap.height,
            layout.center.x + n.x * StemGeometry.outer * u, layout.center.y + n.y * StemGeometry.outer * u, -n.x, -n.y,
            (StemGeometry.outer - StemGeometry.creaseDistance) * u * progress, 5 + (0.05 - 5) * smooth((progress - 0.75) / 0.25), PI, 1500 * u,
            0.3, 0.5, smooth((t / duration - 0.6) / (landTime / duration - 0.6)), 0.0,
            layout.tileRect.x, layout.tileRect.y, layout.tileRect.width, layout.tileRect.height,
            layout.center.x, layout.center.y, SplashLayout.holeRadius, 0.0,
        )
    }
}

/** The sheet as rings around the window in the P, dense where the rim rolls (iOS `SplashMesh`). */
internal object PaperMesh {
    const val segments = 160
    private const val inside = 4
    private const val rim = 36
    private const val field = 12
    private const val rings = inside + rim + field

    /** [far]: how far the outermost ring has to reach. */
    fun radii(far: Double): FloatArray {
        val r0 = SplashLayout.holeRadius
        val a = r0 * 0.6
        val b = r0 - 1.5
        val c = r0 + PaperDive.foldReach + 4
        val ratio = (max(far, c + 1) / c).pow(1.0 / field)
        return FloatArray(rings) { i ->
            when {
                i < inside -> a + (b - a) * i / inside
                i < inside + rim -> b + (c - b) * (i - inside) / (rim - 1)
                else -> c * ratio.pow(i - inside - rim + 1)
            }.toFloat()
        }
    }

    /** How much of the roll each angle takes: the least of its own and its neighbours', so that a cell beside the fold never bends the fold's paper. */
    fun shares(): FloatArray {
        val own = DoubleArray(segments + 1) { SplashGeometry.rollShare(2 * PI * it / segments, PaperDive.foldReach / SplashLayout.unit) }
        return FloatArray(segments + 1) {
            min(own[it], min(own[if (it == 0) segments - 1 else it - 1], own[if (it == segments) 1 else it + 1])).toFloat()
        }
    }

    /** Three floats a vertex: its distance and angle from the ring's centre and its angle's share. */
    fun vertices(layout: SplashLayout): FloatArray {
        val shares = shares()
        val radii = radii(hypot(layout.size.width, layout.size.height))
        return FloatArray(radii.size * (segments + 1) * 3) {
            val vertex = it / 3
            when (it % 3) {
                0 -> radii[vertex / (segments + 1)]
                1 -> (2 * PI * (vertex % (segments + 1)) / segments).toFloat()
                else -> shares[vertex % (segments + 1)]
            }
        }
    }

    /** Clockwise on the screen while flat, so the printed side is the front. */
    fun ringIndices() = indices(rings, segments + 1) { i, right, down -> shortArrayOf(i, down, right, down, (down + 1).toShort(), right) }
    fun gridIndices() = indices(PaperFold.grid, PaperFold.grid) { i, right, down -> shortArrayOf(i, right, down, right, (down + 1).toShort(), down) }

    private inline fun indices(rows: Int, columns: Int, cell: (Short, Short, Short) -> ShortArray): ShortArray {
        val all = ShortArray((rows - 1) * (columns - 1) * 6)
        var at = 0
        for (row in 0 until rows - 1) for (column in 0 until columns - 1) {
            val i = row * columns + column
            for (index in cell(i.toShort(), (i + 1).toShort(), (i + columns).toShort())) all[at++] = index
        }
        return all
    }
}

private fun SrgbColor.parts() = listOf(r, g, b, a)
private fun floats(vararg values: Double) = FloatArray(values.size) { values[it].toFloat() }
