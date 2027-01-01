package com.plainbrowser.ui.tabgallery

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageGroundTests {
    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()
    private fun red(color: Int) = color shr 16 and 0xFF
    private fun parts(color: Int) = listOf(red(color), color shr 8 and 0xFF, color and 0xFF)

    /** The dim that lies over it (`Palette.galleryDim`). */
    private fun dimmed(color: Int) = parts(color).zip(listOf(0x0A, 0x21, 0x33)) { part, ink -> part * 0.58 + ink * 0.42 }

    /** The iPhone's pictures have (77, 86, 94) over a white page. */
    @Test fun aWhitePageIsAsOnTheIPhone() {
        for ((part, there) in dimmed(PageGround.tone(white)).zip(listOf(77, 86, 94))) assertEquals(there.toDouble(), part, 1.5)
    }

    @Test fun coloursAreStrongerAndNoneLeavesItsRange() {
        val (red, green, blue) = parts(PageGround.tone(0xFFC08080.toInt()))
        assertEquals(green, blue)
        assertTrue("more than its share", red - green > (0xC0 - 0x80) * 0.366 + 5)
        assertEquals(parts(PageGround.tone(0xFFFF0000.toInt())).drop(1), listOf(31, 31))
    }

    @Test fun anEvenPageStaysEven() {
        val made = PageGround.of(Pixels(40, 30, IntArray(1200) { 0xFF336699.toInt() }))
        assertEquals(setOf(PageGround.tone(0xFF336699.toInt())), made.colors.toSet())
        assertEquals(40 to 30, made.width to made.height)
    }

    /** Half white, half black. */
    @Test fun itIsBlurredByThirtyInBothDirections() {
        val (wide, high) = 60 to 80
        val upright = PageGround.of(Pixels(wide, high, IntArray(wide * high) { if (it / wide < high / 2) white else black }))
        val flat = PageGround.of(Pixels(high, wide, IntArray(wide * high) { if (it % high < high / 2) white else black }))
        val (most, least) = red(PageGround.tone(white)) to red(PageGround.tone(black))
        fun share(color: Int) = (red(color) - least).toDouble() / (most - least)
        // The edge lies between two pixels, and the fifth on each side is 27 dp from it.
        for (color in listOf(upright.colors[(high / 2 - 5) * wide + 7], flat.colors[7 * high + high / 2 - 5])) assertTrue("${share(color)}", abs(share(color) - 0.816) < 0.02)
        assertEquals(most, red(upright.colors[0]))
        assertEquals(least, red(upright.colors.last()))
    }

    /** The picture has no bars, and is as wide as the room between the sides. */
    @Test fun aPageStandsAtItsPlaceAndItsEdgesGoOn() {
        val page = Pixels(2, 2, intArrayOf(1, 2, 3, 4))
        val all = PageGround.placed(page, width = 4, height = 5, left = 1, top = 1)
        assertEquals(listOf(1, 1, 2, 2, 1, 1, 2, 2, 3, 3, 4, 4, 3, 3, 4, 4, 3, 3, 4, 4), all.colors.toList())
    }
}
