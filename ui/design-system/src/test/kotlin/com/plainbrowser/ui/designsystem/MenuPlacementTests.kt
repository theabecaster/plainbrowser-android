package com.plainbrowser.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where a menu stands at its button. A window of 400 by 800, in dp, with 40 of the system's at the top and 20 at the bottom. */
class MenuPlacementTests {
    private fun place(left: Float, top: Float, right: Float, bottom: Float, high: Float = 200f, wide: Float = 250f, below: Float = 20f) =
        MenuPlacement().apply { place(left, top, right, bottom, wide, high, areaLeft = 0f, areaTop = 40f, areaRight = 400f, areaBottom = 800f - below, density = 1f) }

    @Test fun underABarAtTheTopItHangsDown() = place(180f, 50f, 220f, 90f).run {
        assertEquals(98f, top, 0f)
        assertEquals(200f, height, 0f)
        assertEquals("its middle under the button's", 75f, left, 0f)
        assertEquals("it grows out of the button", 125f, pivotX, 0f)
        assertEquals(0f, pivotY, 0f)
        assertFalse(isAbove)
    }

    @Test fun overABarAtTheBottomItStandsUp() = place(180f, 720f, 220f, 760f).run {
        assertEquals(720f - 8 - 200, top, 0f)
        assertEquals(200f, pivotY, 0f)
        assertTrue(isAbove)
    }

    /** A popover's arrow bridges the way, so it stands nearer than a menu. */
    @Test fun aPopoverStandsNearerToItsButton() {
        fun near(top: Float) = MenuPlacement().apply { place(180f, top, 220f, top + 40, 250f, 200f, 0f, 40f, 400f, 780f, density = 1f, apart = 2f) }
        assertEquals(92f, near(50f).top, 0f)
        assertEquals(720f - 2 - 200, near(720f).top, 0f)
    }

    @Test fun atASideItKeepsOffTheEdge() {
        place(350f, 50f, 390f, 90f).run {
            assertEquals(400f - 8 - 250, left, 0f)
            assertEquals("still out of the button", 370f - left, pivotX, 0f)
        }
        assertEquals(8f, place(10f, 50f, 50f, 90f).left, 0f)
    }

    @Test fun aLongOneTakesTheSideWithMoreRoomAndScrolls() {
        place(180f, 300f, 220f, 340f, high = 2000f).run {
            assertFalse(isAbove)
            assertEquals(348f, top, 0f)
            assertEquals(780f - 8 - 348, height, 0f)
        }
        place(180f, 500f, 220f, 540f, high = 2000f).run {
            assertTrue(isAbove)
            assertEquals(48f, top, 0f)
            assertEquals(492f - 48, height, 0f)
        }
    }

    @Test fun whereItFitsOnBothSidesItHangsDown() = assertFalse(place(180f, 500f, 220f, 540f).isAbove)

    @Test fun aKeyboardTakesItsRoom() = place(180f, 500f, 220f, 540f, below = 200f).run {
        assertTrue(isAbove)
        assertEquals(500f - 8, top + height, 0f)
    }

    /** The keyboard came over the button itself: the menu stands over the keys. */
    @Test fun overAButtonBehindTheKeyboardItKeepsOffTheKeys() = place(180f, 720f, 220f, 760f, below = 300f).run {
        assertEquals(500f - 8, top + height, 0f)
        assertEquals(200f, height, 0f)
        assertTrue(isAbove)
    }

    @Test fun underAButtonBehindTheBarAtTheTopItKeepsOffTheBar() = place(180f, -60f, 220f, -20f).run {
        assertEquals(48f, top, 0f)
        assertEquals(200f, height, 0f)
    }

    @Test fun aNarrowWindowMakesItNarrower() = place(180f, 50f, 220f, 90f, wide = 600f).run {
        assertEquals(8f, left, 0f)
        assertEquals(384f, width, 0f)
    }

    @Test fun aButtonThatLeavesNoRoomIsCovered() = place(0f, 60f, 400f, 770f).run {
        assertEquals("it stands in the middle of the window", 200f, height, 0f)
        assertEquals(40f + (740f - 200) / 2, top, 0f)
    }

    @Test fun aButtonOutOfTheWindowKeepsThePointItGrowsFromInside() = place(420f, 50f, 460f, 90f).run {
        assertEquals(142f, left, 0f)
        assertEquals(250f, pivotX, 0f)
    }
}
