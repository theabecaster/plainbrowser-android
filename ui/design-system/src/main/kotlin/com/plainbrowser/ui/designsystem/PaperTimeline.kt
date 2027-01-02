package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.LayoutRect
import com.plainbrowser.core.browsercore.SplashCues
import com.plainbrowser.core.browsercore.SplashFold
import com.plainbrowser.core.browsercore.SplashFoldShape
import com.plainbrowser.core.browsercore.SplashGeometry
import com.plainbrowser.core.browsercore.SplashLayout
import com.plainbrowser.core.browsercore.SplashRise
import com.plainbrowser.core.browsercore.SplashTheme
import com.plainbrowser.core.browsercore.SrgbColor
import com.plainbrowser.core.browsercore.StemGeometry
import com.plainbrowser.core.browsercore.smooth
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.time.DurationUnit

/** The dive's numbers at any time, as the shaders take them (iOS `SplashTimeline`). Four floats for each of [names]. */
internal class PaperDive(private val layout: SplashLayout, private val theme: SplashTheme) {
    /** [t]: seconds from the dive's start, below 0 for the still mark. */
    fun numbers(t: Double): FloatArray {
        val still = t < 0
        val time = max(t, 0.0)
        val u = SplashLayout.unit
        val n = StemGeometry.normal
        val zoom = if (still) 1.0 else zoom(time, layout.zoomEnd)
        return floats(
            *layout.window(),
            layout.center.x, layout.center.y, SplashLayout.holeRadius, 0.0,
            layout.pivot.x, layout.pivot.y, zoom, 0.0,
            n.x, n.y, StemGeometry.creaseDistance * u, StemGeometry.outer * u,
            *layout.tileRect.parts(),
            *layout.viewRect.parts(),
            if (still) 1.0 else dawn(time), if (still) 1.0 else 1 + 0.3 * smooth(time / 0.22), if (still) 0.0 else depth(time), if (still) 1.0 else 0.0,
            2.2, 3.0, 6.0, 0.0,
            // The cut edge narrows on the sheet as the camera closes in, so it never becomes a rim.
            0.9 / zoom.pow(0.45), if (still) 0.0 else smooth((time - 0.02) / 0.12), 0.0, 0.0,
            *theme.flapShade.parts(),
            // A grain grows from a fibre to a stain as the camera goes in, so it clears before it is a few pixels wide.
            *layout.grain(1 - smooth((zoom - 1.2) / 2.3)),
        )
    }

    companion object {
        val names = listOf("view", "hole", "cam", "flap", "tile", "vtile", "shade", "depth", "edge", "shadeColor", "grain")
        val duration = FixedChoices.splashDive.toDouble(DurationUnit.SECONDS)
        private val depthOut = SplashCues.DIVE_MOVES + (duration - SplashCues.DIVE_MOVES) * 0.5

        /** Zooming reads as constant speed when the scale moves evenly in log space, so the exponent eases. */
        fun zoom(t: Double, end: Double) = exp(ln(max(end, 1.0)) * smooth((t - SplashCues.DIVE_MOVES) / (duration - SplashCues.DIVE_MOVES)))

        /** The dawn's opacity. */
        fun dawn(t: Double) = 1 - smooth(t / 0.12)

        /** How strong the sheet's shadow in the opening is. */
        fun depth(t: Double): Double {
            val u = ((t - SplashCues.DIVE_MOVES) / (depthOut - SplashCues.DIVE_MOVES)).coerceIn(0.0, 1.0)
            return smooth(t / 0.10) * (1 - u * u)
        }
    }
}

/** The corner's turn, as its shaders take it (iOS `SplashFold.uniforms`). */
internal class PaperFold(private val layout: SplashLayout, private val theme: SplashTheme) {
    private val cap = SplashLayout.capFrame(layout.scale).let { it.copy(x = it.x + layout.markRect.x, y = it.y + layout.markRect.y) }
    private val outer = StemGeometry.outer * SplashLayout.unit

    /** All of one frame. [rows]: four floats for each row of the corner's strip, its [rising] first ones facing the viewer. [casters]: four for each piece. */
    class Frame(val numbers: FloatArray, val rows: FloatArray, val rising: Int, val casters: FloatArray) {
        val rest get() = numbers[RESTING]
        val cast get() = numbers[CAST]
    }

    fun frame(progress: Double): Frame {
        val shape = SplashFold.shape(progress)
        val strip = SplashFold.strip(shape, 1 / layout.scale)
        return Frame(
            numbers(progress, shape),
            floats(*strip.rows.flatMap { (paper, place) -> listOf(paper, place.along, place.height, place.turned) }.toDoubleArray()), strip.rising,
            floats(*SplashFold.casters(shape).flatMap { listOf(it.along, it.aside, it.half, it.softness) }.toDoubleArray()),
        )
    }

    private fun numbers(progress: Double, shape: SplashFoldShape): FloatArray {
        val n = StemGeometry.normal
        val from = SplashGeometry.bendsFrom * SplashLayout.unit - 1
        return floats(
            *layout.window(),
            layout.center.x, layout.center.y, outer, SplashLayout.holeRadius,
            n.x, n.y, StemGeometry.creaseDistance * SplashLayout.unit, SplashFold.eye,
            *cap.parts(),
            *layout.tileRect.parts(),
            SplashFold.cast(progress, shape), SplashFold.resting(progress), 0.5, 0.7,
            sqrt(outer * outer - from * from) + 1, if (progress <= 0) Float.MAX_VALUE.toDouble() else shape.start, 0.0, 0.0,
            *theme.curl.flatMap { it.parts().toList() }.toDoubleArray(),
            *theme.flapShade.parts(),
            *SplashFold.deep(theme).parts(),
        )
    }

    companion object {
        val names = listOf("view", "ring", "bend", "rect", "tile", "shade", "span", "back0", "back1", "back2", "back3", "shadow", "deep")
        /** Where the first row that is drawn stands: not every driver counts the vertices from the first one asked for. */
        val FIRST = names.indexOf("span") * 4 + 2
        private val CAST = names.indexOf("shade") * 4
        private val RESTING = CAST + 1
    }
}

/** The mark's way up out of its imprint, as its shaders take it. */
internal class PaperRise(private val layout: SplashLayout, private val theme: SplashTheme, imprint: LayoutRect) {
    private val cap = SplashLayout.capFrame(layout.scale).moved()
    private val press = imprint.moved()
    private val leaves = SplashRise.sheenLeaves(theme)

    private fun LayoutRect.moved() = copy(x = x + layout.markRect.x, y = y + layout.markRect.y)

    /** [t]: seconds from the press's start; the imprint at rest before it, and the mark lying flat after its end. */
    fun numbers(t: Double): FloatArray {
        val u = SplashLayout.unit
        val left = layout.markRect.x
        val relief = SplashRise.relief(t)
        val shadow = SplashRise.shadow(t)
        // The field's own colour, dark: never grey.
        fun tint(part: (SrgbColor) -> Double) = theme.field.sumOf(part) / theme.field.size * 0.2
        return floats(
            *layout.window(),
            layout.center.x, layout.center.y, StemGeometry.outer * u, SplashLayout.holeRadius,
            left, left + StemGeometry.stemWidth * u, layout.markRect.maxY, StemGeometry.footRadius * u,
            *layout.tileRect.parts(), *layout.viewRect.parts(), *cap.parts(), *press.parts(),
            SplashRise.scale(t), SplashRise.ring(t), SplashRise.dawn(t), 0.0,
            relief, relief * (1 - leaves * SplashRise.ring(t)), SplashRise.pull(t), layout.scale,
            shadow.x, shadow.y, shadow.softness, shadow.opacity,
            tint { it.r }, tint { it.g }, tint { it.b }, 1.0,
            *layout.grain(1.0),
        )
    }

    companion object {
        val names = listOf("view", "ring", "stem", "tile", "vtile", "rect", "press", "look", "light", "thrown", "tint", "grain")
    }
}

private fun SplashLayout.window() = doubleArrayOf(size.width / 2, size.height / 2, size.width, size.height)
private fun SplashLayout.grain(strength: Double) = doubleArrayOf(markRect.x, markRect.y, scale / PaperTexture.side, strength)
private fun LayoutRect.parts() = doubleArrayOf(x, y, width, height)
private fun SrgbColor.parts() = doubleArrayOf(r, g, b, a)
private fun floats(vararg values: Double) = FloatArray(values.size) { values[it].toFloat() }
