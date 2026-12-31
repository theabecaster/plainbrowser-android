package com.plainbrowser.core.messagescore

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesResetProofLimit
import com.plainbrowser.core.messagescore.ResetProofs.Event
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What is kept of the token of an ended session, in every order of what can happen to it, and in how much room (the iPhone's `ResetProofEntryTests` and `ResetProofTests`). */
class ResetProofsTests {
    private val a = ID16(0xA1u, 1u)
    private val b = ID16(0xB2u, 2u)
    private val unknown = ResetProofs.unknownAccount
    private val none = ProofHolder()

    /** What the phone's files can say of a token of the account a. */
    private val holders = linkedMapOf(
        "no file" to none,
        "a names it" to ProofHolder(a, fileNamesToken = true, fileNamesSignedIn = true),
        "a, another token" to ProofHolder(a, fileNamesToken = false, fileNamesSignedIn = true),
        "b signed in" to ProofHolder(b, fileNamesToken = false, fileNamesSignedIn = true),
        "b, a stale file" to ProofHolder(b, fileNamesToken = false, fileNamesSignedIn = false),
    )

    private fun proof(account: ID16, endedMs: ULong = 1u, holder: ProofHolder = none) = Event.Answered(ProofWord.Proof(account, endedMs), holder)

    /** Everything that an honest server and the sweeps can bring for a token of a. */
    private val honest = holders.flatMap { (name, holder) ->
        listOf("found, $name" to Event.Found(holder), "cannot say, $name" to Event.Answered(ProofWord.CannotSay, holder), "proof, $name" to proof(a, holder = holder))
    }

    private fun run(events: List<Event>) = events.fold(null as KeptProof?) { kept, event -> ResetProofs.entry(kept, event) }

    /** The account that the server named, when the file says something about somebody else. */
    private fun named(event: Event, isHere: (ProofHolder) -> Boolean) = event is Event.Answered && event.word is ProofWord.Proof && isHere(event.holder)
    private fun drops(event: Event) = named(event) { it.fileAccount == b && it.fileNamesSignedIn }

    private fun <T> orders(of: List<T>): List<List<T>> = if (of.size < 2) listOf(of) else of.indices.flatMap { at -> orders(of.filterIndexed { i, _ -> i != at }).map { listOf(of[at]) + it } }

    @Test fun everyOrderOfHonestEventsKeepsTheToken() {
        var longest = honest.map { listOf(it) }
        val all = longest.toMutableList()
        repeat(2) { longest = longest.flatMap { before -> honest.map { before + it } }; all += longest }
        assertEquals(15 + 225 + 3375, all.size)
        for (sequence in all) {
            val events = sequence.map { it.second }
            val name = sequence.joinToString(" then ") { it.first }
            val end = run(events)
            val isDropped = events.any(::drops)
            if (end != null) {
                assertTrue(end.account == a || !end.isProof && end.account == unknown, "a Start Fresh of a would not send it: $name")
            } else {
                val last = events.indexOfLast(::drops)
                assertTrue(last >= 0, "lost: $name")
                assertTrue(events.drop(last + 1).all(::drops), "lost though found again: $name")
                assertTrue(run(events.take(last))?.isProof != true, "a proof went: $name")
            }
            if (isDropped) continue
            if (events.any { event -> named(event) { it.fileAccount == null || it.fileAccount == a } }) assertEquals(KeptProof(true, a), end, name)
            if (events.any { event -> named(event) { it.fileAccount == b && !it.fileNamesSignedIn } }) assertEquals(a, end?.account, name)
            for (order in orders(events)) assertEquals(end, run(order), "the order counts: $name")
        }
    }

    @Test fun theServersNoEndsWhatWasKept() {
        for ((name, event) in honest) assertNull(ResetProofs.entry(run(listOf(event)), Event.Answered(ProofWord.No, none)), name)
    }

    @Test fun anotherAccountNamedLaterChangesNoProof() {
        val kept = KeptProof(true, a)
        for ((name, holder) in holders) for (event in listOf(proof(b, holder = holder), Event.Answered(ProofWord.CannotSay, holder), Event.Found(holder))) assertEquals(kept, ResetProofs.entry(kept, event), name)
    }

    @Test fun eachPlaceATokenCanBeFoundInEndsRight() {
        fun check(end: KeptProof?, vararg events: Event) = assertEquals(end, run(events.toList()))
        val (_, mine, older, signedIn, stale) = holders.values.toList()
        check(KeptProof(true, a), Event.Found(mine), proof(a, holder = mine))
        check(KeptProof(true, a), Event.Found(none), proof(a))
        check(KeptProof(false, unknown), Event.Found(none), Event.Answered(ProofWord.CannotSay, none))
        check(KeptProof(false, a), Event.Found(stale), proof(a, holder = stale))
        check(KeptProof(true, a), Event.Found(stale), proof(a, holder = stale), proof(a))
        check(null, Event.Found(signedIn), proof(a, holder = signedIn))
        check(KeptProof(true, a), Event.Found(older), proof(a, holder = older))
    }

    // The room

    private val limit = FixedChoices.messagesResetProofLimit

    /** The names of a phone. [losesDeletes]: nothing goes, as when each delete fails. */
    private class Names(val there: LinkedHashSet<ProofName> = LinkedHashSet()) {
        var losesDeletes = false
        fun record(id: ID16, event: Event?, nowMs: ULong) {
            val plan = ResetProofs.plan(there, nowMs, if (event == null) null else id, event)
            plan.write?.let { there += it }
            if (!losesDeletes) there -= (plan.gone.flatten() + plan.hidden).toSet()
        }
        val kept get() = there.groupBy { it.id }.values.map { ResetProofs.kept(it)!! }.sortedWith(compareByDescending<ProofName> { it.isProof }.thenByDescending { it.keptAtMs })
        fun proofs() = kept.filter { it.isProof }.map { it.id }
        fun toAsk() = kept.filter { !it.isProof }.map { it.id }
    }

    private fun id(number: Int) = ID16(1u, number.toULong())
    private fun found(account: ID16) = Event.Found(ProofHolder(account, fileNamesToken = true))
    private fun full(count: Int = limit) = Names().also { names -> repeat(count) { names.record(id(it), proof(a, (1_000 + it).toULong()), (1_000 + it).toULong()) } }

    @Test fun theNewestStayWhateverTheClockSays() {
        val names = full(limit + 1)
        assertEquals((1..limit).reversed().map(::id), names.proofs())
        names.record(id(limit), proof(a, 20_000u), 20_000u)
        names.record(id(limit), found(a), 20_000u)
        assertEquals((1..limit).reversed().map(::id), names.proofs())
        names.record(id(50), proof(a, 90_000u), nowMs = 1u)
        assertEquals(listOf(id(50)) + (2..limit).reversed().map(::id), names.proofs(), "the phone's clock decided")
    }

    @Test fun oneToAskAboutStandsBehindAllOthersWhateverTheClockSays() {
        val names = Names()
        names.record(id(1), found(a), 9_000u)
        names.record(id(2), found(a), 1u)
        assertEquals(listOf(id(2), id(1)), names.toAsk())
    }

    /** Its place is when the server ended its session, not when it was answered. */
    @Test fun aTokenThatIsNamedAProofTakesItsOwnPlace() {
        for (count in listOf(limit - 1, limit)) {
            val names = Names()
            names.record(id(100), found(a), 1u)
            repeat(count) { names.record(id(it), proof(a, (2_000 + it).toULong()), 2_000u) }
            names.record(id(100), proof(a, 1_500u), 9_000u)
            assertEquals((0 until count).reversed().map(::id) + listOf(id(100)).filter { count < limit }, names.proofs())
            assertTrue(names.there.size <= limit)
        }
    }

    @Test fun oneTokenHasOnePlaceWhoeverIsNamed() {
        val names = Names()
        names.record(id(1), proof(a, 1u), 1u)
        names.record(id(2), proof(b, 2u), 2u)
        repeat(limit) { names.record(id(2), proof(id(10 + it), 3u), 3u) }
        assertEquals(setOf(id(1) to a, id(2) to b), names.there.map { it.id to it.account }.toSet())
    }

    @Test fun aTokenOfNobodyTakesTheAccountOnceAndKeepsItsPlace() {
        val names = Names()
        names.record(id(1), Event.Found(none), 1_000u)
        names.record(id(1), found(a), 5_000u)
        names.record(id(1), found(b), 9_000u)
        assertEquals(listOf(ProofName(false, a, 1_000u, id(1))), names.there.toList())
    }

    /** What failed deletes and deaths leave, the next look at the vault ends, and nothing newer goes for it. */
    @Test fun theNextPlanEndsWhatWasLeft() {
        val names = full()
        names.losesDeletes = true
        names.record(id(limit), proof(a, 5_000u), 5_000u)
        assertEquals(limit + 1, names.there.size)
        names.losesDeletes = false
        val late = Names(LinkedHashSet(names.there))
        names.record(id(0), null, 6_000u)
        // The answer for the one that was to go does not bring it back either.
        late.record(id(0), proof(a, 1_000u), 6_000u)
        late.record(id(0), Event.Found(none), 6_001u)
        late.record(id(0), proof(a, 1_000u), 6_002u)
        for (all in listOf(names, late)) assertEquals((1..limit).toSet(), all.proofs().map { it.lo.toInt() }.toSet())
    }

    @Test fun aMoveThatWasCutShortCountsAsOneToken() {
        val names = Names()
        repeat(limit) { names.record(id(it), Event.Found(none), (1_000 + it).toULong()) }
        val moved = names.there.first { it.id == id(3) }
        names.there += moved.copy(account = a)
        names.record(id(0), null, 9_000u)
        assertEquals((0 until limit).map(::id).toSet(), names.toAsk().toSet())
        assertEquals(listOf(a), names.there.filter { it.id == id(3) }.map { it.account })
    }

    /** The hidden names of a token go before the one that counts, so none of them ever stands alone. */
    @Test fun thePlanNamesEveryNameOfWhatGoes() {
        val names = listOf(ProofName(false, unknown, 1u, id(1)), ProofName(true, a, 1u, id(1)))
        val plan = ResetProofs.plan(names, 5u, id(1), Event.Answered(ProofWord.No, none))
        assertEquals(names.toSet(), plan.gone.single().toSet())
        assertEquals(names[1], ResetProofs.kept(plan.gone.single()))
        assertNull(plan.write)
        assertNotNull(ResetProofs.plan(names, 5u).hidden.single { it == names[0] })
    }
}
