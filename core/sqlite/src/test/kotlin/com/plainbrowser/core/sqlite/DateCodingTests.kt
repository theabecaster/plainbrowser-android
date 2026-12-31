package com.plainbrowser.core.sqlite

import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * iOS's `DateCodingTests`. An `Instant` holds a millisecond exactly, where Swift's `Date` holds the nearest double: so the tests
 * of single bits are about milliseconds here, and what `values.json` recorded is compared to the millisecond (ValueGoldenTests).
 */
class DateCodingTests {
    private fun written(instant: Instant) = (DatabaseValue.of(instant) as DatabaseValue.Text).value

    private fun parse(text: String): Instant? = DatabaseType.instant.fromValue(DatabaseValue.Text(text))

    private fun date(text: String) = Instant.parse(text)

    private fun seconds(value: Double) = DateCoding.fromSeconds(value)

    @Test
    fun writesUTCMillisecondsRounded() {
        assertEquals("1970-01-01 00:00:01.002", written(seconds(1.0015)))
        assertEquals("1970-01-01 00:00:02.000", written(seconds(1.9996)))
        assertEquals("1969-12-31 23:59:59.000", written(seconds(-1.0005)))
        assertEquals("2024-03-09 13:05:07.042", written(date("2024-03-09T13:05:07.042Z")))
    }

    @Test
    fun aDateReadWrittenAndReadAgainIsTheSame() {
        val read = parse("1970-01-01 00:00:01.002")!!
        assertEquals(Instant.fromEpochMilliseconds(1002), read)
        assertEquals(read, parse(written(read)))
    }

    @Test
    fun acceptedFormats() {
        assertEquals(date("2024-01-02T00:00:00Z"), parse("2024-01-02"))
        assertEquals(date("2024-01-02T03:04:00Z"), parse("2024-01-02 03:04"))
        assertEquals(date("2024-01-02T03:04:05Z"), parse("2024-01-02T03:04:05"))
        assertEquals(date("2024-01-02T03:04:05.100Z"), parse("2024-01-02 03:04:05.1"))
        assertEquals(date("2024-01-02T03:04:05.120Z"), parse("2024-01-02 03:04:05.12"))
        assertEquals(date("2024-01-02T03:04:05.123Z"), parse("2024-01-02 03:04:05.123"))
    }

    @Test
    fun fractionDigitsAfterTheThirdAreTruncated() =
        assertEquals(date("2024-01-02T03:04:05.123Z"), parse("2024-01-02 03:04:05.123999"))

    @Test
    fun zonesOnlyAfterATime() {
        assertEquals(date("2024-01-02T03:04:00Z"), parse("2024-01-02 03:04Z"))
        assertEquals(date("2024-01-02T02:04:05Z"), parse("2024-01-02 03:04:05+01:00"))
        assertEquals(date("2024-01-02T05:34:05.500Z"), parse("2024-01-02 03:04:05.5-02:30"))
        assertNull(parse("2024-01-02Z"))
        assertNull(parse("2024-01-02 03:04:05+0100"))
    }

    @Test
    fun rejectsTimeOnlyAndGarbage() =
        listOf("12:00", "12:00:01.5", "2024-1-02", "tomorrow", "", "2024-01-02 03:04:05.", "2024-01-02 ", "٢٠٢٤-٠١-٠٢")
            .forEach { assertNull(parse(it), it) }

    @Test
    fun numbersAreSecondsSince1970() {
        assertEquals(date("1970-01-02T00:00:00Z"), DatabaseType.instant.fromValue(DatabaseValue.Integer(86_400)))
        assertEquals(date("1970-01-01T00:00:01.500Z"), DatabaseType.instant.fromValue(DatabaseValue.Real(1.5)))
        assertEquals(date("2024-01-02T00:00:00Z"), DatabaseType.instant.fromValue(DatabaseValue.Blob("2024-01-02".encodeToByteArray())))
    }

    /** A number beyond every `Instant` is the last one. iOS keeps such a number; no date of Plain's is one. */
    @Test
    fun numbersOutOfRangeAreTheEnds() {
        assertEquals(Instant.fromEpochSeconds(Long.MAX_VALUE), seconds(1e308))
        assertEquals(Instant.fromEpochSeconds(Long.MAX_VALUE), seconds(Double.POSITIVE_INFINITY))
        assertEquals(Instant.fromEpochSeconds(Long.MIN_VALUE), seconds(Double.NEGATIVE_INFINITY))
    }

    @Test
    fun aCursorAndACopyReadTheSame() = withDatabase(WriterKind.MEMORY) { database ->
        val samples = listOf("2024-01-02", "2024-01-02 03:04:05.678", "1999-12-31T23:59:59.999", "2024-01-02 03:04:05+01:00")
        database.writer.read { db ->
            for (text in samples) {
                val both = db.fetchOne("SELECT ?", arguments(text)) { row ->
                    row.decode(DatabaseType.instant, 0) to row.copy().decode(DatabaseType.instant, 0)
                }!!
                assertEquals(both.first, both.second, text)
                assertEquals(parse(text), both.first)
            }
            assertThrows<DatabaseException> {
                db.fetchOne("SELECT CAST('2024-01-02' AS BLOB)") { it.decode(DatabaseType.instant, 0) }
            }
            assertEquals(date("1970-01-01T00:01:00Z"), db.fetchOne("SELECT 60") { it.decode(DatabaseType.instant, 0) })
        }
    }

    @Test
    fun sampledMillisecondsRoundTrip() {
        var instant = date("1970-01-01T00:00:00.123Z")
        while (instant < date("2100-01-01T00:00:00Z")) {
            assertEquals(instant, parse(written(instant)))
            instant += 7_919_993_700.milliseconds
        }
    }

    /** A valid date followed by a NUL is not a date, however it is stored and read. */
    @Test
    fun aValidDatePrefixFollowedByNULIsNotADate() = withDatabase(WriterKind.MEMORY, "CREATE TABLE p (v)") { database ->
        assertNull(parse("2024-01-02\u0000junk"))
        assertNull(parse("2024-01-02 03:04:05\u0000"))
        val literals = listOf(
            "'2024-01-02' || char(0) || 'junk'", "CAST('2024-01-02' || char(0) || 'junk' AS BLOB)", "'2024-01-02 03:04:05' || char(0)",
        )
        for (literal in literals) database.writer.write { db ->
            db.execute("DELETE FROM p; INSERT INTO p VALUES ($literal)")
            assertThrows<DatabaseException>(literal) { db.fetchOne("SELECT v FROM p") { it.decode(DatabaseType.instant, 0) } }
            assertThrows<DatabaseException>(literal) { db.fetchOne("SELECT v FROM p") { it.copy().decode(DatabaseType.instant, 0) } }
        }
    }

    /** iOS compares its fast arithmetic with its calendar; here the texts of iOS's samples stand for its calendar. */
    @Test
    fun theEndsOfTheYearsReadAndWriteAsOnIOS() {
        val samples = listOf(
            "0001-01-04 00:00:00.000" to -62_135_510_400.0,
            "1582-10-15 00:00:00.000" to -12_219_292_800.0,
            "1582-10-04 23:59:59.000" to -12_219_292_801.0,
            "1583-01-01 00:00:00.000" to -12_212_553_600.0,
            "1969-12-31 23:59:59.999" to -0.001,
            "1970-01-01 00:00:00.000" to -0.0001,
            "1970-01-01 00:00:02.000" to 1.9999,
            "2000-02-29 12:34:56.789" to 951_827_696.789,
            "9999-12-31 23:59:59.999" to 253_402_300_799.999,
        )
        for ((text, seconds) in samples) {
            assertEquals(text, written(seconds(seconds)))
            assertEquals(text, written(parse(text)!!))
        }
        assertEquals("10000-01-01 00:00:00.000", written(seconds(253_402_300_799.9996)))
        // Parts out of their range go over into the next, as in iOS's calendar.
        assertEquals("2024-03-01 00:00:00.000", written(parse("2024-02-30")!!))
        assertEquals("2025-01-01 00:00:00.000", written(parse("2024-13-01")!!))
        assertEquals("2024-01-03 01:00:00.000", written(parse("2024-01-02 25:00")!!))
        assertNotNull(parse("0000-01-01"))
    }

    @Test
    fun halfMillisecondsRoundUp() {
        val half = Instant.fromEpochSeconds(1_797_271_236, 500_500_000)
        assertEquals("2026-12-14 18:00:36.500", written(half - 1.nanoseconds))
        assertEquals("2026-12-14 18:00:36.501", written(half))
    }

    /** The phone's language changes neither the digits nor the calendar. */
    @Test
    fun aDateIsWrittenAlikeInEveryLanguage() {
        val before = Locale.getDefault()
        try {
            for (tag in listOf("ar-EG-u-nu-arab", "th-TH-u-ca-buddhist", "ja-JP-u-ca-japanese")) {
                Locale.setDefault(Locale.forLanguageTag(tag))
                assertEquals("2024-03-09 13:05:07.042", written(date("2024-03-09T13:05:07.042Z")), tag)
                assertEquals("1500-03-09 00:00:00.000", written(parse("1500-03-09")!!), tag)
            }
        } finally {
            Locale.setDefault(before)
        }
    }
}
