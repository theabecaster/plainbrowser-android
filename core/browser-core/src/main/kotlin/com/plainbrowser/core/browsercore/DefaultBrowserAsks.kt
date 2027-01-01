package com.plainbrowser.core.browsercore

import java.time.ZoneId
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant

/**
 * When the reminder to make Plain the default browser may show, by its dates alone (iOS: FeatureUI/Intro/DefaultBrowserAsks.swift). Whether Plain is the default is
 * Android's to say. All days are days of the calendar.
 */
data class DefaultBrowserAsks(
    /** When the person met Plain. The first ask never comes on that day. */
    val metAt: Instant,
    /** How many asks have ended since Plain was last the default: the first wait is the shorter one. */
    val ended: Int = 0,
    /** No ask before this, the start of a day: the last one ended. Null: none did. */
    val notBefore: Instant? = null,
    /** On how many different days the ask of now was seen, and when it last was. */
    val daysSeen: Int = 0,
    val seenAt: Instant? = null,
) {
    fun mayShow(now: Instant, zone: ZoneId = ZoneId.systemDefault()) = now >= day(FixedChoices.defaultBrowserFirstAskDays, metAt, zone) && hasWaited(now)

    private fun hasWaited(now: Instant) = notBefore == null || now >= notBefore

    private fun waitFrom(date: Instant, zone: ZoneId) =
        day(if (ended == 1) FixedChoices.defaultBrowserSecondAskDays else FixedChoices.defaultBrowserAskEveryDays, date, zone)

    /** The ask is over: closed, answered, or seen on its last day. Twice, from two windows, is once. */
    fun end(at: Instant, zone: ZoneId = ZoneId.systemDefault()): DefaultBrowserAsks {
        if (!hasWaited(at)) return this
        return copy(ended = ended + 1, daysSeen = 0, seenAt = null).run { copy(notBefore = waitFrom(at, zone)) }
    }

    /** The ask was on the screen: its day counts once, in however many windows. */
    fun seen(now: Instant, zone: ZoneId = ZoneId.systemDefault()): DefaultBrowserAsks {
        if (!mayShow(now, zone) || seenAt != null && isSameDay(seenAt, now, zone)) return this
        return copy(daysSeen = daysSeen + 1, seenAt = now)
    }

    /** What time alone changes. An ask seen on its last day ends with that day. After the clock was set back a wait begins anew, neither lost nor longer. */
    fun settled(now: Instant, zone: ZoneId = ZoneId.systemDefault()): DefaultBrowserAsks {
        val held = copy(metAt = minOf(metAt, now), notBefore = notBefore?.let { minOf(it, waitFrom(now, zone)) }, seenAt = seenAt?.let { minOf(it, now) })
        val last = held.seenAt?.takeIf { held.daysSeen >= FixedChoices.defaultBrowserAskDaysSeen && !isSameDay(it, now, zone) } ?: return held
        return held.end(last, zone)
    }

    /** Plain is the default: should another browser be picked later, the asks begin again. */
    fun anew() = DefaultBrowserAsks(metAt)

    companion object {
        /** For dates that were kept and cannot be read: the longest wait there is, so that no ask comes sooner than they said. */
        fun lost(now: Instant, zone: ZoneId = ZoneId.systemDefault()) = DefaultBrowserAsks(metAt = now, ended = 1).end(now, zone)

        private fun day(days: Int, after: Instant, zone: ZoneId) =
            after.toJavaInstant().atZone(zone).toLocalDate().plusDays(days.toLong()).atStartOfDay(zone).toInstant().toKotlinInstant()

        private fun isSameDay(one: Instant, other: Instant, zone: ZoneId) =
            one.toJavaInstant().atZone(zone).toLocalDate() == other.toJavaInstant().atZone(zone).toLocalDate()
    }
}
