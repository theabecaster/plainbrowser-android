package com.plainbrowser.core.sqlite

import java.util.Collections
import java.util.concurrent.CompletableFuture
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/** What the first review found (docs/reviews/sp3-r1-codex.md). iOS has no such tests; the numbers are the review's points. */
class ReviewTests {
    private val family = """
        CREATE TABLE parent (id INTEGER PRIMARY KEY);
        CREATE TABLE child (id INTEGER PRIMARY KEY, parent INTEGER REFERENCES parent DEFERRABLE INITIALLY DEFERRED);
        """
    private val orphan = "INSERT INTO child (parent) VALUES (7) RETURNING id"

    // MARK: 1. A commit that fails in the reset

    /** Stopped after its first row, such a statement commits when it is reset, and that can fail. */
    @ParameterizedTest
    @EnumSource
    fun aCommitThatFailsInTheResetIsRaised(kind: WriterKind) = withDatabase(kind, family) { database ->
        val error = assertThrowsSuspending<DatabaseException> {
            database.writer.writeWithoutTransaction { db -> db.fetchOne(orphan) { it.long(0) } }
        }
        assertEquals(787, error.extendedResultCode)
        assertEquals(0, database.writer.read { it.long("SELECT count(*) FROM child") })
    }

    @Test
    fun aBusyCommitInTheResetIsRaised() = TestFolder().use { folder ->
        val path = folder.file("db.sqlite")
        DatabasePool.bootstrapOpen(setup(path, readerCount = 1, writerBusyMilliseconds = 1)).use2 { pool ->
            // Without the WAL, a reader's lock stands in the way of the commit and not of the insert.
            pool.bootstrapWrite { it.execute("CREATE TABLE t (x); INSERT INTO t VALUES (1); PRAGMA journal_mode = DELETE") }
            RawConnection(path).use { reader ->
                reader.execute("BEGIN")
                reader.execute("SELECT * FROM t")
                val error = assertThrows<DatabaseException> {
                    pool.bootstrapWrite { db -> db.fetchOne("INSERT INTO t VALUES (2) RETURNING x") { it.long(0) } }
                }
                assertEquals(DatabaseErrorKind.BUSY, error.kind)
                reader.execute("COMMIT")
            }
            assertEquals(1, pool.bootstrapWrite { it.long("SELECT count(*) FROM t") })
        }
    }

    /** Nobody closed the cursor, so the operation does, and fails with it. */
    @ParameterizedTest
    @EnumSource
    fun aCommitThatFailsAtTheOperationsEndIsRaised(kind: WriterKind) = withDatabase(kind, family) { database ->
        val error = assertThrowsSuspending<DatabaseException> {
            database.writer.writeWithoutTransaction { db -> assertTrue(db.makeStatement(orphan).cursor().next()) }
        }
        assertEquals(787, error.extendedResultCode)
        assertEquals(1, database.writer.read { it.long("SELECT 1") })
    }

    /** The block's own error is on its way already: it says more. */
    @ParameterizedTest
    @EnumSource
    fun anErrorOnItsWayIsNotReplacedByTheResets(kind: WriterKind) = withDatabase(kind, family) { database ->
        val inTheCursor = runCatching {
            database.writer.writeWithoutTransaction { db -> db.fetchOne(orphan) { error("mine") } }
        }
        assertEquals("mine", inTheCursor.exceptionOrNull()?.message)
        val atTheEnd = runCatching {
            database.writer.writeWithoutTransaction { db ->
                db.makeStatement(orphan).cursor().next()
                error("mine")
            }
        }
        assertEquals("mine", atTheEnd.exceptionOrNull()?.message)
    }

    // MARK: 4. Readers

    /** The waiting read asks while the only reader closes. Its place then goes to the one that waits. */
    @Test
    fun aReaderClosedForMemoryMakesRoomForAWaitingRead() = TestFolder().use { folder ->
        DatabasePool.bootstrapOpen(setup(folder.file("db.sqlite"), readerCount = 1)).use2 { pool ->
            onTestThreads {
                pool.read { it.long("SELECT 1") }
                val gate = Signal()
                val isBusy = Signal()
                val reader = pool.readers.acquireBlocking()
                reader.dispatch {
                    pool.readers.release(reader)
                    isBusy.fire()
                    gate.await()
                }
                isBusy.await()
                val release = start { pool.releaseMemory() }
                until { pool.readers.snapshot.idle == 0 }
                val read = start { pool.read { it.long("SELECT 1") } }
                assertEquals(1, pool.readers.snapshot.waiters)
                gate.fire()
                release.value()
                assertEquals(1, withTimeout(10_000) { read.value() })
            }
        }
    }

    // MARK: 5. An operation inside an operation

    @ParameterizedTest
    @EnumSource
    fun aWriteInsideAWriteIsRefused(kind: WriterKind) = withDatabase(kind, "CREATE TABLE t (x)") { database ->
        val writer = database.writer
        val calls = listOf<suspend () -> Unit>(
            { writer.write { it.execute("INSERT INTO t VALUES (2)") } },
            { writer.writeWithoutTransaction { it.execute("INSERT INTO t VALUES (2)") } },
            { writer.addObserver(ChangeObserver(setOf("t")) {}) },
            { writer.releaseMemory() },
        )
        for (call in calls) {
            // The limit is there for the failure: a refusal comes at once.
            val inner = writer.write { runCatching { runBlocking { withTimeout(2_000) { call() } } } }
            assertEquals("a database operation waited for itself", inner.exceptionOrNull()?.message)
        }
        writer.write { it.execute("INSERT INTO t VALUES (1)") }
        assertEquals(1, database.count())
    }

    // MARK: 6. The same SQL twice at once

    @ParameterizedTest
    @EnumSource
    fun theSameCachedSQLInsideItselfReadsEveryRow(kind: WriterKind) =
        withDatabase(kind, "CREATE TABLE t (x); INSERT INTO t VALUES (1), (2), (3)") { database ->
            val sql = "SELECT x FROM t ORDER BY x"
            database.writer.read { db ->
                val seen = mutableListOf<Long>()
                db.cachedStatement(sql).cursor().use { outer ->
                    while (outer.next()) {
                        seen += outer.long(0)
                        check(seen.size < 10) { "the outer read starts again and again" }
                        assertEquals(listOf(1L, 2L, 3L), db.cachedStatement(sql).fetchAll { it.long(0) })
                    }
                }
                assertEquals(listOf(1L, 2L, 3L), seen)
                // Before the first step too.
                val first = db.cachedStatement(sql).cursor()
                val second = db.cachedStatement(sql).cursor()
                assertTrue(first.next() && second.next() && first.next())
                assertEquals(2L to 1L, first.long(0) to second.long(0))
                listOf(first, second).forEach(RowCursor::close)
                assertTrue(db.cachedStatement(sql) === db.cachedStatement(sql))
            }
        }

    /** One statement has one set of rows. The first cursor ends loudly, and its close leaves the second alone. */
    @Test
    fun aStatementStartedAgainEndsItsFirstCursor() =
        withDatabase(WriterKind.MEMORY, "CREATE TABLE t (x); INSERT INTO t VALUES (1), (2)") { database ->
            database.writer.read { db ->
                val statement = db.makeStatement("SELECT x FROM t ORDER BY x")
                val first = statement.cursor().also { it.next() }
                val second = statement.cursor().also { it.next() }
                assertThrows<IllegalStateException> { first.long(0) }
                assertThrows<IllegalStateException> { first.next() }
                first.close()
                assertTrue(second.next())
                assertEquals(2, second.long(0))
            }
        }

    // MARK: 7. Whose transaction it is

    @ParameterizedTest
    @EnumSource
    fun aBlockCannotEndOrBeginItsOwnTransaction(kind: WriterKind) = withDatabase(kind, "CREATE TABLE t (x)") { database ->
        for (sql in listOf("COMMIT", "END TRANSACTION", "ROLLBACK", "BEGIN", "BEGIN IMMEDIATE")) {
            val error = assertThrowsSuspending<DatabaseException> {
                database.writer.write { db ->
                    db.execute("INSERT INTO t VALUES (1)")
                    db.execute(sql)
                }
            }
            assertEquals(ResultCode.MISUSE, error.resultCode, sql)
            assertEquals(0, database.count(), sql)
            // It never ran, so a block that goes on still has its transaction.
            database.writer.write { db ->
                db.execute("INSERT INTO t VALUES (1)")
                assertThrows<DatabaseException> { db.execute(sql) }
                assertTrue(db.isInsideTransaction)
                db.execute("DELETE FROM t")
            }
            val inARead = assertThrowsSuspending<DatabaseException> { database.writer.read { it.execute(sql) } }
            assertEquals(ResultCode.MISUSE, inARead.resultCode, sql)
        }
        // Savepoints stay inside, and outside a managed transaction a block does as it likes.
        database.writer.write { it.execute("SAVEPOINT a; INSERT INTO t VALUES (1); ROLLBACK TO a; RELEASE a; INSERT INTO t VALUES (2)") }
        database.writer.writeWithoutTransaction { it.execute("BEGIN; INSERT INTO t VALUES (3); COMMIT") }
        assertEquals(2, database.count())
    }

    // MARK: 8 and 9. Observers

    @ParameterizedTest
    @EnumSource
    fun aFailingObserverStopsNobody(kind: WriterKind) = withDatabase(kind, "CREATE TABLE t (x)") { database ->
        val heard = Collections.synchronizedList(mutableListOf<String>())
        database.writer.addObserver(ChangeObserver(setOf("t")) { error("the first observer") })
        database.writer.addObserver(ChangeObserver(setOf("t")) { heard += "second" })
        val result = database.writer.write { db ->
            db.execute("INSERT INTO t VALUES (1)")
            db.afterNextTransaction({ error("the first callback") })
            db.afterNextTransaction({ heard += "callback" })
            "done"
        }
        assertEquals("done", result)
        assertEquals(listOf("second", "callback"), heard)
        assertEquals(listOf("the first observer", "the first callback"), database.callbackFailures.map { it.message })
        database.callbackFailures.clear()
        assertEquals(1, database.count())
    }

    @ParameterizedTest
    @EnumSource
    fun anObserverRegisteredTwiceHearsOnce(kind: WriterKind) = withDatabase(kind, "CREATE TABLE t (x)") { database ->
        var heard = 0
        val observer = ChangeObserver(setOf("t")) { heard++ }
        repeat(2) { database.writer.addObserver(observer) }
        database.writer.write { it.execute("INSERT INTO t VALUES (1)") }
        assertEquals(1, heard)
        database.writer.removeObserver(observer)
        database.writer.write { it.execute("INSERT INTO t VALUES (2)") }
        assertEquals(1, heard)
    }

    /** Registered again, it takes other slots. It must not hear of what its old ones stand for now. */
    @ParameterizedTest
    @EnumSource
    fun anObserverRegisteredAgainForgetsItsOldSlots(kind: WriterKind) =
        withDatabase(kind, "CREATE TABLE a (x); CREATE TABLE b (x)") { database ->
            var heard = 0
            val first = ChangeObserver(setOf("a")) { heard++ }
            database.writer.addObserver(first)
            database.writer.removeObserver(first)
            database.writer.addObserver(ChangeObserver(setOf("b")) {})
            database.writer.addObserver(first)
            database.writer.write { it.execute("INSERT INTO b VALUES (1)") }
            assertEquals(0, heard)
            database.writer.write { it.execute("INSERT INTO a VALUES (1)") }
            assertEquals(1, heard)
        }

    // MARK: 10. Threads

    @ParameterizedTest
    @EnumSource
    fun anotherThreadIsRefusedWhileTheOperationRuns(kind: WriterKind) =
        withDatabase(kind, "CREATE TABLE t (x); INSERT INTO t VALUES (1), (2)") { database ->
            database.writer.read { db ->
                val statement = db.makeStatement("SELECT x FROM t")
                val cached = db.cachedStatement("SELECT x FROM t")
                val rows = statement.cursor().also { it.next() }
                val uses = mapOf<String, () -> Any?>(
                    "changesCount" to { db.changesCount },
                    "isInsideTransaction" to { db.isInsideTransaction },
                    "execute" to { db.execute("SELECT 1") },
                    "cachedStatement" to { db.cachedStatement("SELECT 1") },
                    "tableExists" to { db.tableExists("t") },
                    "columnCount" to { statement.columnCount },
                    "columnName" to { statement.columnName(0) },
                    "isReadOnly" to { statement.isReadOnly },
                    "fetchAll" to { cached.fetchAll { it.long(0) } },
                    "reset" to { statement.reset() },
                    "statement close" to { statement.close() },
                    "next" to { rows.next() },
                    "long" to { rows.long(0) },
                    "text" to { rows.text(0) },
                    "type" to { rows.type(0) },
                    "cursor columnCount" to { rows.columnCount },
                    "cursor columnName" to { rows.columnName(0) },
                    "cursor close" to { rows.close() },
                )
                val results = CompletableFuture<Map<String, Throwable?>>()
                thread { results.complete(uses.mapValues { (_, use) -> runCatching { use() }.exceptionOrNull() }) }
                assertEquals(emptySet<String>(), results.get().filterValues { it !is IllegalStateException }.keys)
                assertEquals(1, rows.long(0))
                assertTrue(rows.next())
            }
        }

    // MARK: 13. NUL

    @ParameterizedTest
    @EnumSource
    fun aNULInSQLOrANameIsRefused(kind: WriterKind) = withDatabase(kind, "CREATE TABLE t (x)") { database ->
        val inBlocks = listOf<(Database) -> Unit>(
            { it.execute("INSERT INTO t VALUES (1)\u0000; nonsense") },
            { it.makeStatement("SELECT 1\u0000 nonsense") },
            { it.cachedStatement("SELECT 1\u0000") },
            { it.add(DatabaseFunction("f\u0000g", 0) { 1 }) },
        )
        for (use in inBlocks) {
            assertEquals(ResultCode.MISUSE, assertThrowsSuspending<DatabaseException> { database.writer.write(use) }.resultCode)
        }
        val observed = assertThrowsSuspending<DatabaseException> { database.writer.addObserver(ChangeObserver(setOf("t\u0000u")) {}) }
        assertEquals(ResultCode.MISUSE, observed.resultCode)
        assertEquals(ResultCode.MISUSE, assertThrows<DatabaseException> { DatabasePool.bootstrapOpen(database.path + "\u0000x") }.resultCode)
        assertEquals("a\u0000b", database.writer.read { db -> db.fetchOne("SELECT ?", arguments("a\u0000b")) { it.text(0) } })
    }

    // MARK: 14. What an exception says

    @ParameterizedTest
    @EnumSource
    fun exceptionsNameNeitherSQLNorValues(kind: WriterKind) = withDatabase(
        kind,
        "CREATE TABLE t (x UNIQUE CHECK (x <> 'hushcheck')); INSERT INTO t VALUES ('hush'); CREATE VIRTUAL TABLE f USING fts5(x)",
        prepare = { db ->
            db.add(DatabaseFunction("fails", 1) { throw IllegalArgumentException("not a number: ${it[0]}") })
            db.add(DatabaseFunction("refuses", 1) { throw DatabaseException("refused: ${it[0]}") })
        },
    ) { database ->
        val uses = listOf<(Database) -> Unit>(
            { it.execute("INSERT INTO t VALUES ('hush')") },
            { it.execute("INSERT INTO t VALUES ('hushcheck')") },
            { it.execute("SELEC 'hush'") },
            { it.execute("SELECT 'hush' FROM hushtable") },
            { it.makeStatement("SELECT 'hush'; SELECT 'hush'") },
            { it.execute("SELECT 'hush', ?") },
            { db -> db.fetchAll("SELECT * FROM f WHERE f MATCH ?", arguments("\"hush")) { it.text(0) } },
            { db -> db.fetchOne("SELECT fails(?)", arguments("hush")) { it.long(0) } },
            { db -> db.fetchOne("SELECT refuses(?)", arguments("hush")) { it.long(0) } },
        )
        for ((index, use) in uses.withIndex()) {
            val error = assertThrowsSuspending<DatabaseException> { database.writer.write(use) }
            assertFalse("hush" in error.stackTraceToString(), "use $index: $error")
            // For a debugger, not for a log.
            assertFalse(error.sql.isNullOrEmpty())
            assertTrue(error.resultCode != ResultCode.OK)
        }
        // A copy that refuses to convert: it knows no SQL, and says nothing of the value.
        val copy = database.writer.write { db -> db.fetchOne("SELECT 'hush'", read = Row::copy)!! }
        assertFalse("hush" in assertThrows<DatabaseException> { copy.long(0) }.stackTraceToString())
    }
}
