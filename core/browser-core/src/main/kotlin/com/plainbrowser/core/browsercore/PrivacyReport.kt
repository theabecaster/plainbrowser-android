package com.plainbrowser.core.browsercore

import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Instant
import kotlin.time.toJavaInstant

// The values of the Privacy Report (PrivacyReport.swift). A tracker is one domain of the rules ("doubleclick.net"), however many loads it made.

/** A load that the blocker stopped, as far as the report counts it. [type]: a word of the index, or null when nobody knows it. */
class BlockedLoad(val address: String, val type: String?) { companion object }

/** One that was blocked: the domain of the rule, which is its name, and the host that the page asked. */
data class BlockedTracker(val tracker: String, val host: String) {
    override fun toString() = "BlockedTracker"
}

/** The trackers that were blocked on the page in a tab, each with the hosts that the page asked. In memory, for that page alone. */
data class PageTrackers(val hosts: Map<String, Set<String>> = emptyMap()) {
    /** Trackers, not loads. */
    val count: Int get() = hosts.size

    /** By name, and the hosts too. */
    val sorted: List<Pair<String, List<String>>> get() = hosts.toSortedMap().map { (tracker, hosts) -> tracker to hosts.sorted() }

    operator fun plus(blocked: List<BlockedTracker>): PageTrackers =
        PageTrackers(blocked.fold(hosts) { all, one -> all + (one.tracker to all[one.tracker].orEmpty() + one.host) })

    /** Which trackers of [blocked] this page has not had yet, each once. */
    fun newIn(blocked: List<BlockedTracker>): List<String> = blocked.map { it.tracker }.distinct().filter { it !in hosts }

    override fun toString() = "PageTrackers"
}

/** What one page had stopped when somebody asked: the site is always the trackers' own, wherever the tab goes on to. [site]: its host without `www.` [isPrivate]: that of its tab */
data class PageReport(val site: String, val trackers: PageTrackers, val isPrivate: Boolean) {
    override fun toString() = "PageReport"
}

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
