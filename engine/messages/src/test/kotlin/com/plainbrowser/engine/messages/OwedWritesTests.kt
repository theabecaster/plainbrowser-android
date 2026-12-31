package com.plainbrowser.engine.messages

import com.plainbrowser.core.signposts.WriteFailures
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.ResultCode
import com.plainbrowser.core.sqlite.arguments
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** What the disk refuses is kept and written later (MS-622). The disk refuses as long as a test says so. */
@OptIn(ExperimentalCoroutinesApi::class)
class OwedWritesTests {
    private class Disk(val test: CoroutineScope, val store: AccountStore, val life: CoroutineScope, isStubborn: Boolean) {
        /** The waits as they are asked for. Each ends when the test says so. */
        val waits = Channel<Pair<Duration, CompletableDeferred<Unit>>>(Channel.UNLIMITED)
        val owed = OwedWrites(life, store) { time -> CompletableDeferred<Unit>().let { val _ = waits.trySend(time to it); if (isStubborn) withContext(NonCancellable) { it.await() } else it.await() } }
        @Volatile var refuses = false
        val tries = AtomicInteger()

        fun draft(text: String) = { db: Database ->
            val _ = tries.incrementAndGet()
            db.execute("DELETE FROM friend")
            db.execute("INSERT INTO friend VALUES (?, 'draft')", arguments(text))
            if (refuses) throw DatabaseException(ResultCode.FULL)
        }

        suspend fun drafts() = store.read { it.texts("SELECT account_id FROM friend") }
        suspend fun untilStored() = withTimeout(10.seconds) { while (!owed.isEmpty) yield() }
    }

    private fun withDisk(isStubborn: Boolean = false, body: suspend Disk.() -> Unit) = withStore { messages ->
        coroutineScope {
            val life = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
            Disk(this, AccountStore(messages), life, isStubborn).body()
            life.cancel()
        }
    }

    /** 15, 30, 60, 120, 240, 480 s, and 480 again and again. After a success they begin anew. */
    @Test fun whatIsRefusedIsWrittenLaterHoweverLongItTakes() = withDisk {
        for (round in 1..2) {
            refuses = true
            assertFalse(owed.write("a", draft("$round")))
            val ladder = listOf(15, 30, 60, 120, 240, 480, 480, 480)
            for ((index, seconds) in ladder.withIndex()) {
                val (wait, end) = waits.receive()
                assertEquals(seconds.seconds, wait)
                assertTrue(waits.isEmpty, "one timer at a time")
                assertEquals(index + 1, tries.get())
                if (index == ladder.lastIndex) refuses = false
                val _ = end.complete(Unit)
            }
            untilStored()
            assertEquals(listOf("$round"), drafts())
            assertTrue(waits.isEmpty)
            tries.set(0)
        }
    }

    @Test fun aConnectTriesAtOnce() = withDisk {
        refuses = true
        val _ = owed.write("a", draft("one"))
        owed.tryAgain()
        assertFalse(owed.isEmpty)
        refuses = false
        owed.tryAgain()
        assertTrue(owed.isEmpty)
        assertEquals(listOf("one"), drafts())
        assertEquals(3, tries.get())
    }

    /** The newer draft is stored, and the older one is not written over it. */
    @Test fun aNewerOneBeatsAnOlderRetry() = withDisk {
        refuses = true
        val _ = owed.write("a", draft("one"))
        refuses = false
        assertTrue(owed.write("a", draft("two")))
        owed.tryAgain()
        assertEquals(listOf("two"), drafts())
        // And of two that were refused, the newer one is kept.
        refuses = true
        for (text in listOf("three", "four")) { val _ = owed.write("a", draft(text)) }
        refuses = false
        owed.tryAgain()
        assertEquals(listOf("four"), drafts())
        assertTrue(owed.isEmpty)
    }

    /** The older one waits for its turn while the newer one is given: it finds that inside its own transaction. */
    @Test fun anOlderWriteUnderWayGivesWay() = withDisk {
        val inside = CompletableDeferred<Unit>()
        val go = CountDownLatch(1)
        val blocker = test.launch { store.write { val _ = inside.complete(Unit); go.await() } }
        inside.await()
        val older = test.async(start = CoroutineStart.UNDISPATCHED) { owed.write("a", draft("one")) }
        val newer = test.async(start = CoroutineStart.UNDISPATCHED) { owed.write("a", draft("two")) }
        go.countDown()
        blocker.join()
        assertEquals(listOf(true, true), listOf(older.await(), newer.await()))
        assertEquals(1, tries.get(), "the older one wrote nothing")
        assertEquals(listOf("two"), drafts())
    }

    @Test fun otherKeysDoNotStandInItsWay() = withDisk {
        refuses = true
        val _ = owed.write("a") { db -> db.execute("INSERT INTO friend VALUES ('a', 'h')"); if (refuses) throw DatabaseException(ResultCode.IOERR) }
        val _ = owed.write("b") { db -> db.execute("INSERT INTO friend VALUES ('b', 'h')"); if (refuses) throw DatabaseException(ResultCode.BUSY) }
        // One timer for both.
        val _ = waits.receive()
        repeat(100) { yield() }
        assertTrue(waits.isEmpty)
        refuses = false
        owed.tryAgain()
        assertEquals(listOf("a", "b"), drafts().sortedBy { it })
    }

    /** A send uses up the draft: the owed one does not come back, and one typed after it does. */
    @Test fun aSentDraftDoesNotComeBack() = withDisk {
        refuses = true
        val _ = owed.write("a", draft("sent"))
        owed.take("a") { it.execute("DELETE FROM friend") }
        assertTrue(owed.isEmpty)
        refuses = false
        owed.tryAgain()
        assertEquals(emptyList<String?>(), drafts())
        assertTrue(owed.write("a", draft("next")))
        assertEquals(listOf("next"), drafts())
    }

    /** The pass that writes what is owed has begun, and the draft is still to come in it, when the send uses the draft up. */
    @Test fun aDraftThatIsSentDuringAPassDoesNotComeBack() = withDisk {
        val inside = CompletableDeferred<Unit>()
        val go = CountDownLatch(1)
        refuses = true
        val _ = owed.write("first") { if (refuses) throw DatabaseException(ResultCode.FULL); val _ = inside.complete(Unit); go.await() }
        val _ = owed.write("a", draft("sent"))
        refuses = false
        val pass = test.launch { owed.tryAgain() }
        inside.await()
        val send = test.async(start = CoroutineStart.UNDISPATCHED) { owed.take("a") { it.execute("DELETE FROM friend") } }
        go.countDown()
        send.await()
        pass.join()
        assertEquals(emptyList<String?>(), drafts())
        assertTrue(owed.isEmpty)
    }

    /** The send itself was refused: nothing was sent, and the draft is still owed. */
    @Test fun aSendThatFailsLeavesTheDraftOwed() = withDisk {
        refuses = true
        val _ = owed.write("a", draft("one"))
        val _ = assertThrows<DatabaseException> { runBlocking { owed.take("a") { throw DatabaseException(ResultCode.FULL) } } }
        assertFalse(owed.isEmpty)
        refuses = false
        owed.tryAgain()
        assertEquals(listOf("one"), drafts())
        // What was typed while the send was under way is newer than it.
        refuses = true
        val inside = CompletableDeferred<Unit>()
        val go = CountDownLatch(1)
        val send = test.launch { owed.take("a") { db -> db.execute("DELETE FROM friend"); val _ = inside.complete(Unit); go.await() } }
        inside.await()
        val typed = test.async(start = CoroutineStart.UNDISPATCHED) { owed.write("a", draft("two")) }
        go.countDown()
        send.join()
        assertFalse(typed.await())
        refuses = false
        owed.tryAgain()
        assertEquals(listOf("two"), drafts())
    }

    /**
     * A statement or a row that is wrong is wrong at each try, and so is any other fault of Plain's. It is given up, the first time or later, with a trace and nothing thrown: from
     * inside the timer it would end the app.
     */
    @Test fun aFaultOfPlainsIsGivenUp() {
        val faults = listOf<(Database) -> Unit>(
            { it.execute("INSERT INTO friend VALUES (NULL, NULL)") }, { it.execute("no SQL") }, { error("a fault") }, { throw DatabaseException(ResultCode.READONLY) },
        )
        for ((which, fault) in faults.withIndex()) for (isLater in listOf(false, true)) withDisk {
            val before = WriteFailures.count
            refuses = isLater
            val end = owed.write("a") { db -> if (refuses) throw DatabaseException(ResultCode.FULL) else fault(db) }
            assertFalse(end)
            if (isLater) {
                refuses = false
                val _ = waits.receive().second.complete(Unit)
                untilStored()
            }
            assertTrue(owed.isEmpty, "$which")
            assertEquals(before + 1, WriteFailures.count, "$which")
            // The key is as good as before, and the timer too.
            assertTrue(owed.write("a", draft("next")))
            assertTrue(waits.isEmpty)
        }
    }

    /** What may pass: the disk, a lock, the memory, and damage, which the store counts and the next start cures. */
    @Test fun whatTheDiskRefusesStaysOwed() {
        for (code in listOf(ResultCode.FULL, ResultCode.IOERR, ResultCode.CANTOPEN, ResultCode.BUSY, ResultCode.LOCKED, ResultCode.NOMEM, ResultCode.CORRUPT)) withDisk {
            assertFalse(owed.write("a") { throw DatabaseException(code) })
            assertFalse(owed.isEmpty, "$code")
        }
    }

    /** A connect has settled the debt that waited for 15 s. The next one waits for its own time, from the first wait on, and the old timer comes to nothing. */
    @Test fun aNewDebtHasItsOwnTimer() = withDisk {
        refuses = true
        val _ = owed.write("a", draft("one"))
        val (_, old) = waits.receive()
        refuses = false
        owed.tryAgain()
        repeat(100) { yield() }
        assertEquals(0, life.coroutineContext.job.children.count(), "nothing is owed, and something still waits")
        refuses = true
        val _ = owed.write("a", draft("two"))
        val second = withTimeoutOrNull(10.seconds) { waits.receive() }
        assertEquals(15.seconds, second?.first)
        val new = second!!.second
        val before = tries.get()
        val _ = old.complete(Unit)
        repeat(100) { yield() }
        assertEquals(before, tries.get(), "the old timer writes")
        refuses = false
        val _ = new.complete(Unit)
        untilStored()
        assertEquals(listOf("two"), drafts())
    }

    /** The timer of a settled debt was past its wait when it was called off. It must not take the place of the one after it, or two would wait. */
    @Test fun aTimerThatWakesTooLateChangesNothing() = withDisk(isStubborn = true) {
        refuses = true
        val _ = owed.write("a", draft("one"))
        val (_, old) = waits.receive()
        refuses = false
        owed.tryAgain()
        refuses = true
        val _ = owed.write("a", draft("two"))
        val (_, new) = waits.receive()
        val before = tries.get()
        val _ = old.complete(Unit)
        repeat(100) { yield() }
        val _ = owed.write("b", draft("three"))
        repeat(100) { yield() }
        assertEquals(before + 1, tries.get(), "the old timer writes")
        assertTrue(waits.isEmpty, "a second timer")
        refuses = false
        val _ = new.complete(Unit)
        untilStored()
    }

    /** The session ends while something is owed: with the first try after that nothing is kept and nothing waits. */
    @Test fun nothingIsOwedToASessionThatIsOver() = withDisk {
        refuses = true
        for (key in listOf("a", "b")) { val _ = owed.write(key, draft(key)) }
        val _ = waits.receive()
        store.retire()
        val _ = assertThrows<StoreRetired> { runBlocking { owed.tryAgain() } }
        assertTrue(owed.isEmpty)
        assertEquals(0, owed.keys, "a key that was not tried is remembered")
        repeat(100) { yield() }
        assertEquals(0, life.coroutineContext.job.children.count(), "something still waits")
    }

    /** A newer one that was stored or given up has taken the place of what was owed before it: nothing waits any more. */
    @Test fun aNewerOneSettlesTheDebt() = withDisk {
        refuses = true
        val _ = owed.write("a", draft("one"))
        refuses = false
        assertTrue(owed.write("a", draft("two")))
        assertTrue(owed.isEmpty)
    }

    /** A long session has thousands of keys, and nothing is kept of one whose writes have all landed. */
    @Test fun nothingIsRememberedOfWhatIsStored() = withDisk {
        for (n in 0 until 50) { val _ = owed.write("$n", draft("$n")); owed.take("$n") { } }
        assertEquals(0, owed.keys)
        refuses = true
        for (key in listOf("a", "b")) { val _ = owed.write(key, draft(key)) }
        assertEquals(2, owed.keys)
        owed.take("a") { }
        refuses = false
        owed.tryAgain()
        assertEquals(0, owed.keys)
    }

    /** A cancel of whoever gave it does not lose it. */
    @Test fun aCancelLosesNothing() = withDisk {
        val inside = CompletableDeferred<Unit>()
        val go = CountDownLatch(1)
        val blocker = test.launch { store.write { val _ = inside.complete(Unit); go.await() } }
        inside.await()
        val typed = test.launch(start = CoroutineStart.UNDISPATCHED) { val _ = owed.write("a", draft("one")) }
        typed.cancel()
        go.countDown()
        typed.join()
        blocker.join()
        assertEquals(listOf("one"), drafts())
    }

    @Test fun nothingIsWrittenAfterTheSession() = withDisk {
        refuses = true
        val _ = owed.write("a", draft("one"))
        refuses = false
        store.retire()
        val before = tries.get()
        val _ = assertThrows<StoreRetired> { runBlocking { owed.tryAgain() } }
        // With the session went what it owed, and nobody waits for it.
        assertTrue(owed.isEmpty)
        assertEquals(0, owed.keys)
        val _ = waits.receive().second.complete(Unit)
        val _ = assertThrows<StoreRetired> { runBlocking { owed.write("a", draft("two")) } }
        assertEquals(before, tries.get())
        assertTrue(waits.isEmpty)
        assertEquals(0, owed.keys)
    }
}
