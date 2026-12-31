package com.plainbrowser.core.storage

import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.DatabasePool
import com.plainbrowser.core.sqlite.Migrator
import com.plainbrowser.core.sqlite.ResultCode
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

private const val NEXT = "v22.next"

/** Plain's migrations and one that will come after them: it makes a table and moves rows, more than the small cache of [smallPool] holds. */
private fun migratorWithTheNext(body: (Database) -> Unit = ::nextMigration) = Migrator().also(::registerMigrations).apply { register(NEXT, body) }

private fun nextMigration(db: Database) {
    db.execute("CREATE TABLE next (id INTEGER PRIMARY KEY, text TEXT NOT NULL)")
    db.execute("WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c LIMIT 200) INSERT INTO next (text) SELECT hex(zeroblob(400)) FROM c")
    db.execute("UPDATE setting SET value = 'after' WHERE key = 'k'")
    db.execute("UPDATE favorite SET title = 'new ' || title")
    db.execute("DELETE FROM historyVisit WHERE title = 'second'")
    db.execute("DROP TABLE siteContentMode")
}

/** What a person has before [NEXT] comes, in one transaction. */
private fun fill(db: Database) = db.execute(
    """
    INSERT INTO setting (key, value) VALUES ('k', 'before'), ('other', 'kept');
    INSERT INTO favorite (url, title, position) VALUES ('https://a.example/', 'A', 0), ('https://b.example/', 'B', 1);
    INSERT INTO historyVisit (url, title, visitedAt) VALUES
        ('https://a.example/', 'first', '2026-01-01 00:00:00.000'), ('https://b.example/', 'second', '2026-01-02 00:00:00.000');
    INSERT INTO historyPlace (url, address, title, visitCount, lastVisitedAt, frecency) VALUES
        ('https://a.example/', 'a.example', 'first', 1, '2026-01-01 00:00:00.000', 200), ('https://b.example/', 'b.example', 'second', 1, '2026-01-02 00:00:00.000', 300);
    """,
)

private fun rows(db: Database) = listOf(
    db.texts("SELECT key || '=' || value FROM setting ORDER BY key"),
    db.texts("SELECT url || ' ' || title || ' ' || position FROM favorite ORDER BY id"),
    db.texts("SELECT url || ' ' || title || ' ' || visitedAt FROM historyVisit ORDER BY id"),
    db.texts("SELECT url || ' ' || title || ' ' || frecency FROM historyPlace ORDER BY id"),
)

private val nothing = List(4) { emptyList<String>() }
private val places = listOf("https://a.example/ first 200.0", "https://b.example/ second 300.0")
private val old = listOf(
    listOf("k=before", "other=kept"), listOf("https://a.example/ A 0", "https://b.example/ B 1"),
    listOf("https://a.example/ first 2026-01-01 00:00:00.000", "https://b.example/ second 2026-01-02 00:00:00.000"), places,
)
private val new = listOf(
    listOf("k=after", "other=kept"), listOf("https://a.example/ new A 0", "https://b.example/ new B 1"),
    listOf("https://a.example/ first 2026-01-01 00:00:00.000"), places,
)

/** With a cache so small that SQLite writes pages of an open transaction into its log. [onStatement] hears of each statement before it runs. */
private suspend fun smallPool(file: File, onStatement: (String) -> Unit) = DatabasePool.open(file.path) { db ->
    db.execute("PRAGMA cache_size = 2")
    SyncFlags().register(db)
    db.trace { onStatement(it.sql) }
}

private suspend fun DatabasePool.closing(body: suspend (DatabasePool) -> Unit) = try {
    body(this)
} finally {
    close()
}

/** What stops in the middle of a migration leaves the state before it, and the next start finishes the work. */
class MigrationTests {
    private val finished = listOf("android.baseline.v21", "android.1.tables", "android.2.privateTabs", NEXT)

    @Test
    fun theNextMigrationRunsOnceAndKeepsWhatIsThere() = withFolder { folder ->
        val file = folder.resolve("plain.sqlite")
        AppDatabase.open(file).run {
            writer.write { it.execute("INSERT INTO setting (key, value) VALUES ('k', 'before'), ('other', 'kept')") }
            close()
        }
        repeat(2) {
            smallPool(file) {}.closing { pool ->
                migratorWithTheNext().migrate(pool)
                pool.read { db ->
                    assertEquals(200, db.long("SELECT count(*) FROM next"))
                    assertEquals(listOf("after", "kept"), db.texts("SELECT value FROM setting ORDER BY key"))
                    assertEquals(iosMigrations + finished, db.texts("SELECT identifier FROM grdb_migrations ORDER BY rowid"))
                }
            }
        }
    }

    /** Its changes are gone, so it must not count as done. */
    @Test
    fun aMigrationThatSQLiteRolledBackIsNotDone() = withDatabase { database ->
        val bad = migratorWithTheNext { db ->
            db.execute("CREATE TABLE next (x UNIQUE); INSERT INTO next VALUES (1)")
            assertThrows<DatabaseException> { db.execute("INSERT OR ROLLBACK INTO next VALUES (1)") }
        }
        assertEquals(ResultCode.ABORT, assertThrowsSuspending<DatabaseException> { bad.migrate(database.writer) }.resultCode)
        database.writer.read { db ->
            assertFalse(db.tableExists("next"))
            assertEquals(finished - NEXT, bad.appliedMigrations(db))
        }
        // So its corrected form still runs.
        migratorWithTheNext().migrate(database.writer)
        assertTrue(database.writer.read { it.tableExists("next") })
    }

    /**
     * The files as a killed process would leave them, taken before every single statement of all migrations. Each copy holds exactly the
     * migrations that were finished, whole, and goes on to the end.
     */
    @Test
    fun aKillBeforeAnyStatementLeavesTheStateBeforeTheMigration() = withFolder { folder ->
        val live = folder.resolve("live").apply { mkdirs() }
        val copies = LinkedHashMap<Int, File>()
        val states = LinkedHashMap<List<String>, SchemaSnapshot>()
        var pages = 0L
        // Null while the rows are written: that is no migration.
        var isFilled: Boolean? = false
        val filled = HashSet<File>()
        smallPool(live.resolve("plain.sqlite")) {
            val rowsAreThere = isFilled ?: return@smallPool
            val files = live.listFiles()!!.filter { it.name != "plain.sqlite-shm" }.sortedBy { it.name }
            val key = files.map { it.name to it.readBytes().contentHashCode() }.hashCode()
            if (key !in copies) {
                pages = files.sumOf { it.length() }
                copies[key] = folder.resolve("copy-${copies.size}").also { copy ->
                    copy.mkdirs()
                    files.forEach { it.copyTo(copy.resolve(it.name)) }
                    if (rowsAreThere) filled += copy
                }
            }
        }.closing { pool ->
            val migrator = migratorWithTheNext()
            for (target in finished) {
                if (target == NEXT) {
                    isFilled = null
                    pool.write(::fill)
                    isFilled = true
                }
                migrator.migrate(pool, target)
                pool.read { db -> states[migrator.appliedMigrations(db)] = SchemaSnapshot.read(db) }
            }
        }
        // Pages of open transactions are in there, or this proves nothing.
        assertTrue(copies.size > 30, "${copies.size} states")
        assertTrue(filled.size > 5, "${filled.size} states with rows")
        assertTrue(pages > 100_000, "$pages bytes")
        val seen = HashSet<List<String>>()
        for (copy in copies.values) {
            val before = if (copy in filled) old else nothing
            val after = if (copy in filled) new else nothing
            // The app itself, which must take none of these for a log without its database.
            if (copy !in filled) AppDatabase.open(copy.copyTo("app").resolve("plain.sqlite")).close()
            // Twice: what was found is still there after a close.
            repeat(2) {
                smallPool(copy.resolve("plain.sqlite")) {}.closing { pool ->
                    val migrator = migratorWithTheNext()
                    pool.read { db ->
                        val applied = migrator.appliedMigrations(db)
                        seen += applied
                        if (applied.isEmpty()) {
                            assertEquals(emptyList<String>(), db.texts("SELECT name FROM sqlite_master WHERE tbl_name <> 'grdb_migrations'"), copy.name)
                        } else {
                            assertEquals(states[applied], SchemaSnapshot.read(db), copy.name)
                            assertEquals(if (NEXT in applied) after else before, rows(db), copy.name)
                        }
                        assertEquals("ok", db.texts("PRAGMA quick_check").single(), copy.name)
                    }
                }
            }
            smallPool(copy.resolve("plain.sqlite")) {}.closing { migratorWithTheNext().migrate(it) }
            smallPool(copy.resolve("plain.sqlite")) {}.closing { pool ->
                assertEquals(states[finished], pool.read(SchemaSnapshot::read), copy.name)
                assertEquals(after, pool.read(::rows), copy.name)
            }
        }
        assertEquals(setOf(emptyList(), finished.take(1), finished.take(2), finished.take(3)), seen - setOf(finished))
    }

    private fun File.copyTo(name: String) = resolveSibling("${this.name}-$name").also { copyRecursively(it) }

    /** The same with a process that really dies. */
    @Test
    fun aKilledProcessLeavesTheStateBeforeTheMigration() = withFolder { folder ->
        // Dies at the first one of the second statement after the first, with so many migrations done.
        val deaths = listOf(
            Triple("CREATE TABLE IF NOT EXISTS grdb_migrations", """CREATE TABLE "historyPlace"""", 0),
            Triple("""CREATE TABLE "historyPlace"""", "CREATE TRIGGER historyRanked_ai", 0),
            Triple("CREATE TRIGGER historyRanked_ai", "COMMIT", 0),
            Triple("CREATE TRIGGER historyRanked_ai", """CREATE TABLE "androidPostFrame"""", 1),
            Triple("""CREATE TABLE "androidPostFrame"""", "COMMIT", 1),
            Triple("""CREATE TABLE "androidPrivateTab"""", "COMMIT", 2),
            Triple("""CREATE TABLE "androidPostFrame"""", "UPDATE setting", 3),
            Triple("UPDATE setting", "COMMIT", 3),
        )
        for ((number, death) in deaths.withIndex()) {
            val (after, statement, done) = death
            val file = folder.resolve("$number").apply { mkdirs() }.resolve("plain.sqlite")
            val java = File(System.getProperty("java.home"), "bin/java").path
            val process = ProcessBuilder(
                java, "-Djava.library.path=${System.getProperty("java.library.path")}", "-cp", System.getProperty("java.class.path"),
                KilledMigration::class.java.name, file.path, after, statement,
            ).redirectErrorStream(true).start()
            val said = process.inputStream.bufferedReader().readText()
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "it did not end")
            assertEquals(KilledMigration.DIED, process.exitValue(), "$statement after $after: $said")
            smallPool(file) {}.closing { pool ->
                val migrator = migratorWithTheNext()
                assertEquals(finished.take(done), pool.read(migrator::appliedMigrations), "$statement after $after")
                if (done == 3) assertEquals(old, pool.read(::rows), "$statement after $after")
                migrator.migrate(pool)
                assertEquals(if (done == 3) new else nothing, pool.read(::rows), "$statement after $after")
                assertEquals(200, pool.read { it.long("SELECT count(*) FROM next") })
                assertEquals(emptyList<String>(), pool.read { it.texts("PRAGMA foreign_key_check") })
            }
        }
    }

    /** Runs in a process of its own: migrates, and dies without a word right before the statement it was told. */
    object KilledMigration {
        const val DIED = 42

        @JvmStatic
        fun main(arguments: Array<String>) = runBlocking {
            val (path, after, statement) = arguments
            var isNear = false
            val pool = smallPool(File(path)) {
                if (isNear && it.startsWith(statement)) Runtime.getRuntime().halt(DIED)
                if (it.startsWith(after)) isNear = true
            }
            migratorWithTheNext().migrate(pool, "android.2.privateTabs")
            pool.write(::fill)
            migratorWithTheNext().migrate(pool)
        }
    }
}
