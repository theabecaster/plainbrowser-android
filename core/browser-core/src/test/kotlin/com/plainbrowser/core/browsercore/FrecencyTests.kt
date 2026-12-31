package com.plainbrowser.core.browsercore

import kotlin.math.abs
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

private val now = Instant.fromEpochSeconds(1_800_000_000)

/** BrowserCoreTests/RankingTests.swift, FrecencyTests. */
class FrecencyTests {
    private val halfLife = FixedChoices.frecencyHalfLife

    private fun near(expected: Double, value: Double, within: Double = 1e-9) = expect(abs(value - expected) < within, "$value is not $expected")

    @Test fun scoreDecaysByHalfEveryHalfLife() {
        val key = Frecency.adding(now, to = null)
        near(1.0, Frecency.score(key, now))
        near(0.5, Frecency.score(key, now + halfLife))
    }

    @Test fun visitsAddUp() {
        var key = Frecency.adding(now, to = null)
        key = Frecency.adding(now, to = key)
        key = Frecency.adding(now - halfLife, to = key)
        near(2.5, Frecency.score(key, now))
    }

    /** Ten visits four half-lives ago are worth 10/16; one visit today is worth 1. */
    @Test fun recentBeatsOldEvenWithFewerVisits() {
        var old: Double? = null
        repeat(10) { old = Frecency.adding(now - halfLife * 4, to = old) }
        near(0.625, Frecency.score(need(old), now))
        expect(Frecency.adding(now, to = null) > need(old))
    }

    @Test fun frequentBeatsSlightlyMoreRecent() {
        var frequent: Double? = null
        for (day in 1..5) frequent = Frecency.adding(now - day.days, to = frequent)
        expect(need(frequent) > Frecency.adding(now, to = null))
    }

    @Test fun farFutureDatesDoNotOverflow() {
        val far = Instant.fromEpochSeconds(978_307_200 + 3_000_000_000)
        var key = Frecency.adding(far, to = null)
        key = Frecency.adding(far, to = key)
        expect(key.isFinite())
        near(2.0, Frecency.score(key, far), within = 1e-6)
    }

    /** Parts of a second count: the time is no whole number on either phone. */
    @Test fun partsOfASecondCount() {
        val half = Instant.fromEpochSeconds(1_800_000_000, 500_000_000)
        // ln(2) / 30 days * 821,692,800.5 s
        near(219.73535800655117, Frecency.adding(half, to = null), within = 1e-9)
        expect(Frecency.adding(half, to = null) > Frecency.adding(now, to = null))
    }

    /** No iPhone twin. A step of a key above zero has places below zero, and every place in it has the same last one. */
    @Test fun everyPlaceOfAStepHasItsLast() {
        for (first in listOf(0L, FrecencyOrder.SLOTS, -FrecencyOrder.SLOTS, -3 * FrecencyOrder.SLOTS)) {
            for (place in listOf(0L, 1L, 16_777_215L)) assertEquals(first + 16_777_215L, FrecencyOrder.last(first + place))
        }
    }
}
