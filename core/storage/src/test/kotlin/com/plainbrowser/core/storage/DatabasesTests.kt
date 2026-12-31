package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.signposts.MainThreadGuard
import com.plainbrowser.core.signposts.SignpostSink
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.sqlite.DatabaseErrorKind
import com.plainbrowser.core.sqlite.DatabaseException
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Where the databases lie, who opens them and when, and how one goes. With iOS's `ProfileStorageTests` and `DatabaseMemoryReleaseTests`. */
class DatabasesTests {
    private val work = UUID.fromString("0b2f6a1e-0000-4000-8000-00000000abcd")
    private val home = UUID.fromString("0b2f6a1e-0000-4000-8000-00000000abce")

    private fun databases(folder: File, gate: RestoreGate = RestoreGate.NothingToRestore) = Databases(gate) { folder }

    /** The databases below [this], by their paths. */
    private fun File.files() = walkTopDown().filter { it.isFile && it.name.endsWith(".sqlite") }.map { it.relativeTo(this).path }.toSortedSet().toList()

    private suspend fun AppDatabase.addFavorite(url: String) = writer.write { it.execute("INSERT INTO favorite (url, position) VALUES ('$url', 0)") }

    private suspend fun AppDatabase.favorites() = writer.read { it.texts("SELECT url FROM favorite ORDER BY id") }

    /** SQLite's library is on its way before the opening takes its first step, and is asked for once. */
    @Test
    fun theLibraryIsAskedForBeforeTheFirstStep() = withFolder { folder ->
        val asked = AtomicInteger()
        val askedAtTheGate = AtomicInteger()
        val databases = Databases({ askedAtTheGate.set(asked.get()) }, { folder }, { val _ = asked.incrementAndGet() })
        List(8) { async { databases.main() } }.awaitAll()
        assertEquals(1, askedAtTheGate.get())
        assertEquals(1, asked.get())
    }

    // MARK: Places

    @Test
    fun eachDatabaseLiesInItsPlace() = withFolder { folder ->
        val databases = databases(folder)
        val profiles = listOf(work, home).map { databases.database(it)!! }
        databases.main()
        // A profile's opens when it is used.
        assertEquals(listOf("plain.sqlite"), folder.files())
        profiles.forEach { it.favorites() }
        assertEquals(
            listOf(
                "Profiles/0B2F6A1E-0000-4000-8000-00000000ABCD/plain.sqlite", "Profiles/0B2F6A1E-0000-4000-8000-00000000ABCE/plain.sqlite",
                "plain.sqlite",
            ),
            folder.files(),
        )
    }

    @Test
    fun eachProfileHasItsOwnHistoryDatabase() = withFolder { folder ->
        val databases = databases(folder)
        assertSame(databases.main(), databases.database(Profile.defaultID))
        assertSame(databases.database(work), databases.database(work))
        for ((profile, url) in listOf(Profile.defaultID to "p", work to "w", home to "h")) databases.database(profile)!!.addFavorite(url)
        // What a new process finds.
        databases.main().close()
        databases.database(work)!!.close()
        val again = databases(folder)
        assertEquals(listOf("p"), again.main().favorites())
        assertEquals(listOf("w"), again.database(work)!!.favorites())
        again.main().close()
    }

    /** The writer and the readers alike, or a loss of power could cost more than the last writes, and a favorite could not be saved. */
    @Test
    fun everyConnectionIsSetUp() = withDatabase { database ->
        for (ask in listOf("PRAGMA synchronous" to 1L, "SELECT plain_sync_tracking()" to 0L)) {
            assertEquals(ask.second, database.writer.read { it.long(ask.first) })
            assertEquals(ask.second, database.writer.writeWithoutTransaction { it.long(ask.first) })
        }
        assertEquals("wal", database.writer.read { it.texts("PRAGMA journal_mode").single() })
    }

    /** The folder that an isolated run is given by mistake is not looked at, not made and not emptied. */
    @Test
    fun anIsolatedRunNeverTouchesAPersonsFolder() = withFolder { folder ->
        val person = Isolated.outside()
        val theirs = Databases.profileFolder(person, work).resolve("plain.sqlite")
        theirs.parentFile.mkdirs()
        theirs.writeText("a person's")
        for (path in listOf(person, folder.resolve("../../../person"))) {
            val databases = databases(path)
            assertThrowsSuspending<IllegalStateException> { databases.main() }
            assertThrowsSuspending<IllegalStateException> { databases.database(work)!!.favorites() }
            assertThrowsSuspending<IllegalStateException> { databases.remove(work) }
        }
        assertEquals("a person's", theirs.readText())
        assertEquals(listOf(theirs.relativeTo(person).path), person.files())
    }

    // MARK: Opening

    @Test
    fun whoeverAsksGetsTheOneMainDatabase() = withFolder { folder ->
        val asked = AtomicInteger()
        val databases = databases(folder) { asked.incrementAndGet() }
        val all = List(30) { async { databases.main() } }.awaitAll()
        assertEquals(1, all.toSet().size)
        assertEquals(1, asked.get())
        all.first().close()
    }

    @Test
    fun nothingOpensBeforeTheRestoreGate() = withFolder { folder ->
        val gate = CompletableDeferred<Unit>()
        val reached = List(2) { CompletableDeferred<Unit>() }
        val next = AtomicInteger()
        val order = Collections.synchronizedList(mutableListOf<String>())
        val databases = Databases({
            order += "gate"
            reached[next.getAndIncrement()].complete(Unit)
            gate.await()
        }) {
            order += "folder"
            folder
        }
        val main = async { databases.main() }
        val profile = async { databases.database(work)!!.favorites() }
        reached.awaitAll()
        assertFalse(folder.exists())
        assertEquals(listOf("gate", "gate"), order.toList())
        // What a restore put there meanwhile is what opens.
        AppDatabase.open(folder.resolve("plain.sqlite")).run {
            addFavorite("restored")
            close()
        }
        gate.complete(Unit)
        assertEquals(listOf("restored"), main.await().favorites())
        assertEquals(emptyList<String>(), profile.await())
        main.await().close()
    }

    @Test
    fun aFailedStartIsTriedAgainByTheNextCaller() = withFolder { folder ->
        var fault: Exception? = IOException("the journal cannot be read")
        val databases = databases(folder) { fault?.let { throw it } }
        repeat(2) { assertThrowsSuspending<IOException> { databases.main() } }
        assertThrowsSuspending<IOException> { databases.database(work)!!.favorites() }
        assertFalse(folder.exists())
        fault = null
        // A file that is no database: nothing is thrown away, and it is said.
        folder.mkdirs()
        val file = folder.resolve("plain.sqlite")
        file.writeText("this is no database, and it is longer than a header of one hundred bytes would be, so that nobody takes it for an empty file")
        val error = assertThrowsSuspending<DatabaseException> { databases.main() }
        assertEquals(DatabaseErrorKind.CORRUPT, error.kind)
        assertTrue(file.readText().startsWith("this is no database"))
        assertTrue(file.delete())
        assertEquals(emptyList<String>(), databases.main().favorites())
        assertEquals(emptyList<String>(), databases.database(work)!!.favorites())
        databases.main().close()
    }

    /** Each failed one would keep its file open for the life of the process. */
    @Test
    fun aDatabaseThatCannotBeMigratedIsClosedAgain() = withFolder { folder ->
        val file = folder.resolve("plain.sqlite")
        AppDatabase.open(file).run {
            writer.write { it.execute("DELETE FROM grdb_migrations WHERE identifier = 'android.1.tables'") }
            close()
        }
        fun openFiles() = File("/dev/fd").list()!!.size
        val before = openFiles()
        repeat(20) { assertThrowsSuspending<DatabaseException> { AppDatabase.open(file) } }
        assertTrue(openFiles() < before + 10, "${openFiles()} open files, $before before")
    }

    @Test
    fun aCallerWhoIsGoneDoesNotCutTheOpeningShort() = withFolder { folder ->
        val reached = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val asked = AtomicInteger()
        val databases = databases(folder) {
            asked.incrementAndGet()
            reached.complete(Unit)
            gate.await()
        }
        val first = launch { databases.main() }
        reached.await()
        first.cancel()
        first.join()
        val second = async(start = CoroutineStart.UNDISPATCHED) { databases.main() }
        gate.complete(Unit)
        assertNull(runCatching { second.await() }.exceptionOrNull(), "the opening went on without him")
        assertEquals(emptyList<String>(), second.await().favorites())
        assertEquals(1, asked.get())
        second.await().close()
    }

    /** The main thread asks and is held from then on: everything goes on without it. */
    @Test
    fun openingAndMigratingNeedNoMainThread() = withFolder { folder ->
        val executor = Executors.newSingleThreadExecutor()
        val main = java.util.concurrent.Executor { task -> executor.execute { Isolated.onMainThread(task::run) } }.asCoroutineDispatcher()
        val databases = Databases({ MainThreadGuard.check() }) {
            MainThreadGuard.check()
            folder
        }
        val held = Signal()
        val done = Signal()
        try {
            val asking = launch(main) {
                val opened = databases.main()
                val profile = databases.database(work)!!
                profile.addFavorite("w")
                assertEquals(listOf("w"), profile.favorites())
                opened.close()
                assertTrue(databases.remove(work))
            }
            executor.execute {
                held.fire()
                done.await()
            }
            held.await()
            // The one who asked has no thread to go on with, and yet it is open.
            assertFalse(asking.isCompleted)
            databases.main().addFavorite("m")
            done.fire()
            asking.join()
            assertFalse(asking.isCancelled)
        } finally {
            done.fire()
            executor.shutdown()
        }
    }

    // MARK: Deleting a profile

    @Test
    fun aDeletedProfileGoesWithItsFolder() = withFolder { folder ->
        val databases = databases(folder)
        for (profile in listOf(work, home)) databases.database(profile)!!.addFavorite("x")
        val kept = databases.database(work)!!
        assertTrue(databases.remove(work))
        assertFalse(Databases.profileFolder(folder, work).exists())
        assertEquals(listOf("x"), databases.database(home)!!.favorites())
        // Neither a late question nor somebody who still holds it makes the folder anew.
        assertNull(databases.database(work))
        assertEquals(DatabaseErrorKind.CLOSED, assertThrowsSuspending<DatabaseException> { kept.addFavorite("late") }.kind)
        assertFalse(Databases.profileFolder(folder, work).exists())
        assertTrue(databases.remove(work))
        // One that this process never opened.
        assertTrue(databases(folder).remove(home))
        assertFalse(Databases.profileFolder(folder, home).exists())
        assertThrowsSuspending<IllegalArgumentException> { databases.remove(Profile.defaultID) }
    }

    @Test
    fun aProfileIsDeletedWhileSomebodyReads() = withFolder { folder ->
        val databases = databases(folder)
        val database = databases.database(work)!!
        val place = Databases.profileFolder(folder, work)
        database.writer.write { db ->
            db.execute("WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c LIMIT 5000) INSERT INTO favorite (url, position) SELECT 'u' || x, x FROM c")
        }
        val reading = Signal()
        val goOn = Signal()
        val read = async {
            database.writer.read { db ->
                var rows = 0
                db.fetchAll("SELECT url FROM favorite") {
                    if (rows++ == 0) {
                        reading.fire()
                        goOn.await()
                    }
                }
                rows
            }
        }
        reading.await()
        val removal = async(start = CoroutineStart.UNDISPATCHED) { databases.remove(work) }
        // It is known as deleted at once.
        assertNull(databases.database(work))
        // Another profile opens and is written meanwhile: more than long enough to delete a folder.
        databases.database(home)!!.addFavorite("h")
        assertFalse(removal.isCompleted)
        assertTrue(place.resolve("plain.sqlite").exists())
        goOn.fire()
        assertEquals(5000, read.await())
        assertTrue(removal.await())
        assertFalse(place.exists())
    }

    /** Whoever is cancelled after the first step would leave a profile that is neither there nor gone. */
    @Test
    fun aDeletionThatBeganIsNotCutShort() = withFolder { folder ->
        val databases = databases(folder)
        val database = databases.database(work)!!
        database.addFavorite("x")
        val reading = Signal()
        val goOn = Signal()
        val read = async {
            database.writer.read {
                reading.fire()
                goOn.await()
            }
        }
        reading.await()
        val removal = launch(start = CoroutineStart.UNDISPATCHED) { databases.remove(work) }
        removal.cancel()
        goOn.fire()
        read.await()
        removal.join()
        assertFalse(Databases.profileFolder(folder, work).exists())
    }

    // MARK: Memory

    @Test
    fun releasesTheMainAndEveryOpenProfileDatabaseOnly() = withFolder { folder ->
        val databases = databases(folder)
        // Nothing is open, and nothing opens.
        databases.releaseMemory()
        assertFalse(folder.exists())
        val main = databases.main()
        val profile = databases.database(work)!!
        val unused = databases.database(home)
        assertNotNull(unused)
        suspend fun AppDatabase.cache() = writer.writeWithoutTransaction { it.cacheBytes }
        for (database in listOf(main, profile)) database.writer.write { db ->
            db.execute("WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c LIMIT 300) INSERT INTO favicon (host, data, updatedAt) SELECT x, zeroblob(4000), 'd' FROM c")
        }
        val before = listOf(main, profile).map { it.cache() }
        databases.releaseMemory()
        val after = listOf(main, profile).map { it.cache() }
        for ((held, left) in before.zip(after)) assertTrue(held > 1_000_000 && left < held / 4, "$before, then $after")
        assertFalse(Databases.profileFolder(folder, home).exists())
        // They go on working, readers and writers.
        for (database in listOf(main, profile)) {
            assertEquals(300, database.writer.read { it.long("SELECT count(*) FROM favicon") })
            database.addFavorite("after")
            assertEquals(listOf("after"), database.favorites())
        }
        main.close()
    }

    /** iOS's `aProfileRemovedDuringTheReleaseIsSkipped` and `removalWaitsForTheProfilesReleaseUnderWay`: in whatever order they meet. */
    @Test
    fun aProfileMayGoWhileMemoryIsReleased() = withFolder { folder ->
        val databases = databases(folder)
        databases.main()
        repeat(40) {
            val profile = UUID.randomUUID()
            databases.database(profile)!!.addFavorite("x")
            joinAll(launch { databases.releaseMemory() }, launch { databases.releaseMemory() }, launch { assertTrue(databases.remove(profile)) })
            assertFalse(Databases.profileFolder(folder, profile).exists())
        }
        databases.main().close()
    }

    @Test
    fun theSignpostsHaveTheNamesOfTheIPhone() = withFolder { folder ->
        val said = Collections.synchronizedList(mutableListOf<String>())
        Signposter.install(object : SignpostSink {
            override val isRecording = true
            override fun begin(name: String, cookie: Int) { said += "begin $name" }
            override fun end(name: String, cookie: Int, detail: String?) { said += "end $name" }
            override fun event(name: String, detail: String?) { said += "event $name" }
        })
        try {
            val databases = databases(folder)
            databases.main()
            repeat(2) { databases.database(work)!!.favorites() }
            databases.releaseMemory()
            databases.main().close()
        } finally {
            Signposter.install(SignpostSink.None)
        }
        assertEquals(listOf("begin profile.dataOpen", "end profile.dataOpen", "begin storage.releaseMemory", "end storage.releaseMemory"), said.toList())
    }
}
