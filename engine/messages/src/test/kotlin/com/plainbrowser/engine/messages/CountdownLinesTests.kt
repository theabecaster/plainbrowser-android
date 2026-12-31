package com.plainbrowser.engine.messages

import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.engine.messages.CountdownCard.NONE
import com.plainbrowser.engine.messages.CountdownCard.NOW
import com.plainbrowser.engine.messages.CountdownPhase.CANCELLED
import com.plainbrowser.engine.messages.CountdownPhase.REPLACED
import com.plainbrowser.engine.messages.CountdownPhase.UNSENT
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** The store's half of the countdown's card and reminder (docs/plan/05, 2.6 and 2.19). */
class CountdownLinesTests {
    private val end = 1_000_000L
    private val later = end + 5.minutes.inWholeMilliseconds
    /** The phone's clock is this much ahead of the server's. */
    private val ahead = 77_000L

    private fun runs(rev: Int, endsAt: Long) = CountdownChange("k", rev, CountdownPhase.RUNNING, endsAt, CountdownCard.RUNNING)
    private fun ends(phase: CountdownPhase) = CountdownChange("k", if (phase == UNSENT) 20 else 10, phase, end, NONE)
    private fun server(now: Long) = CountdownTimes(now, now + ahead)
    /** No answer came since the phone was started. */
    private fun phone(now: Long) = CountdownTimes(null, now + ahead)

    private fun withLines(body: suspend (suspend (CountdownLines.() -> Any?) -> Any?) -> Unit) = withStore { store ->
        body { step -> store.write { CountdownLines(it, 1).step() } }
    }

    @Test fun onlyAHigherNumberIsNews() = withLines { go ->
        assertEquals(true, go { want(runs(0, end), end + ahead, 0) })
        assertEquals(true, go { want(runs(2, later), later + ahead, 0) })
        for (old in listOf(runs(0, end), runs(1, end), runs(2, end))) assertEquals(false, go { want(old, null, 0) })
        assertEquals(runs(2, later), go { line("k")!!.wanted })
        assertEquals(Deadline("k", 2, later, later + ahead, null), go { deadline("k") })
        assertEquals(true, go { want(ends(CANCELLED), later + ahead, 0) })
        for (late in listOf(runs(3, later), ends(REPLACED))) assertEquals(false, go { want(late, later + ahead, 0) })
        assertNull(go { deadline("k") }, "an ending has no reminder, whoever asks for one")
        assertEquals(true, go { want(ends(UNSENT), null, 0) })
        assertEquals(UNSENT, go { line("k")!!.wanted.phase })
        // Not even an answer that comes late.
        val _ = go { remind("k", 0, end, end) }
        assertNull(go { deadline("k") })
    }

    /** An ending before the start: the line stands, and the push of the start makes nothing. */
    @Test fun anEndingThatComesFirstStays() = withLines { go ->
        assertEquals(true, go { want(ends(CANCELLED), null, 0) })
        assertEquals(false, go { want(runs(0, end), end + ahead, 0) })
        assertEquals(emptyList<Deadline>(), go { deadlines() })
    }

    /** Whatever fails between the two rows, there is neither. */
    @Test fun theLineAndItsReminderAreWrittenTogether() = withStore { store ->
        for (table in listOf("android_deadline", "android_countdown")) {
            store.write { it.execute("CREATE TEMP TRIGGER stop BEFORE INSERT ON main.$table BEGIN SELECT RAISE(ABORT, 'stop'); END") }
            val _ = assertThrows<com.plainbrowser.core.sqlite.DatabaseException> {
                kotlinx.coroutines.runBlocking { store.write { CountdownLines(it, 1).want(runs(0, end), end + ahead, 0) } }
            }
            assertEquals(listOf(0L, 0L), store.read { db -> listOf("android_countdown", "android_deadline").map { db.long("SELECT count(*) FROM $it") } })
            store.write { it.execute("DROP TRIGGER temp.stop") }
        }
    }

    @Test fun aReminderRingsOnceForEachEnd() = withLines { go ->
        val _ = go { want(runs(0, end), end + ahead, 0) }
        val first = Deadline("k", 0, end, end + ahead, null)
        assertEquals(Ring.Ahead(first), go { ring("k", server(end - 1), false, 0) })
        assertEquals(Ring.Now(first, 0, NOW), go { ring("k", server(end), false, 0) })
        // The alarm, its job and the timer come together.
        repeat(2) { assertEquals(Ring.None, go { ring("k", server(end), false, 0) }) }
        assertEquals(NOW, go { line("k")!!.wanted.card })
        assertEquals(emptyList<Deadline>(), go { deadlines() })
        // A late +5: it runs again, and rings at its new end.
        assertEquals(true, go { want(runs(1, later), later + ahead, 0) })
        val second = Deadline("k", 1, later, later + ahead, end)
        assertEquals(listOf(second), go { deadlines() })
        assertEquals(Ring.Ahead(second), go { ring("k", server(end + 1), false, 0) })
        assertEquals(Ring.Now(second, 0, NOW), go { ring("k", server(later), false, 0) })
        assertEquals(Ring.None, go { ring("k", server(later), false, 0) })
    }

    /** The mark is the end's, not the row's: the same end written again does not ring again. */
    @Test fun theSameEndAgainKeepsItsMark() = withLines { go ->
        val _ = go { want(runs(0, end), end + ahead, 0) }
        val _ = go { ring("k", server(end), false, 0) }
        val _ = go { remind("k", 0, end, end + ahead) }
        assertEquals(Ring.None, go { ring("k", server(end), false, 0) })
    }

    /** Whoever answers may have looked at the countdown before it was extended: the end stays where it is, on both clocks, and the reminder rings there. */
    @Test fun anOlderReminderMovesNoEndBack() = withLines { go ->
        val _ = go { want(runs(0, end), end + ahead, 0) }
        val _ = go { want(runs(1, later), null, 0) }
        assertNull(go { deadline("k") })
        val _ = go { remind("k", 0, end, end + ahead) }
        assertEquals(Deadline("k", 1, later, later + ahead, null), go { deadline("k") })
        assertTrue(go { ring("k", server(end), false, 0) } is Ring.Ahead)
        assertTrue(go { ring("k", server(later), false, 0) } is Ring.Now)
        // Without a line the reminder itself says how far it is, and a later end counts in both cases.
        for (key in listOf("k", "l")) {
            val _ = go { remind(key, 1, later + 5, later + 5 + ahead) }
            for (rev in 0..1) { val _ = go { remind(key, rev, end, end + ahead) } }
            // "k" has rung for the end before.
            assertEquals(Deadline(key, 1, later + 5, later + 5 + ahead, if (key == "k") later else null), go { deadline(key) })
        }
        val _ = go { remind("l", 0, end, null) }
        assertNull(go { deadline("l") })
    }

    /** The number says which word is the later one, not the end and not who comes first: the line, the reminder and what the store says agree, whichever way the end moved. */
    @Test fun theLaterChangeHoldsForLineAndReminder() {
        for ((old, new) in listOf(runs(0, end) to runs(1, later), runs(0, later) to runs(1, end))) {
            val right = Deadline("k", 1, new.endsAt, new.endsAt + ahead, null)
            withLines { go ->
                // The reminder has heard of the change before the line does.
                val _ = go { remind("k", 1, new.endsAt, new.endsAt + ahead) }
                for (rings in listOf(old.endsAt + ahead, null)) {
                    val _ = go { want(old, rings, 0) }
                    assertEquals(right, go { deadline("k") })
                }
                assertEquals(old, go { line("k")!!.wanted })
                assertTrue(go { ring("k", server(new.endsAt), false, 0) } is Ring.Now)
                assertEquals(new.copy(card = NOW), go { line("k")!!.wanted }, "it has rung for the later change, so the card says that")
                assertEquals(false, go { want(new, new.endsAt + ahead, 0) })
            }
            withLines { go ->
                val _ = go { want(old, old.endsAt + ahead, 0) }
                val _ = go { want(new, new.endsAt + ahead, 0) }
                val _ = go { remind("k", 0, old.endsAt, old.endsAt + ahead) }
                assertEquals(right, go { deadline("k") })
            }
            for ((one, other) in listOf(old to new, new to old)) assertEquals(new, CountdownLines.together(one, other))
        }
        // This person said no to the change that holds.
        withLines { go ->
            val _ = go { remind("k", 0, end, end + ahead) }
            val _ = go { want(runs(0, end), null, 0) }
            assertNull(go { deadline("k") })
        }
    }

    /** After a restart without a network there is only the phone's clock. */
    @Test fun withoutTheServersTimeThePhonesClockRings() = withLines { go ->
        val _ = go { want(runs(0, end), end + ahead, 0) }
        assertTrue(go { ring("k", phone(end - 1), false, 0) } is Ring.Ahead)
        assertTrue(go { ring("k", phone(end), false, 0) } is Ring.Now)
    }

    /** 14:59 after its end it says "Now"; 15:00 after, nothing. Both have rung. */
    @Test fun itIsNowForFifteenMinutes() {
        val quarter = 15.minutes.inWholeMilliseconds
        for ((late, card) in listOf(quarter - 1 to NOW, quarter to NONE)) withLines { go ->
            val _ = go { want(runs(0, end), end + ahead, 0) }
            assertEquals(late to card, (go { ring("k", server(end + late), false, 0) } as Ring.Now).run { this.late to this.card })
            assertEquals(card, go { line("k")!!.wanted.card })
            assertEquals(Ring.None, go { ring("k", server(end + late), false, 0) })
        }
    }

    @Test fun anEndedCountdownDoesNotRing() {
        for (phase in listOf(CANCELLED, REPLACED, UNSENT)) withLines { go ->
            val _ = go { want(runs(0, end), end + ahead, 0) }
            val _ = go { want(ends(phase), null, 0) }
            assertEquals(Ring.None, go { ring("k", server(end), false, 0) })
        }
        // Without a line the stored countdown is asked, and with one it is not.
        for (isOver in listOf(true, false)) withLines { go ->
            val _ = go { remind("k", 0, end, end + ahead) }
            assertEquals(isOver, go { ring("k", server(end), isOver, 0) } == Ring.None)
            assertEquals(!isOver, go { line("k") } != null)
        }
        withLines { go -> assertEquals(Ring.None, go { ring("k", server(end), false, 0) }) }
    }

    /** A row that this person does not want goes with the change that says so. */
    @Test fun anExtensionHasNoReminderForWhoeverSaidNo() = withLines { go ->
        val _ = go { want(runs(0, end), end + ahead, 0) }
        val _ = go { want(runs(1, later), null, 0) }
        assertNull(go { deadline("k") })
        val _ = go { want(runs(2, later + 1), later + ahead, 0) }
        assertEquals(1, (go { deadlines() } as List<*>).size)
        val _ = go { remind("k", 2, later, null) }
        assertEquals(Ring.None, go { ring("k", server(later), false, 0) })
    }

    @Test fun theNearestReminderComesFirst() = withLines { go ->
        for ((key, at) in listOf("b" to later, "a" to later, "c" to end)) { val _ = go { remind(key, 0, at, at) } }
        assertEquals(listOf("c", "a", "b"), (go { deadlines() } as List<*>).map { (it as Deadline).key })
    }

    @Test fun aCardIsBehindUntilItsVeryFormIsConfirmed() = withLines { go ->
        val _ = go { want(runs(1, end), null, 0) }
        assertEquals(true, go { line("k")!!.isBehind })
        for ((applied, isBehind) in listOf(
            AppliedCard(0, end, CountdownCard.RUNNING) to true, AppliedCard(1, later, CountdownCard.RUNNING) to true, AppliedCard(1, end, NONE) to true,
            AppliedCard(1, end, CountdownCard.RUNNING) to false,
        )) {
            val _ = go { confirm("k", applied, 0) }
            assertEquals(applied to isBehind, go { line("k")!!.run { this.applied to this.isBehind } })
        }
    }

    /** A swiped card stays away through an extension. "Now" is another card. */
    @Test fun aSwipeHoldsUntilNow() = withLines { go ->
        val _ = go { want(runs(0, end), end + ahead, 0) }
        val _ = go { swipe("k", 0) }
        val _ = go { want(runs(1, later), later + ahead, 0) }
        assertEquals(true, go { line("k")!!.isSwiped })
        val _ = go { ring("k", server(later), false, 0) }
        assertEquals(false, go { line("k")!!.isSwiped })
    }

    @Test fun aLineGoesEightHoursAfterItsLastWriteUnlessItsCardIsBehind() = withLines { go ->
        val hour = 1.hours.inWholeMilliseconds
        val _ = go { want(runs(0, end), end + ahead, 0) }
        val _ = go { sweep(server(0), 30 * hour) }
        assertTrue(go { line("k") } != null, "nobody knows what the system has")
        val _ = go { confirm("k", AppliedCard(0, end, CountdownCard.RUNNING), 2 * hour) }
        val _ = go { sweep(server(0), 10 * hour - 1) }
        assertTrue(go { line("k") } != null)
        val _ = go { sweep(server(0), 10 * hour) }
        assertNull(go { line("k") })
        assertTrue(go { deadline("k") } != null, "it has not rung")
    }

    @Test fun aLineOfAClockThatWasSetBackGoesToo() = withLines { go ->
        val hour = 1.hours.inWholeMilliseconds
        val _ = go { want(ends(CANCELLED), null, 9_000 * hour) }
        val _ = go { confirm("k", AppliedCard(10, end, NONE), 9_000 * hour) }
        val _ = go { sweep(server(0), hour) }
        val _ = go { sweep(server(0), 9 * hour) }
        assertNull(go { line("k") })
    }

    @Test fun aReminderGoesAQuarterOfAnHourAfterItRang() = withLines { go ->
        val quarter = 15.minutes.inWholeMilliseconds
        val _ = go { want(runs(0, end), end + ahead, 0) }
        val _ = go { sweep(server(end + quarter), 0) }
        assertTrue(go { deadline("k") } != null, "it has not rung")
        val _ = go { ring("k", server(end), false, 0) }
        val _ = go { sweep(server(end + quarter - 1), 0) }
        assertTrue(go { deadline("k") } != null)
        val _ = go { sweep(phone(end + quarter), 0) }
        assertNull(go { deadline("k") })
    }

    @Test fun anotherGenerationSeesNothingOfIt() = withStore { store ->
        store.write { val _ = CountdownLines(it, 1).want(runs(0, end), end + ahead, 0) }
        store.write { db ->
            val lines = CountdownLines(db, 2)
            assertEquals(listOf(null, emptyList<Any>(), emptyList<Any>(), Ring.None), listOf(lines.line("k"), lines.lines(), lines.deadlines(), lines.ring("k", server(end), false, 0)))
            assertTrue(lines.want(runs(0, end), null, 0))
        }
        assertEquals(1, store.read { CountdownLines(it, 1).deadlines() }.size)
    }

    @Test fun anEndingOfEitherSideStandsElseTheLaterEnd() {
        for ((one, other) in listOf(runs(1, end) to runs(1, later), runs(1, later) to runs(1, end))) assertEquals(later, CountdownLines.together(one, other).endsAt)
        for ((one, other) in listOf(runs(3, later) to ends(CANCELLED), ends(CANCELLED) to runs(3, later))) assertEquals(CANCELLED, CountdownLines.together(one, other).phase)
        // Whatever its number says.
        val early = ends(CANCELLED).copy(rev = 0)
        for ((one, other) in listOf(runs(3, later) to early, early to runs(3, later))) assertEquals(CANCELLED, CountdownLines.together(one, other).phase)
        assertEquals(UNSENT, CountdownLines.together(ends(CANCELLED), ends(UNSENT)).phase)
        assertEquals(UNSENT, CountdownLines.together(ends(UNSENT), ends(CANCELLED)).phase)
    }

    /** A process that dies after the ring's one transaction has rung: the next start finds the card behind, and no second ring. */
    @Test fun theMarkAndTheCardAreWrittenTogether() = withStore { store ->
        store.write { val _ = CountdownLines(it, 1).want(runs(0, end), end + ahead, 0) }
        store.write { it.execute("CREATE TEMP TRIGGER stop BEFORE UPDATE ON main.android_countdown BEGIN SELECT RAISE(ABORT, 'stop'); END") }
        val _ = assertThrows<com.plainbrowser.core.sqlite.DatabaseException> {
            kotlinx.coroutines.runBlocking { store.write { CountdownLines(it, 1).ring("k", server(end), false, 0) } }
        }
        assertFalse(store.read { CountdownLines(it, 1).deadline("k") }!!.hasRung)
        store.write { it.execute("DROP TRIGGER temp.stop") }
        val _ = store.write { CountdownLines(it, 1).ring("k", server(end), false, 0) }
        assertEquals(1L, store.read { db -> db.fetchOne("SELECT count(*) FROM android_deadline WHERE rung_for = ?", arguments(end)) { it.long(0) } })
    }
}
