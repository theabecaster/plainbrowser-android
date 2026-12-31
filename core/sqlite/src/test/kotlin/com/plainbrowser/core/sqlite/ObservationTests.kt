package com.plainbrowser.core.sqlite

import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * The part of iOS's `ObservationTests` below the stream of values: who hears of which commit. The stream (first value,
 * equal values, a fetch in flight) comes with C2.2.
 */
class ObservationTests {
    private class Heard(database: TestDatabase, vararg tables: String) {
        val commits: MutableList<Long> = Collections.synchronizedList(mutableListOf<Long>())
        val observer = ChangeObserver(tables.toSet()) { commits += it }
        val writer = database.writer

        suspend fun start() = also { writer.addObserver(observer) }
    }

    private fun with(kind: WriterKind, body: suspend CoroutineScope.(TestDatabase) -> Unit) = withDatabase(
        kind,
        """
        CREATE TABLE syncOutbox (entity TEXT PRIMARY KEY, op TEXT);
        CREATE TABLE source (id INTEGER PRIMARY KEY, name TEXT);
        CREATE TABLE other (x);
        CREATE TRIGGER source_out AFTER INSERT ON source BEGIN
            INSERT OR REPLACE INTO syncOutbox (entity, op) VALUES ('source/' || NEW.id, 'upsert');
        END;
        """,
        prepare = {},
        body,
    )

    private suspend fun TestDatabase.write(sql: String) = writer.write { it.execute(sql) }

    @ParameterizedTest
    @EnumSource
    fun untrackedTablesDoNotNotify(kind: WriterKind) = with(kind) { database ->
        val heard = Heard(database, "syncOutbox").start()
        database.write("INSERT INTO other VALUES (1)")
        database.write("INSERT INTO syncOutbox VALUES ('a', 'x')")
        assertEquals(1, heard.commits.size)
    }

    /** A trigger's write, a DELETE of every row and an INSERT OR REPLACE each count, the table named in another case. */
    @ParameterizedTest
    @EnumSource
    fun camelCaseTablesTrackTriggersTruncatesAndReplaces(kind: WriterKind) = with(kind) { database ->
        // Compiled before anyone observes: it must not keep SQLite's shortcut for emptying a table.
        val empty = "DELETE FROM syncOutbox"
        database.writer.write { it.cachedStatement(empty).execute() }
        val heard = Heard(database, "SYNCOUTBOX").start()
        database.write("INSERT INTO source (name) VALUES ('a')")
        assertEquals(1, heard.commits.size)
        database.write("INSERT OR REPLACE INTO syncoutbox VALUES ('source/1', 'delete')")
        assertEquals(2, heard.commits.size)
        database.writer.write { it.cachedStatement(empty).execute() }
        assertEquals(3, heard.commits.size)
        // Nothing was there to delete.
        database.writer.write { it.cachedStatement(empty).execute() }
        assertEquals(3, heard.commits.size)
        // A DROP still works while the table is observed.
        database.write("INSERT INTO syncOutbox VALUES ('a', 'x')")
        database.write("DROP TABLE syncOutbox")
    }

    /** Once for each commit however many rows it changed, and never for a rollback. */
    @ParameterizedTest
    @EnumSource
    fun oneNoticeForACommitAndNoneForARollback(kind: WriterKind) = with(kind) { database ->
        val heard = Heard(database, "syncOutbox", "other").start()
        database.writer.write { db -> repeat(100) { db.execute("INSERT INTO syncOutbox VALUES (?, 'x')", arguments(it)) } }
        assertEquals(1, heard.commits.size)
        assertThrowsSuspending<DatabaseException> {
            database.writer.write { db ->
                db.execute("INSERT INTO other VALUES (1)")
                throw DatabaseException("abort")
            }
        }
        database.write("INSERT INTO source (id) VALUES (NULL)")
        assertEquals(2, heard.commits.size)
        // The writer numbers its commits. A rollback has no number.
        assertEquals(1, heard.commits[1] - heard.commits[0])
        // What was rolled back does not come with a later commit that changes nothing observed.
        database.writer.removeObserver(heard.observer)
        val others = Heard(database, "other").start()
        assertThrowsSuspending<DatabaseException> {
            database.writer.write { db ->
                db.execute("INSERT INTO other VALUES (1)")
                throw DatabaseException("abort")
            }
        }
        database.write("INSERT INTO syncOutbox VALUES ('later', 'x')")
        assertEquals(emptyList<Long>(), others.commits)
    }

    /** Outside a transaction, INSERT OR FAIL commits the rows before the one that fails. Nobody hears of it yet. */
    private suspend fun commitTwoRowsThenFail(database: TestDatabase) {
        assertThrowsSuspending<DatabaseException> {
            database.writer.writeWithoutTransaction {
                it.execute("INSERT OR FAIL INTO syncOutbox VALUES ('a', 'x'), ('b', 'x'), ('a', 'y')")
            }
        }
    }

    @ParameterizedTest
    @EnumSource
    fun pendingChangesSurviveAnotherObserverStopping(kind: WriterKind) = with(kind) { database ->
        val heard = Heard(database, "syncOutbox").start()
        val other = Heard(database, "other").start()
        commitTwoRowsThenFail(database)
        database.writer.removeObserver(other.observer)
        assertEquals(0, heard.commits.size)
        database.write("INSERT INTO other VALUES (1)")
        assertEquals(1, heard.commits.size)
        assertEquals(0, other.commits.size)
    }

    @ParameterizedTest
    @EnumSource
    fun pendingChangesSurviveARead(kind: WriterKind) = with(kind) { database ->
        val heard = Heard(database, "syncOutbox").start()
        commitTwoRowsThenFail(database)
        assertEquals(2, database.writer.read { it.long("SELECT count(*) FROM syncOutbox") })
        database.write("INSERT INTO other VALUES (1)")
        assertEquals(1, heard.commits.size)
    }

    /** An INSERT … RETURNING read only to its first row commits when the operation resets it. */
    @ParameterizedTest
    @EnumSource
    fun aCommitAtTheOperationsEndIsDelivered(kind: WriterKind) = with(kind) { database ->
        val heard = Heard(database, "syncOutbox").start()
        val entity = database.writer.writeWithoutTransaction { db ->
            val rows = db.makeStatement("INSERT INTO syncOutbox VALUES ('a', 'x') RETURNING entity").cursor()
            rows.next()
            rows.text(0)
        }
        assertEquals("a", entity)
        assertEquals(1, heard.commits.size)
    }

    /** The same one level down, in a callback. */
    @ParameterizedTest
    @EnumSource
    fun aCommitACallbackLeavesAtTheOperationsEndIsDelivered(kind: WriterKind) = with(kind) { database ->
        val heard = Heard(database, "syncOutbox").start()
        var inserted: String? = null
        database.writer.writeWithoutTransaction { db ->
            db.afterNextTransaction({
                inserted = it.fetchOne("INSERT INTO syncOutbox VALUES ('a', 'x') RETURNING entity") { row -> row.text(0) }
            })
            db.fetchOne("INSERT INTO other VALUES (1) RETURNING x") { it.long(0) }
        }
        assertEquals("a", inserted)
        assertEquals(1, heard.commits.size)
    }

    /** 64 tables at once, and slots that are used again. */
    @ParameterizedTest
    @EnumSource
    fun observersShareSixtyFourTables(kind: WriterKind) = with(kind) { database ->
        database.writer.bootstrapWrite { db -> repeat(64) { db.execute("CREATE TABLE t$it (x)") } }
        repeat(3) {
            val all = List(64) { Heard(database, "T$it").start() }
            assertThrowsSuspending<IllegalStateException> { database.writer.addObserver(ChangeObserver(setOf("other")) {}) }
            database.write("INSERT INTO t0 VALUES (1); INSERT INTO t63 VALUES (1)")
            assertEquals(listOf(0, 63), all.indices.filter { all[it].commits.size == 1 })
            all.forEach { database.writer.removeObserver(it.observer) }
        }
    }
}
