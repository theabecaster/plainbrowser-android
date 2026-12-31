package com.plainbrowser.core.sqlite

import com.plainbrowser.core.sqlite.DatabaseValue.Blob
import com.plainbrowser.core.sqlite.DatabaseValue.Integer
import com.plainbrowser.core.sqlite.DatabaseValue.Null
import com.plainbrowser.core.sqlite.DatabaseValue.Real
import com.plainbrowser.core.sqlite.DatabaseValue.Text
import com.plainbrowser.core.sqlitenative.SQLiteNative
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/** iOS's `BackendTests`: functions, schema queries, counters, checkpoint, trace, setup, memory and close. */
class BackendTests {
    @ParameterizedTest
    @EnumSource
    fun functionsConvertValuesBothWays(kind: WriterKind) = withDatabase(kind, prepare = { db ->
        db.add(DatabaseFunction("echo", 1, isPure = true) { it[0] })
        db.add(
            DatabaseFunction("describe", 1) {
                when (it[0]) {
                    Null -> "null"
                    is Integer -> "integer"
                    is Real -> "real"
                    is Text -> "text"
                    is Blob -> "blob"
                }
            },
        )
        db.add(DatabaseFunction("nullresult", 0) { null })
        db.add(DatabaseFunction("fail", 0) { throw DatabaseException("plain failure") })
        db.add(DatabaseFunction("busy", 0) { throw DatabaseException(ResultCode.BUSY, "é\uD83D\uDE00") })
        db.add(DatabaseFunction("crash", 0) { throw IllegalStateException("unexpected") })
    }) { database ->
        val values = database.writer.read { db ->
            db.fetchOne(
                "SELECT echo(1), echo(1.5), echo(?), echo(x'0001'), echo(NULL), describe(2.5), nullresult(), echo('')",
                arguments("a\u0000b\uD83D\uDE00"),
            ) { row -> List(8, row::value) }
        }
        assertEquals(
            listOf(Integer(1), Real(1.5), Text("a\u0000b\uD83D\uDE00"), Blob(byteArrayOf(0, 1)), Null, Text("real"), Null, Text("")),
            values,
        )
        val plain = assertThrowsSuspending<DatabaseException> { database.writer.read { it.long("SELECT fail()") } }
        assertEquals(ResultCode.ERROR to "plain failure", plain.resultCode to plain.detail)
        val coded = assertThrowsSuspending<DatabaseException> { database.writer.read { it.long("SELECT busy()") } }
        assertEquals(ResultCode.BUSY to "é\uD83D\uDE00", coded.resultCode to coded.detail)
        val crash = assertThrowsSuspending<DatabaseException> { database.writer.read { it.long("SELECT crash()") } }
        assertTrue("unexpected" in crash.detail!!)
    }

    /** One step that calls a function for very many rows must not run out of JNI's local references. */
    @Test
    fun aFunctionRunsForEveryRowOfOneStep() = withDatabase(WriterKind.MEMORY, prepare = { db ->
        db.add(DatabaseFunction("echo", 1) { it[0] })
    }) { database ->
        val sum = database.writer.read {
            it.long("WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c LIMIT 200000) SELECT sum(length(echo('a' || x))) FROM c")
        }
        assertEquals((1..200000).sumOf { "a$it".length.toLong() }, sum)
    }

    @Test
    fun prepareRunsOnEveryConnection() {
        val connections = AtomicInteger()
        withDatabase(WriterKind.POOL, prepare = { db ->
            connections.incrementAndGet()
            db.execute("PRAGMA synchronous = NORMAL")
        }) { database ->
            database.writer.write { it.execute("CREATE TABLE t (x)") }
            assertEquals(1, database.writer.read { it.long("PRAGMA synchronous") })
        }
        assertEquals(2, connections.get())
    }

    @ParameterizedTest
    @EnumSource
    fun connectionDefaults(kind: WriterKind) = withDatabase(kind) { database ->
        val (foreignKeys, journal) = database.writer.read { db ->
            db.long("PRAGMA foreign_keys") to db.fetchOne("PRAGMA journal_mode") { it.text(0) }
        }
        assertEquals(1, foreignKeys)
        assertEquals(if (kind == WriterKind.POOL) "wal" else "memory", journal)
    }

    /** What the build of the library promises, as SQLite itself reports it (docs/plan/04, D6). */
    @Test
    fun theLibraryIsBuiltAsPlanned() = withDatabase(WriterKind.POOL) { database ->
        assertEquals("3.55.0", SQLiteNative.version())
        database.writer.writeWithoutTransaction { db ->
            val options = db.fetchAll("PRAGMA compile_options") { it.text(0)!! }.toSet()
            for (option in listOf("ENABLE_FTS5", "THREADSAFE=2", "DEFAULT_WAL_SYNCHRONOUS=1", "TEMP_STORE=2", "DQS=0")) {
                assertTrue(option in options, "$option is missing in $options")
            }
            assertFalse(options.any { it.startsWith("OMIT_PROGRESS") })
            // As the system's library on iOS answers: deleted rows are overwritten where that costs no more I/O.
            assertEquals(2, db.long("PRAGMA secure_delete"))
            assertEquals(0, db.long("PRAGMA auto_vacuum"))
            assertEquals(0, db.long("PRAGMA mmap_size"))
            assertEquals(1, db.long("PRAGMA synchronous"))
        }
    }

    /** The tokenizer and FTS5's own secure-delete, which the Messages database asks for. */
    @Test
    fun fullTextSearchFoldsAccentsAndDeletesForGood() = withDatabase(WriterKind.POOL) { database ->
        database.writer.write { db ->
            db.execute("CREATE VIRTUAL TABLE s USING fts5(body, tokenize='unicode61 remove_diacritics 2', prefix='1 2')")
            db.execute("INSERT INTO s(s, rank) VALUES('secure-delete', 1)")
            db.execute("INSERT INTO s VALUES ('Café con leche'), ('Ênfase'), ('tea')")
            assertEquals(listOf(1L), db.longs("SELECT rowid FROM s WHERE s MATCH '\"cafe\"*'"))
            assertEquals(listOf(2L), db.longs("SELECT rowid FROM s WHERE s MATCH 'enf*'"))
            db.execute("DELETE FROM s WHERE rowid = 1")
            assertEquals(emptyList<Long>(), db.longs("SELECT rowid FROM s WHERE s MATCH 'cafe'"))
            db.execute("INSERT INTO s(s) VALUES('integrity-check')")
        }
    }

    @ParameterizedTest
    @EnumSource
    fun tableExistsIsCaseInsensitiveAndTablesOnly(kind: WriterKind) = withDatabase(kind) { database ->
        val found = database.writer.write { db ->
            db.execute("CREATE TABLE syncOutbox (x); CREATE VIEW v AS SELECT 1; CREATE TEMP TABLE scratch (y)")
            listOf("syncOutbox", "SYNCOUTBOX", "v", "scratch", "sqlite_master", "missing").map(db::tableExists)
        }
        assertEquals(listOf(true, true, false, true, false, false), found)
    }

    @ParameterizedTest
    @EnumSource
    fun counters(kind: WriterKind) = withDatabase(kind) { database ->
        database.writer.write { db ->
            db.execute("CREATE TABLE t (id INTEGER PRIMARY KEY, x)")
            db.execute("INSERT INTO t (id, x) VALUES (41, 'a'), (42, 'b')")
            assertEquals(42, db.lastInsertedRowID)
            val before = db.totalChangesCount
            db.execute("UPDATE t SET x = 'c'")
            assertEquals(2, db.changesCount)
            assertEquals(2, db.totalChangesCount - before)
        }
    }

    @Test
    fun checkpointTruncatesTheWAL() = withDatabase(WriterKind.POOL) { database ->
        database.writer.write { it.execute("CREATE TABLE t (x); INSERT INTO t VALUES (randomblob(100000))") }
        val wal = File(database.path + "-wal")
        assertTrue(wal.length() > 0)
        database.writer.writeWithoutTransaction { it.checkpoint(CheckpointMode.TRUNCATE) }
        assertEquals(0, wal.length())
        for (mode in CheckpointMode.entries) database.writer.writeWithoutTransaction { it.checkpoint(mode) }
    }

    @Test
    fun traceReportsSQLAndExpandedSQL() = withDatabase(WriterKind.MEMORY) { database ->
        val events = mutableListOf<TraceEvent>()
        database.writer.writeWithoutTransaction { db ->
            db.trace(events::add)
            db.long("SELECT ? + 1", 41)
            db.trace(null)
            db.long("SELECT 0")
        }
        assertEquals(listOf(TraceEvent("SELECT ? + 1", "SELECT 41 + 1")), events)
    }

    @ParameterizedTest
    @EnumSource
    fun bootstrapAccess(kind: WriterKind) = TestDatabase(kind).use { database ->
        val inside = database.writer.bootstrapWrite { db ->
            db.execute("CREATE TABLE t (x); INSERT INTO t VALUES (1)")
            db.isInsideTransaction
        }
        assertFalse(inside)
        val (count, readInside) = database.writer.bootstrapRead { db -> db.long("SELECT count(*) FROM t") to db.isInsideTransaction }
        assertEquals(1, count)
        assertTrue(readInside)
    }

    @ParameterizedTest
    @EnumSource
    fun releaseMemoryKeepsTheDatabaseWorking(kind: WriterKind) = withDatabase(kind, "CREATE TABLE t (x)") { database ->
        val count = "SELECT count(*) FROM t"
        database.writer.write { it.cachedStatement(count) }
        database.writer.read { db -> db.cachedStatement(count).fetchOne { it.long(0) } }
        database.writer.releaseMemory()
        database.writer.write { it.execute("INSERT INTO t VALUES (1)") }
        assertEquals(1, database.writer.read { db -> db.cachedStatement(count).fetchOne { it.long(0) } })
    }

    @ParameterizedTest
    @EnumSource
    fun cachedStatementsReuseAndInvalidateMetadata(kind: WriterKind) = withDatabase(kind) { database ->
        val insert = "INSERT INTO t (x) VALUES (:x)"
        fun x(value: Int) = StatementArguments.named("x" to value)
        database.writer.write { db ->
            db.execute("CREATE TABLE t (x)")
            repeat(3) { db.cachedStatement(insert).execute(x(it)) }
            assertTrue(db.cachedStatement(insert) === db.cachedStatement(insert))
            db.execute("DROP TABLE t; CREATE TABLE t (x, y)")
            db.cachedStatement(insert).execute(x(9))
            assertThrows<DatabaseException> { db.cachedStatement(insert).execute(StatementArguments.named("y" to 9)) }
        }
        database.writer.releaseMemory()
        val rows = database.writer.write { db ->
            db.cachedStatement(insert).execute(x(10))
            db.cachedStatement("SELECT x FROM t ORDER BY x").fetchAll { it.long(0) }
        }
        assertEquals(listOf(9L, 10L), rows)
        database.writer.close()
    }

    @ParameterizedTest
    @EnumSource
    fun closedDatabasesThrow(kind: WriterKind) = withDatabase(kind) { database ->
        database.writer.close()
        assertThrowsSuspending<DatabaseException> { database.writer.read { it.long("SELECT 1") } }
    }

    @Test
    fun primaryCodeComesFromTheExtendedOne() {
        val error = DatabaseException(ResultCode.CONSTRAINT or (3 shl 8), "m", " SELECT 1 ")
        assertEquals(ResultCode.CONSTRAINT, error.resultCode)
        assertEquals(DatabaseErrorKind.CONSTRAINT, error.kind)
        // iOS writes the primary code and the SQL. A text that can reach a log has neither SQL nor values (review, point 14).
        assertEquals("SQLite error 787: m", error.toString())
        assertEquals(" SELECT 1 ", error.sql)
        assertEquals(ResultCode.ERROR, DatabaseException("x").resultCode)
        assertTrue(DatabaseException(ResultCode.BUSY).message!!.isNotEmpty())
    }

    @Test
    fun sqliteErrorsMapToDatabaseError() = withDatabase(WriterKind.MEMORY) { database ->
        val error = assertThrowsSuspending<DatabaseException> {
            database.writer.write { it.execute("CREATE TABLE t (x UNIQUE); INSERT INTO t VALUES (1); INSERT INTO t VALUES (1)") }
        }
        assertEquals(ResultCode.CONSTRAINT or (8 shl 8), error.extendedResultCode)
        assertEquals("INSERT INTO t VALUES (1)", error.sql)
    }

    /** "Disk full", "busy" and "corrupt" stay apart (docs/plan/04, D6). Busy: `WriterLockTests`. */
    @Test
    fun aFullDiskAndADamagedFileAreToldApart() = withDatabase(WriterKind.POOL, "CREATE TABLE t (x)") { database ->
        val full = assertThrowsSuspending<DatabaseException> {
            database.writer.write { db ->
                db.execute("PRAGMA max_page_count = 10")
                db.execute("INSERT INTO t VALUES (randomblob(200000))")
            }
        }
        assertEquals(DatabaseErrorKind.DISK_FULL, full.kind)
        assertEquals(0, database.count())
        database.writer.writeWithoutTransaction { db ->
            db.execute("PRAGMA max_page_count = 100000; INSERT INTO t VALUES (zeroblob(50000))")
            db.checkpoint(CheckpointMode.TRUNCATE)
        }
        database.writer.close()
        File(database.path).let { file ->
            // The pages after the first two: the table's own first page and what follows it.
            val bytes = file.readBytes()
            bytes.fill(0x5A, 4096)
            file.writeBytes(bytes)
        }
        DatabasePool.bootstrapOpen(database.path).use2 { pool ->
            val damaged = assertThrowsSuspending<DatabaseException> { pool.read { it.long("SELECT count(*) FROM t") } }
            assertEquals(DatabaseErrorKind.CORRUPT, damaged.kind)
        }
    }
}
