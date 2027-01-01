package com.plainbrowser.ui.designsystem.compose

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.TextStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where a sheet's title stands between its buttons (SheetTitlePlaceTests.swift): 340 across, 12 from a button. */
class HeaderPlaceTests {
    private fun assertPlace(center: Int, room: Int, title: Int, leading: Int, trailing: Int) {
        val place = HeaderPlace.of(title, 340, leading, trailing, gap = 12)
        assertEquals("room", room, place.room)
        assertEquals("center", center, place.center)
    }

    @Test fun aShortTitleStandsInTheMiddleOfTheSheet() = assertPlace(center = 170, room = 340 - 56 - 82, title = 100, leading = 44, trailing = 70)
    @Test fun aLongerOneStillDoesWhereThereIsNoBack() = assertPlace(center = 170, room = 258, title = 176, leading = 0, trailing = 70)
    @Test fun itLeavesTheMiddleOnlyAsFarAsAButtonPushesIt() = assertPlace(center = 119 + 100, room = 221, title = 200, leading = 107, trailing = 0)
    @Test fun itGoesTheOtherWayFromDone() = assertPlace(center = 258 - 120, room = 258, title = 240, leading = 0, trailing = 70)
    @Test fun oneThatDoesNotFitFillsItsRoom() = assertPlace(center = 56 + 101, room = 202, title = 400, leading = 44, trailing = 70)
    @Test fun buttonsThatMeetLeaveNoRoom() = assertEquals(0, HeaderPlace.of(100, 340, 200, 200, gap = 12).room)

    /** The header's words are as large as a row's, up to 28: 26.8 at 180 %, and not the 29 of 200 %. */
    @Test fun theHeaderGrowsWithTheRowsUpToItsEnd() {
        fun words(density: Density) = with(density) { 17.sp.toDp().value }
        for (scale in listOf(0.85f, 1f, 1.3f, 1.8f)) Density(3f, scale).let { assertEquals("$scale", words(it), words(headerDensity(it, GlyphSize.HEADER_MOST)), 0f) }
        // Android's sizes come in steps of a hundredth of the scale: the last one that is not over the end.
        val end = headerDensity(Density(3f, 2f), GlyphSize.HEADER_MOST)
        assertTrue("${words(end)}", words(end) <= 28f)
        words(Density(3f, end.fontScale + 0.01f)).let { assertTrue("a step more: $it", it > 28f) }
        assertEquals("the pixels stay", 3f, headerDensity(Density(3f, 2f), GlyphSize.HEADER_MOST).density, 0f)
    }

    /** The share card's: as large as a row's up to 23, whatever Android makes of the scale behind that. */
    @Test fun aCardsHeaderEndsAtItsSize() {
        fun words(density: Density) = with(density) { 17.sp.toDp().value }
        for (scale in listOf(0.85f, 1f, 1.3f)) Density(3f, scale).let { assertEquals("$scale", words(it), words(headerDensity(it, most = 23f)), 0f) }
        val largest = headerDensity(Density(3f, 2f), most = 23f)
        assertEquals(23f, words(largest), 0.05f)
        assertEquals("the pixels stay", 3f, largest.density, 0f)
    }

    /** A swiped row's words end at 16.5 and the share card's buttons at 21, whatever size they begin with. */
    @Test fun otherWordsEndAtTheirSizeToo() {
        for ((sp, most) in listOf(TextStyle.Footnote.sp to WORD_MOST, TextStyle.Subheadline.sp to 21f)) {
            fun words(density: Density) = with(density) { sp.sp.toDp().value }
            for (scale in listOf(0.85f, 1f, 1.15f)) Density(3f, scale).let { assertEquals("$sp at $scale", words(it), words(headerDensity(it, most, sp)), 0f) }
            assertTrue("$sp grows further", words(Density(3f, 2f)) > most + 1)
            assertEquals("$sp", most, words(headerDensity(Density(3f, 2f), most, sp)), 0.15f)
        }
    }

    // The buttons themselves: they never lie over each other, and one that needs little leaves the rest to the other.
    @Test fun buttonsThatFitKeepTheirWidth() = assertEquals(107 to 70, HeaderPlace.sides(107, 70, 340, gap = 12))
    @Test fun aLongOneGetsWhatTheOtherLeaves() {
        assertEquals(258 to 70, HeaderPlace.sides(400, 70, 340, gap = 12))
        assertEquals(48 to 280, HeaderPlace.sides(48, 400, 340, gap = 12))
    }
    @Test fun twoLongOnesShare() = assertEquals(164 to 164, HeaderPlace.sides(300, 400, 340, gap = 12))
    @Test fun oneAloneHasTheWholeWidth() = assertEquals(340 to 0, HeaderPlace.sides(400, 0, 340, gap = 12))
}
