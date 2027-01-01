package com.plainbrowser.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadableWidthTests {
    /** Measured on the iPhone in a view 4000 wide: the words' size, and how wide their line may get. */
    @Test fun itGrowsWithTheTextAsOnTheIPhone() {
        val measured = mapOf(14f to 752f, 17f to 896f, 19f to 1000f, 23f to 1200f, 28f to 1472f, 33f to 1728f, 53f to 2752f)
        for ((text, width) in measured) assertEquals("at $text", width, readableWidth(text), 12f)
        assertEquals("the usual size", 896f, readableWidth(17f), 0f)
    }
}
