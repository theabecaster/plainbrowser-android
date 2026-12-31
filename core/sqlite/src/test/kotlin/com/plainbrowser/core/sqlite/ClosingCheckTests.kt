package com.plainbrowser.core.sqlite

import java.util.Collections
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/** What the closing check of the review's fixes found (docs/reviews/sp3-r1-codex.md, "The closing check"). */
class ClosingCheckTests {
    // MARK: 1. A caller that goes on inside the turn of its own operation

    /** Runs [then] in a caller that goes on in the thread, and in the turn, of its [first] operation. Returns what it threw. */
    private fun <T> unconfined(writer: DatabaseWriter, isRead: Boolean, then: () -> T): Throwable? {
        val gate = Signal()
        val seen = CompletableFuture<Throwable?>()
        CoroutineScope(Dispatchers.Unconfined).launch {
            // Held until the caller waits: only then does it go on over there.
            if (isRead) writer.read { gate.await() } else writer.write { gate.await() }
            seen.complete(runCatching(then).exceptionOrNull())
        }
        gate.fire()
        // The limit is there for the failure: a refusal comes at once.
        return seen.get(10, TimeUnit.SECONDS)
    }

    /** No `use` and no `finally`: on a failure a view is blocked for good, and a close would hang after it. */
    private fun assertRefused(kind: WriterKind, isRead: Boolean, call: (DatabaseWriter) -> Unit) {
        val folder = TestFolder()
        val writer = if (kind == WriterKind.MEMORY) InMemoryDatabase.bootstrapOpen() else DatabasePool.bootstrapOpen(folder.file("db.sqlite"))
        assertEquals("a database operation waited for itself", unconfined(writer, isRead) { call(writer) }?.message)
        assertEquals(1, writer.bootstrapWrite { it.long("SELECT 1") })
        assertEquals(1, writer.bootstrapRead { it.long("SELECT 1") })
        if (writer is DatabasePool) assertEquals(0, writer.readers.snapshot.inUse)
        writer.bootstrapClose()
        folder.close()
    }

    @ParameterizedTest
    @EnumSource
    fun closeInTheTurnOfOnesOwnWriteIsRefused(kind: WriterKind) = assertRefused(kind, isRead = false) { it.bootstrapClose() }

    @ParameterizedTest
    @EnumSource
    fun aBootstrapWriteInTheTurnOfOnesOwnWriteIsRefused(kind: WriterKind) =
        assertRefused(kind, isRead = false) { writer -> writer.bootstrapWrite { } }

    /** The same on a reader, whose view `close` waits for too, and which the bootstrap read would get lent again. */
    @ParameterizedTest
    @EnumSource
    fun closeInTheTurnOfOnesOwnReadIsRefused(kind: WriterKind) = assertRefused(kind, isRead = true) { it.bootstrapClose() }

    @ParameterizedTest
    @EnumSource
    fun aBootstrapReadInTheTurnOfOnesOwnReadIsRefused(kind: WriterKind) =
        assertRefused(kind, isRead = true) { writer -> writer.bootstrapRead { } }

    // MARK: 2 and 3. What a callback leaves behind

    private val leftOpen = "a callback left a transaction open"
    private val family = """
        CREATE TABLE parent (id INTEGER PRIMARY KEY);
        CREATE TABLE child (id INTEGER PRIMARY KEY, parent INTEGER REFERENCES parent DEFERRABLE INITIALLY DEFERRED);
        """
    private val orphan = "INSERT INTO child (parent) VALUES (7) RETURNING id"

    private fun TestDatabase.assertCallbackFailures(vararg messages: String) {
        assertEquals(messages.toList(), callbackFailures.map { it.message })
        callbackFailures.clear()
    }

    @ParameterizedTest
    @EnumSource
    fun aTransactionACallbackLeavesOpenIsRolledBack(kind: WriterKind) = withDatabase(kind, "CREATE TABLE t (x)") { database ->
        val heard = Collections.synchronizedList(mutableListOf<String>())
        val result = database.writer.write { db ->
            db.execute("INSERT INTO t VALUES (1)")
            db.afterNextTransaction({
                it.execute("BEGIN; INSERT INTO t VALUES (2)")
                error("mine")
            })
            db.afterNextTransaction({ heard += "second, inside: ${it.isInsideTransaction}" })
            "done"
        }
        assertEquals("done", result)
        database.writer.write { it.execute("INSERT INTO t VALUES (3)") }
        assertEquals(listOf(1L, 3L), database.writer.read { it.longs("SELECT x FROM t ORDER BY x") })
        assertEquals(listOf("second, inside: false"), heard)
        database.assertCallbackFailures("mine", leftOpen)
    }

    @ParameterizedTest
    @EnumSource
    fun aStatementACallbackLeavesFailsTheCallbackAndNotTheWrite(kind: WriterKind) = withDatabase(kind, family) { database ->
        val heard = Collections.synchronizedList(mutableListOf<String>())
        val result = database.writer.write { db ->
            db.execute("INSERT INTO parent VALUES (1)")
            db.afterNextTransaction({ assertTrue(it.makeStatement(orphan).cursor().next()) })
            db.afterNextTransaction({ heard += "second" })
            "done"
        }
        assertEquals("done", result)
        assertEquals(listOf("second"), heard)
        assertEquals(1L to 0L, database.writer.read { it.long("SELECT count(*) FROM parent") to it.long("SELECT count(*) FROM child") })
        assertEquals(listOf(787), database.callbackFailures.map { (it as DatabaseException).extendedResultCode })
        database.callbackFailures.clear()
    }

    /** A callback after a rollback, an observer, and a callback that a callback's own write runs. */
    @ParameterizedTest
    @EnumSource
    fun everyKindOfCallbackLeavesNothingBehind(kind: WriterKind) = withDatabase(kind, "CREATE TABLE t (x)") { database ->
        val rolledBack = runCatching {
            database.writer.write { db ->
                db.afterNextTransaction({}, { it.execute("BEGIN; INSERT INTO t VALUES (90)") })
                error("the block")
            }
        }
        assertEquals("the block", rolledBack.exceptionOrNull()?.message)
        database.assertCallbackFailures(leftOpen)

        lateinit var kept: Database
        val observer = ChangeObserver(setOf("t")) { kept.execute("BEGIN; INSERT INTO t VALUES (91)") }
        database.writer.addObserver(observer)
        database.writer.write { db ->
            kept = db
            db.execute("INSERT INTO t VALUES (1)")
        }
        database.assertCallbackFailures(leftOpen)
        database.writer.removeObserver(observer)

        val heard = Collections.synchronizedList(mutableListOf<String>())
        database.writer.write { db ->
            db.afterNextTransaction({ first ->
                first.afterNextTransaction({ it.execute("BEGIN; INSERT INTO t VALUES (92)") })
                first.afterNextTransaction({ heard += "the last" })
                first.execute("INSERT INTO t VALUES (2)")
                error("mine")
            })
            db.afterNextTransaction({ heard += "the second" })
        }
        database.assertCallbackFailures("mine", leftOpen)
        assertEquals(listOf("the second", "the last"), heard)
        assertEquals(listOf(1L, 2L), database.writer.write { it.longs("SELECT x FROM t ORDER BY x") })
    }

    /** What a callback leaves is cleared away. What the block around it still reads is not. */
    @ParameterizedTest
    @EnumSource
    fun aCallbackLeavesTheBlocksOwnCursorAlone(kind: WriterKind) =
        withDatabase(kind, "CREATE TABLE t (x); CREATE TABLE u (x); INSERT INTO t VALUES (1), (2), (3)") { database ->
            val rest = database.writer.writeWithoutTransaction { db ->
                db.makeStatement("SELECT x FROM t ORDER BY x").cursor().use { rows ->
                    assertTrue(rows.next())
                    db.afterNextTransaction({
                        it.makeStatement("SELECT x FROM t").cursor().next()
                        it.execute("BEGIN; INSERT INTO u VALUES (2)")
                    })
                    db.execute("INSERT INTO u VALUES (1)")
                    assertFalse(db.isInsideTransaction)
                    buildList { while (rows.next()) add(rows.long(0)) }
                }
            }
            assertEquals(listOf(2L, 3L), rest)
            assertEquals(1, database.writer.read { it.long("SELECT count(*) FROM u") })
            database.assertCallbackFailures(leftOpen)
        }

    /** A trace runs in the middle of a step, so it may not touch the connection at all. */
    @ParameterizedTest
    @EnumSource
    fun aTraceIsACallbackToo(kind: WriterKind) = withDatabase(kind, "CREATE TABLE t (x)") { database ->
        database.writer.writeWithoutTransaction { db ->
            db.trace { error("mine") }
            assertEquals(1, db.long("SELECT 1"))
            var isFirst = true
            db.trace {
                if (isFirst) {
                    isFirst = false
                    db.execute("BEGIN")
                }
            }
            assertEquals(2, db.long("SELECT 2"))
            db.trace(null)
            assertFalse(db.isInsideTransaction)
        }
        database.assertCallbackFailures("mine", "a Database was used outside its operation, or on another thread")
    }

    // MARK: 5. @FastNative

    /**
     * The garbage collector waits for such a call, so it must be short whatever the data: it reads one field. Not on the list:
     * a number of a column, which SQLite may first read out of a long text, and a bind, which may free a large value.
     */
    @Tag("host") // It reads the class file.
    @Test
    fun onlyCallsThatReadOneFieldAreFastNative() {
        val out = java.io.StringWriter()
        val javap = java.util.spi.ToolProvider.findFirst("javap").orElseThrow()
        val type = Class.forName("com.plainbrowser.core.sqlitenative.SQLiteNative")
        val code = javap.run(java.io.PrintWriter(out), java.io.PrintWriter(out), "-v", type.getResource("SQLiteNative.class")!!.toString())
        assertEquals(0, code, out.toString())
        val fast = sortedSetOf<String>()
        var method = ""
        val declaration = Regex("""^ {2}\S.*\bnative\b.* (\w+)\(.*\);$""")
        for (line in out.toString().lines()) {
            declaration.find(line)?.let { method = it.groupValues[1] }
            if (line.trim() == "dalvik.annotation.optimization.FastNative") fast += method
        }
        assertEquals("changes, columnCount, columnType, lastInsertRowID, takeDirty, totalChanges", fast.joinToString())
    }
}
