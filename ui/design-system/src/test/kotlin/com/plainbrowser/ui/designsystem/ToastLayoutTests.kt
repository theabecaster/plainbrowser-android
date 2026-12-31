package com.plainbrowser.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The paper round its words (Toast.swift, `layoutPaper`), in dp. */
class ToastLayoutTests {
    private fun plan(
        text: Pair<Float, Float>? = 100f to 18f, button: Pair<Float, Float>? = null, stacks: Boolean = false, isFromTheRight: Boolean = false, room: Float = 361f,
    ) = ToastLayout(density = 1f).apply {
        plan(room, hasText = text != null, textWidth = text?.first ?: 0f, buttonWidth = button?.first ?: 0f, buttonHeight = button?.second ?: 0f, hasButton = button != null, stacks = stacks)
        place(text?.first ?: 0f, text?.second ?: 0f, isFromTheRight)
    }

    @Test fun wordsAloneStandInTheMiddle() = plan().run {
        assertEquals(132f, width, 0f)
        assertEquals("the least it is high", 44f, height, 0f)
        assertEquals(16f, textLeft, 0f)
        assertEquals(329f, textRoom, 0f)
        assertEquals(22f, corner, 0f)
        assertTrue(isCentered)
    }

    @Test fun manyLinesMakeItHigherWithTheSameCorners() = plan(text = 300f to 90f).run {
        assertEquals(106f, height, 0f)
        assertEquals("no pill any more", 26f, corner, 0f)
    }

    @Test fun theButtonStandsBesideTheWords() = plan(button = 64f to 20f).run {
        assertEquals(16f + 100f + 8f + 64f, width, 0f)
        assertEquals(16f, textLeft, 0f)
        assertEquals(width - 4f - 64f, buttonLeft, 0f)
        assertEquals(361f - 16f - 72f, textRoom, 0f)
        assertEquals(64f, buttonWidth, 0f)
        assertTrue(!isCentered)
    }

    @Test fun fromTheRightItIsTheMirrorOfThat() = plan(button = 64f to 20f, isFromTheRight = true).run {
        assertEquals(4f, buttonLeft, 0f)
        assertEquals(width - 16f - 100f, textLeft, 0f)
    }

    @Test fun atTheLargestSizesTheButtonStandsUnderTheWords() = plan(button = 200f to 30f, stacks = true).run {
        assertEquals("as wide as the button", 200f, width, 0f)
        assertEquals(44f + 44f - 8f, height, 0f)
        assertEquals(44f, textHeight, 0f)
        assertEquals(36f, buttonTop, 0f)
        assertEquals(200f, buttonWidth, 0f)
        assertEquals(50f, textLeft, 0f)
        assertTrue(isCentered)
    }

    @Test fun aButtonAloneIsTheWholePaper() = plan(text = null, button = 120f to 20f).run {
        assertEquals(120f, width, 0f)
        assertEquals(44f, height, 0f)
        assertEquals(0f, buttonLeft, 0f)
    }

    @Test fun aButtonNeverPassesTheRoom() = plan(text = null, button = 900f to 20f).run { assertEquals(361f, width, 0f) }

    @Test fun thereIsAlwaysRoomForALetter() = assertTrue(plan(room = 20f, button = 64f to 20f).textRoom >= 1f)

    @Test fun itsWidthHasMarginsAndALimit() {
        assertEquals(402f - 32f, ToastLayout.room(402f, density = 1f), 0f)
        assertEquals(420f, ToastLayout.room(1000f, density = 1f), 0f)
        assertEquals(840f, ToastLayout.room(2000f, density = 2f), 0f)
        assertEquals(0f, ToastLayout.room(10f, density = 1f), 0f)
    }

    /** A finger is offered 48 where 44 are drawn, and only on the button's side of the paper. */
    @Test fun theButtonReachesPastThePaper() = plan(button = 64f to 20f).run {
        assertEquals(2f, reach, 0f)
        assertEquals("a higher one needs none", 0f, plan(text = 300f to 90f, button = 64f to 20f).reach, 0f)
        assertEquals(0f, reachAcross, 0f)
    }

    /** The frameless lesson's Close is a glyph alone. The paper is drawn as before. */
    @Test fun aNarrowButtonReachesToTheSidesToo() = plan(button = 37f to 20f).run {
        assertEquals(37f, buttonWidth, 0f)
        assertEquals(5.5f, reachAcross, 0f)
        assertEquals(16f + 100f + 8f + 37f, width, 0f)
    }

    /** The glyph stands beside its words, not at the capsule's edge: what the button is wider lies on both sides of the two. */
    @Test fun aWiderButtonKeepsItsGlyphBesideItsWords() {
        assertEquals("under longer words", (232f - 64f) / 2, plan(text = 200f to 30f, button = 64f to 30f, stacks = true).aside, 0f)
        assertEquals("as wide as the capsule", 0f, plan(text = 100f to 30f, button = 200f to 30f, stacks = true).aside, 0f)
        assertEquals("beside the words", 0f, plan(button = 64f to 20f).aside, 0f)
        assertEquals("wider for a finger", 5.5f, plan(button = 37f to 20f).aside, 0f)
    }

    /** A button as wide as the paper left the words a letter a line, in a capsule higher than the screen. */
    @Test fun wordsThatGetNoRoomBesideTheirButtonStandOverIt() {
        plan(text = 150f to 18f, button = 361f to 40f).run {
            assertEquals(329f, textRoom, 0f)
            assertEquals(44f + 44f - 8f, height, 0f)
            assertTrue(isCentered)
        }
        assertTrue("too little for a sentence", plan(text = 300f to 18f, button = 260f to 20f).isCentered)
        assertTrue("enough for one", !plan(text = 300f to 18f, button = 240f to 20f).isCentered)
        assertTrue("a short word fits in less", !plan(text = 40f to 18f, button = 290f to 20f).isCentered)
    }

    @Test fun aGlyphsBoxIsEmptyAtItsSides() = assertEquals(listOf(4, 14), listOf(24, 86).map(ToastLayout::bearing))

    @Test fun aLongerSentenceGivesWayToItsShorterForm() {
        assertEquals(false, ToastLayout.isTooLong(height = 36f, line = 18f))
        assertEquals(true, ToastLayout.isTooLong(height = 54f, line = 18f))
    }

    /** iOS's accessibility sizes begin at 25 for 15; its largest usual one is 21. */
    @Test fun theLargestSizesBeginPastTheUsualOnes() {
        assertEquals(false, isLargestText(textPixels = 15f * 2, density = 2f))
        assertEquals(false, isLargestText(textPixels = 21f * 2, density = 2f))
        assertEquals("Android's step of one and a half is still a usual one", false, isLargestText(textPixels = 22.5f * 2, density = 2f))
        assertEquals("the first of them counts", true, isLargestText(textPixels = 25f * 2, density = 2f))
    }

    @Test fun aSwipeGoesDownFurtherThanAcross() {
        assertEquals(true, ToastSwipe.isAway(across = 5f, down = 30f, density = 1f))
        assertEquals(false, ToastSwipe.isAway(across = 5f, down = 20f, density = 1f))
        assertEquals(false, ToastSwipe.isAway(across = 40f, down = 30f, density = 1f))
        assertEquals(false, ToastSwipe.isAway(across = 0f, down = -60f, density = 1f))
        assertEquals(false, ToastSwipe.isAway(across = 5f, down = 30f, density = 2f))
    }
}
