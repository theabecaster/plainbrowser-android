package com.plainbrowser.ui.designsystem

import kotlin.math.ceil
import kotlin.math.exp

/** The blur that the graphics chip draws under a shape, worked out in memory for a small picture. */
internal object GaussianBlur {
    /**
     * @param inks how much of each pixel the shape covers, 0 to 255, in rows of [rowBytes]; it is the same from the left as from the right, and from the top as from the bottom
     * @param deviation the blur's standard deviation in pixels
     * @return the blurred shares, 0 to 1, row by row. Nothing lies past the edges
     */
    fun ofSymmetric(inks: ByteArray, rowBytes: Int, width: Int, height: Int, deviation: Float): FloatArray {
        val reach = ceil(deviation * 3).toInt()
        val weights = FloatArray(reach + 1) { exp(-(it * it) / (2 * deviation * deviation)) }
        val sum = weights[0] + 2 * (1..reach).sumOf { weights[it].toDouble() }.toFloat()
        for (at in weights.indices) weights[at] /= sum
        // A quarter is worked out, the rest is its mirror.
        val halfWidth = (width + 1) / 2
        val halfHeight = (height + 1) / 2
        val across = FloatArray(halfWidth * halfHeight)
        for (y in 0 until halfHeight) for (x in 0 until halfWidth) {
            var ink = 0f
            for (at in maxOf(0, x - reach)..minOf(width - 1, x + reach)) ink += (inks[y * rowBytes + at].toInt() and 0xFF) * weights[if (at < x) x - at else at - x]
            across[y * halfWidth + x] = ink / 255
        }
        val soft = FloatArray(width * height)
        for (y in 0 until halfHeight) for (x in 0 until halfWidth) {
            var ink = 0f
            for (at in maxOf(0, y - reach)..minOf(height - 1, y + reach)) {
                ink += across[(if (at < halfHeight) at else height - 1 - at) * halfWidth + x] * weights[if (at < y) y - at else at - y]
            }
            val share = ink.coerceIn(0f, 1f)
            soft[y * width + x] = share
            soft[y * width + width - 1 - x] = share
            soft[(height - 1 - y) * width + x] = share
            soft[(height - 1 - y) * width + width - 1 - x] = share
        }
        return soft
    }
}
