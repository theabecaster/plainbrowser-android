package com.plainbrowser.core.browsercore

import java.time.ZoneId
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The pure part of StorageTests/PrivacyReportTests.swift, and the page's count of TrackerIndexTests.swift. The rest is in :core:storage. */
class PrivacyReportTests {
    @Test fun dayNumbersFollowTheCalendar() {
        val zone = ZoneId.of("America/Los_Angeles")
        // 2027-01-15 08:00 UTC, midnight there.
        val midnight = Instant.fromEpochSeconds(1_800_000_000)
        assertEquals(20_833, PrivacyReportDay.number(midnight, zone))
        assertEquals(20_832, PrivacyReportDay.number(midnight - 1.seconds, zone))
        assertEquals(20_833 - FixedChoices.privacyReportDays + 1, PrivacyReportDay.firstKept(midnight, zone))
    }

    @Test fun aPagesTrackersAreDomainsAndNotLoads() {
        val blocked = listOf(BlockedTracker("b.example", "y.b.example"), BlockedTracker("b.example", "x.b.example"), BlockedTracker("a.example", "a.example"))
        val page = PageTrackers()
        assertEquals(listOf("b.example", "a.example"), page.newIn(blocked))
        val after = page + blocked
        assertEquals(0, page.count)
        assertEquals(2, after.count)
        assertEquals(listOf("a.example" to listOf("a.example"), "b.example" to listOf("x.b.example", "y.b.example")), after.sorted)
        assertEquals(listOf("c.example"), after.newIn(listOf(blocked[0], BlockedTracker("c.example", "c.example"))))
        assertEquals(after, after + blocked)
    }

    @Test fun aSiteIsItsHostWithoutWww() {
        assertEquals("news.test", PrivacyReportSite.name("WWW.News.test"))
        assertEquals("www2.news.test", PrivacyReportSite.name("www2.news.test"))
    }
}
