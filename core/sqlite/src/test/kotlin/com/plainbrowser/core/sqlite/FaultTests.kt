package com.plainbrowser.core.sqlite

import com.plainbrowser.core.sqlitenative.NativeLibraryLoader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** `plain_faults.c`: makes one of SQLite's allocations on this thread fail. */
object Faults {
    init {
        NativeLibraryLoader.load()
    }

    @JvmStatic external fun arm(allocation: Int)

    @JvmStatic external fun disarm(): Boolean
}

/**
 * Memory runs out at every single allocation of an operation, one run for each. The operation either does its whole work or
 * fails as [ResultCode.NOMEM], and the connection goes on.
 */
@Tag("host") // Only the host's library can make an allocation fail.
class FaultTests {
    /** Runs [work] with its first allocation failing, then its second, until none is left to fail. */
    private fun <T> Database.sweep(expected: T, work: () -> T) {
        var failures = 0
        for (allocation in 1..100_000) {
            Faults.arm(allocation)
            val result = runCatching(work)
            val hasFailed = Faults.disarm()
            result.onSuccess { assertEquals(expected, it, "allocation $allocation") }.onFailure {
                failures++
                val isShortOfMemory = it is OutOfMemoryError || (it as? DatabaseException)?.resultCode == ResultCode.NOMEM
                assertTrue(hasFailed && isShortOfMemory, "allocation $allocation: ${it.stackTraceToString()}")
            }
            assertEquals(1, long("SELECT 1"))
            if (!hasFailed) {
                assertTrue(failures > 0, "nothing failed")
                return
            }
        }
        error("no end")
    }

    /** Point 2: the second compilation, of what follows the first statement, fails. */
    @Test
    fun compiling() = withDatabase(WriterKind.MEMORY) { database ->
        database.writer.writeWithoutTransaction { db ->
            db.sweep(1) { db.makeStatement("SELECT 1; -- and nothing more").use { it.columnCount } }
        }
    }

    /** Point 3. In a UTF-16 database every text is converted, so reading a row can fail too. */
    @Test
    fun reading() = withDatabase(
        WriterKind.MEMORY,
        "CREATE TABLE t (id INTEGER PRIMARY KEY, x TEXT); INSERT INTO t (x) VALUES ('one'), ('two'), ('three')",
        prepare = { it.execute("PRAGMA encoding = 'UTF-16'") },
    ) { database ->
        database.writer.writeWithoutTransaction { db ->
            db.sweep(listOf("one", "two", "three")) {
                db.makeStatement("SELECT x FROM t ORDER BY id").use { statement -> statement.fetchAll { it.text(0) } }
            }
        }
    }

    /** Point 11: text that JNI cannot take as it is goes through a buffer, which can fail between two calls into the VM. */
    @Test
    fun functionsAndTraces() {
        val long = "é".repeat(600)
        withDatabase(WriterKind.MEMORY, prepare = { db -> db.add(DatabaseFunction("same", 1) { it[0] }) }) { database ->
            database.writer.writeWithoutTransaction { db ->
                db.trace { }
                db.sweep(long) { db.fetchOne("SELECT same(?), '$long'", arguments(long)) { it.text(0) } }
                db.trace(null)
            }
        }
    }

    /** A write is whole or not there. */
    @Test
    fun writing() = withDatabase(
        WriterKind.POOL,
        "CREATE TABLE t (id INTEGER PRIMARY KEY, x TEXT UNIQUE)",
    ) { database ->
        for (allocation in 1..100_000) {
            var hasFailed = false
            val result = runCatching {
                database.writer.write { db ->
                    Faults.arm(allocation)
                    try {
                        db.execute("INSERT INTO t (x) VALUES (?)", arguments("$allocation"))
                        db.fetchOne("INSERT INTO t (x) VALUES (?) RETURNING id", arguments("and $allocation")) { it.long(0) }
                    } finally {
                        hasFailed = Faults.disarm()
                    }
                }
            }
            val written = database.writer.read { it.long("SELECT count(*) FROM t WHERE x IN (?, ?)", "$allocation", "and $allocation") }
            assertEquals(if (result.isSuccess) 2 else 0, written, "allocation $allocation")
            if (!hasFailed) return@withDatabase result.getOrThrow().let {}
        }
    }
}
