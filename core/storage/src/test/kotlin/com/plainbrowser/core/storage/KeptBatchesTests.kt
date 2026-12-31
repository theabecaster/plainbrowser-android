package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.signposts.WriteSites
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.DatabasePool
import com.plainbrowser.core.sqlite.ResultCode
import com.plainbrowser.core.sqlite.arguments
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The rules of a write that must not be lost (docs/plan/04, D15), from iOS's `TabSessionWriter` and `HistoryRecorder`, with the tests of
 * `WriteFailureStorageTests` that are about them. The two writers themselves come with E4 and E5.
 */
class KeptBatchesTests {
    /** A database of one list, which fails and waits as it is told. */
    private class Rows(val pauses: Pauses = Pauses()) {
        val tried: MutableList<List<String>> = Collections.synchronizedList(ArrayList())
        val rows: MutableList<String> = Collections.synchronizedList(ArrayList())
        val failures = AtomicInteger()
        @Volatile var error: () -> Exception = { DatabaseException(ResultCode.FULL) }
        @Volatile var gate = CompletableDeferred(Unit)

        fun queue(size: Int = Int.MAX_VALUE, attempts: Int = 1, replaces: (String) -> Boolean = { false }) =
            KeptBatches(WriteSites.tabSession, delay, size, attempts, replaces, pauses::wait, write = ::write)

        suspend fun write(batch: List<String>) {
            tried += batch
            happened()
            gate.await()
            if (failures.getAndUpdate { maxOf(0, it - 1) } > 0) throw error()
            rows += batch
            happened()
        }

        /** The next write waits until the test lets it go on. */
        fun hold() = CompletableDeferred<Unit>().also { gate = it }

        /** A write is on its way. */
        suspend fun untilTried(count: Int) = until { tried.size == count }
    }

    /** A delete of which only the changes that wait are looked at. It has its place when this returns. */
    private fun CoroutineScope.delete(queue: KeptBatches<String>, removes: (String) -> Boolean) =
        async(start = CoroutineStart.UNDISPATCHED) { queue.after(removes) {} }

    private fun with(body: suspend CoroutineScope.(Rows) -> Unit) = runBlocking(Dispatchers.Default) { body(Rows()) }

    @Test
    fun changesWaitTogetherForOneTransaction() = with { rows ->
        val queue = rows.queue()
        queue.add("a")
        until { rows.pauses.open.size == 1 }
        for (change in listOf("b", "c")) queue.add(change)
        assertEquals(emptyList<List<String>>(), rows.tried)
        rows.pauses.end(delay)
        until { rows.rows.size == 3 }
        assertEquals(listOf(listOf("a", "b", "c")), rows.tried)
        assertEquals(listOf(delay), rows.pauses.lengths, "the time counts from the first change")

        queue.add("d")
        rows.pauses.end(delay)
        until { rows.rows.size == 4 }
    }

    @Test
    fun aFullBufferIsWrittenAtOnce() = with { rows ->
        val queue = rows.queue(size = 3)
        for (change in listOf("a", "b", "c", "d")) queue.add(change)
        until { rows.rows.size == 3 }
        assertEquals(listOf(listOf("a", "b", "c")), rows.tried)
        until { rows.pauses.open.size == 1 }
    }

    @Test
    fun flushReturnsWhenEverythingIsWritten() = with { rows ->
        val queue = rows.queue()
        queue.flush()
        val gate = rows.hold()
        queue.add("a")
        val first = async(start = CoroutineStart.UNDISPATCHED) { queue.flush() }
        rows.untilTried(1)
        // Nothing new: this one waits for the write that is on its way.
        val second = async(start = CoroutineStart.UNDISPATCHED) { queue.flush() }
        assertFalse(first.isCompleted || second.isCompleted)
        gate.complete(Unit)
        first.await()
        second.await()
        assertEquals(listOf("a"), rows.rows)
        assertEquals(emptyList<Duration>(), rows.pauses.open, "its timer has nothing left to do")
    }

    /** iOS tries a tab write three times, a tenth of a second apart. What comes meanwhile waits behind it. */
    @Test
    fun aBatchIsTriedAgainInItsPlace() = with { rows ->
        val queue = rows.queue(attempts = 3)
        rows.failures.set(2)
        val log = logged {
            queue.add("old")
            val first = async(start = CoroutineStart.UNDISPATCHED) { queue.flush() }
            until { rows.pauses.open == listOf(100.milliseconds) }
            queue.add("new")
            val second = async(start = CoroutineStart.UNDISPATCHED) { queue.flush() }
            repeat(2) { rows.pauses.end(100.milliseconds) }
            first.await()
            second.await()
        }
        assertEquals(listOf(listOf("old"), listOf("old"), listOf("old"), listOf("new")), rows.tried)
        assertEquals(emptyList<String>(), log, "it landed, so nothing was lost")
    }

    @Test
    fun aKeptBatchGoesBeforeWhatAlreadyWaitedBehindIt() = with { rows ->
        val queue = rows.queue()
        rows.failures.set(1)
        val gate = rows.hold()
        val log = logged {
            queue.add("1")
            val first = async(start = CoroutineStart.UNDISPATCHED) { queue.flush() }
            rows.untilTried(1)
            queue.add("2")
            val second = async(start = CoroutineStart.UNDISPATCHED) { queue.flush() }
            queue.add("3")
            gate.complete(Unit)
            first.await()
            second.await()
        }
        assertEquals(listOf(listOf("1"), listOf("1", "2")), rows.tried)
        queue.flush()
        assertEquals(listOf("1", "2", "3"), rows.rows)
        assertEquals(listOf("write failed at tabs.session: SQLite 13"), log)
    }

    /** The database may be full for long. Nothing new comes, and still it goes again, until it lands. */
    @Test
    fun aKeptBatchGoesAgainOnItsOwn() = with { rows ->
        val queue = rows.queue()
        rows.failures.set(3)
        queue.add("a")
        queue.flush()
        for (tries in 2..4) {
            until { rows.pauses.open == listOf(15.seconds) }
            assertEquals(tries - 1, rows.tried.size)
            rows.pauses.end(15.seconds)
            rows.untilTried(tries)
        }
        until { rows.rows == listOf("a") }
        queue.flush()
        assertEquals(emptyList<Duration>(), rows.pauses.open)
    }

    @Test
    fun aKeptBatchGoesWithTheNextChange() = with { rows ->
        val queue = rows.queue()
        rows.failures.set(1)
        queue.add("a")
        queue.flush()
        queue.add("b")
        rows.pauses.end(delay)
        until { rows.rows.size == 2 }
        assertEquals(listOf(listOf("a"), listOf("a", "b")), rows.tried)
        queue.flush()
        assertEquals(emptyList<Duration>(), rows.pauses.open, "the retry has nothing left to do")
    }

    /** iOS's `deletingOnePageKeepsTheOtherVisitsOfAFailedBatch`, for each place where a change can be. */
    @Test
    fun aDeleteReachesEveryChangeThatIsNotWritten() = with { rows ->
        val queue = rows.queue(attempts = 2)
        rows.failures.set(3)
        queue.add("gone 1")
        queue.add("kept 1")
        val failing = async(start = CoroutineStart.UNDISPATCHED) { queue.flush() }
        until { rows.pauses.open == listOf(100.milliseconds) }
        // The first batch is between its two tries, the second waits behind it, the third is not even a batch.
        queue.add("gone 2")
        queue.add("kept 2")
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { queue.flush() }
        queue.add("gone 3")
        queue.add("kept 3")
        val delete = delete(queue) { it.startsWith("gone") }
        rows.pauses.end(100.milliseconds)
        failing.await()
        rows.pauses.end(100.milliseconds)
        waiting.await()
        delete.await()
        assertEquals(listOf(listOf("gone 1", "kept 1"), listOf("kept 1"), listOf("kept 1", "kept 2"), listOf("kept 1", "kept 2")), rows.tried)
        queue.flush()
        assertEquals(listOf("kept 1", "kept 2", "kept 3"), rows.rows)
    }

    @Test
    fun aDeleteReachesTheKeptBatchAndTheOneThatIsFailing() = with { rows ->
        val queue = rows.queue()
        rows.failures.set(2)
        queue.add("gone 1")
        queue.add("kept 1")
        queue.flush()
        delete(queue) { it == "gone 1" }.await()
        queue.add("gone 2")
        val gate = rows.hold()
        val failing = async(start = CoroutineStart.UNDISPATCHED) { queue.flush() }
        rows.untilTried(2)
        val delete = delete(queue) { it == "gone 2" }
        gate.complete(Unit)
        failing.await()
        delete.await()
        queue.flush()
        assertEquals(listOf(listOf("gone 1", "kept 1"), listOf("kept 1", "gone 2"), listOf("kept 1")), rows.tried)
    }

    @Test
    fun aBatchOfWhichNothingIsLeftIsNotWritten() = with { rows ->
        val queue = rows.queue()
        rows.failures.set(1)
        queue.add("a")
        queue.flush()
        queue.add("b")
        delete(queue) { true }.await()
        queue.flush()
        assertEquals(1, rows.tried.size)

        // Neither is one that lost everything while it waited for its turn.
        val gate = rows.hold()
        queue.add("c")
        val first = async(start = CoroutineStart.UNDISPATCHED) { queue.flush() }
        rows.untilTried(2)
        queue.add("d")
        val second = async(start = CoroutineStart.UNDISPATCHED) { queue.flush() }
        val delete = delete(queue) { it == "d" }
        gate.complete(Unit)
        first.await()
        second.await()
        delete.await()
        assertEquals(listOf(listOf("a"), listOf("c")), rows.tried)
        assertEquals(listOf("c"), rows.rows)
    }

    /** A visit whose write failed, and then its page is deleted: neither the retry nor the next batch brings it back. */
    @Test
    fun whatIsDeletedAfterItsWriteFailedStaysDeleted() = with { rows ->
        val queue = rows.queue()
        rows.failures.set(1)
        queue.add("a")
        queue.add("b")
        queue.flush()
        queue.after({ it == "a" }) { val _ = rows.rows.remove("a") }
        rows.pauses.end(15.seconds)
        until { rows.rows == listOf("b") }
        queue.flush()
        assertEquals(listOf(listOf("a", "b"), listOf("b")), rows.tried)
    }

    /**
     * Another caller adds a change while a delete looks at what waits. It came after the delete was asked for, so it stays, whether its own first
     * write works or not. The other caller stands at the lock before the delete goes on.
     */
    @Test
    fun whatIsAddedBesideADeleteStays() = with { _ ->
        for (failures in 0..1) repeat(200) {
            val rows = Rows()
            val queue = rows.queue(size = 1)
            rows.failures.set(1)
            queue.add("old")
            // Not a flush: if the write has failed by then, that would try it again, and nothing would wait for the delete to look at.
            queue.after {}
            rows.failures.set(failures)
            val other = Thread { queue.add("new") }
            val removes = { _: String ->
                if (other.state == Thread.State.NEW) other.start()
                val end = System.nanoTime() + 10_000_000_000
                while (other.state != Thread.State.BLOCKED && System.nanoTime() < end) Thread.onSpinWait()
                true
            }
            queue.after(removes) { rows.rows.clear() }
            assertTrue(other.state != Thread.State.NEW, "the delete looked at a change that waits")
            other.join()
            queue.flush()
            queue.flush()
            assertEquals(listOf("new"), rows.rows, "$failures failures")
        }
    }

    /** Its time was over, and before it had the lock a flush took everything. What comes then has a time of its own. */
    @Test
    fun aTimerThatIsLateStartsNoNewerBatch() = with { _ ->
        val rows = Rows(Pauses(cancellable = false))
        val queue = rows.queue()
        queue.add("a")
        until { rows.pauses.open == listOf(delay) }
        queue.flush()
        queue.add("b")
        until { rows.pauses.open == listOf(delay) }
        rows.pauses.endLate()
        queue.after {}
        assertEquals(listOf(listOf("a")), rows.tried)
        assertEquals(listOf(delay), rows.pauses.open)
    }

    /** With everything that waited deleted, no timer and no retry is due, and what comes then has the whole of its time. */
    @Test
    fun aTimeWithNothingToWriteIsOver() = with { rows ->
        val queue = rows.queue()
        queue.add("a")
        until { rows.pauses.open == listOf(delay) }
        delete(queue) { true }.await()
        until { rows.pauses.open.isEmpty() }
        rows.failures.set(1)
        queue.add("b")
        queue.flush()
        until { rows.pauses.open == listOf(15.seconds) }
        delete(queue) { true }.await()
        until { rows.pauses.open.isEmpty() }
        queue.add("c")
        until { rows.pauses.open == listOf(delay) }
    }

    /** The batch behind it takes along what failed. A retry beside it would end the time of what is not even a batch. */
    @Test
    fun aBatchWithAnotherBehindItNeedsNoRetry() = with { rows ->
        val queue = rows.queue()
        rows.failures.set(1)
        val gate = rows.hold()
        queue.add("a")
        val first = async(start = CoroutineStart.UNDISPATCHED) { queue.flush() }
        rows.untilTried(1)
        val between = CompletableDeferred<Unit>()
        val operation = async(start = CoroutineStart.UNDISPATCHED) { queue.after { between.await() } }
        queue.add("b")
        val second = async(start = CoroutineStart.UNDISPATCHED) { queue.flush() }
        gate.complete(Unit)
        first.await()
        assertFalse(15.seconds in rows.pauses.lengths)
        between.complete(Unit)
        operation.await()
        second.await()
        assertEquals(listOf("a", "b"), rows.rows)
    }

    /** A delete in the database: what was recorded before it is written first, and what comes after it stays. */
    @Test
    fun anOperationHasItsPlaceBetweenTheBatches() = with { rows ->
        val queue = rows.queue()
        val gate = rows.hold()
        queue.add("before")
        val batch = async(start = CoroutineStart.UNDISPATCHED) { queue.flush() }
        val clear = async(start = CoroutineStart.UNDISPATCHED) {
            queue.after {
                rows.rows.toList().also { rows.rows.clear() }
            }
        }
        queue.add("after")
        val later = async(start = CoroutineStart.UNDISPATCHED) { queue.flush() }
        rows.untilTried(1)
        gate.complete(Unit)
        batch.await()
        assertEquals(listOf("before"), clear.await())
        later.await()
        assertEquals(listOf("after"), rows.rows)
    }

    /** Its error is its caller's. The next batch does not mind. */
    @Test
    fun anOperationThatFailsStopsNobody() = with { rows ->
        val queue = rows.queue()
        val error = assertThrowsSuspending<DatabaseException> { queue.after<Unit> { throw DatabaseException(ResultCode.IOERR) } }
        assertEquals(ResultCode.IOERR, error.resultCode)
        queue.add("a")
        queue.flush()
        assertEquals(listOf("a"), rows.rows)
    }

    /** A newer tab session holds everything that an older one does: the older goes, in the buffer and in a kept batch. */
    @Test
    fun aNewerSessionTakesThePlaceOfTheOlder() = with { rows ->
        val queue = rows.queue(replaces = { it.startsWith("session") })
        rows.failures.set(2)
        queue.add("session 1")
        queue.add("archive 1")
        queue.add("session 2")
        queue.flush()
        queue.add("archive 2")
        queue.flush()
        queue.add("session 3")
        queue.flush()
        assertEquals(
            listOf(listOf("archive 1", "session 2"), listOf("archive 1", "session 2", "archive 2"), listOf("archive 1", "archive 2", "session 3")),
            rows.tried,
        )
    }

    /** Whoever waits for a write may leave. The write goes on. */
    @Test
    fun aCallerThatIsCancelledTakesNoWriteAlong() = with { rows ->
        val queue = rows.queue()
        val gate = rows.hold()
        queue.add("a")
        val flush = launch { queue.flush() }
        rows.untilTried(1)
        val done = Count()
        val operation = launch(start = CoroutineStart.UNDISPATCHED) { queue.after { done.incrementAndGet() } }
        flush.cancelAndJoin()
        operation.cancelAndJoin()
        gate.complete(Unit)
        until { done.get() == 1 }
        assertEquals(listOf("a"), rows.rows)
    }

    /** A write that ends in a cancellation has written nothing, whoever cancelled it. */
    @Test
    fun aCancelledWriteIsKeptToo() = with { rows ->
        val queue = rows.queue()
        rows.failures.set(1)
        rows.error = { CancellationException("stopped") }
        queue.add("a")
        queue.flush()
        rows.pauses.end(15.seconds)
        until { rows.rows == listOf("a") }
    }

    /**
     * Any order of changes, deletes, failures and flushes leaves what the same steps leave one after another, without a failure. Every change
     * is a number, higher than the one before.
     */
    @Test
    fun anyOrderEndsAsWithoutFailures() = runBlocking(Dispatchers.Default) {
        for (seed in 1..300) {
            val random = Random(seed)
            val stored = Collections.synchronizedList(ArrayList<Int>())
            val expected = ArrayList<Int>()
            val failing = Random(seed * 31)
            var isFull = true
            val tried = Collections.synchronizedList(ArrayList<List<Int>>())
            val lock = Any()
            val queue = KeptBatches<Int>(
                WriteSites.historyBatch, delay, size = random.nextInt(1, 9), attempts = random.nextInt(1, 4), pause = { yield() },
            ) { batch ->
                tried += batch
                yield()
                if (synchronized(lock) { isFull && failing.nextInt(3) > 0 }) throw DatabaseException(ResultCode.FULL)
                stored += batch
            }
            val operations = List(60) { step ->
                when (random.nextInt(10)) {
                    in 0..6 -> {
                        expected += step
                        queue.add(step)
                        null
                    }
                    7 -> {
                        val rest = random.nextInt(3)
                        expected.removeAll { it % 3 == rest }
                        async(start = CoroutineStart.UNDISPATCHED) { queue.after({ it % 3 == rest }) { stored.removeAll { it % 3 == rest } } }
                    }
                    8 -> async(start = CoroutineStart.UNDISPATCHED) { queue.flush() }
                    else -> null.also { yield() }
                }
            }
            for (operation in operations) operation?.await()
            synchronized(lock) { isFull = false }
            queue.flush()
            // A retry may have taken the rest just before the flush looked, and failed just before the disk had room.
            queue.flush()
            // Here, because nobody hears of an assertion that fails in the queue's own coroutine.
            assertEquals(emptyList<List<Int>>(), tried.filter { it != it.sorted() }, "seed $seed")
            assertEquals(expected, stored.toList(), "seed $seed")
        }
    }

    // In a database

    private fun AppDatabase.settings(attempts: Int = 1) = KeptBatches<Pair<String, String>>(
        WriteSites.historyBatch, delay, attempts = attempts, pause = pauses::wait,
    ) { batch ->
        val _ = calls.incrementAndGet()
        writer.write { db -> for ((key, value) in batch) db.execute("INSERT INTO setting VALUES (?, ?)", arguments(key, value)) }
        happened()
    }

    private val pauses = Pauses()
    private val calls = AtomicInteger()

    private suspend fun AppDatabase.keys() = writer.read { it.texts("SELECT key FROM setting ORDER BY rowid") }

    /** The batch rolls back whole, waits, and lands in front of the newer one. */
    @Test
    fun aFullDiskLosesNothing() = withDatabase { database ->
        val queue = database.settings()
        val log = logged {
            database.writer.writeWithoutTransaction { db -> db.execute("PRAGMA max_page_count = ${db.long("PRAGMA page_count")}") }
            queue.add("small" to "x")
            queue.add("large" to "x".repeat(100_000))
            queue.flush()
            assertEquals(emptyList<String>(), database.keys())
            database.writer.writeWithoutTransaction { it.execute("PRAGMA max_page_count = 100000") }
            queue.add("new" to "x")
            queue.flush()
        }
        assertEquals(listOf("small", "large", "new"), database.keys())
        assertEquals(listOf("write failed at history.batch: SQLite 13"), log)
    }

    /** SQLite's words, the statement and its values stay out of the log. */
    @Test
    fun nothingPersonalIsInTheLog() = withDatabase { database ->
        val queue = database.settings()
        database.writer.write {
            it.execute("CREATE TEMP TRIGGER fail BEFORE INSERT ON main.setting BEGIN SELECT RAISE(ABORT, 'https://person.example/secret'); END")
        }
        val log = logged {
            queue.add("https://person.example/secret" to "a word")
            queue.flush()
        }
        assertEquals(listOf("write failed at history.batch: SQLite 1811"), log)
    }

    /** A profile was deleted, and its database with it. What it refuses can land nowhere: no retry without an end. */
    @Test
    fun aClosedDatabaseIsNotAskedAgain() = withFolder { folder ->
        val database = AppDatabase.open(folder.resolve("plain.sqlite"))
        val queue = database.settings(attempts = 3)
        database.close()
        val log = logged {
            queue.add("a" to "x")
            val flushed = Count()
            val flushes = launch { repeat(2) { queue.flush() }.also { val _ = flushed.incrementAndGet() } }
            until { flushed.get() == 1 || 100.milliseconds in pauses.lengths }
            assertFalse(100.milliseconds in pauses.lengths, "nobody waits for another try")
            flushes.join()
        }
        assertEquals(1, log.size, "the second flush has nothing to write")
        assertEquals(1, calls.get(), "nor is it tried three times")
        assertEquals(emptyList<Duration>(), pauses.open)
    }

    /** Another connection holds the lock for longer than the writer waits. */
    @Test
    fun aLockHeldTooLongLosesNothing() = withFolder { folder ->
        val file = folder.resolve("plain.sqlite")
        val database = AppDatabase.open(file)
        val other = DatabasePool.open(file.path)
        val (held, free) = Signal() to Signal()
        database.writer.writeWithoutTransaction { it.execute("PRAGMA busy_timeout = 20") }
        val holder = async(Dispatchers.IO) {
            other.write { db ->
                db.execute("INSERT INTO setting VALUES ('other', 'x')")
                held.fire()
                free.await()
            }
        }
        try {
            held.await()
            val queue = database.settings()
            val log = logged {
                queue.add("a" to "x")
                queue.flush()
            }
            assertEquals(listOf("write failed at history.batch: SQLite 5"), log)
            free.fire()
            holder.await()
            pauses.end(15.seconds)
            until { database.keys() == listOf("other", "a") }
        } finally {
            free.fire()
            other.close()
            database.close()
        }
    }

    /** Handing over a change is all that the main thread does. */
    @Test
    fun aChangeIsHandedOverOnTheMainThread() = withDatabase { database ->
        val queue = database.settings()
        Isolated.onMainThread {
            queue.add("a" to "x")
        }
        queue.flush()
        assertEquals(listOf("a"), database.keys())
    }

    @Test
    fun theRestsAreThoseOfTheIPhone() {
        assertEquals(15.seconds, FixedChoices.storeWriteRetryDelay)
        assertTrue(FixedChoices.tabWriteAttempts == 3 && FixedChoices.tabWriteRetryDelay == 100.milliseconds)
    }

    private companion object {
        val delay = 500.milliseconds
    }
}
