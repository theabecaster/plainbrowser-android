package com.plainbrowser.ui.designsystem

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One symbol for each meaning, as the iPhone's `GlyphTests` ask it, of our drawings too. */
class GlyphTests {
    private class Row(line: String) {
        private val cells = line.split('\t')
        val name = cells[0]
        val symbol = cells[1]
        val ours = cells[2]
        val hasSemibold = cells[3] == "yes"
        val mirrors = cells[4] == "yes"
        val hasFinerLines = cells[7] != "-"
    }

    private val rows = File("../../scripts/glyphs.tsv").readLines().filter { it.isNotEmpty() && !it.startsWith("#") }.map(::Row)
    private fun file(name: String, weight: String = "") =
        File("src/main/res/drawable/glyph_${name.replace(Regex("[A-Z]")) { "_" + it.value.lowercase() }}$weight.xml")

    @Test fun `the glyphs are the table's, which is the iPhone's set`() {
        assertEquals(rows.map { it.name.replaceFirstChar(Char::uppercase) to it.symbol }, Glyph.entries.map { it.name to it.symbol })
        assertEquals(132, rows.size)
    }

    @Test fun `each symbol and each drawing has one meaning`() {
        assertEquals(Glyph.entries.size, Glyph.entries.map { it.symbol }.toSet().size)
        val drawings = rows.groupBy { file(it.name).readText().run { substring(indexOfAny(listOf("<clip-path", "<path"))) } }.values.filter { it.size > 1 }
        assertEquals("the same drawing twice", emptyList<Any>(), drawings.map { same -> same.map { it.name } })
    }

    @Test fun `the closed eye means private and nothing else`() {
        assertEquals(setOf(Glyph.PrivateBrowsing, Glyph.PrivateMark, Glyph.LeavePrivate), Glyph.entries.filter { it.symbol.startsWith("plain.") }.toSet())
        assertEquals(setOf("privateBrowsing", "privateMark", "leavePrivate"), rows.filter { it.ours.startsWith("plain") }.map { it.name }.toSet())
        assertFalse(Glyph.entries.any { it.symbol.startsWith("hand.raised") })
        assertEquals("nosign", Glyph.Block.symbol)
    }

    @Test fun `a state is filled and its action is not`() {
        for ((action, state) in listOf(Glyph.Mute to Glyph.Muted, Glyph.Microphone to Glyph.Dictating, Glyph.Pin to Glyph.Pinned, Glyph.PrivateBrowsing to Glyph.PrivateMark)) {
            assertFalse(action.symbol.endsWith(".fill"))
            assertTrue(state.symbol.endsWith(".fill"))
            assertNotEquals(action.drawable(GlyphSize.Row), state.drawable(GlyphSize.Row))
        }
        for (state in listOf(Glyph.NotSent, Glyph.KeyChanged, Glyph.Verified, Glyph.Checked)) assertTrue(state.symbol.endsWith(".fill"))
    }

    /** Arrows that point along the line of reading turn round in Arabic and Hebrew. */
    @Test fun `what has a direction mirrors`() {
        for (row in rows) {
            assertEquals(row.name, row.mirrors, "android:autoMirrored=\"true\"" in file(row.name).readText())
            if (Regex("(^|\\.)(forward|backward)(\\.|$)").containsMatchIn(row.symbol) && !row.symbol.startsWith("arrow.uturn")) assertTrue(row.name, row.mirrors)
        }
    }

    @Test fun `the heavier drawing is used where one is asked for`() {
        for (row in rows) assertEquals(row.name, row.hasSemibold, file(row.name, "_semibold").exists())
        assertNotEquals(Glyph.PrivateBrowsing.drawable(GlyphSize.Row), Glyph.PrivateBrowsing.drawable(GlyphSize.Header))
        for (glyph in Glyph.entries) assertNotEquals(0, glyph.drawable(GlyphSize.Header))
    }

    /** A drawing that is only enlarged has lines that are too heavy. */
    @Test fun `the page sheet has the drawings with finer lines, and nothing else has them`() {
        assertTrue(rows.count { it.hasFinerLines } > 25)
        val others = listOf(GlyphSize.Row, GlyphSize.Header, GlyphSize.PageButton, GlyphSize.Status, GlyphSize.Empty, GlyphSize.CardSign, GlyphSize.PillControl)
        for ((row, glyph) in rows.zip(Glyph.entries)) {
            val finer = file(row.name, "_button")
            assertEquals(row.name, row.hasFinerLines, finer.exists())
            if (!row.hasFinerLines) continue
            val drawing = R.drawable::class.java.getField(finer.nameWithoutExtension).getInt(null)
            for (size in listOf(GlyphSize.Tile, GlyphSize.TileWide, GlyphSize.SheetButton, GlyphSize.SheetButtonWide)) assertEquals(row.name, drawing, glyph.drawable(size))
            for (size in others) assertNotEquals(row.name, drawing, glyph.drawable(size))
            assertEquals(row.name, row.mirrors, "android:autoMirrored=\"true\"" in finer.readText())
        }
    }

    /** The template's inner edge of the stem as a share of the mark's width, read by hand from the pinned plain.private.svg. A drawing that is only resized keeps the share. */
    @Test fun `Plain's own marks have a drawing for each scale`() {
        val scales = listOf(
            GlyphSize.Status to "_small", GlyphSize.Row to "", GlyphSize.Header to "_semibold_large", GlyphSize.Disclosure to "_semibold",
            GlyphSize.inline(TextStyle.Headline) to "_semibold_small",
        )
        val stems = listOf(26.107 / 82.203, 32.394 / 103.905, 44.072 / 132.347, 35.226 / 103.905, 28.507 / 82.203)
        for (glyph in listOf(Glyph.PrivateBrowsing, Glyph.PrivateMark, Glyph.LeavePrivate)) {
            assertEquals("${glyph.name}: a drawing for each", 5, scales.map { glyph.drawable(it.first) }.toSet().size)
            val large = R.drawable::class.java.getField(file(glyph.name.replaceFirstChar(Char::lowercase), "_large").nameWithoutExtension).getInt(null)
            assertEquals("${glyph.name}: the page sheet's is the large one", listOf(large, large), listOf(GlyphSize.Tile, GlyphSize.SheetButton).map(glyph::drawable))
            for ((scale, stem) in scales.zip(stems)) {
                val drawing = file(glyph.name.replaceFirstChar(Char::lowercase), scale.second)
                assertEquals("${glyph.name}: the drawing of its scale", R.drawable::class.java.getField(drawing.nameWithoutExtension).getInt(null), glyph.drawable(scale.first))
                val path = drawing.readText().substringAfter("pathData=\"")
                val across = Regex("[MLC]([-\\d.,]+)").findAll(path.substringBefore("Z")).flatMap { it.groupValues[1].split(",").chunked(2) }.map { it[0].toDouble() }.toList()
                val inner = Regex("L([-\\d.]+),").find(path)!!.groupValues[1].toDouble()
                assertEquals(drawing.name, stem, (inner - across.min()) / (across.max() - across.min()), 0.0005)
            }
        }
    }

    /** What Material draws in another way, or with another meaning. Apple's own may not be copied. */
    @Test fun `signs that Material draws in another way are our own drawings`() {
        val ours = rows.filter { it.ours.startsWith("own(") }
        for (name in listOf("copied", "checked", "pin", "pinned", "report", "notifications", "listen", "edit", "newMessage", "waiting", "reader", "files", "siteComments", "siteSettings", "desktopSite", "translate", "summarize", "sendInPlain", "verified", "copyLink", "favorites", "cookieBanners", "textSize", "previousTab", "nextTab", "closePane", "findOnPage", "share", "save", "frameless", "favorite", "favorited")) assertTrue(name, ours.any { it.name == name })
        for (row in rows) assertEquals(row.name, row in ours, "Plain's own drawing." in file(row.name).readText())
    }

    /** Without it Android lays everything out from left to right, in Arabic too. */
    @Test fun `the app turns round for a language that is read from the right`() =
        assertTrue("android:supportsRtl=\"true\"" in File("../../app/src/main/AndroidManifest.xml").readText())
}
