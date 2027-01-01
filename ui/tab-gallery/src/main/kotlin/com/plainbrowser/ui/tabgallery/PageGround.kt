package com.plainbrowser.ui.tabgallery

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.galleryGroundBlur
import com.plainbrowser.core.browsercore.galleryGroundGrey
import com.plainbrowser.core.browsercore.galleryGroundSaturation
import com.plainbrowser.core.browsercore.galleryGroundShare
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.roundToInt

/** Pixels, row by row, as `Bitmap.getPixels` gives them. */
internal class Pixels(val width: Int, val height: Int, val colors: IntArray = IntArray(width * height))

/**
 * The page behind the regular cards, blurred and dimmed (TabGalleryViewController.swift: `backdrop`). It is worked out once, at one pixel for [SIDE] dp, which a
 * blur this wide leaves nothing to miss of, and drawn large.
 */
internal object PageGround {
    /** dp to a pixel. */
    const val SIDE = 6.0

    fun pixels(dp: Double) = ceil(dp / SIDE).toInt().coerceAtLeast(1)

    /** [page] at its place in a window of this size. Beyond it its edges go on: a bar's ground follows the page's. */
    fun placed(page: Pixels, width: Int, height: Int, left: Int, top: Int) = Pixels(width, height).also { all ->
        for (y in 0 until height) {
            val row = (y - top).coerceIn(0, page.height - 1) * page.width
            for (x in 0 until width) all.colors[y * width + x] = page.colors[row + (x - left).coerceIn(0, page.width - 1)]
        }
    }

    /** Blurs [all] and gives it the tone. */
    fun of(all: Pixels): Pixels {
        val weights = weights(FixedChoices.galleryGroundBlur / SIDE)
        val channels = List(3) { at ->
            val shift = 16 - 8 * at
            val across = blurred(FloatArray(all.colors.size) { (all.colors[it] shr shift and 0xFF).toFloat() }, all.width, all.height, weights)
            blurred(across, all.height, all.width, weights)
        }
        return Pixels(all.width, all.height, IntArray(all.colors.size) { tone(channels[0][it].toDouble(), channels[1][it].toDouble(), channels[2][it].toDouble()) })
    }

    /** What becomes of an even ground: a blur leaves it as it is. */
    fun tone(color: Int) = tone((color shr 16 and 0xFF).toDouble(), (color shr 8 and 0xFF).toDouble(), (color and 0xFF).toDouble())

    private fun tone(red: Double, green: Double, blue: Double): Int {
        val grey = 0.2126 * red + 0.7152 * green + 0.0722 * blue
        fun part(value: Double): Int {
            val strong = (grey + (value - grey) * FixedChoices.galleryGroundSaturation).coerceIn(0.0, 255.0)
            return (strong * FixedChoices.galleryGroundShare + FixedChoices.galleryGroundGrey).roundToInt().coerceIn(0, 255)
        }
        return 0xFF shl 24 or (part(red) shl 16) or (part(green) shl 8) or part(blue)
    }

    private fun weights(sigma: Double): FloatArray {
        val reach = ceil(sigma * 3).toInt()
        val raw = DoubleArray(reach * 2 + 1) { exp(-(it - reach) * (it - reach) / (2 * sigma * sigma)) }
        val sum = raw.sum()
        return FloatArray(raw.size) { (raw[it] / sum).toFloat() }
    }

    /** Along the rows, and turned on its side: a second time does the columns and turns it back. */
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
