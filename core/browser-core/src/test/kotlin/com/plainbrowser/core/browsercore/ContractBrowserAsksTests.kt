package com.plainbrowser.core.browsercore

import java.time.ZoneId
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * `contract/vectors/browser/default-browser-asks.json`: the reminder's dates as the pinned iPhone code keeps them. The day Plain was met is not
 * part of that file and is long past here. A member or a step that this reader does not know fails.
 */
class ContractBrowserAsksTests {
    private val file = contractFile("default-browser-asks.json")
    private val zone = ZoneId.of(file.text("zone"))

    @Test fun everyStepLeavesWhatTheIPhoneKeeps() {
        assertEquals(setOf("_note", "zone", "cases"), file.keys)
        val cases = file.list("cases")
        expect(cases.isNotEmpty())
        for (case in cases) {
            assertEquals(setOf("name", "start", "steps"), case.keys)
            var asks = DefaultBrowserAsks(metAt = need(case.date("start")) - 100.days)
            for ((number, step) in case.list("steps").withIndex()) {
                val now = need(step.date("now"))
                asks = asks.settled(now, zone).let {
                    when (val does = step.text("does")) {
                        "settle" -> it
                        "seen" -> it.seen(now, zone)
                        "end" -> it.end(now, zone)
                        else -> error("a step this reader does not know: $does")
                    }
                }
                val kept = mapOf(
                    "does" to step["does"], "now" to now, "ended" to asks.ended, "not_before" to asks.notBefore, "days_seen" to asks.daysSeen,
                    "seen_at" to asks.seenAt, "may_show" to asks.mayShow(now, zone),
                )
                val theirs = step + mapOf(
                    "now" to now, "ended" to step.number("ended"), "not_before" to step.date("not_before"), "days_seen" to step.number("days_seen"),
                    "seen_at" to step.date("seen_at"),
                )
                assertEquals(theirs, kept, "${case["name"]} from ${case.date("start")}, step $number")
            }
        }
    }

    private fun Map<String, Any?>.date(name: String) = (getValue(name) as JsonNumber?)?.let { Instant.fromEpochSeconds(need(it.whole)) }
}
