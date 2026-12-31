package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.DiskStep
import com.plainbrowser.core.browsercore.diskWatch
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.arguments
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** A damaged store: never empty, put aside at the third start that meets it, and the copy goes (MS-621). */
class StoreDamageTests {
    private val ana = ID16(1u, 1u)
    private val database = "messages.sqlite"
    private val word = "jasperomark"

    /** As the end of the process leaves it, with every commit in the database file. */
    private suspend fun filled(folder: File) =
        leave(folder, ana) { db -> for (n in 0 until 500) db.execute("INSERT INTO friend VALUES (?, ?)", arguments("$word $n", "x".repeat(200))) }

    /** Destroys pages behind the first ones: the file opens, and a table does not read. */
    private fun harm(folder: File) = RandomAccessFile(folder.resolve(database), "rw").use { file ->
        val page = 4096L
        assertTrue(file.length() > 60 * page)
        for (n in file.length() / page - 30 until file.length() / page) { file.seek(n * page); file.write(ByteArray(page.toInt()) { -1 }) }
    }

    private suspend fun StoreFolder.openIt() = open(signedIn()!!)
    private fun refused(messages: StoreFolder) = assertThrows<DatabaseException> { runBlocking { val _ = messages.openIt() } }

    /**
     * What the third start finds: no store for the key it has. What had been taken in is forgotten with the store, and an old envelope for that key could come a second time. So
     * it enrolls with a new one before anything is taken in, and gets an empty store.
     */
    private suspend fun anew(folder: File): AccountStore {
        val messages = phone(folder)
        val session = messages.signedIn()!!
        repeat(2) { val _ = assertThrows<NotEnrolled>("the damaged store is not put aside") { runBlocking { val _ = messages.open(session) } } }
        assertEquals(StoredSession(ana, 1u, 0u, "email"), messages.stored(session), "the session stays, without a device")
        val _ = assertThrows<NotEnrolled> { runBlocking { val _ = messages.openToEnroll(session, "attempt") } }
        val before = KeyFile(folder).hash
        messages.beginEnrollment(session, ID16(9u, 9u), "attempt")
        assertNotEquals(before, KeyFile(folder).hash)
        return messages.openToEnroll(session, "attempt")
    }

    private fun starts(folder: File) = folder.resolve("damaged-starts").let { if (it.exists()) it.readText() else "none" }
    private suspend fun AccountStore.readAll() = read { it.long("SELECT sum(length(handle)) FROM friend") }
    private fun copy(folder: File) = folder.resolve("damaged").list().orEmpty().sorted()
    private fun names(folder: File) = folder.list().orEmpty().filter { it != "$database-wal" && it != "$database-shm" }.sorted()

    /** The first start meets it while reading, the second and third at the opening. Many tries in one start count once. */
    @Test fun theThirdStartPutsItAside() = withStoreFolder { folder ->
        filled(folder)
        harm(folder)
        val first = phone(folder)
        val store = first.openIt()
        repeat(5) { val _ = assertThrows<DatabaseException> { runBlocking { store.readAll() } } }
        assertEquals("1", starts(folder))
        store.retire()
        val second = phone(folder)
        repeat(5) { val _ = refused(second) }
        assertEquals("2", starts(folder))
        assertEquals(emptyList<String>(), copy(folder))
        val _ = folder.resolve("Attachments").mkdirs()
        // A copy of before: its files must not mix with those of this one.
        val _ = folder.resolve("damaged").mkdirs()
        folder.resolve("damaged/older").writeText(word)
        val third = anew(folder)
        assertEquals(listOf(0L, 0L), third.read { db -> listOf("friend", "account").map { db.long("SELECT count(*) FROM $it") } })
        assertTrue(database in copy(folder) && "older" !in copy(folder), "${copy(folder)}")
        assertEquals(listOf("damaged", "damaged-keep", database, "session.json"), names(folder))
    }

    /** What is no database at all, and a database that is gone while its log is not. */
    @Test fun eachKindOfDamageCounts() {
        val harms = listOf<(File) -> Unit>(
            { it.resolve(database).writeText("this is no database, ".repeat(500)) },
            { assertTrue(it.resolve(database).delete()); it.resolve("$database-wal").writeText("commits") },
        )
        for (harm in harms) withStoreFolder { folder ->
            filled(folder)
            harm(folder)
            repeat(2) { val _ = refused(phone(folder)) }
            assertEquals(0L, anew(folder).read { it.long("SELECT count(*) FROM friend") })
        }
    }

    /** A start that finds the store whole ends the count. */
    @Test fun onlyStartsInARowCount() = withStoreFolder { folder ->
        filled(folder)
        folder.resolve("damaged-starts").writeText("2")
        val _ = phone(folder).openIt()
        assertFalse(folder.resolve("damaged-starts").exists())
    }

    /** Another account's store, a newer version's and one that cannot be reached are no damage. */
    @Test fun otherRefusalsDoNotCount() = withStoreFolder { folder ->
        filled(folder)
        val session = sessionFile(folder).read()!!
        sessionFile(folder).write(session.copy(account = ID16(2u, 2u)))
        val _ = assertThrows<StoreOfAnotherAccount> { runBlocking { val _ = phone(folder).openIt() } }
        sessionFile(folder).write(session)
        // A folder in its place cannot be opened, and is not damaged.
        val file = folder.resolve(database)
        assertTrue(file.renameTo(folder.resolve("away")) && file.mkdir())
        val _ = refused(phone(folder))
        assertTrue(file.delete() && folder.resolve("away").renameTo(file))
        assertFalse(folder.resolve("damaged-starts").exists())
        val _ = phone(folder).openIt()
    }

    /**
     * The process ends after any step on the disk while the store is put aside. The next start ends it before any store opens: the database lies with its log, which has the last
     * commits, and of the account's other files none is left for the new store.
     */
    @Test fun aPuttingAsideThatWasCutShortGoesOn() = withStoreFolder { folder ->
        filled(folder)
        for (name in listOf(database, "$database-wal", "$database-shm")) folder.resolve(name).writeText("no database, ".repeat(500))
        val _ = folder.resolve("Attachments").mkdirs()
        for (name in listOf("Attachments/photo", "$database-journal")) folder.resolve(name).writeText(word)
        folder.resolve("damaged-starts").writeText("2")
        val copies = LinkedHashMap<String, File>()
        diskWatch = { step, file ->
            if (file.startsWith(folder)) copies["${copies.size} $step ${file.name}"] = copyPhone(folder, folder.resolveSibling("cut-${copies.size}"))
        }
        try { val _ = assertThrows<NotEnrolled> { runBlocking { val _ = phone(folder).openIt() } } } finally { diskWatch = null }
        assertTrue(copies.size > 15, "${copies.keys}")
        for ((why, place) in copies) {
            // Before the third count was on the disk it is only the second start.
            if (starts(place) == "2") { val _ = assertThrows<NotEnrolled>(why) { runBlocking { val _ = phone(place).openIt() } } }
            // A start with a clock that was set back takes nothing of a copy that is being made.
            if (place.resolve("damaged-move").exists()) phone(place).settle(0)
            fun check(folder: File, way: String) {
                // The third file is only an index of the log, and SQLite may take it away.
                assertEquals(listOf(database, "$database-wal"), copy(folder).filter { it != "$database-shm" }, "$why, $way")
                assertEquals(listOf("damaged", "damaged-keep", database, "session.json"), names(folder), "$why, $way")
            }
            val isEnrolled = phone(place).let { it.stored(it.signedIn()!!) }.isEnrolled
            assertTrue(place.resolve(database).exists() || !isEnrolled, "$why: the session names a device whose store is gone")
            if (!isEnrolled) {
                // The session says that there is no device, so nobody has to open the store before a new one enrolls.
                val straight = copyPhone(place, place.resolveSibling("${place.name}-straight"))
                val messages = phone(straight)
                val session = messages.signedIn()!!
                messages.beginEnrollment(session, ID16(9u, 9u), "attempt")
                val _ = messages.openToEnroll(session, "attempt")
                check(straight, "straight to the enrollment")
            }
            val _ = assertThrows<NotEnrolled>(why) { runBlocking { val _ = phone(place).openIt() } }
            assertEquals(emptyList<String>(), place.list().orEmpty().filter { it.startsWith(database) || it == "damaged-move" }, "$why: left in its place")
            val _ = anew(place)
            check(place, "opened first")
        }
    }

    /** `File.list()` gives null for a folder that cannot be read, and that is not "empty": the account's files would stay. */
    @Test fun aFolderThatCannotBeListedIsNotEmpty() = withStoreFolder { folder ->
        filled(folder)
        val _ = folder.resolve("Attachments").mkdirs()
        assertTrue(folder.setReadable(false))
        try { val _ = assertThrows<IOException> { StoreDamage(folder).putAside { } } } finally { val _ = folder.setReadable(true) }
        StoreDamage(folder).putAside { }
        assertFalse(folder.resolve("Attachments").exists())
    }

    /** The disk is full of what belongs to the damaged store. That goes before anything is written, so the store can be put aside all the same. */
    @Test fun whatGoesAnywayMakesRoom() = withStoreFolder { folder ->
        for (isUnderWay in listOf(false, true)) {
            filled(folder)
            folder.resolve(database).writeText("no database, ".repeat(500))
            folder.resolve("damaged-starts").writeText("3")
            if (isUnderWay) folder.resolve("damaged-move").writeText("")
            val photo = folder.resolve("Attachments/photo").also { val _ = it.parentFile.mkdirs(); it.writeText(word) }
            diskWatch = { step, file -> if (step == DiskStep.Write && file.startsWith(folder) && photo.exists()) throw IOException("no room") }
            try {
                if (isUnderWay) { val _ = assertThrows<NotEnrolled> { runBlocking { val _ = phone(folder).openIt() } } }
                else assertNull(runCatching { StoreDamage(folder).putAside { } }.exceptionOrNull())
            } finally {
                diskWatch = null
            }
            assertTrue(database in copy(folder))
            assertEquals("none", starts(folder), "the next store has met no damage")
            folder.deleteRecursively().let(::assertTrue)
        }
    }

    /** Room for everything but the word that lets the copy stay: the new store may come all the same, and the copy goes at the next start. */
    @Test fun aCopyWithoutItsLeaveStopsNothing() = withStoreFolder { folder ->
        filled(folder)
        diskWatch = { step, file -> if (step == DiskStep.Write && file.name.startsWith("damaged-keep")) throw IOException("no room") }
        try { assertNull(runCatching { StoreDamage(folder).putAside { } }.exceptionOrNull()) } finally { diskWatch = null }
        assertTrue(listOf("damaged-keep", "damaged-move", database).none { it in names(folder) })
        assertEquals(listOf(database), copy(folder))
        phone(folder).settle(System.currentTimeMillis())
        assertFalse(folder.resolve("damaged").exists())
    }

    /** A store that is gone, for whatever reason, knows as little of what was taken in as one that was damaged. */
    @Test fun aStoreThatIsGoneIsNotMadeAnewForTheOldKey() = withStoreFolder { folder ->
        filled(folder)
        assertTrue(folder.resolve(database).delete())
        val _ = anew(folder)
        assertEquals(emptyList<String>(), copy(folder))
    }

    /** Damaged while the enrollment is under way: that one has a new key already, and goes on with an empty store. */
    @Test fun anEnrollmentGoesOnWithANewStore() = withStoreFolder { folder ->
        filled(folder)
        sessionFile(folder).run { write(read()!!.copy(isEnrolled = false, enrollmentKey = "attempt")) }
        folder.resolve(database).writeText("no database, ".repeat(500))
        folder.resolve("damaged-starts").writeText("2")
        val messages = phone(folder)
        val signedIn = messages.signedIn()!!
        assertEquals(0L, messages.openToEnroll(signedIn, "attempt").read { it.long("SELECT count(*) FROM account") })
        assertEquals("attempt", messages.stored(signedIn).enrollmentKey)
    }

    /** A copy that cannot be deleted is no copy that is gone. The write that removes a text stands, and the copy goes with the next write or the next start. */
    @Test fun aCopyThatStaysIsOwed() {
        for (next in listOf("a write", "a start", "a write of the next start")) for (end in listOf("a text goes", "whole")) withStoreFolder { folder ->
            filled(folder)
            val stuck = folder.resolve("damaged/stuck").also { val _ = it.mkdirs() }
            stuck.resolve("text").writeText(word)
            val messages = phone(folder)
            val session = messages.signedIn()!!
            val store = messages.open(session)
            assertTrue(stuck.setWritable(false))
            try {
                if (end == "whole") messages.isWhole(session) else store.write(Write.WIPING) { it.execute("DELETE FROM friend") }
                store.write {}
                assertTrue(stuck.exists())
            } finally {
                val _ = stuck.setWritable(true)
            }
            when (next) {
                "a write" -> store.write {}
                "a start" -> phone(folder).settle(System.currentTimeMillis())
                else -> phone(folder).openIt().write {}
            }
            assertEquals(listOf(database, "session.json"), names(folder), "$end, $next")
        }
    }

    /** The disk is full when the text goes, and the copy cannot be deleted. That it is owed needs no room, so it goes with the next start all the same. */
    @Test fun aCopyThatWasToGoGoesAlsoAfterAFullDisk() = withStoreFolder { folder ->
        filled(folder)
        val stuck = folder.resolve("damaged/stuck").also { val _ = it.mkdirs() }
        stuck.resolve("text").writeText(word)
        folder.resolve("damaged-keep").writeText("")
        val store = phone(folder).openIt()
        assertTrue(stuck.setWritable(false))
        diskWatch = { step, file -> if (step == DiskStep.Write && file.startsWith(folder)) throw IOException("no room") }
        try { store.write(Write.WIPING) { it.execute("DELETE FROM friend") } } finally { diskWatch = null; val _ = stuck.setWritable(true) }
        assertTrue(stuck.exists())
        // The process ends here.
        phone(folder).settle(System.currentTimeMillis())
        assertFalse(folder.resolve("damaged").exists())
    }

    /** A putting-aside that a start finds half done: its copy has no leave to stay yet, and still gets its log. */
    @Test fun aStartTakesNoCopyThatIsBeingMade() = withStoreFolder { folder ->
        leave(folder, ana)
        assertTrue(folder.resolve("damaged").mkdirs() && folder.resolve(database).renameTo(folder.resolve("damaged/$database")))
        folder.resolve("$database-wal").writeText("commits")
        folder.resolve("damaged-move").writeText("")
        val messages = phone(folder)
        messages.settle(System.currentTimeMillis())
        val _ = assertThrows<NotEnrolled> { runBlocking { val _ = messages.openIt() } }
        messages.settle(System.currentTimeMillis())
        assertEquals(listOf(database, "$database-wal"), copy(folder))
    }

    /** One copy at most, and its end: Sign Out, a store that has everything, a write that removes a text, and a week. */
    @Test fun theCopyGoes() {
        val now = System.currentTimeMillis()
        val ends = mapOf<String, suspend (StoreFolder, AccountStore) -> Unit>(
            "sign out" to { messages, _ -> messages.signOut(messages.signedIn()) },
            "nothing lets it stay" to { messages, _ -> messages.settle(now) },
            "whole" to { messages, _ -> messages.isWhole(messages.signedIn()!!) },
            "a text goes" to { _, store -> store.write(Write.WIPING) { it.execute("DELETE FROM message") } },
            "a week" to { messages, _ -> messages.settle(now + 7.days.inWholeMilliseconds + 60_000) },
            "a clock that was set back" to { messages, _ -> messages.settle(now - 1.days.inWholeMilliseconds) },
        )
        for ((why, end) in ends) withStoreFolder { folder ->
            filled(folder)
            // The message was unsent in the store that is damaged by now, or would be next.
            val _ = folder.resolve("damaged").mkdirs()
            folder.resolve("damaged/$database").writeText(word)
            folder.resolve("damaged-keep").writeText("")
            val messages = phone(folder)
            val store = messages.openIt()
            store.write {}
            messages.settle(now + 6.days.inWholeMilliseconds)
            assertEquals(listOf(database), copy(folder), why)
            if (why == "nothing lets it stay") assertTrue(folder.resolve("damaged-keep").delete())
            end(messages, store)
            assertFalse(folder.resolve("damaged").exists(), why)
        }
    }
}
