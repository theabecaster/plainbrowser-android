package com.plainbrowser.ui.feature.sheets

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.pageSheetChipScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The words of a row of the page sheet: whole where they fit, smaller together where one would be cut, never under the least size. */
class WordScaleTests {
    @Test fun wordsThatFitKeepTheirSize() {
        for (room in listOf(100, 101, 400)) assertEquals(1f, wordScale(100, room), 0f)
    }

    @Test fun aWordALittleTooWideIsALittleSmallerThanItsRoom() {
        for (room in listOf(99, 95, 90)) {
            val wide = 100 * wordScale(100, room)
            assertTrue("$wide in $room", wide < room && wide > room - 2)
        }
    }

    @Test fun itNeverGoesUnderTheLeastSize() {
        for (room in listOf(80, 10, 0)) assertEquals(FixedChoices.pageSheetChipScale, wordScale(100, room), 0f)
    }
}
