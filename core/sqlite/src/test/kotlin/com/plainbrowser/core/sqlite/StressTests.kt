package com.plainbrowser.core.sqlite

import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource

/**
 * iOS's `FuzzStressTests`: many callers at once, with cancels, memory releases and closes in between. The order is left to chance on
 * purpose; what must hold in every order is what is checked. `cancelledWritesCommitWhollyOrNotAtAll` is
 * `NativeBackendTests.cancelledWritesAreAtomic`, and `releaseMemoryRacingCloseIsSafe` is there too.
 */
class StressTests {
    private class Abort : Exception()

    /** Busy for a few milliseconds, so that a cancel can meet it. */
    private val slow = "WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c LIMIT 50000) SELECT count(*) FROM c"

    /** Lets a few other tasks run first, or a few microseconds go by. */
    private suspend fun Random.pause() = when (nextInt(3)) {
        0 -> yield()
        1 -> repeat(nextInt(2_000)) { Thread.onSpinWait() }
        else -> Unit
    }

    private fun assertNoReaderIsLent(database: TestDatabase) {
        (database.writer as? DatabasePool)?.let(::assertEveryReaderComesBack)
    }

    /**
     * Waits a little, as iOS's `expectNoLeakedReaders` does: the caller of a read that is cancelled as its reader comes goes on
     * at once, and the reader goes back on its own view (`ReaderPoolTests.aReaderThatComesForACancelledReadGoesBack`).
     */
    private fun assertEveryReaderComesBack(pool: DatabasePool) {
        val deadline = System.nanoTime() + 5_000_000_000
        fun isBack() = pool.readers.snapshot.let { it.inUse == 0 && it.opening == 0 && it.waiters == 0 && it.opened == it.idle }
        while (!isBack() && System.nanoTime() < deadline) Thread.onSpinWait()
        assertTrue(isBack(), "a reader never came back: ${pool.readers.snapshot}")
    }

    private fun assertExpected(error: Throwable?) =
        assertTrue(error == null || error is CancellationException || error is DatabaseException, "$error")

    /** Transactions move money and write two lines each: a reader sees each one whole, and never goes back in time. */
    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun readsSeeWholeTransactions(kind: WriterKind) = withDatabase(
        kind,
        """
        CREATE TABLE account (id INTEGER PRIMARY KEY, balance INTEGER NOT NULL);
        CREATE TABLE ledger (id INTEGER PRIMARY KEY, attempt INTEGER NOT NULL, amount INTEGER NOT NULL);
        CREATE TABLE version (value INTEGER NOT NULL);
        INSERT INTO version VALUES (0);
        WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c WHERE x < 8) INSERT INTO account SELECT x, 1000 FROM c
        """,
    ) { database ->
        val isDone = AtomicBoolean()
        val readers = List(6) {
            launch {
                var last = 0L
                do {
                    val version = database.writer.read { db ->
                        val total = db.long("SELECT sum(balance) FROM account")
                        val entries = db.cachedStatement("SELECT count(*) FROM ledger").fetchOne { it.long(0) }!!
                        val sum = db.long("SELECT coalesce(sum(amount), 0) FROM ledger")
                        val version = db.long("SELECT value FROM version")
                        assertEquals(listOf(8_000, version * 2, 0), listOf(total, entries, sum))
                        version
                    }
                    assertTrue(version >= last, "$last, then $version")
                    last = version
                } while (!isDone.get())
            }
        }
        val random = Random(7)
        val written = mutableSetOf<Long>()
        for (attempt in 0L until 300L) {
            val (from, to, amount) = List(3) { random.nextInt(1, 9) }
            val fails = random.nextInt(5) == 0
            val write = start {
                database.writer.write { db ->
                    db.execute("UPDATE account SET balance = balance - ? WHERE id = ?", arguments(amount, from))
                    db.execute("INSERT INTO ledger (attempt, amount) VALUES (?, ?)", arguments(attempt, -amount))
                    db.cachedStatement("UPDATE account SET balance = balance + ? WHERE id = ?").execute(arguments(amount, to))
                    db.execute("INSERT INTO ledger (attempt, amount) VALUES (?, ?)", arguments(attempt, amount))
                    db.execute("UPDATE version SET value = value + 1")
                    if (fails) throw Abort()
                }
            }
            if (random.nextInt(3) == 0) {
                random.pause()
                write.cancel()
            }
            val result = write.result()
            if (result.isSuccess) written += attempt
            assertTrue(result.exceptionOrNull().let { it == null && !fails || it is CancellationException || it is Abort && fails }, "$result")
        }
        isDone.set(true)
        readers.joinAll()
        assertTrue(readers.none { it.isCancelled }, "a reader failed")
        assertEquals(written, database.writer.read { it.longs("SELECT DISTINCT attempt FROM ledger").toSet() })
        assertNoReaderIsLent(database)
    }

    /** A cancelled read returns its value or a cancellation, gives its reader back, and leaves a database in memory writable. */
    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun cancelledReadsReleaseTheirReader(kind: WriterKind) = withDatabase(kind, "CREATE TABLE t (x)") { database ->
        val random = Random(13)
        repeat(300) { attempt ->
            val reads = List(3) { start { database.writer.read { it.long(if (attempt % 2 == 0) slow else "SELECT 50000") } } }
            random.pause()
            reads.forEach { it.cancel() }
            for (read in reads) read.result().fold({ assertEquals(50_000, it) }, { assertTrue(it is CancellationException, "$it") })
            database.writer.write { it.execute("INSERT INTO t VALUES (1)") }
        }
        assertEquals(300, database.count())
        assertNoReaderIsLent(database)
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 2, 3])
    fun readerPoolExhaustion(readerCount: Int) = TestFolder().use { folder ->
        onTestThreads {
            val pool = DatabasePool.open(setup(folder.file("db.sqlite"), readerCount))
            pool.write { it.execute("CREATE TABLE t (x); INSERT INTO t VALUES (1)") }
            val random = Random(readerCount)
            repeat(20) {
                val reads = List(40) { start { pool.read { it.long("SELECT count(*) FROM t") } } }
                val blocking = List(4) { launch { assertEquals(1, pool.bootstrapRead { it.long("SELECT count(*) FROM t") }) } }
                reads.filter { random.nextBoolean() }.forEach { it.cancel() }
                for (read in reads) read.result().fold({ assertEquals(1, it) }, { assertTrue(it is CancellationException, "$it") })
                blocking.joinAll()
                assertTrue(blocking.none { it.isCancelled })
            }
            assertEveryReaderComesBack(pool)
            assertTrue(pool.readers.snapshot.idle in 1..readerCount)
            pool.close()
        }
    }

    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun releaseMemoryRacesReadsAndWrites(kind: WriterKind) = withDatabase(kind, "CREATE TABLE t (x)") { database ->
        val isDone = AtomicBoolean()
        val releasing = launch {
            while (!isDone.get()) {
                database.writer.releaseMemory()
                yield()
            }
        }
        val reading = List(4) {
            launch {
                var last = 0L
                while (!isDone.get()) {
                    val rows = database.writer.read { db ->
                        db.cachedStatement("SELECT x FROM t").fetchAll { it.long(0) }.size.toLong()
                    }
                    assertTrue(rows >= last)
                    last = rows
                }
            }
        }
        repeat(300) { number -> database.writer.write { it.cachedStatement("INSERT INTO t VALUES (?)").execute(arguments(number)) } }
        isDone.set(true)
        (reading + releasing).joinAll()
        assertTrue((reading + releasing).none { it.isCancelled })
        assertEquals(300, database.count())
        assertNoReaderIsLent(database)
    }

    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun observationsStartAndStopUnderWrites(kind: WriterKind) = withDatabase(kind, "CREATE TABLE t (x)") { database ->
        val counts = database.writer.observe(setOf("t")) { it.long("SELECT count(*) FROM t") }
        val seen = Collections.synchronizedList(mutableListOf<Long>())
        val steady = launch { counts.collect { seen += it } }
        val random = Random(17)
        val brief = mutableListOf<Job>()
        repeat(200) {
            val length = random.nextInt(1, 4)
            brief += launch { counts.take(length).collect() }
            database.writer.write { it.execute("INSERT INTO t VALUES (1)") }
            if (random.nextBoolean()) brief.random(random).cancel()
        }
        until { seen.lastOrNull() == 200L }
        (brief + steady).forEach { it.cancel() }
        (brief + steady).joinAll()
        // Only now: the last value may come twice, and the second one would be added while the list is compared.
        assertEquals(seen.sorted(), seen)
        assertNoReaderIsLent(database)
    }

    /** Whatever runs when it closes ends with a value or an expected error, and the file holds whole transactions only. */
    @Test
    fun closeRacesOperations() = repeat(30) { round ->
        TestFolder().use { folder ->
            val path = folder.file("db.sqlite")
            val random = Random(round)
            val written = AtomicInteger()
            onTestThreads {
                val pool = DatabasePool.open(path) { }
                pool.write { it.execute("CREATE TABLE t (x)") }
                val work = List(24) { number ->
                    start<Any?> {
                        when (number % 4) {
                            0, 1 -> pool.write { db -> repeat(2) { db.execute("INSERT INTO t VALUES (1)") } }.also { written.incrementAndGet() }
                            2 -> pool.read { db -> db.long(slow) }
                            else -> pool.releaseMemory()
                        }
                    }
                }
                random.pause()
                val closing = List(2) { start { pool.close() } }
                closing.forEach { it.value() }
                work.forEach { assertExpected(it.result().exceptionOrNull()) }
                assertThrowsSuspending<DatabaseException> { pool.write {} }
                assertThrowsSuspending<DatabaseException> { pool.read {} }
            }
            val reopened = assertDoesNotThrow<DatabasePool> { DatabasePool.bootstrapOpen(path) }
            assertEquals(2L * written.get(), reopened.bootstrapRead { it.long("SELECT count(*) FROM t") })
            reopened.bootstrapClose()
        }
    }
}
