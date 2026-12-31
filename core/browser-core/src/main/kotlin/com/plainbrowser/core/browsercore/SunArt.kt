package com.plainbrowser.core.browsercore

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The sun in the mark's dawn, the one recipe every drawing of it uses (iOS `SunArt`, the icon's `view.svg`): a disc that deepens toward its rim and
 * melts into a corona, over a wide, low haze along the horizon. Two radial gradients. The colours are the core, the body and the rim; the glow is the
 * strength of the corona and the haze.
 */
object SunArt {
    /** [at]: the share of the gradient's radius, from the centre. */
    data class Stop(val at: Double, val color: SrgbColor)

    /** The radius of the disc's gradient over the disc's: the corona's edge. */
    const val reach = 2.4
    /** Half the haze's ellipse over the disc's radius. */
    const val hazeHalfWidth = 3.45 * 1.7
    const val hazeHalfHeight = 3.45

    private val disc = doubleArrayOf(0.0, 0.35, 0.6, 0.78, 0.9, 0.97, 0.99)
    /** Share of the disc's radius, and opacity. */
    private val corona = listOf(1.0 to 0.9, 1.03 to 0.39, 1.1 to 0.23, 1.3 to 0.125, 1.6 to 0.055, 1.95 to 0.017, reach to 0.0)
    /** Share of the haze's radius, and opacity. */
    private val haze = listOf(0.0 to 1.0, 0.15 to 0.8, 0.35 to 0.45, 0.6 to 0.17, 0.82 to 0.05, 1.0 to 0.0)

    fun sunStops(colors: List<SrgbColor>, glow: Double): List<Stop> {
        val (core, body, edge) = colors
        val centre = core.mixed(body, 0.4)
        val rim = body.mixed(edge, 0.85)
        val bloom = core.mixed(body, 0.2)
        // A sun darkens mostly in its last few percent.
        fun limb(x: Double): SrgbColor {
            val t = 1 - sqrt(max(0.0, 1 - x * x))
            return if (t < 0.3) centre.mixed(body, t / 0.3) else body.mixed(rim, (t - 0.3) / 0.7)
        }
        return disc.map { Stop(it / reach, limb(it)) } + corona.map { (x, opacity) ->
            Stop(x / reach, rim.mixed(bloom, min(1.0, (x - 1) / 0.3) * 0.8).copy(a = if (x == 1.0) opacity else opacity * glow))
        }
    }

    fun hazeStops(colors: List<SrgbColor>, glow: Double): List<Stop> {
        val color = colors[0].mixed(colors[1], 0.2)
        return haze.map { (at, opacity) -> Stop(at, color.copy(a = opacity * glow)) }
    }
}
