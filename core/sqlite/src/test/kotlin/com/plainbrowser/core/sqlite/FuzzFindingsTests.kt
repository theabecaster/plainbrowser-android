package com.plainbrowser.core.sqlite

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/** iOS's `FuzzFindingsTests`: what its fuzzer found, each as the smallest case. */
class FuzzFindingsTests {
    private fun Database.report(log: MutableList<String>, commit: String = "commit", rollback: String = "rollback") =
        afterNextTransaction({ log += commit }, { log += rollback })

    /** A statement that fails outside a transaction is not reported: callbacks wait for the next real transaction. */
    @ParameterizedTest
    @EnumSource
    fun aFailedStatementLeavesCallbacksPending(kind: WriterKind) =
        withDatabase(kind, "CREATE TABLE t (id INTEGER PRIMARY KEY); INSERT INTO t VALUES (1)") { database ->
            val log = mutableListOf<String>()
            database.writer.writeWithoutTransaction { db ->
                db.report(log)
                val _ = runCatching { db.execute("INSERT INTO t VALUES (1)") }
                db.execute("INSERT INTO t VALUES (2)")
            }
            assertEquals(listOf("commit"), log)
        }

    /** Nor is one that rolls the whole transaction back by failing. */
    @Test
    fun aStatementThatRollsBackByFailingLeavesCallbacksPending() =
        withDatabase(WriterKind.MEMORY, "CREATE TABLE t (id INTEGER PRIMARY KEY); INSERT INTO t VALUES (1)") { database ->
            val log = mutableListOf<String>()
            assertThrowsSuspending<DatabaseException> {
                database.writer.write { db ->
                    db.report(log)
                    db.execute("INSERT OR ROLLBACK INTO t VALUES (1)")
                }
            }
            database.writer.write { it.execute("INSERT INTO t VALUES (2)") }
            assertEquals(listOf("commit"), log)
        }

    /** SQLite prepares the cached statement again: it rolls the first attempt back and commits the second. */
    @ParameterizedTest
    @EnumSource
    fun aCommitAfterAReprepareIsReportedAsACommit(kind: WriterKind) =
        withDatabase(kind, "CREATE TABLE t (id INTEGER PRIMARY KEY, x); CREATE TABLE other (y)") { database ->
            val log = mutableListOf<String>()
            val insert = "INSERT INTO t (x) VALUES (?)"
            database.writer.writeWithoutTransaction { db ->
                db.cachedStatement(insert).execute(arguments(1))
                db.execute("ALTER TABLE other ADD COLUMN z")
                db.report(log)
                db.cachedStatement(insert).execute(arguments(2))
            }
            assertEquals(2, database.count())
            assertEquals(listOf("commit"), log)
        }

    /** The same when the statement object itself is kept, which the cache's clearing cannot help. */
    @ParameterizedTest
    @EnumSource
    fun aCommitAfterAReprepareReachesObservations(kind: WriterKind) =
        withDatabase(kind, "CREATE TABLE t (id INTEGER PRIMARY KEY, x); CREATE TABLE other (y)") { database ->
            val commits = mutableListOf<Long>()
            database.writer.addObserver(ChangeObserver(setOf("t")) { commits += it })
            database.writer.writeWithoutTransaction { db ->
                val insert = db.makeStatement("INSERT INTO t (x) VALUES (?)")
                insert.execute(arguments(1))
                db.execute("ALTER TABLE other ADD COLUMN z")
                insert.execute(arguments(2))
            }
            // The ALTER TABLE between them is a commit that nobody here asked for.
            assertEquals(2, commits.size)
            assertEquals(2, commits[1] - commits[0])
        }

    /** The schema changed on another connection: only then does SQLite 3.55 roll the first attempt back, as iOS saw it. */
    @Test
    fun aRollbackBeforeAReprepareIsNotReported() =
        withDatabase(WriterKind.POOL, "CREATE TABLE t (id INTEGER PRIMARY KEY, x); CREATE TABLE other (y)") { database ->
            val commits = mutableListOf<Long>()
            val log = mutableListOf<String>()
            database.writer.addObserver(ChangeObserver(setOf("t")) { commits += it })
            database.writer.writeWithoutTransaction { db ->
                val insert = db.makeStatement("INSERT INTO t (x) VALUES (?)")
                insert.execute(arguments(1))
                RawConnection(database.path).use { it.execute("ALTER TABLE other ADD COLUMN z") }
                db.report(log)
                insert.execute(arguments(2))
            }
            assertEquals(2, database.count())
            assertEquals(2, commits.size)
            assertEquals(listOf("commit"), log)
        }

    @ParameterizedTest
    @EnumSource
    fun fetchAllOnACachedStatementFollowsSchemaChanges(kind: WriterKind) =
        withDatabase(kind, "CREATE TABLE t (id INTEGER PRIMARY KEY, x); INSERT INTO t VALUES (1, 'a')") { database ->
            val read = { db: Database -> db.cachedStatement("SELECT * FROM t").fetchAll { it.columnNames }.single() }
            assertEquals(listOf("id", "x"), database.writer.write(read))
            database.writer.write { db ->
                val kept = db.makeStatement("SELECT * FROM t")
                db.execute("ALTER TABLE t ADD COLUMN y DEFAULT 'new'")
                assertEquals(listOf("id", "x", "y"), read(db))
                // One prepared before the change, which SQLite prepares again at its first step.
                assertEquals(listOf("id", "x", "y"), kept.fetchAll { it.columnNames }.single())
            }
        }

    /** A cached statement that failed leaves the cache, so it is compiled anew under the changed pragma. */
    @Test
    fun cachedStatementsFollowAForeignKeysPragma() = withDatabase(
        WriterKind.MEMORY,
        """
        CREATE TABLE parent (id INTEGER PRIMARY KEY);
        CREATE TABLE t (parentID INTEGER NOT NULL REFERENCES parent(id));
        CREATE TABLE tab (id TEXT PRIMARY KEY, position INTEGER UNIQUE);
        INSERT INTO tab VALUES ('t1', 5)
        """,
    ) { database ->
        val insert = { db: Database -> db.cachedStatement("INSERT INTO t VALUES (?)").execute(arguments(999)) }
        assertThrowsSuspending<DatabaseException> { database.writer.write(insert) }
        assertThrowsSuspending<DatabaseException> {
            database.writer.write { db ->
                val _ = runCatching { db.execute("INSERT OR ROLLBACK INTO tab VALUES ('t2', 5)") }
                val _ = runCatching { db.execute("PRAGMA foreign_keys = OFF") }
            }
        }
        assertEquals(0, database.writer.writeWithoutTransaction { it.long("PRAGMA foreign_keys") })
        database.writer.write(insert)
        assertEquals(1, database.count())
    }

    @ParameterizedTest
    @EnumSource
    fun aCallbackRegisteredFromACallbackWaitsForTheNextTransaction(kind: WriterKind) =
        withDatabase(kind, "CREATE TABLE t (x)") { database ->
            val log = mutableListOf<String>()
            database.writer.write { db ->
                db.afterNextTransaction({
                    log += "first"
                    it.execute("INSERT INTO t VALUES (1)")
                })
                db.afterNextTransaction({
                    log += "second"
                    it.report(log, commit = "nested")
                })
                db.execute("INSERT INTO t VALUES (0)")
            }
            assertEquals(listOf("first", "second"), log)
            database.writer.write { it.execute("INSERT INTO t VALUES (2)") }
            assertEquals(listOf("first", "second", "nested"), log)
        }

    @ParameterizedTest
    @EnumSource
    fun aCallbackWriteIsReportedBeforeALaterFailure(kind: WriterKind) =
        withDatabase(kind, "CREATE TABLE t (x PRIMARY KEY)") { database ->
            val log = mutableListOf<String>()
            database.writer.writeWithoutTransaction { db ->
                db.afterNextTransaction({
                    it.report(log, commit = "nested commit")
                    it.execute("INSERT INTO t VALUES (2)")
                })
                db.execute("INSERT INTO t VALUES (1)")
                val _ = runCatching { db.execute("INSERT INTO t VALUES (1)") }
            }
            assertEquals(listOf("nested commit"), log)
        }
}
