package com.plainbrowser.core.browsercore

import java.lang.Double.longBitsToDouble
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** What an import takes over, against the answers of the pinned iPhone code. */
class ImportRulesTests {
    private val vector = contractFile("storage", "import.json")
    private val now = Instant.fromEpochSeconds(1_790_000_000)

    private fun micros(date: Instant?): String? = date?.let { (it.epochSeconds * 1_000_000 + it.nanosecondsOfSecond / 1_000).toString() }

    @Test fun addressesAndTitles() {
        compareContract(vector.list("addresses"), "page") { ImportRules.page(it.getValue("text") as String) }
        compareContract(vector.list("titles"), "title") { ImportRules.title(it.getValue("text") as String) }
        compareContract(vector.list("favorite_keys"), "key") { ImportRules.favoriteKey(it.getValue("address") as String) }
        assertNull(ImportRules.title(null))
        assertEquals("<b> &amp; a", ImportRules.plainTitle(" <b>\n&amp; a"))
        assertNull(ImportRules.plainTitle("\u00A0 \n"))
    }

    @Test fun datesInSecondsAndSmallerUnits() {
        compareContract(vector.list("seconds"), "date") { case ->
            val bits = fields(case.getValue("value")).getValue("bits").toString()
            micros(ImportRules.seconds(longBitsToDouble(java.lang.Long.parseUnsignedLong(bits.removePrefix("0x"), 16)), now))
        }
        assertEquals("1700000000123456", micros(ImportRules.microseconds(1_700_000_000_123_456.0, now)))
    }

    /** A made title of many megabytes takes one pass. */
    @Test fun aLongTitleOfBrokenTagsAndEntities() {
        for (piece in listOf("<", "&", "<b", "&amp", "&#39", "<>")) {
            assertEquals(if (piece == "<>") null else 1000, ImportRules.title(piece.repeat(1_000_000))?.length)
        }
    }
}
