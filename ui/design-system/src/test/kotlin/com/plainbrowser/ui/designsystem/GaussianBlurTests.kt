package com.plainbrowser.ui.designsystem

import kotlin.math.exp
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Test

class GaussianBlurTests {
    /** A disc in odd and even pictures, in rows with room behind them, against the sum over all pixels by the definition. */
    @Test fun `it is the gaussian, worked out in a quarter`() {
        val deviation = 1.7f
        for ((width, height) in listOf(21 to 16, 16 to 21, 9 to 9)) {
            val rowBytes = width + 3
            val inks = ByteArray(rowBytes * height)
            fun ink(x: Int, y: Int) = if (hypot(x - (width - 1) / 2.0, y - (height - 1) / 2.0) < 3.6) 200 else 0
            for (y in 0 until height) for (x in 0 until width) inks[y * rowBytes + x] = ink(x, y).toByte()
            val soft = GaussianBlur.ofSymmetric(inks, rowBytes, width, height, deviation)
            fun weight(by: Int) = if (by * by > 36) 0.0 else exp(-by * by / (2.0 * deviation * deviation))
            val whole = (-6..6).sumOf(::weight).let { it * it }
            for (y in 0 until height) for (x in 0 until width) {
                var sum = 0.0
                for (v in 0 until height) for (u in 0 until width) sum += ink(u, v) / 255.0 * weight(u - x) * weight(v - y)
                assertEquals("$x, $y of $width x $height", sum / whole, soft[y * width + x].toDouble(), 1e-5)
            }
        }
    }
}
