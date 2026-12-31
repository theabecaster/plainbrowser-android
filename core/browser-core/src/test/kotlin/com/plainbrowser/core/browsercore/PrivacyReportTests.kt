package com.plainbrowser.core.browsercore

import java.time.ZoneId
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The pure part of StorageTests/PrivacyReportTests.swift. The rest is in :core:storage. */
class PrivacyReportTests {
    @Test fun dayNumbersFollowTheCalendar() {
        val zone = ZoneId.of("America/Los_Angeles")
        // 2027-01-15 08:00 UTC, midnight there.
        val midnight = Instant.fromEpochSeconds(1_800_000_000)
        assertEquals(20_833, PrivacyReportDay.number(midnight, zone))
        assertEquals(20_832, PrivacyReportDay.number(midnight - 1.seconds, zone))
        assertEquals(20_833 - FixedChoices.privacyReportDays + 1, PrivacyReportDay.firstKept(midnight, zone))
    }

    @Test fun aSiteIsItsHostWithoutWww() {
        assertEquals("news.test", PrivacyReportSite.name("WWW.News.test"))
        assertEquals("www2.news.test", PrivacyReportSite.name("www2.news.test"))
    }
}
