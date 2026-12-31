package com.plainbrowser.engine.messages

import com.plainbrowser.engine.messages.RowStage.FALLBACK
import com.plainbrowser.engine.messages.RowStage.PICTURE
import com.plainbrowser.engine.messages.RowStage.WORDS
import kotlin.random.Random
import kotlin.time.Duration.Companion.days
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The tests of docs/plan/05, 2.6, for the half of the ledger that is in the store: which steps may follow each other, and what outlives what. */
class RowLedgerTests {
    private val push = byteArrayOf(1, 2, 3)
    private fun at(seq: Long, stage: RowStage = WORDS) = RowPlace(seq, stage)

    /** Each step in a transaction of its own, as the caller has it. */
    private class Ledger(private val store: MessagesStore, private val generation: Long = 1) {
        suspend fun <T> go(kind: Write = Write.LASTING, body: RowLedger.() -> T) = store.write(kind) { RowLedger(it, generation).body() }
        /** Intended, posted and confirmed. Null if it may not be posted. */
        suspend fun post(place: RowPlace, sounds: Boolean = true) = go { intend("a", place, byteArrayOf(1), sounds, 0) }?.also { go(Write.LIGHT) { confirm("a", place) } }
        suspend fun line() = go { line("a") }
        suspend fun shown() = line()?.shown
    }

    private fun withLedger(body: suspend Ledger.() -> Unit) = withStore { Ledger(it).body() }

    @Test fun aRowGoesForwardAndSoundsOnce() = withLedger {
        assertEquals(RowPost(at(1, FALLBACK), false), post(at(1, FALLBACK), sounds = false))
        assertEquals(RowPost(at(1), true), post(at(1)))
        assertEquals(RowPost(at(1, PICTURE), false), post(at(1, PICTURE)))
        for (again in listOf(at(1, FALLBACK), at(1), at(1, PICTURE), at(0, PICTURE))) assertNull(post(again), "$again")
        assertEquals(RowPost(at(2, FALLBACK), true), post(at(2, FALLBACK)))
        assertEquals(at(2, FALLBACK), shown())
    }

    /** Two jobs that end in reverse order. The older one may still sound, if nothing has. */
    @Test fun anOlderMessageNeverTakesTheRow() = withLedger {
        val _ = post(at(1, FALLBACK), sounds = false)
        val _ = post(at(2, FALLBACK), sounds = false)
        assertNull(post(at(1, PICTURE)))
        assertEquals(listOf(true, false), List(2) { go { soundForOlder("a", 1, 0) } })
        assertEquals(RowPost(at(2), true), post(at(2)))
        assertFalse(go { soundForOlder("a", 1, 0) })
        assertFalse(go { soundForOlder("nobody", 1, 0) })
        assertEquals(at(2), shown())
        // One that was read has no sound left.
        val _ = post(at(3), sounds = false)
        val _ = go { read("a", 3, 0) }
        assertFalse(go { soundForOlder("a", 3, 0) })
    }

    /** The process dies between the intent and the confirmation: the next start knows what to look for, has the push, and posts it without a sound. */
    @Test fun whatWasIntendedAndNotConfirmedIsBehind() = withLedger {
        assertEquals(RowPost(at(5), true), go { intend("a", at(5), push, true, 0) })
        val line = go { behind() }.single()
        assertEquals(listOf("a", at(5), null, push.toList()), listOf(line.tag, line.wanted, line.shown, line.source?.toList()))
        assertEquals(RowPost(at(5), false), go { intend("a", at(5), line.source, true, 0) })
        // It did not stand there and an older one comes: the wanted one is still the row's.
        assertNull(go { intend("a", at(4), push, true, 0) })
        go { confirm("a", at(5)) }
        assertEquals(emptyList<RowLine>(), go { behind() })
        assertNull(line()?.source, "a sealed push stays no longer than it is needed")
        assertNull(go { intend("a", at(5), push, true, 0) })
    }

    /** What was confirmed is not what is wanted by now: the source is still needed. */
    @Test fun aSourceStaysUntilItsRowIsShown() = withLedger {
        val _ = post(at(1, FALLBACK))
        val _ = go { intend("a", at(1), push, true, 0) }
        go { confirm("a", at(1, FALLBACK)) }
        assertEquals(push.toList(), line()?.source?.toList())
        assertTrue(line()!!.isBehind)
    }

    /** A swipe, a read and an unsend: the row goes, the ledger is swept, the process dies, and then the late job and the same push come. Also on day 7. */
    @Test fun nothingComesBack() {
        val ends = listOf<RowLedger.() -> Boolean>({ swipe("a", 3, 0) }, { read("a", 3, 0) }, { removeMessage("a", 3, 0) })
        for ((which, end) in ends.withIndex()) withLedger {
            val _ = post(at(3, FALLBACK))
            assertTrue(go { end() }, "$which: it must be cancelled")
            assertEquals(null to at(3, FALLBACK), line()!!.run { wanted to shown })
            go { confirm("a", null) }
            for (now in listOf(0L, 7.days.inWholeMilliseconds)) {
                go { sweep(emptySet(), now) }
                assertNull(post(at(3, PICTURE)), "$which at $now")
            }
            assertEquals(RowPost(at(4), true), post(at(4)), "$which: the next message shows")
        }
    }

    /**
     * Posted, and the confirmation was lost: the process died, or its [Write.LIGHT] went with the power. Then the message is read, unsent or swiped. The row may stand with a text
     * that must go, so it is taken back, by the next start too, and the line stays until that is confirmed.
     */
    @Test fun aRowThatWasPostedAndNotConfirmedIsTakenBack() {
        val ends = listOf<RowLedger.() -> Boolean>({ swipe("a", 3, 0) }, { read("a", 3, 0) }, { removeMessage("a", 3, 0) })
        for ((which, end) in ends.withIndex()) for (before in listOf(null, at(1))) withLedger {
            if (before != null) { val _ = post(before) }
            val _ = go { intend("a", at(3), push, true, 0) }
            assertTrue(go { end() }, "$which: it must be cancelled")
            go { sweep(emptySet(), 100.days.inWholeMilliseconds) }
            assertEquals(listOf(listOf(null, at(3), null)), go { behind() }.map { listOf(it.wanted, it.shown, it.source) }, "$which")
            assertTrue(go { end() }, "$which: again, as long as nobody has cancelled it")
            go { confirm("a", null) }
            assertEquals(emptyList<RowLine>(), go { behind() })
            assertFalse(go { end() })
        }
    }

    /** The row falls back to the message before, which was confirmed. The removed one may stand all the same, and the line is behind until the older row is confirmed anew. */
    @Test fun anOlderRowThatWasConfirmedHidesNoRemovedText() = withLedger {
        val _ = post(at(1))
        val _ = go { intend("a", at(3), push, true, 0) }
        assertTrue(go { removeMessage("a", 3, 0) })
        assertTrue(go { intend("a", at(1), push, false, 0) } != null)
        assertEquals(listOf(listOf(at(1), at(3))), go { behind() }.map { listOf(it.wanted, it.shown) })
        go { confirm("a", at(1)) }
        assertEquals(emptyList<RowLine>(), go { behind() })
    }

    @Test fun aRemovalBeforeItsPushHoldsToo() = withLedger {
        assertFalse(go { removeMessage("a", 3, 0) })
        assertFalse(go { read("b", 3, 0) })
        assertNull(post(at(3)))
        assertNull(go { intend("b", at(2), push, true, 0) })
        // An unsent message is one message, and no position.
        assertEquals(RowPost(at(2), true), post(at(2)))
    }

    /** 1 and 2 are shown and 2 is unsent: 1 stands again, but not if it was read. A late job of 2 changes nothing. */
    @Test fun theMessageBeforeAnUnsentOneMayStandAgain() {
        for (wasRead in listOf(false, true)) withLedger {
            val _ = post(at(1))
            val _ = post(at(2))
            if (wasRead) assertFalse(go { read("a", 1, 0) }, "2 is still to be seen")
            assertTrue(go { removeMessage("a", 2, 0) })
            assertEquals(if (wasRead) null else RowPost(at(1), false), post(at(1)))
            assertNull(post(at(2, PICTURE)))
        }
    }

    /** A read of what is older than the row leaves it, and a position never goes back. */
    @Test fun positionsOnlyMoveForward() = withLedger {
        val _ = post(at(7))
        assertFalse(go { read("a", 6, 0) })
        assertFalse(go { read("a", 2, 0) })
        assertFalse(go { swipe("a", 5, 0) })
        assertFalse(go { swipe("a", 1, 0) })
        assertEquals(Triple(6L, 5L, at(7)), line()!!.run { Triple(read, swiped, wanted) })
    }

    /** The screen's half is empty when the row is gone. The other one goes 8 days after it last changed, and not while a job of the tag is open. */
    @Test fun bothHalvesGoAtTheirOwnTime() = withLedger {
        val day = 1.days.inWholeMilliseconds
        val _ = post(at(1))
        go { sweep(emptySet(), 20 * day) }
        assertTrue(line() != null, "it is on screen")
        val _ = go { read("a", 1, 2 * day) }
        go { sweep(emptySet(), 20 * day) }
        assertTrue(line() != null, "the system may still have it")
        go { confirm("a", null) }
        assertEquals(listOf(null, null, null), line()!!.run { listOf(wanted, shown, source) })
        go { sweep(emptySet(), 10 * day - 1) }
        assertTrue(line() != null)
        go { sweep(setOf("a"), 10 * day) }
        assertTrue(line() != null, "a job is open")
        val _ = go { removeMessage("a", 9, 3 * day) }
        go { sweep(emptySet(), 11 * day - 1) }
        assertTrue(line() != null, "it changed on day 3")
        go { sweep(emptySet(), 11 * day) }
        assertNull(line())
    }

    /** With a clock that was years ahead it would otherwise stay for years. */
    @Test fun aClockThatWasSetBackKeepsNothingForLong() = withLedger {
        val day = 1.days.inWholeMilliseconds
        val _ = go { read("a", 1, 900 * day) }
        go { sweep(emptySet(), 10 * day) }
        go { sweep(emptySet(), 18 * day - 1) }
        assertTrue(line() != null)
        go { sweep(emptySet(), 18 * day) }
        assertNull(line())
    }

    @Test fun anotherGenerationHasLinesOfItsOwn() = withStore { store ->
        val (old, new) = listOf(Ledger(store, 1), Ledger(store, 2))
        val _ = old.post(at(5))
        assertNull(new.line())
        assertEquals(RowPost(at(1), true), new.post(at(1)))
        val _ = new.go { read("a", 9, 0) }
        assertEquals(at(5) to 0L, old.line()!!.run { wanted to read })
    }

    /**
     * Any order of pushes, jobs, reads, swipes and unsends, with the process dying between any two steps. The walk keeps its own books of what a person may see:
     * nothing that is over is ever posted, a message sounds once at most, and a row never goes back to an older message while a newer one may be seen.
     */
    @Test fun anyOrderKeepsTheRules() = withStore { store ->
        for (seed in 1..300) {
            val random = Random(seed)
            val ledger = Ledger(store, seed.toLong())
            val gone = HashSet<Long>()
            var (done, sounded) = 0L to 0L
            var screen: RowPlace? = null
            val story = ArrayList<String>()
            suspend fun put(place: RowPlace) {
                val wasBehind = ledger.line()?.isBehind ?: false
                val post = ledger.go { intend("a", place, push, true, 0) }
                story += "$place $post"
                val standing = screen?.takeIf { it.seq > done && it.seq !in gone }
                if (post == null) return
                assertTrue(place.seq > done && place.seq !in gone, "$seed: over, $story")
                assertTrue(standing == null || place > standing || wasBehind && place == standing, "$seed: back, $story")
                if (post.sounds) { assertTrue(place.seq > sounded, "$seed: twice, $story"); sounded = place.seq }
                if (random.nextInt(4) == 0) { story += "died before the post"; return }
                screen = place
                if (random.nextInt(4) == 0) { story += "died after the post"; return }
                ledger.go { confirm("a", place) }
            }
            suspend fun cancel(mustGo: Boolean) {
                if (!mustGo || random.nextInt(4) == 0) return
                screen = null
                ledger.go { confirm("a", null) }
            }
            /** A start: what stands is confirmed, what does not is judged again. */
            suspend fun repair() = ledger.go { behind() }.forEach { line ->
                story += "repair ${line.wanted}"
                val wanted = line.wanted
                if (wanted == null) { screen = null; ledger.go { confirm("a", null) } }
                else if (screen == wanted) ledger.go { confirm("a", wanted) } else put(wanted)
            }
            repeat(25) {
                val seq = random.nextLong(1, 6)
                when (random.nextInt(8)) {
                    0 -> { story += "read $seq"; val must = ledger.go { read("a", seq, 0) }; done = maxOf(done, seq); cancel(must) }
                    1 -> screen?.let { story += "swipe"; val must = ledger.go { swipe("a", it.seq, 0) }; done = maxOf(done, it.seq); screen = null; cancel(must) }
                    2 -> { story += "gone $seq"; val must = ledger.go { removeMessage("a", seq, 0) }; gone += seq; cancel(must) }
                    3 -> repair()
                    else -> put(at(seq, RowStage.entries.random(random)))
                }
            }
            // A start that dies nowhere puts everything right.
            repeat(40) { repair() }
            val line = ledger.line()
            assertEquals(line?.wanted, screen, "$seed: $story")
            assertFalse(line?.isBehind ?: false, "$seed: $story")
        }
    }
}
