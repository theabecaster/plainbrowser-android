package com.plainbrowser.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    private fun over(left: Float, top: Float, right: Float, bottom: Float, high: Float = 200f) =
        MenuPlacement().apply { place(left, top, right, bottom, 250f, high, areaLeft = 0f, areaTop = 40f, areaRight = 400f, areaBottom = 780f, density = 1f, covers = true) }

    /** More in the iPhone's bar: the menu's foot is the button's, and 12 are left to the window's side. */
    @Test fun aBarsMenuLiesOverItsButtonFromTheFootUp() = over(345f, 720f, 389f, 764f, high = 450f).run {
        assertEquals(764f, top + height, 0f)
        assertEquals(400f - 12, left + width, 0f)
        assertEquals("out of the button's middle", listOf(367f, 742f), listOf(left + pivotX, top + pivotY))
        assertTrue(isAbove)
    }

    @Test fun underTheTopItLiesOverItsButtonFromTheTopDown() = over(10f, 50f, 54f, 94f).run {
        assertEquals(50f, top, 0f)
        assertEquals(12f, left, 0f)
        assertEquals(listOf(32f, 72f), listOf(left + pivotX, top + pivotY))
        assertFalse(isAbove)
    }

    @Test fun aLongOneOverItsButtonScrollsOnTheSideWithMoreRoom() {
        over(180f, 500f, 220f, 540f, high = 2000f).run { assertEquals(listOf(48f, 540f), listOf(top, top + height)) }
        over(180f, 300f, 220f, 340f, high = 2000f).run { assertEquals(listOf(300f, 772f), listOf(top, top + height)) }
    }

    /** As on the iPhone's smallest screen and its largest one. */
    @Test fun noMenuIsHigherThan520() {
        over(10f, 720f, 54f, 764f, high = 2000f).run { assertEquals(listOf(244f, 764f), listOf(top, top + height)) }
        over(180f, 50f, 220f, 90f, high = 2000f).run { assertEquals(listOf(50f, 570f), listOf(top, top + height)) }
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

    private fun asks(left: Float, top: Float, right: Float, bottom: Float, high: Float = 172f, sideways: Boolean = false, window: Float = 400f) =
        MenuPlacement().apply { place(left, top, right, bottom, 240f, high, areaLeft = 0f, areaTop = 40f, areaRight = window, areaBottom = 780f, density = 1f, asks = true, sideways = sideways) }

    /** The iPhone's question over a row: the tip on the row's content, the middles the same. */
    @Test fun aQuestionStandsOverWhatAskedAndPointsAtIt() = asks(40f, 380f, 360f, 410f).run {
        assertEquals(380f, top + height + CardOutline.POINTER, 0.01f)
        assertEquals(listOf(80f, 240f), listOf(left, width))
        assertEquals("it grows out of the tip", listOf(200f, 380f), listOf(left + pivotX, top + pivotY))
        assertEquals(CardSide.Bottom, pointsFrom)
    }

    @Test fun withNoRoomOverItAQuestionStandsUnderIt() = asks(16f, 60f, 100f, 104f).run {
        assertEquals(104f + CardOutline.POINTER, top, 0.01f)
        assertEquals("inside the window", 8f, left, 0f)
        assertEquals("at the button's middle", 58f, left + pivotX, 0f)
        assertEquals(104f, top + pivotY, 0.01f)
        assertEquals(CardSide.Top, pointsFrom)
    }

    @Test fun thePointerKeepsItsFootOnTheCard() = assertEquals(CardOutline.LEAST, asks(0f, 60f, 20f, 104f).pivotX, 0f)

    /** The iPhone's question of a bar's button: beside it, the tip on its edge, and no higher than the window lets it. */
    @Test fun aSmallButtonsQuestionStandsAtItsSide() {
        asks(16f, 52f, 68f, 96f, high = 146f, sideways = true).run {
            assertEquals(listOf(68f + CardOutline.POINTER, 40f), listOf(left, top))
            assertEquals("it grows out of the tip", listOf(68f, 74f), listOf(left + pivotX, top + pivotY))
            assertEquals(CardSide.Left, pointsFrom)
        }
        asks(332f, 400f, 384f, 444f, sideways = true).run {
            assertEquals(332f - CardOutline.POINTER, left + width, 0.01f)
            assertEquals("the middles are the same", 422f, top + height / 2, 0.01f)
            assertEquals(CardSide.Right, pointsFrom)
        }
    }

    @Test fun aRowAndAButtonInTheMiddleHaveNoSideForIt() {
        assertEquals(CardSide.Bottom, asks(40f, 380f, 360f, 410f, sideways = true).pointsFrom)
        assertEquals(CardSide.Bottom, asks(180f, 380f, 220f, 410f, sideways = true).pointsFrom)
        assertEquals("a row in a wide window", CardSide.Bottom, asks(40f, 380f, 360f, 410f, sideways = true, window = 1000f).pointsFrom)
    }

    @Test fun aHighQuestionAndAButtonBehindABarHaveNoSideEither() {
        assertEquals(CardSide.Bottom, asks(332f, 400f, 384f, 444f, high = 600f, sideways = true).pointsFrom)
        assertEquals(CardSide.Top, asks(16f, 20f, 68f, 44f, sideways = true).pointsFrom)
    }

    @Test fun aMenuPointsAtNothing() = assertNull(over(180f, 500f, 220f, 540f).pointsFrom)

    /** At the side of a card in a grid that is turned to the window's own. */
    @Test fun itEndsWhereItsCardDoes() {
        fun left(flush: CardSide?) = MenuPlacement().apply { place(20f, 149f, 398f, 564f, 224f, 239f, 0f, 32f, 756f, 1138f, 1f, apart = 20f, edge = 20f, flush = flush) }.left
        assertEquals(20f, left(CardSide.Left), 0f)
        assertEquals(398f - 224, left(CardSide.Right), 0f)
        assertEquals((20f + 398 - 224) / 2, left(null), 0f)
    }

    /** One with more rows than there is room for under its card. */
    @Test fun itEndsAsFarFromTheWindowsEndAsItIsTold() {
        fun bottom(edge: Float) = MenuPlacement().apply { place(68f, 78f, 334f, 400f, 250f, 500f, 0f, 62f, 402f, 840f, 1f, apart = 0f, edge = edge) }.run { top + height }
        assertEquals(824f, bottom(16f), 0f)
        assertEquals(820f, bottom(20f), 0f)
    }

    /** At the right of a held card: their tops are one line, as long as the window holds all of it. */
    @Test fun besideAHeldCardItBeginsAtItsTop() {
        fun aside(top: Float, high: Float) = MenuPlacement().apply { placeAside(562f, top, 250f, high, 16f, 365f, 1f) }
        aside(51f, 227f).run { assertEquals(listOf(562f, 51f, 250f, 227f), listOf(left, this.top, width, height)) }
        assertEquals("it goes up", 365f - 340, aside(51f, 340f).top, 0f)
        aside(51f, 600f).run { assertEquals("it scrolls", 16f to 349f, this.top to height) }
    }

    /** A card that leaves no room over or under it: the question is whole, and points into what is seen of the card. */
    @Test fun aQuestionWithoutRoomBesideItsCardPointsIntoIt() {
        fun asks(bottom: Float, x: Float = 382f) = MenuPlacement().apply {
            place(189.5f, 19f, 684.5f, bottom, 240f, 80f, 62f, 0f, 812f, 381f, 1f, asks = true, sideways = true, insideX = x, insideY = 179.5f)
        }
        asks(312f).run {
            assertEquals(80f, height, 0f)
            assertEquals(CardSide.Bottom, pointsFrom)
            assertEquals("its tip", 382f to 179.5f, left + pivotX to top + pivotY)
            assertTrue("it lies over the card", top + height < 179.5f)
        }
        asks(250f).run {
            assertEquals("with room it stands under it", CardSide.Top, pointsFrom)
            assertEquals(250f, top + pivotY, 0.01f)
        }
        asks(312f, x = Float.NaN).run { assertTrue("nothing to point into", height < 80 || pointsFrom == null) }
    }

    /** Without room on either side of that point all of it still shows, and then it points at nothing. */
    @Test fun aQuestionIsNeverCutWhereTheWindowHoldsIt() = MenuPlacement().run {
        place(100f, 10f, 500f, 250f, 240f, 140f, 0f, 0f, 600f, 260f, 1f, asks = true, sideways = true, insideX = 300f, insideY = 130f)
        assertEquals(140f, height, 0f)
        assertNull(pointsFrom)
        assertEquals("in the middle", 130f, top + height / 2, 0.01f)
    }

    /** A window that leaves nothing between its edges. */
    @Test fun aWindowWithoutRoomLeavesNoMenu() {
        for (side in listOf(0f, 1f, 15f, 31f)) MenuPlacement().run {
            place(0f, 0f, side, side, 250f, 200f, 0f, 0f, side, side, 1f, apart = 16f, edge = 16f)
            assertEquals("$side", 0f to 0f, width to height)
        }
    }
}
