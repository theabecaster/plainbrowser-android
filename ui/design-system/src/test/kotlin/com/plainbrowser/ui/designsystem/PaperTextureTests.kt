package com.plainbrowser.ui.designsystem

import com.plainbrowser.ui.designsystem.PaperTexture.Sheet
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The paper tile is the iPhone's, pixel by pixel (contract/vectors/browser/paper-tile.json, written by the pinned Swift). */
class PaperTextureTests {
    private val contract = File("../../contract/vectors/browser/paper-tile.json").readText()

    /** Red, green, blue and 255, as the iPhone keeps them. */
    private fun bytes(sheet: Sheet) = PaperTexture.pixels(sheet).flatMap { listOf(it shr 16, it shr 8, it, 255) }.map { it.toByte() }.toByteArray()

    @Test fun `the three sheets are the iPhone's`() {
        for (sheet in Sheet.entries) {
            val theirs = contract.substringAfter("\"sheet\": \"${sheet.name.lowercase()}\"").substringBefore("\"sheet\":")
            val rows = Regex("\"([0-9a-f]{2048})\"").findAll(theirs).map { it.groupValues[1] }.toList()
            assertEquals(4, rows.size)
            val ours = bytes(sheet)
            // The rows before the hash: they say where it differs.
            for ((y, row) in rows.withIndex()) assertEquals("$sheet, row $y", row, ours.copyOfRange(y * 1024, (y + 1) * 1024).toHexString())
            assertEquals("$sheet", Regex("\"sha256\": \"(\\w+)\"").find(theirs)!!.groupValues[1], MessageDigest.getInstance("SHA-256").digest(ours).toHexString())
        }
    }

    /** The flat colour stands in until the tile is there, so nobody may see the change. */
    @Test fun `a sheet averages to the flat colour`() {
        for ((sheet, look) in listOf(Sheet.Day to Look.Day, Sheet.Night to Look.Night, Sheet.Coal to Look.Coal)) {
            assertEquals(sheet, Paper.sheet(look))
            val pixels = PaperTexture.pixels(sheet)
            for (shift in listOf(16, 8, 0)) assertEquals("$sheet", (Paper.flat(look) shr shift and 255).toDouble(), pixels.map { it shr shift and 255 }.average(), 0.6)
        }
    }

    @Test fun `higher contrast and private's light step are flat`() {
        for (dark in listOf(false, true)) for (private in listOf(false, true)) assertNull(Paper.sheet(Look(dark, private, isHighContrast = true)))
        assertNull(Paper.sheet(Look(isDark = false, isPrivate = true)))
    }
}
