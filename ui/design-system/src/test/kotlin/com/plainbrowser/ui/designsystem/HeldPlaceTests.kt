package com.plainbrowser.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How a held card makes room for its menu: the iPhone's window of 402 by 874, in dp, with 62 of the system's at the top and 34 at the bottom. */
class HeldPlaceTests {
    private fun place(top: Float, bottom: Float, high: Float, areaBottom: Float = 840f, density: Float = 1f) =
        HeldPlace().apply { place(68f * density, top * density, 334f * density, bottom * density, 250f * density, high * density, 16f * density, 62f * density, 386f * density, areaBottom * density, density) }

    private fun HeldPlace.shown(top: Float, bottom: Float) = ((top + bottom) / 2 + down).let { middle -> ((bottom - top) * scale / 2).let { middle - it to middle + it } }

    @Test fun itGrowsInItsPlaceWhereItsMenuFitsUnderIt() = place(100f, 300f, 200f).run { assertEquals(listOf(0f, 1 + 26 / 266f, 16f), listOf(down, scale, apart)) }
    @Test fun itGrowsInItsPlaceWhereItsMenuFitsOverIt() = place(400f, 800f, 200f).run { assertEquals(listOf(0f, 1 + 26 / 400f, 16f), listOf(down, scale, apart)) }

    /** A tab without a page: two rows. Measured: from 166 to 686, its menu from 702 to 824. */
    @Test fun itGoesUpUntilItsMenuFitsUnderIt() {
        val (top, bottom) = place(192f, 686f, 122f).run {
            assertEquals(1 + 26 / 494f, scale, 0f)
            assertEquals(16f, apart, 0.01f)
            shown(192f, 686f)
        }
        assertEquals(166f, top, 0.5f)
        assertEquals(686f, bottom, 0.5f)
    }

    /** A tab with a page: four rows. Measured: from 78 to 598, its menu from 597 to 824. */
    @Test fun theGapGoesBeforeTheCardGetsSmaller() {
        val (top, bottom) = place(192f, 686f, 227f).run {
            assertEquals(0f, apart, 0.01f)
            shown(192f, 686f)
        }
        assertEquals(78f, top, 0.5f)
        assertEquals(597f, bottom, 0.5f)
        assertEquals("some of it goes", 8f, place(192f, 686f, 218f).apart, 0.1f)
    }

    @Test fun itGetsSmallerWhereBothDoNotFit() {
        val held = place(192f, 686f, 400f)
        val (top, bottom) = held.shown(192f, 686f)
        assertTrue("${held.scale}", held.scale < 1)
        assertEquals("from the top of what is free", 78f, top, 0.01f)
        assertEquals("to its menu", 824f - 400, bottom, 0.01f)
    }

    /** With its menu over it, it goes up by what it grows past the end. */
    @Test fun itGrowsOutAtNoEnd() = place(600f, 820f, 200f).run { assertEquals(824f, shown(600f, 820f).second, 0.01f) }

    /** As wide as its room, it grows no wider. */
    @Test fun itGrowsOutAtNoSide() = HeldPlace().run {
        place(16f, 100f, 216f, 300f, 200f, 100f, 11f, 0f, 221f, 800f, 1f)
        assertEquals(210f, 200 * scale, 0.01f)
        assertEquals(11f, 116 + across - 100 * scale, 0.01f)
    }

    /** In a window too low for a page. */
    @Test fun withoutAHeightItStays() = place(100f, 100f, 200f).run { assertEquals(listOf(0f, 0f, 1f, 0f), listOf(across, down, scale, apart)) }

    /** At the top it has no room to grow into: it goes down by that. */
    @Test fun itGrowsIntoNothingOfTheSystems() = assertEquals(78f, place(80f, 280f, 200f).shown(80f, 280f).first, 0.01f)

    @Test fun itStaysAPage() {
        place(80f, 320f, 400f, areaBottom = 360f).run {
            assertEquals(0.5f, scale, 0f)
            assertEquals(78f, shown(80f, 320f).first, 0.01f)
            // Its menu scrolls in what is left under it.
            val (top, bottom) = shown(80f, 320f)
            MenuPlacement().run {
                place(80f, top, 320f, bottom, 250f, 400f, 0f, 62f, 402f, 360f, 1f, apart = apart, edge = HeldPlace.edge(false))
                assertFalse(isAbove)
                assertEquals(360f - 16 - bottom, height, 1f)
            }
        }
    }

    /** The phone on its side, 874 by 402 with 62 at both sides and 21 at the bottom. Measured: the card from 62 to 542 and 51 to 308, its menu from 562 to 812 and from 51. */
    @Test fun inALowWindowItsMenuStandsAtItsRight() {
        for (density in listOf(1f, 3f)) HeldPlace().run {
            fun Float.px() = this * density
            place(189.5f.px(), 47f.px(), 684.5f.px(), 312f.px(), 250f.px(), 227f.px(), 62f.px(), 0f, 812f.px(), 381f.px(), density)
            assertTrue(isAside)
            val half = 495f.px() * scale / 2
            assertEquals(62f.px(), 437f.px() + across - half, 0.5f * density)
            assertEquals(542f.px(), 437f.px() + across + half, 0.5f * density)
            assertEquals(51f.px(), shown(47f.px(), 312f.px()).first, 0.5f * density)
            assertEquals(308f.px(), shown(47f.px(), 312f.px()).second, 0.5f * density)
            assertEquals(20f.px(), apart, 0.01f)
        }
    }

    /** With more room than it needs it goes no further to the left than its menu asks for, and grows no more than elsewhere. */
    @Test fun inAWideLowWindowItGoesNoFurtherThanItMust() = HeldPlace().run {
        place(450f, 47f, 750f, 312f, 250f, 227f, 16f, 0f, 1184f, 381f, 1f)
        assertTrue(isAside)
        assertEquals(1 + 26 / 300f, scale, 0.0001f)
        assertEquals("its menu fits at its right already", 0f, across, 0f)
    }

    /** A tablet of 756 by 1158, a card of two columns. Measured: from 20 to 398 and 149 to 564, its menu 20 under it. */
    @Test fun inAGridItStaysAndKeepsFromTheWindowsSide() {
        for ((left, right) in listOf(16f to 370f, 386f to 740f)) HeldPlace().run {
            place(left, 162f, right, 551f, 224f, 239f, 20f, 32f, 736f, 1138f, 1f, isSpacious = true)
            assertFalse(isAside)
            assertEquals(0f, down, 0f)
            assertEquals(20f, apart, 0f)
            val half = (right - left) * scale / 2
            val middle = (left + right) / 2 + across
            if (left < 100) assertEquals(20f, middle - half, 0.5f) else assertEquals(736f, middle + half, 0.5f)
            assertEquals(149f, shown(162f, 551f).first, 0.5f)
            assertEquals(564f, shown(162f, 551f).second, 0.5f + 0.5f)
        }
    }

    /** An open iPhone Duo of 951 by 669, two columns of cards that are wider than high. Measured: from 94 or 470, 386 wide, and from 114 to 326, its menu of five rows 20 under it. */
    @Test fun aWideCardGrowsByAsMuch() {
        for ((left, right) in listOf(107f to 467f, 483f to 843f)) HeldPlace().run {
            place(left, 127f, right, 325f, 250f, 269f, 20f, 0f, 931f, 635f, 1f, isSpacious = true)
            assertFalse(isAside)
            assertEquals(0f, across, 0f)
            assertEquals(20f, apart, 0.01f)
            assertEquals(386f, (right - left) * scale, 0.5f)
            assertEquals(114f, shown(127f, 325f).first, 0.5f)
            assertEquals(326f, shown(127f, 325f).second, 0.5f)
        }
    }

    @Test fun onAnyScreenItIsTheSame() {
        for (high in listOf(122f, 218f, 400f)) {
            val one = place(192f, 686f, high)
            val three = place(192f, 686f, high, density = 3f)
            assertEquals(one.scale, three.scale, 0.0001f)
            assertEquals(one.down * 3, three.down, 0.01f)
            assertEquals(one.apart * 3, three.apart, 0.01f)
        }
    }

    /** And the menu takes the side that was made free, with all its rows, as far from the window's end. */
    @Test fun theMenuStandsUnderIt() {
        for (density in listOf(1f, 2.625f, 3f)) for (high in 122..420 step 7) {
            val held = place(192f, 686f, high.toFloat(), density = density)
            val (top, bottom) = held.shown(192f * density, 686f * density)
            MenuPlacement().run {
                place(68f * density, top, 334f * density, bottom, 250f * density, high * density, 0f, 62f * density, 402f * density, 840f * density, density, apart = held.apart / density, edge = HeldPlace.edge(false))
                assertFalse("$density, $high", isAbove)
                assertTrue("$density, $high", high * density - height < 1)
                assertEquals("$density, $high", 824f * density, this.top + height, 1f)
            }
        }
    }
}
