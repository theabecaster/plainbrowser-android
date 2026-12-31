package com.plainbrowser.core.messagescore

import com.plainbrowser.core.messagescore.CountdownTimeline.Entry
import com.plainbrowser.core.messagescore.CountdownTimeline.Event
import com.plainbrowser.core.messagescore.CountdownTimeline.Kind
import com.plainbrowser.core.messagescore.CountdownTimeline.Origin
import com.plainbrowser.core.messagescore.CountdownTimeline.OwnAnswer
import com.plainbrowser.core.messagescore.CountdownTimeline.Phase
import com.plainbrowser.core.messagescore.CountdownTimeline.State
import com.plainbrowser.core.messagescore.CountdownTimeline.Terminal
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** The fold of a countdown (MS-608): `countdown-model.json` and `CountdownTimelineTests.swift`. */
class CountdownFoldTests {
    private val NONE = emptySet<Any>()
    private val NOTHING = emptyMap<Any, Any>()
    private val host = id(1)
    private val ana = id(2)
    private val leo = id(3)
    private val origin = Origin(10u, 1_000_000u, 600u, host)
    private val end: ULong = 1_600_000u

    private fun e(seq: Int, at: ULong, who: ID16, kind: Kind, client: ID16? = null) = Event(seq.toULong(), at, who, kind, client)
    private fun fold(vararg events: Event, own: ID16? = null) = CountdownTimeline.fold(origin, events.toList(), own)
    private fun entry(seq: Int, at: ULong, sender: ID16, vararg events: Event, duration: ULong = 600u, unsent: Boolean = false) =
        Entry(Origin(seq.toULong(), at, duration, sender), events.toList(), unsent)

    /** All that a state says. */
    private fun said(s: State): List<Any?> =
        listOf(s.end, s.extensions, s.terminal, s.answers, s.lastChangeSeq, s.acceptedChanges, s.countedClientIDs, s.ownAnswer)

    private fun answer(word: String?) = word?.let { CountdownAnswer.entries.single { a -> a.wireName == it } }

    private fun Row.event(ids: Row) = Event(
        number("seq"), number("at"), uuid(ids.text(text("account"))),
        when (val kind = text("kind")) {
            "extend" -> Kind.Extend
            "cancel" -> Kind.Cancel
            "unsend" -> Kind.Unsend
            "replaced by" -> Kind.ReplacedBy
            else -> Kind.Reaction(answer(kind.removePrefix("answer ").takeIf { it != "none" }))
        },
        textOrNull("client_id")?.let(::uuid), on("from_this_device"),
    ).also { done() }

    /** Events of one place keep their order among each other: there the first one counts. */
    private fun shuffled(events: List<Event>, random: Random): List<Event> {
        val groups = events.groupBy { it.seq }.mapValues { it.value.iterator() }
        return events.map { it.seq }.shuffled(random).map { groups.getValue(it).next() }
    }

    @Test fun `each recorded fold in any order`() = fixtureOfVectors("countdown-model.json").run {
        val ids = row("accounts")
        val random = Random(8)
        var folds = 0
        each("folds") { f ->
            folds += 1
            val name = f.text("name")
            val from = f.row("origin").run { Origin(number("seq"), number("at"), number("duration_s"), uuid(ids.text(text("sender")))).also { done() } }
            val events = f.rows("events").map { it.event(ids) }
            val own = f.textOrNull("own_account")?.let { uuid(ids.text(it)) }
            val state = CountdownTimeline.fold(from, events, own)
            val expected = listOf(
                f.number("end"), f.int("extensions"), f.textOrNull("terminal")?.let { word -> Terminal.entries.single { it.name.lowercase() == word } },
                f.row("answers").run { names().toList().associate { uuid(ids.text(it)) to need(answer(text(it))) } },
                f.numberOrNull("last_change_seq"), f.numbers("accepted_changes").toSet(), f.texts("counted_client_ids").map(::uuid).toSet(),
                f.rowOrNull("own_answer")?.run {
                    OwnAnswer(answer(textOrNull("answer")), number("seq"), number("at"), textOrNull("client_id")?.let(::uuid), on("from_this_device")).also { done() }
                },
            )
            assertEquals(expected, said(state), name)
            f.each("at") {
                val now = it.number("now")
                assertEquals(it.text("phase"), state.phase(now).name.lowercase(), "$name $it")
                assertEquals(it.on("running"), state.isRunning(now), "$name $it")
                assertEquals(it.number("remaining_ms"), state.remaining(now), "$name $it")
            }
            repeat(20) { assertEquals(expected, said(CountdownTimeline.fold(from, shuffled(events, random), own)), name) }
        }
        assertEquals(85, folds)
    }

    @Test fun `each recorded chat has its void ones`() = fixtureOfVectors("countdown-model.json").run {
        val ids = row("accounts")
        val random = Random(9)
        var chats = 0
        each("chats") { chat ->
            chats += 1
            val name = chat.text("name")
            val all = chat.rows("countdowns").map { c ->
                Entry(
                    Origin(c.number("seq"), c.number("at"), c.number("duration_s"), uuid(ids.text(c.text("sender")))),
                    c.rows("events").map { it.event(ids) }, c.on("unsent_without_seq"),
                ).also { c.done() }
            }
            val void = chat.numbers("void").toSet()
            val replaced = chat.rows("replaced_by").associate { r ->
                val by = all.single { it.origin.seq == r.number("by") }.origin
                (r.number("seq") to Event(by.seq, r.number("at"), by.sender, Kind.ReplacedBy)).also { r.done() }
            }
            repeat(10) {
                val some = if (it == 0) all else all.shuffled(random).map { c -> Entry(c.origin, shuffled(c.events, random), c.unsentWithoutSeq) }
                assertEquals(void, CountdownTimeline.voided(some), name)
                assertEquals(replaced, CountdownTimeline.replacers(some.filter { c -> c.origin.seq !in void }), name)
            }
        }
        assertEquals(56, chats)
    }

    @Test fun `it ends by the server's time`() {
        assertEquals(end, fold().end)
        assertEquals(Phase.Running to Phase.Ended, fold().phase(end - 1u) to fold().phase(end))
        assertEquals(30_000uL to 0uL, fold().remaining(end - 30_000u) to fold().remaining(end + 5_000u))
    }

    @Test fun `an extension has to come before the end`() {
        val extended = fold(e(11, end - 1u, host, Kind.Extend))
        assertEquals(end + 300_000u, extended.end)
        assertEquals(Phase.Running, extended.phase(end + 10_000u))
        assertEquals(end, fold(e(11, end, host, Kind.Extend)).end)
        val five = fold(*Array(5) { e(11 + it, 1_100_000u, host, Kind.Extend) })
        assertEquals(listOf<Any?>(3, end + 900_000u, setOf(11uL, 12uL, 13uL), 13uL), listOf(five.extensions, five.end, five.acceptedChanges, five.lastChangeSeq))
    }

    @Test fun `only its sender changes it, and never answers`() {
        val s = fold(
            e(11, 1_100_000u, ana, Kind.Extend), e(12, 1_100_000u, ana, Kind.Cancel), e(13, 1_100_000u, ana, Kind.ReplacedBy),
            e(14, 1_100_000u, ana, Kind.Unsend), e(15, 1_100_000u, host, Kind.Reaction(CountdownAnswer.In), id(9)), own = host,
        )
        assertEquals(said(fold()), said(s))
    }

    @Test fun `a cancel stops all but an unsend`() {
        val cancel = e(11, 1_100_000u, host, Kind.Cancel)
        val after = arrayOf(
            e(12, 1_100_001u, host, Kind.Extend), e(13, 1_100_002u, host, Kind.ReplacedBy), e(14, 1_100_003u, ana, Kind.Reaction(CountdownAnswer.In), id(9)),
        )
        assertEquals(said(fold(cancel)), said(fold(cancel, *after, own = ana)))
        assertEquals(Terminal.Unsent, fold(cancel, e(20, ULong.MAX_VALUE, host, Kind.Unsend)).terminal)
        assertEquals(Terminal.Unsent, fold(e(20, end + 9u, host, Kind.Unsend)).terminal)
        // One that ended was not replaced.
        assertNull(fold(e(15, end, host, Kind.ReplacedBy)).terminal)
    }

    @Test fun `the last answer counts, and a plain reaction takes it back`() {
        fun said(kind: CountdownAnswer?, seq: Int, at: ULong) = e(seq, at, ana, Kind.Reaction(kind), id(seq))
        val taken = fold(said(CountdownAnswer.In, 11, 1_100_000u), said(null, 12, 1_200_000u), own = ana)
        assertEquals(NOTHING, taken.answers)
        assertEquals(OwnAnswer(null, 12u, 1_200_000u, id(12), false), taken.ownAnswer)
        assertEquals(setOf(id(11), id(12)), taken.countedClientIDs)
        // Judged by the end that it had at the answer's place: an extension after that saves nothing.
        val late = fold(said(CountdownAnswer.In, 11, end + 1_000u), e(12, end - 1_000u, host, Kind.Extend))
        assertEquals(emptyMap<ID16, CountdownAnswer>() to 1, late.answers to late.extensions)
        assertEquals(NONE, late.countedClientIDs)
        val two = fold(said(CountdownAnswer.Out, 11, 1_100_000u), e(12, 1_100_000u, leo, Kind.Reaction(CountdownAnswer.Late)), said(CountdownAnswer.In, 13, 1_100_000u))
        assertEquals(mapOf(ana to CountdownAnswer.In, leo to CountdownAnswer.Late), two.answers)
        assertNull(two.ownAnswer)
    }

    @Test fun `one runs at a time, unless the same person starts the next`() {
        val first = entry(10, 1_000_000u, host)
        fun void(vararg all: Entry) = CountdownTimeline.voided(all.toList())
        assertEquals(setOf(11uL), void(first, entry(11, 1_200_000u, ana), entry(12, 1_600_000u, leo)))
        assertEquals(NONE, void(first, entry(11, end, ana)))
        assertEquals(setOf(11uL), void(first, entry(11, end - 1u, ana)))
        assertEquals(NONE, void(first, entry(11, 1_200_000u, host)))
        // The replaced one stands in nobody's way, though its own end is far.
        val long = entry(10, 1_000_000u, host, duration = 3_600u)
        val next = entry(11, 1_100_000u, host, e(12, 1_150_000u, host, Kind.Cancel))
        assertEquals(NONE, void(long, next, entry(13, 1_200_000u, ana)))
        assertEquals(mapOf(10uL to Event(11u, 1_100_000u, host, Kind.ReplacedBy)), CountdownTimeline.replacers(listOf(next, long)))
    }

    @Test fun `what comes later in the chat does not make a void one count`() {
        for (kind in listOf(Kind.Cancel, Kind.Unsend)) {
            val second = entry(13, 1_200_000u, ana)
            assertEquals(NONE, CountdownTimeline.voided(listOf(entry(10, 1_000_000u, host, e(12, 1_100_000u, host, kind)), second)), "$kind")
            assertEquals(setOf(13uL), CountdownTimeline.voided(listOf(entry(10, 1_000_000u, host, e(14, 1_100_000u, host, kind)), second)), "$kind")
        }
        val at: ULong = 1_700_000u
        assertEquals(setOf(12uL), CountdownTimeline.voided(listOf(entry(10, 1_000_000u, host, e(11, 1_500_000u, host, Kind.Extend)), entry(12, at, ana))))
        assertEquals(NONE, CountdownTimeline.voided(listOf(entry(10, 1_000_000u, host, e(13, 1_500_000u, host, Kind.Extend)), entry(12, at, ana))))
        assertEquals(NONE, CountdownTimeline.voided(listOf(entry(10, 1_000_000u, host, unsent = true), entry(13, 1_200_000u, ana))))
    }

    @Test fun `numbers at their ends stay times`() {
        val last = ULong.MAX_VALUE
        for (far in listOf(Origin(1u, last - 5u, 60u, host), Origin(1u, 0u, last, host), Origin(1u, 0u, last / 1_000u + 1u, host))) {
            val s = CountdownTimeline.fold(far, listOf(e(2, 1u, host, Kind.Extend)))
            assertEquals(last, s.end)
            expect(s.isRunning(last - 1u) && !s.isRunning(last))
            assertEquals(setOf(2uL), CountdownTimeline.voided(listOf(Entry(far), entry(2, last - 1u, ana))))
        }
    }

    @Test fun `a state keeps what it was given`() {
        val events = mutableListOf(e(12, 1_100_000u, host, Kind.Cancel))
        val entry = Entry(origin, events)
        events.clear()
        assertEquals(1, entry.events.size)
        val s = fold(e(11, 1_100_000u, ana, Kind.Reaction(CountdownAnswer.In), id(9)))
        @Suppress("UNCHECKED_CAST")
        for (held in listOf(s.countedClientIDs, s.acceptedChanges)) assertEquals(true, runCatching { (held as MutableSet<Any>).clear() }.isFailure)
        assertEquals(true, runCatching { (s.answers as MutableMap<*, *>).clear() }.isFailure)
        assertEquals(listOf("State", "Entry", "Event", "Origin", "Reaction"), listOf(s, entry, entry.events[0], origin, Kind.Reaction(CountdownAnswer.In)).map { "$it" })
    }
}
