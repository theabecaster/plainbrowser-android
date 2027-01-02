package com.plainbrowser.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlyphSizeTests {
    /**
     * Text of 17 and 13 sp in pixels of a phone with one pixel to a dp, by Android's own tables: at 200 percent it makes 14 sp 26, 18 sp 30 and 12 sp 24.
     * The boxes by hand, 24/17 of the text. A box that was scaled itself would be 36 at 200 percent, not 41.
     */
    @Test fun `the text grows first, and the box is taken of it`() {
        for ((body, row, header) in listOf(Triple(17f, 24, 31), Triple(20.9f, 30, 38), Triple(29f, 41, 52))) {
            assertEquals("a row's glyph beside $body", row, GlyphSize.Row.box(body))
            assertEquals("a header's glyph beside $body", header, GlyphSize.Header.box(body))
        }
        for ((footnote, status, disclosure) in listOf(Triple(13f, 15, 18), Triple(25f, 28, 35))) {
            assertEquals(status, GlyphSize.Status.box(footnote))
            assertEquals(disclosure, GlyphSize.Disclosure.box(footnote))
        }
    }

    /** The phone bar's glyphs keep one size beside text of any size. On the iPhone only the system's upright bar lets Messages grow. */
    @Test fun `a bar's glyphs do not grow`() {
        for (size in listOf(GlyphSize.Bar, GlyphSize.PageButton)) assertFalse(size.growsWithText)
        assertEquals("others follow", 29f, GlyphSize.Row.held(29f))
        assertEquals("beside the address it ends where the text does", listOf(17f, 19f, 23f), listOf(14.5f, 18.7f, 29f).map(GlyphSize.PillControl::held))
        assertEquals("Back follows the header's words both ways, and ends where they do", listOf(14f, 17f, 27f, 28f), listOf(14.45f, 17f, 26.8f, 29f).map(GlyphSize.SheetBack::held))
        assertEquals("Page Appearance is a little smaller than Reload", listOf(15f, 17f, 21f), listOf(12.8f, 16.5f, 29f).map(GlyphSize.PillPage::held))
        assertEquals("the page sheet's, and its glasses and Translate, which are wider than their box", listOf(38, 29, 33, 42), listOf(GlyphSize.Tile, GlyphSize.SheetButton, GlyphSize.SheetButtonWide, GlyphSize.TileWide).map { it.box(it.textSize) })
        assertEquals("a file's is not the page sheet's large one, and grows", 31 to true, GlyphSize.File.box(GlyphSize.File.textSize) to GlyphSize.File.growsWithText)
        assertTrue("it leaves the disc room", GlyphSize.Bar.box(17f) * ToggleCircle.bubbles(17f) < Metrics.controlSize * 0.65f)
    }

    /** On a plate a glyph is 45% of the plate, in whole points, and no text setting changes it. */
    @Test fun `each place has its text size`() {
        assertEquals(listOf(17f, 17f, 13f, 13f, 28f, 16f), listOf(GlyphSize.Row, GlyphSize.Header, GlyphSize.Status, GlyphSize.Disclosure, GlyphSize.Empty, GlyphSize.plate(36f)).map { it.textSize })
        for (size in listOf(GlyphSize.Row, GlyphSize.Header, GlyphSize.Status, GlyphSize.inline(TextStyle.Footnote))) assertTrue(size.growsWithText)
        for (size in listOf(GlyphSize.plate(36f), GlyphSize.Swiped)) assertFalse(size.growsWithText)
        assertEquals(listOf(true, true, true, false, false, false), listOf(GlyphSize.Header, GlyphSize.Disclosure, GlyphSize.inline(TextStyle.Headline), GlyphSize.inline(TextStyle.Body), GlyphSize.Row, GlyphSize.Status).map { it.isSemibold })
    }
}
