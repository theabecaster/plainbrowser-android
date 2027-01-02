package com.plainbrowser.ui.feature.sheets

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

/** "34 bytes", "812 KB", "2.4 MB", "1.25 GB": a thousand of one is the next, the larger have more places, and no zero stands at the end. Android's own words give "2.40 MB" and "812 kB". */
internal object FileSize {
    private val UNITS = listOf("KB", "MB", "GB", "TB", "PB", "EB")

    /** @param inBytes the words for fewer than a thousand, by the language's rules of number */
    fun text(bytes: Long, locale: Locale, inBytes: (Long) -> String): String {
        if (bytes < 1000) return inBytes(bytes)
        for ((at, unit) in UNITS.withIndex()) {
            // What is rounded up to a thousand is one of the next.
            val value = BigDecimal.valueOf(bytes, 3 * (at + 1)).setScale(minOf(at, 2), RoundingMode.HALF_UP)
            if (value < THOUSAND || at == UNITS.lastIndex) return "${NumberFormat.getNumberInstance(locale).format(value)} $unit"
        }
        error("there is a last unit")
    }

    private val THOUSAND = BigDecimal(1000)
}
