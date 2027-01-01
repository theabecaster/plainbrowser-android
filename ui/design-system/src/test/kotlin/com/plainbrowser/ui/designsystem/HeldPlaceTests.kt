package com.plainbrowser.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How a held card makes room for its menu. A window of 400 by 900, in dp, with 50 of the system's at the top and 20 at the bottom; the menu stands 16 from the card. */
class HeldPlaceTests {
    private fun place(top: Float, bottom: Float, high: Float, areaBottom: Float = 880f, density: Float = 1f) =
        HeldPlace().apply { place(top * density, bottom * density, high * density, 50f * density, areaBottom * density, density, apart = 16f) }

    private fun HeldPlace.shown(top: Float, bottom: Float) = ((top + bottom) / 2 + down).let { middle -> ((bottom - top) * scale / 2).let { middle - it to middle + it } }

    @Test fun itStaysWhereItsMenuFitsUnderIt() = place(100f, 300f, 200f).run { assertEquals(0f to 1f, down to scale) }
    @Test fun itStaysWhereItsMenuFitsOverIt() = place(400f, 860f, 200f).run { assertEquals(0f to 1f, down to scale) }

    /** A phone's card: as high as most of the window. */
    @Test fun itGoesUpUntilTheMenuFitsUnderIt() {
        val (top, bottom) = place(190f, 730f, 220f).run {
            assertEquals(1f, scale, 0f)
            shown(190f, 730f)
        }
        assertEquals(880f - 8 - 220 - 16, bottom, 0.01f)
        assertEquals(540f, bottom - top, 0.01f)
    }

    @Test fun itGetsSmallerWhereBothDoNotFit() {
        val (top, bottom) = place(190f, 730f, 400f).run { shown(190f, 730f) }
        assertEquals("from the top of what is free", 58f, top, 0.01f)
        assertEquals("to its menu", 880f - 8 - 400 - 16, bottom, 0.01f)
    }

    @Test fun itStaysAPage() {
        place(60f, 300f, 400f, areaBottom = 340f).run {
            assertEquals(0.5f, scale, 0f)
            assertEquals(58f, shown(60f, 300f).first, 0.01f)
            // Its menu scrolls in what is left under it.
            val (top, bottom) = shown(60f, 300f)
            MenuPlacement().run {
                place(80f, top, 320f, bottom, 250f, 400f, 0f, 50f, 400f, 340f, 1f, apart = 16f)
                assertFalse(isAbove)
                assertEquals(340f - 8 - 16 - bottom, height, 1f)
            }
        }
    }

    @Test fun onAnyScreenItIsTheSame() {
        val one = place(190f, 730f, 400f)
        val three = place(190f, 730f, 400f, density = 3f)
        assertEquals(one.scale, three.scale, 0.0001f)
        assertEquals(one.down * 3, three.down, 0.01f)
    }

    /** And the menu takes the side that was made free, with all its rows. */
    @Test fun theMenuStandsUnderIt() {
        for (density in listOf(1f, 2.625f, 3f)) for (high in 180..420 step 7) {
            val held = place(190f, 730f, high.toFloat(), density = density)
            val (top, bottom) = held.shown(190f * density, 730f * density)
            MenuPlacement().run {
                place(80f * density, top, 320f * density, bottom, 250f * density, high * density, 0f, 50f * density, 400f * density, 880f * density, density, apart = 16f)
                assertFalse("$density, $high", isAbove)
                assertTrue("$density, $high", high * density - height < 1)
            }
        }
    }
}
