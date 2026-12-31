package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.deleteTree
import com.plainbrowser.core.sqlite.DatabaseErrorKind
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.NewerDatabaseException
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What is refused before SQLite may write, and what a deletion reaches. */
class FilesTests {
    private val work = UUID.fromString("0b2f6a1e-0000-4000-8000-00000000abcd")

    private fun databases(folder: File) = Databases(RestoreGate.NothingToRestore) { folder }

    private fun File.contents() = listFiles()!!.filter { it.isFile }.associate { it.name to it.readBytes().toList() }

    private fun File.linkTo(target: File) {
        parentFile.mkdirs()
        Files.createSymbolicLink(toPath(), target.toPath())
    }

    /** The files of a database as a killed process leaves them: the last commits are in the log alone. */
    private suspend fun killed(live: File, copy: File, vararg more: String) {
        val database = AppDatabase.open(live.resolve("plain.sqlite"))
        database.writer.write { it.execute("INSERT INTO favorite (url, position) VALUES ('kept', 0)") }
        for (sql in more) database.writer.write { it.execute(sql) }
        copy.mkdirs()
        live.listFiles()!!.forEach { it.copyTo(copy.resolve(it.name), overwrite = true) }
        database.close()
    }

    // MARK: A log without its database

    @Test
    fun aLogWithoutItsDatabaseIsRefusedAndKept() = withFolder { folder ->
        for ((isMissing, hasIndex) in listOf(true to true, true to false, false to true, false to false)) {
            val store = folder.resolve("$isMissing-$hasIndex")
            killed(folder.resolve("live-$isMissing-$hasIndex"), store)
            val file = store.resolve("plain.sqlite")
            if (isMissing) assertTrue(file.delete()) else file.writeBytes(ByteArray(0))
            if (!hasIndex) assertTrue(store.resolve("plain.sqlite-shm").delete())
            val before = store.contents()
            assertTrue(before.getValue("plain.sqlite-wal").isNotEmpty())
            val databases = databases(store)
            repeat(2) {
                val error = assertThrowsSuspending<DatabaseException> { databases.main() }
                assertEquals(DatabaseErrorKind.CORRUPT, error.kind)
                assertFalse("$error ${error.detail} ${error.sql}".contains(store.name), "a path is in the error")
                assertEquals(before, store.contents())
            }
        }
    }

    /** A file or a log that was made and never written holds nothing that could be lost. */
    @Test
    fun emptyFilesAreANewDatabase() = withFolder { folder ->
        for ((number, names) in listOf(listOf("plain.sqlite"), listOf("plain.sqlite", "plain.sqlite-wal"), listOf("plain.sqlite-wal")).withIndex()) {
            val store = folder.resolve("$number").apply { mkdirs() }
            names.forEach { store.resolve(it).writeBytes(ByteArray(0)) }
            val opened = runCatching { databases(store).main() }
            assertTrue(opened.isSuccess, "$names: ${opened.exceptionOrNull()}")
            val database = opened.getOrThrow()
            assertEquals(0, database.writer.read { it.long("SELECT count(*) FROM favorite") })
            database.close()
        }
    }

    /** Whatever a deletion that was cut short leaves, the next start neither refuses it nor finds a log alone. */
    @Test
    fun aDeletionCutShortAnywhereLeavesNothingThatIsRefused() = withFolder { folder ->
        val live = folder.resolve("live")
        val killed = folder.resolve("killed")
        killed(live, killed)
        killed.resolve("later").mkdirs()
        killed.resolve("later/file").writeText("x")
        killed.resolve("plain.sqlite-journal").writeText("x")
        val names = listOf("later/file", "later", "plain.sqlite-wal", "plain.sqlite", "plain.sqlite-shm", "plain.sqlite-journal", ".")
        for (cut in names.indices) {
            val store = folder.resolve("cut-$cut")
            val gone = Databases.profileFolder(store, work)
            killed.copyRecursively(gone)
            var left = cut
            assertFalse(gone.deleteTree { path -> if (left-- == 0) throw IOException("killed") else Files.delete(path) })
            val log = gone.resolve("plain.sqlite-wal")
            assertTrue(!log.exists() || gone.resolve("plain.sqlite").length() > 0, "cut $cut: ${gone.list()!!.toList()}")
            // A start that does not know yet that this profile is gone.
            val again = databases(store)
            again.database(work)!!.writer.read { it.long("SELECT count(*) FROM favorite") }
            assertTrue(again.remove(work))
            assertFalse(gone.exists())
        }
    }

    // MARK: Links

    /** A person's store beside the run's own. */
    private suspend fun person(folder: File, name: String): File {
        val theirs = Isolated.outside().resolve("$name-${folder.name}")
        killed(folder.resolve("live-$name"), theirs)
        return theirs
    }

    @Test
    fun aLinkNeverLeadsAnIsolatedRunToAPerson() = withFolder { folder ->
        val theirs = person(folder, "links")
        val before = theirs.contents()
        fun store(name: String) = folder.resolve(name)

        store("root").linkTo(theirs)
        store("file/plain.sqlite").linkTo(theirs.resolve("plain.sqlite"))
        // One that leads nowhere yet: opening would make the file there.
        store("nowhere/plain.sqlite").linkTo(theirs.resolve("new.sqlite"))
        store("above").mkdirs()
        store("above/link").linkTo(theirs)
        for (name in listOf("root", "file", "nowhere", "above/link/deeper")) {
            assertThrowsSuspending<IllegalStateException> { databases(store(name)).main() }
        }
        for ((name, link) in mapOf("profile" to "", "profiles" to "..", "database" to "plain.sqlite")) {
            val place = Databases.profileFolder(store(name), work).resolve(link).normalize()
            place.linkTo(if (link == "plain.sqlite") theirs.resolve("plain.sqlite") else theirs)
            val refused = databases(store(name)).database(work)!!
            assertThrowsSuspending<IllegalStateException> { refused.writer.read { it.long("SELECT 1") } }
        }
        assertEquals(before, theirs.contents())
        theirs.deleteRecursively()
    }

    @Test
    fun aDeletionTakesALinkAndNeverWhatItLeadsTo() = withFolder { folder ->
        val theirs = person(folder, "deletion")
        theirs.resolve("deeper").mkdirs()
        theirs.resolve("deeper/file").writeText("x")
        val before = theirs.contents()
        val linked = folder.resolve("linked")
        Databases.profileFolder(linked, work).linkTo(theirs)
        assertEquals(Result.success(true), runCatching { databases(linked).remove(work) })
        assertFalse(Files.exists(Databases.profileFolder(linked, work).toPath(), LinkOption.NOFOLLOW_LINKS))

        val inside = Databases.profileFolder(folder.resolve("inside"), work)
        inside.resolve("folder").linkTo(theirs)
        inside.resolve("plain.sqlite").linkTo(theirs.resolve("plain.sqlite"))
        assertTrue(databases(folder.resolve("inside")).remove(work))
        assertFalse(inside.exists())

        // The folder of all profiles: what lies behind it is not the run's.
        val all = folder.resolve("all")
        val victim = theirs.resolve(Databases.profileFolder(all, work).name).apply { mkdirs() }
        all.resolve("Profiles").linkTo(theirs)
        assertThrowsSuspending<IllegalStateException> { databases(all).remove(work) }
        assertTrue(victim.exists())

        assertEquals(before, theirs.contents())
        assertEquals("x", theirs.resolve("deeper/file").readText())
        theirs.deleteRecursively()
    }

    // MARK: A newer version's database

    @Test
    fun aNewerVersionsDatabaseIsRefusedAndKept() = withFolder { folder ->
        val newer = "INSERT INTO grdb_migrations (identifier) VALUES ('v22.next')"
        val live = folder.resolve("live")
        val killed = folder.resolve("killed")
        killed(live, killed, "DROP TABLE siteContentMode", newer)
        // The one closed as it should be, the other with its last commits in the log.
        assertFalse(live.resolve("plain.sqlite-wal").exists())
        assertTrue(killed.resolve("plain.sqlite-wal").length() > 0)
        for (store in listOf(live, killed)) {
            // The log's index is made anew from it, so it is not compared.
            fun files() = store.contents() - "plain.sqlite-shm"
            val before = files()
            val databases = databases(store)
            repeat(2) {
                val error = assertThrowsSuspending<NewerDatabaseException> { databases.main() }
                assertFalse(error.message!!.contains("v22"), "the error quotes the database")
                assertEquals(before, files(), store.name)
            }
        }
        // A profile's is refused the same way.
        val profile = Databases.profileFolder(folder.resolve("store"), work)
        killed.copyRecursively(profile)
        val database = databases(folder.resolve("store")).database(work)!!
        assertThrowsSuspending<NewerDatabaseException> { database.writer.read { it.long("SELECT 1") } }
    }
}
