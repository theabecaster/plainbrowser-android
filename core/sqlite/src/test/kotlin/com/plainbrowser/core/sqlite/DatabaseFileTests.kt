package com.plainbrowser.core.sqlite

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** What refuses to open leaves the files as they are, and what opened by half lets go of them. */
class DatabaseFileTests {
    private fun migrator(second: (Database) -> Unit = {}) = Migrator().apply {
        register("first") { it.execute("CREATE TABLE t (x)") }
        register("second", second)
    }

    private fun inFolder(body: suspend (File) -> Unit) = TestFolder().use { folder -> runBlocking { body(File(folder.file("inside/db.sqlite"))) } }

    private suspend fun open(file: File, migrator: Migrator = migrator(), others: List<String> = listOf("copied")) = DatabaseFile(file, migrator, others).open {}

    private suspend fun opens(file: File, why: String) = try { open(file).close() } catch (error: Exception) { throw AssertionError(why, error) }

    private fun files(file: File) = file.parentFile.listFiles().orEmpty().filter { it.length() > 0 }.associate { it.name to it.readText(Charsets.ISO_8859_1) }

    @Test fun itMakesTheFolderAndRunsEachMigrationOnce() = inFolder { file ->
        repeat(2) {
            val pool = open(file)
            assertEquals(listOf("first", "second"), pool.read { db -> db.fetchAll("SELECT identifier FROM grdb_migrations") { it.text(0) } })
            pool.close()
        }
    }

    @Test fun namesOfABaselineAreKnownAndANewerOneIsNot() = inFolder { file ->
        for ((name, opens) in listOf("copied" to true, "third" to false)) {
            open(file).run {
                write { it.execute("INSERT INTO grdb_migrations (identifier) VALUES (?)", arguments(name)) }
                close()
            }
            val before = files(file)
            if (opens) opens(file, "a name of the baseline is known")
            else {
                assertThrows<NewerDatabaseException> { runBlocking { open(file).close() } }
                assertEquals(before, files(file))
            }
        }
    }

    @Test fun aLogWhoseDatabaseIsGoneOrEmptyIsKept() = inFolder { file ->
        assertTrue(file.parentFile.mkdirs())
        val log = File("${file.path}-wal")
        for (isThere in listOf(false, true)) {
            log.writeText("commits")
            if (isThere) file.writeText("")
            assertThrows<DatabaseException> { runBlocking { open(file).close() } }
            assertEquals(mapOf(log.name to "commits"), files(file))
        }
        log.writeText("")
        opens(file, "an empty log holds nothing that could be lost")
    }

    /** With the connection still open the file could not be moved away or repaired by the next try. */
    @Test fun aFailedMigrationClosesTheFile() = inFolder { file ->
        var held: Database? = null
        val error = assertThrows<IllegalStateException> { runBlocking { open(file, migrator { held = it; error("fails") }).close() } }
        assertEquals("fails", error.message)
        assertTrue(!File("${file.path}-shm").exists() || files(file).keys.none { it.endsWith("-wal") }, "the last connection takes its log along")
        assertTrue(held != null)
        val again = open(file)
        assertEquals(2, again.read { db -> db.fetchAll("SELECT identifier FROM grdb_migrations") { it.text(0) } }.size)
        again.close()
    }
}
