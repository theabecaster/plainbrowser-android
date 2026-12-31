package com.plainbrowser.core.sqlite

import java.io.File
import java.util.Collections
import kotlin.concurrent.thread
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * iOS's `NativeBackendTests`: cancels between operations, readers, schema cache, close, and the SQL that runs around a
 * block. Not ported: `bootstrapOnTheMainThreadTrapsForAPool` (Android's main thread is `:core:storage`'s concern) and
 * `aRowOutlivesItsTemporaryCursor` (a Kotlin row is its cursor; `RowCursorTests.aCursorCannotBeReadAfterItsEnd` covers it).
 */
class NativeBackendTests {
    // MARK: Cancels between operations

    /** A cancel at the very end of an operation must never interrupt the next one on the same connection. */
    @ParameterizedTest
    @EnumSource
    fun lateCancelsNeverReachTheNextOperation(kind: WriterKind) = withDatabase(kind, "CREATE TABLE t (x); INSERT INTO t VALUES (1)") { database ->
        repeat(2_000) { iteration ->
            val victim = start { database.count() }
            if (iteration % 2 == 0) yield()
            victim.cancel()
            // Not cancelled: it must see neither a CancellationException nor SQLITE_INTERRUPT.
            assertEquals(1, database.count())
            victim.result()
        }
    }

    /** A write cancelled at random points commits whole and says so, or not at all. */
    @ParameterizedTest
    @EnumSource
    fun cancelledWritesAreAtomic(kind: WriterKind) = withDatabase(kind, "CREATE TABLE t (a, b)") { database ->
        var committed = 0L
        repeat(300) { index ->
            val writing = start {
                database.writer.write { db ->
                    db.execute("INSERT INTO t VALUES (?, 'a')", arguments(index))
                    db.execute("INSERT INTO t VALUES (?, 'b')", arguments(index))
                }
            }
            if (index % 3 == 0) Thread.sleep(0, 20_000 * (index % 10))
            writing.cancel()
            if (writing.result().isSuccess) committed++
            database.writer.write { it.execute("INSERT INTO t VALUES (-1, 'probe'); DELETE FROM t WHERE a = -1") }
        }
        val (pairs, halves) = database.writer.read { db ->
            db.long("SELECT count(DISTINCT a) FROM t") to
                db.long("SELECT count(*) FROM (SELECT a FROM t GROUP BY a HAVING count(*) != 2)")
        }
        assertEquals(committed, pairs)
        assertEquals(0, halves)
    }

    /** The trace runs inside the pragma's step, so the cancel lands there every time. */
    @Test
    fun aReadCancelledInItsQueryOnlyPragmaLeavesTheDatabaseWritable() = withDatabase(WriterKind.MEMORY, "CREATE TABLE t (x)") { database ->
        val inPragma = Signal()
        val proceed = Signal()
        database.writer.bootstrapWrite { db ->
            db.trace { event ->
                if (event.sql == "PRAGMA query_only = 1") {
                    inPragma.fire()
                    proceed.await()
                }
            }
        }
        val reading = start { database.count() }
        inPragma.await()
        reading.cancel()
        proceed.fire()
        reading.assertCancelled()
        database.writer.bootstrapWrite { it.trace(null) }
        database.writer.write { it.execute("INSERT INTO t VALUES (1)") }
        assertEquals(1, database.count())
    }

    // MARK: Readers

    /** A database closed after a truncating checkpoint, its WAL files gone, opens for readers. */
    @Test
    fun readersOpenAfterTheWALIsGone() = TestFolder().use { folder ->
        val path = folder.file("db.sqlite")
        onTestThreads {
            DatabasePool.bootstrapOpen(path).use2 { pool ->
                pool.write { db ->
                    db.execute("CREATE TABLE t (x)")
                    for (value in 0 until 100) db.execute("INSERT INTO t VALUES (?)", arguments(value))
                }
                pool.writeWithoutTransaction { it.checkpoint(CheckpointMode.TRUNCATE) }
            }
            for (suffix in listOf("-wal", "-shm")) File(path + suffix).delete()
            DatabasePool.bootstrapOpen(path).use2 { pool ->
                suspend fun readConcurrently() = List(5) {
                    async {
                        pool.read {
                            Thread.sleep(10)
                            it.long("SELECT count(*) FROM t")
                        }
                    }
                }.awaitAll()
                assertEquals(List(5) { 100L }, readConcurrently())
                val writing = start {
                    pool.write {
                        it.execute("INSERT INTO t VALUES (100)")
                        Thread.sleep(50)
                    }
                }
                assertTrue(readConcurrently().all { it == 100L || it == 101L })
                writing.value()
            }
        }
    }

    /** A warm reader sees that the writer dropped a table. */
    @Test
    fun schemaChangesReachAWarmReader() = withDatabase(WriterKind.POOL, "CREATE TABLE moving (x); CREATE TABLE kept (y)") { database ->
        repeat(3) { assertTrue(database.writer.read { it.tableExists("moving") }) }
        database.writer.write { it.execute("DROP TABLE moving") }
        repeat(3) {
            assertFalse(database.writer.read { it.tableExists("moving") })
            assertTrue(database.writer.read { it.tableExists("KEPT") })
        }
        database.writer.write { it.execute("CREATE TABLE moving (x)") }
        assertTrue(database.writer.read { it.tableExists("moving") })
    }

    @ParameterizedTest
    @EnumSource
    fun theWritersSchemaCacheFollowsDDLAndRollbacks(kind: WriterKind) = withDatabase(kind) { database ->
        val results = database.writer.writeWithoutTransaction { db ->
            buildList {
                for (sql in listOf("SELECT 1", "CREATE TABLE t (x)", "BEGIN; DROP TABLE t", "ROLLBACK")) {
                    db.execute(sql)
                    add(db.tableExists("t"))
                }
            }
        }
        assertEquals(listOf(false, true, false, true), results)
    }

    @Test
    fun checkpointTruncateWithIdleReaders() =
        withDatabase(WriterKind.POOL, "CREATE TABLE t (x); INSERT INTO t VALUES (randomblob(200000))") { database ->
            database.count()
            database.writer.writeWithoutTransaction { it.checkpoint(CheckpointMode.TRUNCATE) }
            assertEquals(0, File(database.path + "-wal").length())
            assertEquals(200_000, database.writer.read { it.long("SELECT length(x) FROM t") })
        }

    @Test
    fun inMemoryBootstrapRunsOnTheMainThread() {
        val database = InMemoryDatabase.bootstrapOpen()
        assertEquals(1, database.bootstrapWrite { it.long("SELECT 1") })
        database.bootstrapClose()
    }

    // MARK: Failed open and close

    @Test
    fun aFileThatIsNotADatabaseFailsToOpen() = TestFolder().use { folder ->
        val path = folder.file("db.sqlite")
        File(path).writeBytes(ByteArray(4096) { 0x42 })
        val damaged = assertThrows<DatabaseException> { DatabasePool.bootstrapOpen(path) }
        assertEquals(ResultCode.NOTADB to DatabaseErrorKind.CORRUPT, damaged.resultCode to damaged.kind)
        val missing = assertThrows<DatabaseException> { DatabasePool.bootstrapOpen(folder.file("missing/db.sqlite")) }
        assertEquals(DatabaseErrorKind.INPUT_OUTPUT, missing.kind)
    }

    @ParameterizedTest
    @EnumSource
    fun closeIsIdempotentAndEveryEntryPointThrowsAfterIt(kind: WriterKind) = withDatabase(kind) { database ->
        database.writer.read { it.long("SELECT 1") }
        database.writer.close()
        database.writer.close()
        assertThrowsSuspending<DatabaseException> { database.writer.write { it.execute("SELECT 1") } }
        assertThrowsSuspending<DatabaseException> { database.writer.writeWithoutTransaction { it.execute("SELECT 1") } }
        assertThrows<DatabaseException> { database.writer.bootstrapWrite { it.execute("SELECT 1") } }
        assertThrowsSuspending<DatabaseException> { database.writer.addObserver(ChangeObserver(setOf("t")) {}) }
        database.writer.releaseMemory()
    }

    /** Memory is released after a close, and beside one, in both orders. Neither touches a freed connection. */
    @ParameterizedTest
    @EnumSource
    fun releaseMemoryAfterCloseIsANoOp(kind: WriterKind) = repeat(20) {
        withDatabase(kind, "CREATE TABLE t (x)") { database ->
            database.count()
            database.writer.close()
            database.writer.releaseMemory()
            database.writer.releaseMemory()
        }
    }

    @ParameterizedTest
    @EnumSource
    fun releaseMemoryRacingCloseIsSafe(kind: WriterKind) = repeat(200) { iteration ->
        withDatabase(kind) { database ->
            database.writer.read { it.long("SELECT 1") }
            listOf(
                launch { database.writer.releaseMemory() },
                launch { database.writer.close() },
                launch { if (iteration % 2 == 0) database.writer.releaseMemory() },
            ).forEach { it.join() }
            database.writer.close()
            database.writer.releaseMemory()
        }
    }

    // MARK: SQL as iOS runs it

    /** The schema list, temp first, each schema read when it is needed, up to the first match. */
    @ParameterizedTest
    @EnumSource
    fun tableExistsTracesLikeGRDB(kind: WriterKind) = TestFolder().use { folder ->
        withDatabase(kind, "CREATE TABLE t (x)") { database ->
            val other = folder.file("other.sqlite")
            val events = mutableListOf<String>()
            val found = database.writer.writeWithoutTransaction { db ->
                db.trace { events += it.expandedSQL }
                buildList {
                    add(db.tableExists("t"))
                    add(db.tableExists("missing"))
                    add(db.tableExists("T"))
                    db.execute("CREATE TEMP TABLE scratch (x)")
                    add(db.tableExists("t"))
                    add(db.tableExists("scratch"))
                    db.execute("ATTACH DATABASE ? AS other", arguments(other))
                    db.execute("CREATE TABLE other.elsewhere (x)")
                    add(db.tableExists("elsewhere"))
                    add(db.tableExists("nowhere"))
                    db.execute("DETACH DATABASE other")
                    add(db.tableExists("elsewhere"))
                    db.trace(null)
                }
            }
            assertEquals(listOf(true, false, true, true, true, true, false, false), found)
            val schemas = "PRAGMA database_list"
            val main = "SELECT type, name, tbl_name, sql FROM sqlite_master"
            val temp = "SELECT type, name, tbl_name, sql FROM sqlite_temp_master"
            assertEquals(
                listOf(
                    schemas, main,
                    "CREATE TEMP TABLE scratch (x)",
                    schemas, temp, main,
                    "ATTACH DATABASE '<other>' AS other",
                    "CREATE TABLE other.elsewhere (x)",
                    schemas, temp, main, "SELECT type, name, tbl_name, sql FROM other.sqlite_master",
                    "DETACH DATABASE other",
                    schemas, temp, main,
                ),
                events.map { it.replace(other, "<other>") },
            )
        }
    }

    @ParameterizedTest
    @EnumSource
    fun writesRunGRDBsSQL(kind: WriterKind) = withDatabase(kind, "CREATE TABLE t (id INTEGER PRIMARY KEY, x)") { database ->
        val events = mutableListOf<String>()
        database.writer.writeWithoutTransaction { db -> db.trace { events += it.expandedSQL } }
        database.writer.write { db ->
            db.execute(
                "INSERT INTO t (x) VALUES (?); INSERT INTO t (x) VALUES (:y)",
                arguments(1) + StatementArguments.named("y" to "two"),
            )
            db.cachedStatement("UPDATE t SET x = ? WHERE id = ?").execute(arguments(3.5, 1))
            db.fetchAll("SELECT * FROM t WHERE x = ?", arguments("two")) {}
            // A constraint failure inside the transaction.
            val _ = runCatching { db.execute("INSERT INTO t (id) VALUES (1)") }
        }
        val _ = runCatching {
            database.writer.write { db ->
                db.execute("INSERT INTO t (x) VALUES ('rolled back')")
                throw DatabaseException("abort")
            }
        }
        database.writer.writeWithoutTransaction { it.trace(null) }
        assertEquals(
            listOf(
                "BEGIN IMMEDIATE TRANSACTION",
                "INSERT INTO t (x) VALUES (1)",
                "INSERT INTO t (x) VALUES ('two')",
                "UPDATE t SET x = 3.5 WHERE id = 1",
                "SELECT * FROM t WHERE x = 'two'",
                "INSERT INTO t (id) VALUES (1)",
                "COMMIT TRANSACTION",
                "BEGIN IMMEDIATE TRANSACTION",
                "INSERT INTO t (x) VALUES ('rolled back')",
                "ROLLBACK TRANSACTION",
            ),
            events,
        )
    }

    @ParameterizedTest
    @EnumSource
    fun readsRunGRDBsSQL(kind: WriterKind) = withDatabase(kind, "CREATE TABLE t (x)") { database ->
        val events = mutableListOf<String>()
        database.writer.read { db ->
            db.trace { events += it.sql }
            db.long("SELECT count(*) FROM t")
        }
        database.writer.read { db ->
            db.long("SELECT 1")
            db.trace(null)
        }
        val expected = when (kind) {
            WriterKind.MEMORY -> listOf(
                "SELECT count(*) FROM t", "COMMIT TRANSACTION", "PRAGMA query_only = 0", "PRAGMA query_only = 1",
                "BEGIN DEFERRED TRANSACTION", "SELECT 1",
            )
            WriterKind.POOL -> listOf(
                "SELECT count(*) FROM t", "COMMIT TRANSACTION", "BEGIN DEFERRED TRANSACTION", "PRAGMA schema_version", "SELECT 1",
            )
        }
        assertEquals(expected, events)
    }

    /** Errors carry their code and the statement's SQL. SQLite's own wording is not pinned. */
    @Test
    fun errorsCarryTheirCodeAndSQL() = withDatabase(WriterKind.MEMORY, "CREATE TABLE t (id INTEGER PRIMARY KEY)") { database ->
        val cases = listOf<Triple<(Database) -> Unit, Int, String?>>(
            Triple({ it.execute("SELEC 1") }, 1, "SELEC 1"),
            Triple({ it.makeStatement("SELECT 1; SELECT 2") }, 21, "SELECT 1; SELECT 2"),
            Triple({ it.makeStatement("  -- nothing") }, 1, "  -- nothing"),
            Triple({ it.execute("SELECT ?", arguments(1, 2)) }, 21, null),
            Triple({ it.execute("SELECT :a") }, 21, "SELECT :a"),
            Triple({ it.execute("INSERT INTO t (id) VALUES (1); INSERT INTO t (id) VALUES (1)") }, 1555, "INSERT INTO t (id) VALUES (1)"),
            Triple({ it.execute("INSERT INTO missing VALUES (1)") }, 1, "INSERT INTO missing VALUES (1)"),
            Triple({ it.execute("SELECT \"no such column\" FROM t") }, 1, "SELECT \"no such column\" FROM t"),
        )
        for ((work, code, sql) in cases) {
            val error = assertThrowsSuspending<DatabaseException> { database.writer.write(work) }
            assertEquals(code to sql, error.extendedResultCode to error.sql)
            assertTrue(error.message!!.isNotEmpty())
        }
    }

    /** `close` returns once a read in progress has ended and its reader is closed, so the file opens again at once. */
    @Test
    fun closeWaitsForAReadInProgress() = withDatabase(WriterKind.POOL, "CREATE TABLE t (x); INSERT INTO t VALUES (1)") { database ->
        val pool = database.writer as DatabasePool
        val inRead = Signal()
        val finish = Signal()
        val events = Collections.synchronizedList(mutableListOf<String>())
        val reading = start {
            pool.read { db ->
                inRead.fire()
                finish.await()
                db.long("SELECT x FROM t").also { events += "read ended" }
            }
        }
        inRead.await()
        val closing = thread {
            pool.bootstrapClose()
            events += "close returned"
        }
        until { pool.readers.isClosedForTests }
        finish.fire()
        assertEquals(1, reading.value())
        closing.join()
        assertEquals(listOf("read ended", "close returned"), events)
        DatabasePool.bootstrapOpen(database.path).use2 { reopened ->
            reopened.write { it.execute("INSERT INTO t VALUES (2)") }
            assertEquals(2, reopened.read { it.long("SELECT count(*) FROM t") })
        }
    }
}
