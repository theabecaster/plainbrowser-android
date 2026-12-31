package com.plainbrowser.core.browsercore

import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Instant
import kotlin.time.toJavaInstant

// The values of the Privacy Report (PrivacyReport.swift). A tracker is one domain of the rules ("doubleclick.net"), however many loads it made.

/** The last [FixedChoices.privacyReportDays] days of one profile. */
data class PrivacyReportSummary(
    /** How many different trackers were blocked. */
    val trackerCount: Int,
    /** On how many different sites. */
    val siteCount: Int,
    /** Most sites first, then by name. */
    val trackers: List<Entry>,
    /** Most trackers first, then by name. */
    val sites: List<Entry>,
) {
    /** [count]: for a tracker, the sites it was blocked on; for a site, the trackers blocked there. */
    data class Entry(val name: String, val count: Int) {
        override fun toString() = "Entry"
    }

    val isEmpty: Boolean get() = trackerCount == 0

    companion object {
        val empty = PrivacyReportSummary(0, 0, emptyList(), emptyList())
    }
}

/** The name the report gives a site: its host without `www.`, as the pill shows it. */
object PrivacyReportSite {
    fun name(host: String): String = host.swiftLowercase().removePrefix("www.")

    /** That of the page [url]; null when it has no host. */
    fun ofPage(url: String): String? = WebAddress.of(url)?.host?.let(::name)
}

/** The report's days are the person's own: whole days since 1970 where they live. */
object PrivacyReportDay {
    fun number(date: Instant, zone: ZoneId = ZoneId.systemDefault()): Int =
        LocalDate.ofInstant(date.toJavaInstant(), zone).toEpochDay().toInt()

    /** The first day the report keeps on [date]: that day and the ones before it make [FixedChoices.privacyReportDays]. */
    fun firstKept(date: Instant, zone: ZoneId = ZoneId.systemDefault()): Int = number(date, zone) - (FixedChoices.privacyReportDays - 1)
}
