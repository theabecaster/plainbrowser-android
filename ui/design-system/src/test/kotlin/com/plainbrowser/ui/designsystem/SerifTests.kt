package com.plainbrowser.ui.designsystem

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SerifTests {
    @Test fun `text takes the drawing that is as wide as the iPhone's`() =
        assertEquals(listOf(8, 8, 12, 15, 16, 16), listOf(6f, 11f, 17f, 22f, 28f, 90f).map(Serif::drawing))

    /** Both licences ask for it. */
    @Test fun `the licences go along`() {
        assertTrue("SIL OPEN FONT LICENSE" in File("src/main/assets/licenses/source-serif.txt").readText())
        assertTrue("Apache License" in File("src/main/assets/licenses/material-symbols.txt").readText())
    }

    /** Adobe keeps "Source" for its own files. The font's names are UTF-16. */
    @Test fun `the cut font has a name of its own`() {
        val font = File("src/main/res/font/plain_serif.ttf").readBytes().toString(Charsets.ISO_8859_1)
        fun utf16(text: String) = text.map { "\u0000$it" }.joinToString("")
        assertTrue(utf16("Plain Serif") in font)
        assertTrue(utf16("Source Serif") !in font && "SourceSerif" !in font)
    }
}
