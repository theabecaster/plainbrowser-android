package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.PrivacyReportDay
import com.plainbrowser.core.browsercore.PrivacyReportSummary
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.arguments
import kotlin.time.Clock
import kotlin.time.Instant

/** The rows of the Privacy Report, one for each day, site and tracker (iOS: Storage/PrivacyReportRows.swift). Written by [HistoryRecorder] alone. */
internal object PrivacyReportRows {
    /** Writes one row for each tracker. */
    fun record(db: Database, trackers: Collection<String>, site: String, date: Instant) {
        val statement = db.cachedStatement(
            """
            |INSERT INTO trackerBlock (day, site, tracker, lastBlockedAt) VALUES (?, ?, ?, ?)
            |ON CONFLICT(day, site, tracker) DO UPDATE SET lastBlockedAt = max(lastBlockedAt, excluded.lastBlockedAt)
            """.trimMargin(),
        )
        val day = PrivacyReportDay.number(date)
        for (tracker in trackers.toSet()) statement.execute(arguments(day, site, tracker, date))
    }

    fun delete(db: Database, site: String) = db.execute("DELETE FROM trackerBlock WHERE site = ?", arguments(site))

    /** Takes out the days that the report no longer shows. */
    fun prune(db: Database, now: Instant) = db.execute("DELETE FROM trackerBlock WHERE day < ?", arguments(PrivacyReportDay.firstKept(now)))

    /** Reads the rows of the days it shows, twice. */
    fun summary(db: Database, now: Instant): PrivacyReportSummary {
        val first = arguments(PrivacyReportDay.firstKept(now))
        fun entries(name: String, counted: String) = db.fetchAll(
            "SELECT $name, count(DISTINCT $counted) AS n FROM trackerBlock WHERE day >= ? GROUP BY $name ORDER BY n DESC, $name ASC", first,
        ) { PrivacyReportSummary.Entry(it.text(0).orEmpty(), it.long(1).toInt()) }
        val trackers = entries("tracker", "site")
        val sites = entries("site", "tracker")
        return PrivacyReportSummary(trackers.size, sites.size, trackers, sites)
    }
}

/** The report of this profile, with what waits to be written. */
suspend fun AppDatabase.privacyReport(now: Instant = Clock.System.now()): PrivacyReportSummary {
    history.flush()
    return writer.read { PrivacyReportRows.summary(it, now) }
}
