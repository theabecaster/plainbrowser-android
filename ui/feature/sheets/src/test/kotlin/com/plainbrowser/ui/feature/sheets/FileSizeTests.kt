package com.plainbrowser.ui.feature.sheets

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class FileSizeTests {
    private fun text(bytes: Long, locale: Locale = Locale.US) = FileSize.text(bytes, locale) { "$it bytes" }

    /** As recorded from the iPhone's formatter. */
    @Test fun aSizeIsWrittenShort() {
        val recorded = listOf(
            34L to "34 bytes", 999L to "999 bytes", 1000L to "1 KB", 1499L to "1 KB", 1500L to "2 KB", 2500L to "3 KB", 12_345L to "12 KB", 812_000L to "812 KB", 999_499L to "999 KB", 999_500L to "1 MB",
            1_049_999L to "1 MB", 1_050_000L to "1.1 MB", 1_150_000L to "1.2 MB", 2_400_000L to "2.4 MB", 3_000_000L to "3 MB", 10_000_000L to "10 MB", 99_950_000L to "100 MB", 123_456_789L to "123.5 MB",
            999_949_999L to "999.9 MB", 999_950_000L to "1 GB", 1_245_000_000L to "1.25 GB", 1_254_999_999L to "1.25 GB", 1_255_000_000L to "1.26 GB", 2_400_000_000L to "2.4 GB",
            999_994_999_999L to "999.99 GB", 1_000_000_000_000L to "1 TB",
        )
        assertEquals(recorded, recorded.map { (bytes, _) -> bytes to text(bytes) })
    }

    @Test fun aNumberIsWrittenAsInItsLanguage() = assertEquals("2,4 MB", text(2_400_000, Locale.forLanguageTag("es-ES")))

    @Test fun theLargestHasAnEnd() = assertEquals("9.22 EB", text(Long.MAX_VALUE))
}
