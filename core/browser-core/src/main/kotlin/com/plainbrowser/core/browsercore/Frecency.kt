package com.plainbrowser.core.browsercore

import kotlin.math.max
import kotlin.math.min
import kotlin.time.DurationUnit
import kotlin.time.Instant

/**
 * How often and how recently a page was visited, as one number for ranking.
 *
 * Each visit adds its weight to a score that halves every [FixedChoices.frecencyHalfLife]. At the time `now` it is
 * `sum(weight_i * exp(-rate * (now - t_i)))`, which equals `exp(-rate * now) * sum(weight_i * exp(rate * t_i))`. The first factor is the same
 * for every page, so pages rank by the second alone. Plain stores its log (the key), changes it once a visit, and never works out stored
 * values again as time passes.
 *
 * `StrictMath` gives the same bits on every phone and in tests; `Math` may differ in the last place. The iPhone's differ there too.
 */
object Frecency {
    private val rate = StrictMath.log(2.0) / FixedChoices.frecencyHalfLife.toDouble(DurationUnit.SECONDS)

    /** The key after one more visit at [visit]. [key] is null for a page's first visit. */
    fun adding(visit: Instant, weight: Double = 1.0, to: Double?): Double {
        val one = rate * visit.sinceReference + StrictMath.log(weight)
        if (to == null) return one
        // log(exp(a) + exp(b)) without overflow.
        val high = max(to, one)
        return high + StrictMath.log1p(StrictMath.exp(min(to, one) - high))
    }

    /** The score at [now]: 1.0 for one visit just now, 0.5 for one a half-life ago. To show or to compare with a limit; rank by the key. */
    fun score(key: Double, now: Instant): Double = StrictMath.exp(key - rate * now.sinceReference)

    /** Seconds since the first moment of 2001 in UTC, from which the iPhone counts. */
    private val Instant.sinceReference: Double get() = (epochSeconds - 978_307_200) + nanosecondsOfSecond / 1e9
}

/** How a person reached a page. The place in the list is the number that is stored. */
enum class VisitKind(val weight: Double) {
    /** A link, a redirect, a restore: anything not asked for by address. */
    Link(1.0),
    /** An address typed in, or a page picked from the address bar's suggestions. */
    Typed(FixedChoices.typedVisitWeight),
}

/**
 * The places of pages in the history's search order (iOS: `HistorySearchIndex`): the key in steps of 2^-26, highest first, with room for
 * 2^24 pages in each step.
 */
object FrecencyOrder {
    /** Keys past it share its step: a visit thousands of years away. */
    const val KEY_LIMIT = 4096.0
    const val QUANTUM_SCALE = 67_108_864.0
    const val SLOTS = 16_777_216L

    /** The first place of the step [key] falls in. */
    fun first(key: Double): Long = -((key.coerceIn(-KEY_LIMIT, KEY_LIMIT) * QUANTUM_SCALE).toLong() * SLOTS)

    /** The last place of the step that [order] is in. */
    fun last(order: Long): Long = Math.floorDiv(order, SLOTS) * SLOTS + SLOTS - 1
}
