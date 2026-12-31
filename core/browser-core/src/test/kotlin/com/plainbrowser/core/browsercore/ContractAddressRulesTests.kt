package com.plainbrowser.core.browsercore

import java.lang.Double.longBitsToDouble
import kotlin.math.abs
import kotlin.math.max
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The address rules as the pinned iPhone app answered them: address-input.json, host-correction.json and frecency.json, read strictly. */
class ContractAddressRulesTests {
    private fun <T> read(part: String, name: String, take: Given.() -> T): T {
        val given = Given(contractFile(part, name))
        given.text("_note")
        return Given.finished(given, given.take())
    }

    private fun expectAll(count: Int, items: List<*>) = assertEquals(count, items.size, "the file has other cases than the test knows")

    // address-input.json

    @Test fun whatTypedTextMeans() = read("browser", "address-input.json") {
        val cases = each("cases") { case ->
            val typed = case.text("typed")
            val theirs = when (val kind = case.text("is")) {
                "page" -> AddressBarInput.Url(case.text("url"))
                "search" -> AddressBarInput.Search(case.text("words"))
                "nothing" -> null
                else -> error("an unknown kind: $kind")
            }
            assertEquals(theirs, AddressBarInput.of(typed), "\"$typed\"")
        }
        expectAll(86, cases)
    }

    // host-correction.json

    private fun candidate(given: Given) = HostCorrection.Candidate(
        given.text("host"),
        when (val name = given.text("confidence")) {
            "go" -> HostCorrection.Confidence.Go
            "suggest" -> HostCorrection.Confidence.Suggest
            else -> error("an unknown confidence: $name")
        },
        when (val name = given.text("reason")) {
            "ending" -> HostCorrection.Reason.Ending
            "visited" -> HostCorrection.Reason.Visited
            "wellKnown" -> HostCorrection.Reason.WellKnown
            else -> error("an unknown reason: $name")
        },
    )

    private fun outcome(value: Any?): HostCorrection.Outcome = when (value) {
        "search" -> HostCorrection.Outcome.Search
        "showError" -> HostCorrection.Outcome.ShowError
        else -> {
            val given = Given(value)
            Given.finished(given, if ("go" in given.rest) HostCorrection.Outcome.Go(given.text("go")) else HostCorrection.Outcome.Suggest(given.texts("suggest")))
        }
    }

    @Test fun anAddressThatCannotBeFound() = read("storage", "host-correction.json") {
        expectAll(37, each("candidates") { case ->
            val typed = case.text("typed")
            assertEquals(case.each("candidates", ::candidate), HostCorrection.candidates(typed, case.texts("known").toSet()), typed)
        })
        expectAll(9, each("outcomes") { case ->
            val candidates = case.each("candidates", ::candidate)
            assertEquals(outcome(case.any("outcome")), HostCorrection.outcome(candidates, case.texts("resolving").toSet(), case.on("is_public_name")), "$candidates")
        })
        expectAll(20, each("public_names") { case -> case.text("url").let { assertEquals(case.on("public"), HostCorrection.isPublicName(it), it) } })
        expectAll(10, each("one_edit") { case ->
            val a = case.text("a")
            val b = case.text("b")
            assertEquals(case.on("one_edit"), HostCorrection.isOneEdit(a, b), "$a, $b")
        })
    }

    // frecency.json

    private fun at(seconds: Double) = Instant.fromEpochSeconds(978_307_200) + seconds.seconds

    /** To a relative 1e-12, as the file asks: the last places of exp and log are each platform's own. */
    private fun near(theirs: Double, mine: Double, what: String) = expect(abs(theirs - mine) <= 1e-12 * max(1.0, abs(theirs)), "$what: $mine is not $theirs")

    private fun kind(name: String) = when (name) {
        "link" -> VisitKind.Link
        "typed" -> VisitKind.Typed
        else -> error("an unknown kind: $name")
    }

    @Test fun frecencyKeysAndTheirOrder() = read("storage", "frecency.json") {
        assertEquals(text("half_life_seconds").toDouble().seconds, FixedChoices.frecencyHalfLife)
        val weights = Given(any("weights"))
        for (kind in VisitKind.entries) assertEquals(weights.text(kind.name.lowercase()).toDouble(), kind.weight)
        Given.finished(weights, Unit)
        assertEquals(text("key_limit").toDouble(), FrecencyOrder.KEY_LIMIT)
        assertEquals(text("quantum_scale").toDouble(), FrecencyOrder.QUANTUM_SCALE)
        assertEquals(text("slots").toLong(), FrecencyOrder.SLOTS)

        expectAll(8, each("cases") { case ->
            val name = case.text("name")
            var key: Double? = null
            case.each("visits") { visit ->
                val next = Frecency.adding(at(visit.text("at").toDouble()), kind(visit.text("kind")).weight, key)
                near(visit.text("key").toDouble(), next, name)
                near(visit.text("score_30_days_after_base").toDouble(), Frecency.score(next, at(800_000_000.0) + 30.days), "$name, its score")
                key = next
            }
        })
        expectAll(12, each("orders") { case ->
            val key = case.text("key")
            val order = case.text("order").toLong()
            assertEquals(order, FrecencyOrder.first(key.toDouble()), key)
            assertEquals(case.text("quantum_end").toLong(), FrecencyOrder.last(order), key)
        })
        // One history, visit by visit: a page takes the first free place of its quantum.
        val places = LinkedHashMap<String, Pair<Double, Long>>()
        expectAll(11, each("stores") { step ->
            val page = step.text("visit")
            val key = Frecency.adding(at(step.text("at").toDouble()), VisitKind.entries[step.number("kind")].weight, places[page]?.first)
            val first = FrecencyOrder.first(key)
            val taken = places.filterKeys { it != page }.values.map { it.second }.filter { it in first..FrecencyOrder.last(first) }
            places[page] = key to (taken.maxOrNull()?.plus(1) ?: first)
            val theirs = step.each("pages") { row ->
                val bits = Given(row.any("key"))
                val exact = longBitsToDouble(java.lang.Long.parseUnsignedLong(bits.text("bits"), 16))
                assertEquals(exact, bits.text("about").toDouble())
                Triple(row.text("page"), Given.finished(bits, exact), row.text("search_order").toLong())
            }
            val mine = places.entries.sortedBy { it.value.second }
            assertEquals(theirs.map { it.first to it.third }, mine.map { it.key to it.value.second }, "after $page")
            for ((their, my) in theirs.zip(mine)) near(their.second, my.value.first, "$page, ${my.key}")
        })
    }
}
