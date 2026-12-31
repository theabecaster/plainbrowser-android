// Portions of this file are adapted from GRDB.swift 7.12 (`GRDB/Migration/DatabaseMigrator.swift` and `Migration.swift`) by way of
// Plain for iOS, under the MIT license. The full notice is in StatementArguments.kt.

package com.plainbrowser.core.sqlite

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Applies migrations in their order and records them in the table `grdb_migrations`, which has the name and the form of iOS.
 *
 * Each runs in one transaction with foreign keys off, and is undone when it leaves a row without its parent. The statements
 * and their order are GRDB's.
 */
class Migrator {
    private val migrations = LinkedHashMap<String, (Database) -> Unit>()

    /** In their order. */
    val identifiers: List<String> get() = migrations.keys.toList()

    fun register(identifier: String, body: (Database) -> Unit) {
        require(identifier !in migrations) { "the migration $identifier is registered twice" }
        migrations[identifier] = body
    }

    /**
     * Applies what is missing, up to and with [target]. A cancel does not cut it short: between two migrations the connection
     * has no foreign keys. While the app starts and may block, `bootstrapWrite { migrator.migrate(it) }` does the same.
     */
    suspend fun migrate(writer: DatabaseWriter, target: String? = null): Unit = withContext(NonCancellable) {
        writer.writeWithoutTransaction { migrate(it, target) }
    }

    /** The same on a connection outside any transaction. */
    fun migrate(db: Database, target: String? = null) {
        val last = target ?: migrations.keys.lastOrNull() ?: return
        require(last in migrations) { "there is no migration $last" }
        db.execute("CREATE TABLE IF NOT EXISTS grdb_migrations (identifier TEXT NOT NULL PRIMARY KEY)")
        val known = identifiers
        val newest = appliedMigrations(db).lastOrNull()
        check(newest == null || known.indexOf(newest) <= known.indexOf(last)) { "the database is migrated beyond $last" }
        val applied = appliedIdentifiers(db)
        known.take(known.indexOf(last) + 1).filter { it !in applied }.forEach { run(it, migrations.getValue(it), db) }
    }

    /** Those of its own that are applied, in their order. */
    fun appliedMigrations(db: Database): List<String> = appliedIdentifiers(db).let { applied -> identifiers.filter { it in applied } }

    /** Every one that the database names, unknown ones too. None when it was never migrated. */
    fun appliedIdentifiers(db: Database): Set<String> = try {
        db.fetchAll("SELECT identifier FROM grdb_migrations") { it.text(0).orEmpty() }.toSet()
    } catch (error: DatabaseException) {
        if (db.tableExists("grdb_migrations")) throw error
        emptySet()
    }

    private fun run(identifier: String, body: (Database) -> Unit, db: Database) {
        val hasForeignKeys = db.fetchOne("PRAGMA foreign_keys") { it.long(0) } == 1L
        // Not GRDB's, nor iOS's: once SQLite rolled back by itself, no later statement runs, so nothing marks this as applied.
        fun apply(): Unit = db.transaction {
            body(db)
            db.execute("INSERT INTO grdb_migrations (identifier) VALUES (?)", arguments(identifier))
            if (hasForeignKeys) checkForeignKeys(db)
        }
        if (!hasForeignKeys) return apply()
        // https://www.sqlite.org/lang_altertable.html#otheralter, steps 1, 2, 10, 11 and 12.
        db.execute("PRAGMA foreign_keys = OFF")
        val result = runCatching(::apply)
        val isBack = runCatching { db.execute("PRAGMA foreign_keys = ON") }
        result.getOrThrow()
        isBack.getOrThrow()
    }

    private fun checkForeignKeys(db: Database) = db.fetchOne("PRAGMA foreign_key_check") { row ->
        val place = row.longOrNull(1)?.let { ", in rowid $it" }.orEmpty()
        throw DatabaseException(
            FOREIGN_KEY, "FOREIGN KEY constraint violation - from ${row.text(0)} to ${row.text(2)}$place",
        )
    } ?: Unit

    private companion object {
        /** `SQLITE_CONSTRAINT_FOREIGNKEY`. */
        const val FOREIGN_KEY = ResultCode.CONSTRAINT or (3 shl 8)
    }
}
