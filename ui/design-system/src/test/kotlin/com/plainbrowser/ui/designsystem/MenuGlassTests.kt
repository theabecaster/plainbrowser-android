package com.plainbrowser.ui.designsystem

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The glass of a menu beside the iPhone's pictures, and its words over any page. */
class MenuGlassTests {
    private val dayFirm = Look(isDark = false, isHighContrast = true)
    private val nightFirm = Look(isDark = true, isHighContrast = true)
    private val looks = listOf(Look.Day, Look.Night, Look.Coal, dayFirm, nightFirm, Look(isDark = true, isPrivate = true, isHighContrast = true))

    private fun parts(color: Int) = listOf(color ushr 16 and 255, color ushr 8 and 255, color and 255)
    private fun near(red: Int, green: Int, blue: Int, ground: Int, look: Look, by: Int = 3) {
        val seen = parts(MenuTone.of(ground, look))
        assertTrue("$seen over %06X".format(ground), seen.zip(listOf(red, green, blue)).all { (one, other) -> abs(one - other) <= by })
    }

    @Test fun `by day as the iPhone's over a page, a dimmed page and paper`() {
        near(253, 253, 253, 0xFFFFFF, Look.Day, by = 1)
        near(236, 236, 236, 0xCCCCCC, Look.Day)
        near(255, 250, 239, 0xFFF8E8, Look.Day, by = 5)
        near(136, 136, 136, 0x000000, Look.Day)
        near(255, 128, 144, 0xC01020, Look.Day)
        near(124, 171, 255, 0x1040C0, Look.Day)
        near(254, 254, 254, 0xFFFFFF, dayFirm, by = 1)
        near(191, 191, 191, 0x000000, dayFirm)
        near(255, 185, 194, 0xC01020, dayFirm)
        near(182, 210, 255, 0x1040C0, dayFirm)
    }

    @Test fun `at night as the iPhone's, a little darker over white`() {
        near(114, 114, 114, 0xFFFFFF, Look.Night, by = 1)
        near(112, 112, 112, 0x858585, Look.Night)
        near(42, 66, 87, 0x092032, Look.Night)
        // One share for all colours: a pale one comes out a little bluer than the iPhone's.
        near(69, 77, 82, 0x394047, Look.Night, by = 5)
        near(32, 32, 32, 0x000000, Look.Night)
        near(230, 30, 49, 0xC01020, Look.Night, by = 6)
        near(28, 81, 224, 0x1040C0, Look.Night)
        near(75, 75, 75, 0xFFFFFF, nightFirm, by = 1)
        near(32, 47, 58, 0x092032, nightFirm)
        near(30, 30, 30, 0x000000, nightFirm)
        near(136, 15, 26, 0xC01020, nightFirm)
        near(12, 44, 131, 0x1040C0, nightFirm)
    }

    private fun luminance(parts: List<Double>): Double {
        fun linear(v: Double) = (v / 255).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * linear(parts[0]) + 0.7152 * linear(parts[1]) + 0.0722 * linear(parts[2])
    }

    private fun contrast(ink: PlainColor, ground: Int, look: Look): Double {
        val alpha = (ink[look] ushr 24) / 255.0
        val on = parts(ink[look]).zip(parts(ground)) { top, under -> top * alpha + under * (1 - alpha) }
        val (one, other) = luminance(on) to luminance(parts(ground).map { it.toDouble() })
        return (max(one, other) + 0.05) / (min(one, other) + 0.05)
    }

    @Test fun `words have 4,5 to 1 over a page of any colour`() {
        val steps = (0..255 step 15).toList()
        for (look in looks) for (red in steps) for (green in steps) for (blue in steps) {
            val page = red shl 16 or (green shl 8) or blue
            val ratio = contrast(MenuInk.words, MenuTone.of(page, look), look)
            assertTrue("$ratio over %06X in $look".format(page), ratio >= 4.5)
        }
    }

    @Test fun `quiet words are the iPhone's tone, firmer in higher contrast`() {
        fun over(page: Int, look: Look) = contrast(MenuInk.quiet, MenuTone.of(page, look), look)
        assertEquals(2.9, over(0xFFFFFF, Look.Day), 0.1)
        assertEquals(2.7, over(0xFFFFFF, Look.Night), 0.2)
        assertTrue(over(0xFFFFFF, dayFirm) > 4)
        // 4.18 with the ink of every night.
        assertEquals(4.4, over(0xFFFFFF, nightFirm), 0.1)
    }

    @Test fun `a brighter page makes brighter glass`() {
        for (look in looks) (0..255).map { parts(MenuTone.of(it * 0x010101, look))[1] }.let { assertEquals("in $look", it.sorted(), it) }
    }

    @Test fun `an even page stays even to its edges`() {
        val glass = MenuBlur.glass(IntArray(50 * 31) { 0xFF3366CC.toInt() }, 50, 31, Look.Day)
        assertEquals(17 * 11, glass.size)
        assertEquals(setOf(MenuTone.of(0x3366CC, Look.Day)), glass.toSet())
    }

    /** Left black, right white, upper half only: what is left stays left, what is above stays above. */
    @Test fun `it lies where the page lies, softly`() {
        val width = 90
        val height = 120
        val glass = MenuBlur.glass(IntArray(width * height) { if (it % width >= width / 2 && it / width < height / 2) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() }, width, height, Look.Day)
        fun at(x: Int, y: Int) = glass[y * 30 + x] and 255
        assertEquals(136, at(0, 0))
        assertEquals(254, at(29, 0))
        assertEquals(136, at(29, 39))
        val across = (0 until 30).map { at(it, 0) }
        assertEquals(across.sorted(), across)
        assertTrue("no edge is left: $across", across.zipWithNext { one, next -> next - one }.max() < 30)
    }

    /** One bright pixel of nine, the first of each block: the glass has the block's mean, not that pixel. */
    @Test fun `each block counts with all its pixels`() {
        val mean = 255 / 9.0
        val glass = MenuBlur.glass(IntArray(90 * 90) { if (it / 90 % 3 == 0 && it % 90 % 3 == 0) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() }, 90, 90, Look.Day)
        val wanted = MenuTone.of(mean, mean, mean, Look.Day) and 255
        assertTrue("${glass[0] and 255}, not $wanted", glass.all { abs((it and 255) - wanted) <= 1 })
    }

    /** Lines of print, black and white by turns, are grey, with no pattern of the copy. */
    @Test fun `fine print is an even grey`() {
        val glass = MenuBlur.glass(IntArray(90 * 90) { if (it / 90 % 2 == 0) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() }, 90, 90, Look.Night)
        val middle = (10 until 20).map { glass[it * 30 + 15] and 255 }
        assertTrue("$middle", middle.max() - middle.min() <= 2)
    }
}
