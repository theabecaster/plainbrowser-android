// Portions of this file are adapted from GRDB.swift 7.12 (`GRDB/Core/Support/Foundation/Date.swift`, `SQLiteDateParser.swift` and
// `DatabaseDateComponents.swift`) by way of Plain for iOS, under the MIT license. The full notice is in StatementArguments.kt.

package com.plainbrowser.core.sqlite

import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Instant

/**
 * Dates as iOS stores them: the text `yyyy-MM-dd HH:mm:ss.SSS` in UTC, rounded to the millisecond. A date that was read and
 * is written again gives the same text.
 */
internal object DateCoding {
    /** The years that one calendar covers. Before them, dates are Julian on iOS, and after them years have five digits. */
    private val years = 1583..9999
    private val milliseconds = -12_212_553_600_000..253_402_300_799_999
    private const val HOUR = 3600

    fun text(instant: Instant): String {
        val rounded = (instant + 500.microseconds).toEpochMilliseconds()
        if (rounded !in milliseconds) return calendarText(rounded)
        val date = LocalDateTime.ofEpochSecond(rounded.floorDiv(1000L), rounded.mod(1000) * 1_000_000, ZoneOffset.UTC)
        return text(date.year, date.monthValue, date.dayOfMonth, date.hour, date.minute, date.second, rounded.mod(1000))
    }

    private fun calendarText(milliseconds: Long): String = calendar().run {
        timeInMillis = milliseconds
        text(
            get(Calendar.YEAR), get(Calendar.MONTH) + 1, get(Calendar.DAY_OF_MONTH),
            get(Calendar.HOUR_OF_DAY), get(Calendar.MINUTE), get(Calendar.SECOND), get(Calendar.MILLISECOND),
        )
    }

    private fun text(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int, millisecond: Int) = buildString(23) {
        fun part(value: Int, digits: Int, before: Char?) {
            before?.let(::append)
            append(value.toString().padStart(digits, '0'))
        }
        part(year, 4, null)
        part(month, 2, '-')
        part(day, 2, '-')
        part(hour, 2, ' ')
        part(minute, 2, ':')
        part(second, 2, ':')
        part(millisecond, 3, '.')
    }

    /** The seconds since 1970, to the nanosecond, and the first or last [Instant] for what lies beyond it. */
    fun fromSeconds(seconds: Double): Instant {
        val whole = floor(seconds)
        return Instant.fromEpochSeconds(whole.toLong(), if (whole.isInfinite()) 0 else ((seconds - whole) * 1e9).roundToInt())
    }

    /** `YYYY-MM-DD`, then perhaps a space or `T` and a time, then perhaps `Z` or an offset. A time alone is no date. */
    fun instant(text: String): Instant? = Parser(text).run { if (parse() && rest == 0) instant(this) else null }

    private fun instant(parsed: Parser): Instant = parsed.run {
        if (year in years && month in 1..12 && day in 1..YearMonth.of(year, month).lengthOfMonth() &&
            hour <= 23 && minute <= 59 && second <= 59 && abs(offset) <= 14 * HOUR
        ) {
            val date = LocalDateTime.of(year, month, day, hour, minute, second)
            return Instant.fromEpochSeconds(date.toEpochSecond(ZoneOffset.UTC) - offset, millisecond * 1_000_000)
        }
        // The 30th of February is the 1st of March, as on iOS.
        val calendar = calendar()
        calendar.set(year, month - 1, day, hour, minute, second)
        // iOS knows no zone further away than 18 hours, and then takes none.
        val seconds = calendar.timeInMillis.floorDiv(1000L) - if (abs(offset) <= 18 * HOUR) offset else 0
        Instant.fromEpochSeconds(seconds, millisecond * 1_000_000)
    }

    /** Julian before 15 October 1582, as iOS's calendar, and never the calendar of the phone's language. */
    private fun calendar() = GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.ROOT).apply { clear() }

    /** Step for step GRDB's parser, so it takes and refuses the same texts. */
    private class Parser(private val text: String) {
        var year = 0
        var month = 0
        var day = 0
        var hour = 0
        var minute = 0
        var second = 0
        var millisecond = 0
        var offset = 0
        private var at = 0

        /** The last number that [number] read. */
        private var number = 0
        val rest: Int get() = text.length - at

        fun parse(): Boolean {
            if (!number(4)) return false
            year = number
            if (!take('-') || !number(2)) return false
            month = number
            if (!take('-') || !number(2)) return false
            day = number
            return rest == 0 || ((take(' ') || take('T')) && time())
        }

        private fun time(): Boolean {
            if (!number(2)) return false
            hour = number
            if (!take(':') || !number(2)) return false
            minute = number
            if (isAtEnd()) return true
            if (!take(':') || !number(2)) return false
            second = number
            if (isAtEnd()) return true
            if (!take('.')) return false
            var unit = 100
            while (unit > 0) {
                if (!number(1)) return false
                millisecond += number * unit
                if (unit > 1 && isAtEnd()) return true
                unit /= 10
            }
            // More digits are cut off.
            while (number(1)) {}
            val _ = zone()
            return true
        }

        private fun isAtEnd() = rest == 0 || zone()

        private fun zone(): Boolean {
            if (take('Z')) return true
            for ((sign, factor) in signs) {
                if (!take(sign) || !number(2)) continue
                val hours = number
                if (!take(':') || !number(2)) continue
                offset = factor * (hours * HOUR + number * 60)
                return true
            }
            return false
        }

        private fun take(character: Char) = (rest > 0 && text[at] == character).also { if (it) at++ }

        private fun number(digits: Int): Boolean {
            number = 0
            repeat(digits) {
                if (rest == 0 || text[at] !in '0'..'9') return false
                number = number * 10 + (text[at++] - '0')
            }
            return true
        }

        private companion object {
            val signs = listOf('+' to 1, '-' to -1)
        }
    }
}
