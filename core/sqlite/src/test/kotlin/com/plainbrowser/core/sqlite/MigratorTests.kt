package com.plainbrowser.core.sqlite

import java.util.Collections
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/** iOS's `MigratorTests`: the format and the statements are GRDB's. */
class MigratorTests {
    private fun migrator(more: Migrator.() -> Unit = {}) = Migrator().apply {
        register("v1") { it.execute("CREATE TABLE parent (id INTEGER PRIMARY KEY)") }
        register("v2") { it.execute("CREATE TABLE child (id INTEGER PRIMARY KEY, parentID INTEGER REFERENCES parent(id))") }
        more()
    }

    /** What [body] runs, with its values. */
    private fun TestDatabase.traced(body: (Database) -> Unit): List<String> {
        val statements = Collections.synchronizedList(mutableListOf<String>())
        writer.bootstrapWrite { db ->
            db.trace { statements += it.expandedSQL }
            body(db)
            db.trace(null)
        }
        return statements
    }

    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun migratesInOrderAndOnce(kind: WriterKind) = withDatabase(kind) { database ->
        val migrator = migrator()
        migrator.migrate(database.writer, "v1")
        database.writer.read { db ->
            assertEquals(listOf("v1"), migrator.appliedMigrations(db))
            assertFalse(db.tableExists("child"))
        }
        repeat(2) { migrator.migrate(database.writer) }
        val rows = database.writer.read { db -> db.fetchAll("SELECT identifier FROM grdb_migrations ORDER BY rowid") { it.text(0) } }
        assertEquals(listOf("v1", "v2"), rows)
    }

    @Test
    fun emptyDatabaseHasNoAppliedMigrations() = withDatabase(WriterKind.MEMORY) { database ->
        assertEquals(emptyList<String>(), database.writer.read(migrator()::appliedMigrations))
    }

    @Test
    fun readsIdentifiersItDoesNotKnow() = withDatabase(
        WriterKind.MEMORY,
        "CREATE TABLE grdb_migrations (identifier TEXT NOT NULL PRIMARY KEY); INSERT INTO grdb_migrations VALUES ('v1'), ('future')",
    ) { database ->
        assertEquals(listOf("v1"), database.writer.read(migrator()::appliedMigrations))
        assertEquals(setOf("v1", "future"), database.writer.read(migrator()::appliedIdentifiers))
    }

    @Test
    fun statementSequenceMatchesGRDB() = TestDatabase(WriterKind.MEMORY).use { database ->
        assertEquals(
            listOf(
                "CREATE TABLE IF NOT EXISTS grdb_migrations (identifier TEXT NOT NULL PRIMARY KEY)",
                "SELECT identifier FROM grdb_migrations",
                "SELECT identifier FROM grdb_migrations",
                "PRAGMA foreign_keys",
                "PRAGMA foreign_keys = OFF",
                "BEGIN IMMEDIATE TRANSACTION",
                "CREATE TABLE parent (id INTEGER PRIMARY KEY)",
                "INSERT INTO grdb_migrations (identifier) VALUES ('v1')",
                "PRAGMA foreign_key_check",
                "COMMIT TRANSACTION",
                "PRAGMA foreign_keys = ON",
            ),
            database.traced { migrator().migrate(it, "v1") },
        )
    }

    @Test
    fun withoutForeignKeysTheChecksAreSkipped() = TestDatabase(WriterKind.MEMORY).use { database ->
        database.writer.bootstrapWrite { it.execute("PRAGMA foreign_keys = OFF") }
        assertEquals(
            listOf(
                "PRAGMA foreign_keys",
                "BEGIN IMMEDIATE TRANSACTION",
                "CREATE TABLE parent (id INTEGER PRIMARY KEY)",
                "INSERT INTO grdb_migrations (identifier) VALUES ('v1')",
                "COMMIT TRANSACTION",
            ),
            database.traced { migrator().migrate(it, "v1") }.drop(3),
        )
    }

    @Test
    fun aForeignKeyViolationRollsBackTheMigration() = withDatabase(WriterKind.MEMORY) { database ->
        val migrator = migrator {
            register("v3.orphan") { it.execute("CREATE TABLE marker (x); INSERT INTO child (id, parentID) VALUES (1, 99)") }
        }
        val error = assertThrowsSuspending<DatabaseException> { migrator.migrate(database.writer) }
        assertEquals(787, error.extendedResultCode)
        assertEquals("FOREIGN KEY constraint violation - from child to parent, in rowid 1", error.message)
        database.writer.read { db ->
            assertEquals(listOf("v1", "v2"), migrator.appliedMigrations(db))
            assertFalse(db.tableExists("marker"))
            assertEquals(1, db.long("PRAGMA foreign_keys"))
        }
    }

    @Test
    fun aFailingBodyRollsBack() = withDatabase(WriterKind.MEMORY) { database ->
        val migrator = Migrator()
        migrator.register("bad") {
            it.execute("CREATE TABLE half (x)")
            throw DatabaseException("nope")
        }
        assertEquals("nope", assertThrowsSuspending<DatabaseException> { migrator.migrate(database.writer) }.message)
        assertFalse(database.writer.read { it.tableExists("half") })
        assertEquals(listOf("bad"), migrator.identifiers)
        assertEquals(1, database.writer.read { it.long("PRAGMA foreign_keys") })
    }

    /** Android's own, since migrating suspends here: a cancel would leave the writer without foreign keys. */
    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun aCancelDoesNotCutAMigrationShort(kind: WriterKind) = withDatabase(kind) { database ->
        val started = Signal()
        val go = Signal()
        val migrator = migrator {
            register("v3") {
                started.fire()
                go.await()
                it.execute("CREATE TABLE late (x)")
            }
        }
        val migrating = start { migrator.migrate(database.writer) }
        started.await()
        migrating.cancel()
        go.fire()
        val _ = migrating.result()
        database.writer.read { db ->
            assertTrue(db.tableExists("late"))
            assertEquals(listOf("v1", "v2", "v3"), migrator.appliedMigrations(db))
        }
        assertEquals(1, database.writer.writeWithoutTransaction { it.long("PRAGMA foreign_keys") })
    }

    /** A programmer's faults, which trap on iOS. */
    @Test
    fun wrongTargetsAreRefused() = withDatabase(WriterKind.MEMORY) { database ->
        val migrator = migrator()
        migrator.migrate(database.writer)
        assertThrowsSuspending<IllegalArgumentException> { migrator.migrate(database.writer, "v9") }
        assertThrowsSuspending<IllegalStateException> { migrator.migrate(database.writer, "v1") }
        assertThrows<IllegalArgumentException> { migrator.register("v1") {} }
    }

    /**
     * The review of the layer (docs/reviews/sqlite-r1-codex.md), point 2. SQLite ended the transaction inside the migration, which went
     * on as if nothing had happened. iOS records such a migration as applied, and never runs it again.
     */
    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun aMigrationThatSQLiteRolledBackIsNotApplied(kind: WriterKind) = withDatabase(kind) { database ->
        val swallowing: (Database) -> Unit = { db ->
            db.execute("CREATE TABLE lost (x UNIQUE); INSERT INTO lost VALUES (1)")
            assertThrows<DatabaseException> { db.execute("INSERT OR ROLLBACK INTO lost VALUES (1)") }
        }
        val bodies = listOf<(Database) -> Unit>(
            swallowing,
            // What it does afterwards would stay, outside any transaction.
            { db ->
                swallowing(db)
                val _ = runCatching { db.execute("CREATE TABLE stray (x)") }
            },
        )
        for (body in bodies) {
            val migrator = Migrator().apply { register("v1", body) }
            val error = assertThrowsSuspending<DatabaseException> { migrator.migrate(database.writer) }
            assertEquals(ResultCode.ABORT, error.resultCode)
            database.writer.writeWithoutTransaction { db ->
                assertEquals(emptySet<String>(), migrator.appliedIdentifiers(db))
                assertFalse(db.tableExists("lost") || db.tableExists("stray"))
                assertEquals(1, db.fetchOne("PRAGMA foreign_keys") { it.long(0) })
            }
        }
    }
}
