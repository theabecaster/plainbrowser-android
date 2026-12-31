package com.plainbrowser.bench.sqlite

import java.util.Locale
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StoredDateTests {
    /** Arabic as Egypt writes it has digits of its own. The stored text must not. */
    @Test
    fun aStoredDateIsTheSameInEveryLanguage() {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("ar-EG-u-nu-arab"))
        try {
            assertEquals("2026-12-27 07:06:40.125", StoredDate.text(1_798_355_200.125))
            assertEquals(1_798_355_200.125, StoredDate.parse(StoredDate.text(1_798_355_200.125)))
        } finally {
            Locale.setDefault(before)
        }
    }
}
