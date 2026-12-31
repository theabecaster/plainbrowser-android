package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import org.junit.jupiter.api.Test

private val now = Instant.fromEpochSeconds(1_800_000_000)

/** BrowserCoreTests/RankingTests.swift, SettingsTests. */
class SettingsTests {
    @Test fun archiveDueness() {
        expect(ArchiveAfter.OneDay.isDue(now - 1.days, now))
        expect(!ArchiveAfter.OneDay.isDue(now - 86_399.seconds, now))
        expect(ArchiveAfter.TwelveHours.isDue(now - 13.hours, now))
        expect(!ArchiveAfter.OneWeek.isDue(now - 6.days, now))
        expect(!ArchiveAfter.Never.isDue(Instant.DISTANT_PAST, now))
    }
}
