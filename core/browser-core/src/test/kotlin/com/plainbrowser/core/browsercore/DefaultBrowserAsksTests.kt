package com.plainbrowser.core.browsercore

import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.toKotlinInstant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The dates are those of the iPhone's DefaultBrowserAsksTests. */
class DefaultBrowserAsksTests {
    private val zone = ZoneId.of("America/New_York")
    private fun date(month: Int, day: Int, hour: Int, minute: Int = 0): Instant = LocalDateTime.of(2027, month, day, hour, minute).atZone(zone).toInstant().toKotlinInstant()

    /** As the app keeps it: time has its say before every look and every change. */
    private inner class Phone(met: Instant = date(3, 1, 22)) {
        var asks = DefaultBrowserAsks(met)
            private set

        fun asksAt(now: Instant): Boolean {
            asks = asks.settled(now, zone)
            return asks.mayShow(now, zone)
        }

        fun end(now: Instant) { asks = asks.settled(now, zone).end(now, zone) }
        fun see(now: Instant) { asks = asks.settled(now, zone).seen(now, zone) }
        fun isDefault() { asks = asks.anew() }
    }

    @Test fun theFirstAskComesAtMidnightAfterTheDayPlainWasMet() {
        val phone = Phone()
        assertFalse(phone.asksAt(date(3, 1, 23, 59)))
        assertTrue(phone.asksAt(date(3, 2, 0)))
    }

    @Test fun itComesBackAfter14DaysAndThenEvery30() {
        val phone = Phone()
        phone.end(date(3, 3, 18))
        // Summer time began on March 14: days of the calendar, not hours.
        assertFalse(phone.asksAt(date(3, 16, 23, 59)))
        assertTrue(phone.asksAt(date(3, 17, 0)))
        phone.end(date(3, 17, 9))
        assertFalse(phone.asksAt(date(4, 15, 23, 59)))
        assertTrue(phone.asksAt(date(4, 16, 0)))
        phone.end(date(4, 16, 9))
        assertFalse(phone.asksAt(date(5, 15, 23)))
        assertTrue(phone.asksAt(date(5, 16, 0)))
    }

    @Test fun twoWindowsEndItOnce() {
        val phone = Phone()
        phone.end(date(3, 2, 9))
        phone.end(date(3, 2, 10))
        assertEquals(1, phone.asks.ended)
        assertTrue(phone.asksAt(date(3, 16, 0)))
    }

    @Test fun itEndsWithTheThirdDayOnWhichItWasSeen() {
        val phone = Phone()
        for (hour in listOf(8, 9, 20)) phone.see(date(3, 2, hour))
        phone.see(date(3, 5, 9))
        assertTrue(phone.asksAt(date(3, 8, 9)), "days, not showings, and only days on which it was seen")
        phone.see(date(3, 8, 9))
        assertTrue(phone.asksAt(date(3, 8, 23, 59)), "the third day is a whole day")
        assertFalse(phone.asksAt(date(3, 9, 0)))
        assertFalse(phone.asksAt(date(3, 21, 23)))
        assertTrue(phone.asksAt(date(3, 22, 0)), "14 days from the last day it was seen")
        for (day in listOf(22, 23, 25)) phone.see(date(3, day, 9))
        assertFalse(phone.asksAt(date(3, 26, 0)))
        assertFalse(phone.asksAt(date(4, 23, 23)))
        assertTrue(phone.asksAt(date(4, 24, 0)))
    }

    /** One that is not on offer cannot have been seen. */
    @Test fun noDayCountsBeforeItMayShow() {
        val phone = Phone()
        phone.see(date(3, 1, 23))
        assertEquals(0, phone.asks.daysSeen)
        phone.end(date(3, 2, 9))
        phone.see(date(3, 10, 9))
        assertEquals(0, phone.asks.daysSeen)
    }

    @Test fun beingTheDefaultStartsTheWaitsOver() {
        val phone = Phone()
        phone.end(date(3, 2, 9))
        phone.end(date(3, 16, 9))
        phone.isDefault()
        assertTrue(phone.asksAt(date(3, 23, 9)))
        phone.end(date(3, 23, 10))
        assertFalse(phone.asksAt(date(4, 5, 23)))
        assertTrue(phone.asksAt(date(4, 6, 0)), "14 days again")
    }

    @Test fun aClockThatIsSetBackBeginsTheWaitAnew() {
        val phone = Phone()
        phone.end(date(9, 2, 9))
        assertFalse(phone.asksAt(date(3, 5, 9)))
        assertFalse(phone.asksAt(date(3, 18, 23)))
        assertTrue(phone.asksAt(date(3, 19, 0)), "14 days from the day on which the clock was right again")

        val seen = Phone()
        seen.see(date(9, 2, 9))
        assertTrue(seen.asksAt(date(3, 5, 9)))
        seen.see(date(3, 5, 9, 1))
        assertEquals(1, seen.asks.daysSeen, "the day of then is today's")
        seen.see(date(3, 6, 9))
        assertEquals(2, seen.asks.daysSeen)

        val met = Phone(met = date(9, 1, 9))
        assertFalse(met.asksAt(date(3, 5, 9)))
        assertTrue(met.asksAt(date(3, 6, 0)))
    }

    @Test fun lostDatesWaitAsLongAsAnyKeptOnesCould() {
        val lost = DefaultBrowserAsks.lost(date(3, 2, 9), zone)
        assertFalse(lost.mayShow(date(3, 31, 23, 59), zone))
        assertTrue(lost.mayShow(date(4, 1, 0), zone))
        assertFalse(lost.end(date(4, 1, 9), zone).mayShow(date(4, 30, 23), zone), "and then every 30 days")
    }

    /** A wait that has begun keeps its moment on a journey. */
    @Test fun anotherZoneMovesNoWait() {
        val asks = DefaultBrowserAsks(date(3, 1, 22)).end(date(3, 2, 9), zone)
        val there = ZoneId.of("Asia/Tokyo")
        val now = date(3, 15, 23)
        assertFalse(asks.settled(now, there).mayShow(now, there))
        assertEquals(asks, asks.settled(now, there))
        assertTrue(asks.mayShow(now + 60.minutes, there))
    }
}
