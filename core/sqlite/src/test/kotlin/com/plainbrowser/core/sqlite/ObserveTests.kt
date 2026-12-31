package com.plainbrowser.core.sqlite

import java.util.Collections
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * The tests of iOS's `ObservationTests` that are about its stream of values; ObservationTests has those about the commits.
 * `removeDuplicates` is `distinctUntilChanged` here.
 */
class ObserveTests {
    /** Collects a flow, and lets the test wait for what came. */
    private class Collector<T>(
        scope: CoroutineScope,
        flow: Flow<T>,
        context: CoroutineContext = EmptyCoroutineContext,
        each: suspend (T) -> Unit = {},
    ) {
        val values: MutableList<T> = Collections.synchronizedList(mutableListOf<T>())

        /** Done when the flow ended: with its error, or with null. */
        val end = CompletableFuture<Throwable?>()
        val job: Job = scope.launch(context) {
            val result = runCatching {
                flow.collect {
                    values += it
                    each(it)
                }
            }
            end.complete(result.exceptionOrNull())
        }

        fun waitFor(condition: (List<T>) -> Boolean): List<T> {
            until { end.isDone || condition(values.toList()) }
            return values.toList()
        }
    }

    private fun with(kind: WriterKind, body: suspend CoroutineScope.(TestDatabase) -> Unit) = withDatabase(
        kind,
        """
        CREATE TABLE syncOutbox (entity TEXT PRIMARY KEY, op TEXT);
        CREATE TABLE other (x)
        """,
        body = { database ->
            body(database)
            assertEquals(0, observedTables(database), "an observer stayed behind")
        },
    )

    private fun observedTables(database: TestDatabase): Int = when (val writer = database.writer) {
        is DatabasePool -> writer.writer
        is InMemoryDatabase -> writer.writer
        else -> error("$writer")
    }.onViewBlocking { it.changes!!.observedTableCount }

    private val count = { db: Database -> db.long("SELECT count(*) FROM syncOutbox") }

    private fun TestDatabase.counts() = writer.observe(setOf("SyncOutbox"), count)

    private suspend fun TestDatabase.write(sql: String) = writer.write { it.execute(sql) }

    /** Cancels and waits until its observer is gone. */
    private suspend fun Collector<*>.stop() {
        job.cancel()
        job.join()
    }

    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun firstValueThenOneValuePerChange(kind: WriterKind) = with(kind) { database ->
        val counts = Collector(this, database.counts())
        assertEquals(listOf(0L), counts.waitFor { it == listOf(0L) })
        database.write("INSERT INTO syncOutbox VALUES ('a', 'x')")
        assertEquals(1, counts.waitFor { it.last() == 1L }.last())
        database.write("INSERT INTO other VALUES (1)")
        database.write("INSERT INTO syncOutbox VALUES ('b', 'x')")
        assertEquals(2, counts.waitFor { it.last() == 2L }.last())
        counts.stop()
    }

    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun removeDuplicatesSkipsEqualValues(kind: WriterKind) = with(kind) { database ->
        val counts = Collector(this, database.counts().distinctUntilChanged())
        counts.waitFor { it == listOf(0L) }
        database.write("INSERT INTO syncOutbox VALUES ('a', 'x')")
        database.write("UPDATE syncOutbox SET op = 'y'")
        database.write("INSERT INTO syncOutbox VALUES ('b', 'x')")
        // Commits that come close together may share a value.
        val seen = counts.waitFor { it.last() == 2L }
        assertTrue(seen == listOf(0L, 1L, 2L) || seen == listOf(0L, 2L), "$seen")
        counts.stop()
    }

    /**
     * On one connection a commit that comes between the notice and the read is in that read's value, and gives no second one.
     * The operation holds the connection, so the read that the first commit asked for runs after both.
     */
    @Test
    fun inMemoryACommitBeforeTheReadGivesNoSecondValue() = with(WriterKind.MEMORY) { database ->
        val counts = Collector(this, database.counts())
        counts.waitFor { it == listOf(0L) }
        database.writer.writeWithoutTransaction {
            it.execute("INSERT INTO syncOutbox VALUES ('a', 'x')")
            it.execute("INSERT INTO syncOutbox VALUES ('b', 'x')")
        }
        counts.waitFor { it.last() == 2L }
        database.write("INSERT INTO syncOutbox VALUES ('c', 'x')")
        assertEquals(listOf(0L, 2L, 3L), counts.waitFor { it.last() == 3L })
        counts.stop()
    }

    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun aFetchErrorEndsTheStream(kind: WriterKind) = with(kind) { database ->
        val missing = Collector(this, database.writer.observe(setOf("other")) { it.long("SELECT count(*) FROM missing") })
        missing.waitFor { false }
        assertInstanceOf(DatabaseException::class.java, missing.end.get())
        assertEquals(emptyList<Long>(), missing.values)
        missing.job.join()
        val fault = Collector(this, database.writer.observe<Long>(setOf("other")) { error("a fault") })
        fault.waitFor { false }
        assertEquals("a fault", fault.end.get()?.message)
        fault.job.join()
    }

    /**
     * Android's own (docs/plan/04, D6): a read that fails for a passing reason hands nothing over, and the change is not
     * forgotten. The flow reads again without another commit.
     */
    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun aReadThatFailsInPassingIsTriedAgain(kind: WriterKind) = with(kind) { database ->
        val failures = AtomicInteger()
        val pauses = AtomicInteger()
        val counts = Collector(this, database.writer.observe(setOf("syncOutbox"), { val _ = pauses.incrementAndGet() }) { db ->
            count(db).also { if (failures.getAndDecrement() > 0) throw DatabaseException(ResultCode.IOERR) }
        })
        counts.waitFor { it == listOf(0L) }
        failures.set(2)
        database.write("INSERT INTO syncOutbox VALUES ('a', 'x')")
        assertEquals(1, counts.waitFor { it.last() == 1L }.last())
        assertEquals(2, pauses.get())
        assertTrue(counts.values.all { it == 0L || it == 1L }, "${counts.values}")
        counts.stop()
    }

    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun earlyExitStopsFetching(kind: WriterKind) = with(kind) { database ->
        val fetches = AtomicInteger()
        val observed = database.writer.observe(setOf("syncOutbox")) { db ->
            val _ = fetches.incrementAndGet()
            count(db)
        }
        assertEquals(0, observed.first())
        assertEquals(listOf(0L), observed.take(1).toList())
        val cancelled = Collector(this, observed)
        cancelled.waitFor { it.isNotEmpty() }
        cancelled.stop()
        // An observer that ended is gone by now, so nothing has to be waited for.
        assertEquals(0, observedTables(database))
        val before = fetches.get()
        repeat(5) { database.write("INSERT INTO syncOutbox VALUES ('b$it', 'x')") }
        assertEquals(before, fetches.get())
    }

    /** Read number [blocking] reads the count and then waits for [release]: a commit made meanwhile is not in it. */
    private inner class Held(scope: CoroutineScope, database: TestDatabase, blocking: Int) {
        private val reads = AtomicInteger()
        val isHeld = Signal()
        val release = Signal()
        val counts = Collector(scope, database.writer.observe(setOf("syncOutbox")) { db ->
            count(db).also {
                if (reads.incrementAndGet() == blocking) {
                    isHeld.fire()
                    release.await()
                }
            }
        })
    }

    /** Commits while the read is held: in a pool it is done before the read goes on, in memory it runs right after. */
    private suspend fun CoroutineScope.commit(sql: String, held: Held, database: TestDatabase) {
        val writing = start { database.write(sql) }
        if (database.kind == WriterKind.POOL) writing.value()
        held.release.fire()
        writing.value()
    }

    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun aCommitDuringTheInitialFetchIsDelivered(kind: WriterKind) = with(kind) { database ->
        val held = Held(this, database, blocking = 1)
        held.isHeld.await()
        commit("INSERT INTO syncOutbox VALUES ('a', 'x')", held, database)
        assertEquals(1, held.counts.waitFor { it.lastOrNull() == 1L }.last())
        held.counts.stop()
    }

    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun aCommitDuringAnInFlightFetchIsDelivered(kind: WriterKind) = with(kind) { database ->
        val held = Held(this, database, blocking = 2)
        held.counts.waitFor { it == listOf(0L) }
        val first = start { database.write("INSERT INTO syncOutbox VALUES ('a', 'x')") }
        held.isHeld.await()
        commit("INSERT INTO syncOutbox VALUES ('b', 'x')", held, database)
        first.value()
        assertEquals(2, held.counts.waitFor { it.last() == 2L }.last())
        held.counts.stop()
    }

    @Test
    fun eachCollectorObservesOnItsOwn() = with(WriterKind.MEMORY) { database ->
        val counts = database.counts()
        val both = List(2) { Collector(this, counts) }
        both.forEach { collector -> collector.waitFor { it == listOf(0L) } }
        database.write("INSERT INTO syncOutbox VALUES ('a', 'x')")
        both.forEach { collector -> assertEquals(listOf(0L, 1L), collector.waitFor { it.last() == 1L }) }
        both.first().stop()
        database.write("INSERT INTO syncOutbox VALUES ('b', 'x')")
        assertEquals(listOf(0L, 1L, 2L), both.last().waitFor { it.last() == 2L })
        assertEquals(listOf(0L, 1L), both.first().values)
        both.last().stop()
    }

    /** A partial `INSERT OR FAIL`: the rows before the failing one are committed, and the next commit tells of them. */
    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun rowsOfAFailedInsertComeWithTheNextCommit(kind: WriterKind) = with(kind) { database ->
        val counts = Collector(this, database.counts())
        counts.waitFor { it == listOf(0L) }
        assertThrowsSuspending<DatabaseException> {
            database.writer.writeWithoutTransaction {
                it.execute("INSERT OR FAIL INTO syncOutbox VALUES ('a', 'x'), ('b', 'x'), ('a', 'y')")
            }
        }
        database.write("INSERT INTO other VALUES (1)")
        assertEquals(2, counts.waitFor { it.last() == 2L }.last())
        counts.stop()
    }

    /** Its read waits for the only reader when the database closes. */
    @Test
    fun closingEndsAStreamThatWaitsForItsRead() = TestFolder().use { folder ->
        onTestThreads {
            val pool = DatabasePool.open(setup(folder.file("db.sqlite"), readerCount = 1))
            pool.write { it.execute("CREATE TABLE t (x)") }
            val reading = Signal()
            val release = Signal()
            val holding = start {
                pool.read {
                    reading.fire()
                    release.await()
                }
            }
            reading.await()
            val values = Collector(this, pool.observe(setOf("t")) { it.long("SELECT count(*) FROM t") })
            until { pool.readers.snapshot.waiters == 1 }
            val closing = start { pool.close() }
            values.job.join()
            assertNull(values.end.get())
            assertEquals(emptyList<Long>(), values.values)
            release.fire()
            holding.value()
            closing.value()
        }
    }

    // MARK: The review of the layer (docs/reviews/sqlite-r1-codex.md), points 5 and 9

    /** It has its value and waits for a change. A database that closed gives none: not an error, and not a wait without end. */
    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun closingEndsAStreamThatWaitsForAChange(kind: WriterKind) = with(kind) { database ->
        val counts = Collector(this, database.counts())
        counts.waitFor { it == listOf(0L) }
        database.writer.close()
        withTimeout(10_000) { counts.job.join() }
        assertNull(counts.end.get())
        assertEquals(listOf(0L), counts.values)
        assertEquals(emptyList<Long>(), database.counts().toList())
        // Whoever reads by himself can tell it from other failures.
        assertEquals(DatabaseErrorKind.CLOSED, assertThrowsSuspending<DatabaseException> { database.count() }.kind)
    }

    /** A change came while the value was handed over, so the next read finds the database closed. */
    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun closingBeforeTheNextReadEndsTheStream(kind: WriterKind) = with(kind) { database ->
        val handed = Signal()
        val release = Signal()
        val counts = Collector(this, database.counts(), each = {
            handed.fire()
            release.await()
        })
        handed.await()
        database.write("INSERT INTO syncOutbox VALUES ('a', 'x')")
        database.writer.close()
        release.fire()
        withTimeout(10_000) { counts.job.join() }
        assertNull(counts.end.get())
    }

    /** Unconfined, a collector goes on wherever it is woken: that must not be inside the writer's operation. */
    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun anUnconfinedCollectorIsWokenOutsideTheWrite(kind: WriterKind) = with(kind) { database ->
        val counts = Collector(this, database.counts(), Dispatchers.Unconfined)
        counts.waitFor { it == listOf(0L) }
        for (count in 1L..3L) {
            database.write("INSERT INTO syncOutbox VALUES ('$count', 'x')")
            assertEquals(count, counts.waitFor { it.last() == count }.last())
        }
        counts.stop()
    }

    /** Cancelled inside a write, it ends there. Its observer goes in a turn of its own. */
    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun anUnconfinedCollectorCancelledInsideAWriteLeavesNoObserver(kind: WriterKind) = with(kind) { database ->
        for (each in listOf<suspend (Long) -> Unit>({}, { awaitCancellation() })) {
            val counts = Collector(this, database.counts(), Dispatchers.Unconfined, each)
            counts.waitFor { it == listOf(0L) }
            database.writer.write { counts.job.cancel() }
            counts.job.join()
            assertEquals(0, observedTables(database))
        }
    }

    /** What the fetch throws is its own: only the end of the observed database ends the stream without a word. */
    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun anotherDatabaseThatClosesDoesNotEndTheStreamInSilence(kind: WriterKind) = with(kind) { database ->
        val other = InMemoryDatabase.open()
        val counts = Collector(this, database.writer.observe(setOf("syncOutbox")) { db ->
            count(db).also { other.bootstrapRead {} }
        })
        counts.waitFor { it == listOf(0L) }
        other.close()
        database.write("INSERT INTO syncOutbox VALUES ('a', 'x')")
        withTimeout(10_000) { counts.job.join() }
        assertEquals(DatabaseErrorKind.CLOSED, (counts.end.get() as? DatabaseException)?.kind)
        // Its pool says it so to whoever waited for a reader.
        val cancelled = Collector(this, database.writer.observe<Long>(setOf("syncOutbox")) { throw CancellationException("the other one") })
        withTimeout(10_000) { cancelled.job.join() }
        assertEquals("the other one", cancelled.end.get()?.message)
    }

    /** Cancelled while its observer waits for the writer, which registers it all the same. */
    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun aCollectorCancelledAsItRegistersLeavesNoObserver(kind: WriterKind) = with(kind) { database ->
        val writing = Signal()
        val release = Signal()
        val write = start {
            database.writer.write {
                writing.fire()
                release.await()
            }
        }
        writing.await()
        val counts = Collector(this, database.counts(), Dispatchers.Unconfined)
        counts.job.cancel()
        release.fire()
        write.value()
        counts.job.join()
        assertEquals(emptyList<Long>(), counts.values)
        assertEquals(0, observedTables(database))
    }
}
