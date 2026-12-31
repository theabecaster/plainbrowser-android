package com.plainbrowser.ui.designsystem

import kotlin.math.cbrt
import kotlin.math.floor
import kotlin.math.pow

/**
 * A closed loop through a few colours, sampled once into a table: a pull to refresh only looks its colour up, with no sums and no objects a
 * frame. Blended in OKLab, so a step from blue to coral keeps its lightness and never dips through grey.
 *
 * @param stops the last one runs back to the first.
 * @param lightness the band the samples are kept in, so each reads on its ground and keeps its hue.
 */
class ColorCycle(stops: List<PlainColor>, look: Look, lightness: ClosedFloatingPointRange<Double> = 0.0..1.0, samples: Int = 96) {
    private val table: IntArray

    init {
        require(stops.isNotEmpty() && samples > 0)
        val labs = stops.map { Lab.of(it[look]) }
        table = IntArray(samples) { index ->
            val position = index.toDouble() / samples * labs.size
            val from = position.toInt() % labs.size
            val mixed = labs[from].mixed(labs[(from + 1) % labs.size], position - floor(position))
            Lab(mixed.lightness.coerceIn(lightness), mixed.a, mixed.b).intoGamut().color()
        }
    }

    /** The colour at [phase]; whole turns begin again. */
    fun color(phase: Double): Int = table[minOf(((phase - floor(phase)) * table.size).toInt(), table.size - 1)]

    companion object {
        /** [turns] times the square of how far the pull has come: the colours run faster the nearer it is to its threshold. */
        fun phase(fraction: Double, turns: Double): Double = fraction.coerceIn(0.0, 1.0).let { turns * it * it }
    }

    /** Björn Ottosson's OKLab: [lightness] from 0 to 1, [a] green to red, [b] blue to yellow. */
    internal class Lab(val lightness: Double, val a: Double, val b: Double) {
        fun mixed(other: Lab, t: Double) = Lab(lightness + (other.lightness - lightness) * t, a + (other.a - a) * t, b + (other.b - b) * t)

        /** Red, green and blue in linear light; outside 0 to 1 the screen cannot show it. */
        private fun linear(): DoubleArray {
            val l = (lightness + 0.3963377774 * a + 0.2158037573 * b).pow(3)
            val m = (lightness - 0.1055613458 * a - 0.0638541728 * b).pow(3)
            val s = (lightness - 0.0894841775 * a - 1.2914855480 * b).pow(3)
            return doubleArrayOf(
                4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s, -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
                -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
            )
        }

        private fun isInGamut() = linear().all { it >= -0.0001 && it <= 1.0001 }

        /** With as much of its colour as can be shown at this lightness. Cutting each channel off would change lightness and hue. */
        fun intoGamut(): Lab {
            if (isInGamut()) return this
            var low = 0.0
            var high = 1.0
            repeat(20) {
                val mid = (low + high) / 2
                if (Lab(lightness, a * mid, b * mid).isInGamut()) low = mid else high = mid
            }
            return Lab(lightness, a * low, b * low)
        }

        fun color(): Int = linear().fold(0xFF) { color, c ->
            val v = if (c <= 0.0031308) 12.92 * c else 1.055 * c.pow(1 / 2.4) - 0.055
            (color shl 8) or Math.round(v.coerceIn(0.0, 1.0) * 255).toInt()
        }

        companion object {
            fun of(color: Int): Lab {
                val (r, g, b) = listOf(16, 8, 0).map { ((color shr it and 255) / 255.0).let { c -> if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4) } }
                val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
                val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
                val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
                return Lab(
                    0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s, 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
                    0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s,
                )
            }
        }
    }
}
