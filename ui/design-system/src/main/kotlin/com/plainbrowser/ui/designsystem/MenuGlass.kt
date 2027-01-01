package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.menuGlassBlur
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt

/** What stands on a menu's glass. Grey is black or white that lets the glass through, so it goes with what lies behind. */
internal object MenuInk {
    private val black = PlainColor.of(0x000000)
    private val white = PlainColor.of(0xFFFFFF)
    private fun firmer(light: Double, dark: Double, highLight: Double = light, highDark: Double = dark) =
        PlainColor.each { (if (it.isDark) white.thinned(if (it.isHighContrast) highDark else dark) else black.thinned(if (it.isHighContrast) highLight else light))[it] }

    /** Words, signs, check marks and the mark of a row that leads on. */
    val words = PlainColor.of(light = PlainColor.of(0x0A0A0A), dark = PlainColor.of(0xFAFAFA))
    val quiet = firmer(0.40, 0.58, 0.52, 0.60)
    val dimmed = firmer(0.30, 0.38, 0.42, 0.46)
    val line = firmer(0.075, 0.09)
    val destructive = PlainColor.each { if (it.isDark) PlainColor.rgb(0xFF8E91) else PlainColor.rgb(if (it.isHighContrast) 0xE9152D else 0xFF383C) }
    /** A question's answer: its capsule, and its word where it deletes. */
    val answer = firmer(0.12, 0.155)
    val answerPressed = firmer(0.20, 0.25)
    val answerDestructive = PlainColor.each { if (it.isHighContrast) destructive[it] else PlainColor.rgb(if (it.isDark) 0xFF767C else 0xF02D30) }
}

/**
 * The colour of a menu's glass over what lies behind it, as the iPhone's menus have it in pictures: its brightness goes through a curve, its colour stays by a
 * share. The words keep 4.5 to 1 over every page (WCAG AA), so at night the glass over a bright one is a little darker than the iPhone's.
 */
internal object MenuTone {
    private class Tones(private val share: Double, vararg points: Pair<Int, Int>) {
        private val greys = DoubleArray(256) { at ->
            val next = points.indexOfFirst { it.first >= at }.coerceAtLeast(1)
            val (from, low) = points[next - 1]
            val (to, high) = points[next]
            low + (high - low) * (at - from).toDouble() / (to - from)
        }

        fun of(red: Double, green: Double, blue: Double): Int {
            val grey = (0.2126 * red + 0.7152 * green + 0.0722 * blue).coerceIn(0.0, 255.0)
            val low = grey.toInt()
            val tone = greys[low] + (greys[minOf(low + 1, 255)] - greys[low]) * (grey - low)
            fun part(value: Double) = (tone + (value - grey) * share).roundToInt().coerceIn(0, 255)
            return 0xFF shl 24 or (part(red) shl 16) or (part(green) shl 8) or part(blue)
        }
    }

    private val day = Tones(0.95, 0 to 136, 55 to 166, 63 to 170, 204 to 236, 255 to 254)
    private val dayFirm = Tones(0.57, 0 to 191, 55 to 207, 63 to 209, 255 to 255)
    private val night = Tones(1.13, 0 to 32, 28 to 62, 63 to 78, 133 to 111, 255 to 114)
    private val nightFirm = Tones(0.68, 0 to 30, 28 to 43, 63 to 44, 133 to 54, 255 to 75)

    /** White words of [MenuInk] have 4.5 to 1 on a ground of this luminance, and a little over. */
    private const val BRIGHTEST = 0.171

    fun of(color: Int, look: Look, lit: Double = 1.0) = of((color ushr 16 and 255) * lit, (color ushr 8 and 255) * lit, (color and 255) * lit, look)

    fun of(red: Double, green: Double, blue: Double, look: Look): Int {
        if (!look.isDark) return (if (look.isHighContrast) dayFirm else day).of(red, green, blue)
        val color = (if (look.isHighContrast) nightFirm else night).of(red, green, blue)
        val parts = DoubleArray(3) { linear[color ushr (16 - 8 * it) and 255] }
        val light = 0.2126 * parts[0] + 0.7152 * parts[1] + 0.0722 * parts[2]
        if (light <= BRIGHTEST) return color
        return parts.fold(0xFF) { all, part -> all shl 8 or encoded(part * BRIGHTEST / light) }
    }

    private val linear = DoubleArray(256) { (it / 255.0).let { v -> if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4) } }
    private fun encoded(light: Double) = ((if (light <= 0.0031308) light * 12.92 else 1.055 * light.pow(1 / 2.4) - 0.055) * 255).toInt()
}

/** A small picture of what lies behind a menu, made into its glass. Plain numbers, so it is worked out beside the main thread. */
internal object MenuBlur {
    /** dp to a pixel of the phone's copy, and how many of those, each way, make one pixel here: a mean, so that fine print leaves no specks. */
    const val COPIED = 2f
    const val MEAN = 3

    fun small(copied: Int) = (copied + MEAN - 1) / MEAN

    /**
     * @param lit how much of its light what lies behind keeps: less than all of it under a dimming that the copy does not have
     * @return the glass over [copy], row by row, [small] of [width] wide
     */
    fun glass(copy: IntArray, width: Int, height: Int, look: Look, lit: Double = 1.0): IntArray {
        val wide = small(width)
        val high = small(height)
        val weights = weights(FixedChoices.menuGlassBlur / (COPIED * MEAN))
        val (red, green, blue) = List(3) { at -> blurred(blurred(means(copy, width, height, 16 - 8 * at), wide, high, weights), high, wide, weights) }
        return IntArray(wide * high) { MenuTone.of(red[it] * lit, green[it] * lit, blue[it] * lit, look) }
    }

    private fun means(copy: IntArray, width: Int, height: Int, shift: Int): FloatArray {
        val wide = small(width)
        return FloatArray(wide * small(height)) { at ->
            val rows = (at / wide * MEAN).let { it until minOf(it + MEAN, height) }
            val columns = (at % wide * MEAN).let { it until minOf(it + MEAN, width) }
            var sum = 0
            for (y in rows) for (x in columns) sum += copy[y * width + x] ushr shift and 255
            sum.toFloat() / (rows.count() * columns.count())
        }
    }

    private fun weights(deviation: Double): FloatArray {
        val reach = ceil(deviation * 3).toInt()
        val raw = DoubleArray(reach * 2 + 1) { exp(-(it - reach) * (it - reach) / (2 * deviation * deviation)) }
        val sum = raw.sum()
        return FloatArray(raw.size) { (raw[it] / sum).toFloat() }
    }

    /** Along the rows, and turned on its side: a second time does the columns and turns it back. Past an edge the edge goes on. */
    private fun blurred(from: FloatArray, width: Int, height: Int, weights: FloatArray): FloatArray {
        val reach = weights.size / 2
        val to = FloatArray(from.size)
        for (y in 0 until height) for (x in 0 until width) {
            var sum = 0f
            for (at in weights.indices) sum += weights[at] * from[y * width + (x + at - reach).coerceIn(0, width - 1)]
            to[x * height + y] = sum
        }
        return to
    }
}
