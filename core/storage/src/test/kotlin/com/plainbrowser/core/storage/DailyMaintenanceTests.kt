package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.idleDatabaseClose
import com.plainbrowser.core.sqlite.RestingDatabase
import java.io.File
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** When the databases of a process get their daily upkeep. What a pass does: `MaintenanceTests`. */
class DailyMaintenanceTests {
    private val work: ProfileID = UUID.fromString("0b2f6a1e-0000-4000-8000-00000000abcd")
    private val wait = FixedChoices.maintenanceLaunchDelay
    private val now = Clock.System.now()
    private val pauses = Pauses()

    /** The idle times of the profiles' files. */
    private val rests = Pauses()
    private val rest = FixedChoices.idleDatabaseClose

    private fun databases(folder: File) = Databases(RestoreGate.NothingToRestore, { folder }, {}, pauses::wait) { rests.wait(rest) }

    /** A visit and a blocked tracker of today, and one of each that are too old to keep. */
    private suspend fun AppDatabase.fill() {
        history.record(visit("https://new.example/").copy(visitedAt = now))
        history.record(visit("https://old.example/").copy(visitedAt = now - FixedChoices.historyMaxAge - 1.days))
        history.recordTrackers(listOf("new-tracker.example"), "site.example", now)
        history.recordTrackers(listOf("old-tracker.example"), "site.example", now - 60.days)
        history.flush()
    }

    private suspend fun AppDatabase.kept() = writer.read { it.texts("SELECT url FROM historyVisit UNION ALL SELECT tracker FROM trackerBlock ORDER BY 1") }

    private val all = listOf("https://new.example/", "https://old.example/", "new-tracker.example", "old-tracker.example")
    private val fresh = listOf("https://new.example/", "new-tracker.example")

    /** What the next process finds in the file. */
    private suspend fun assertFile(expected: List<String>, file: File) {
        val database = AppDatabase.open(file)
        try { assertEquals(expected, database.kept()) } finally { database.close() }
    }

    @Test fun whatIsTooOldLeavesTheMainFileOnceTheStartHasSettled() = withFolder { folder ->
        val databases = databases(folder)
        val main = databases.main()
        main.fill()
        assertEquals(emptyList<Any>(), pauses.lengths, "nobody asked yet")
        databases.maintainDaily()
        until { pauses.open == listOf(wait) }
        assertEquals(all, main.kept())
        assertNull(main.lastMaintenance())
        pauses.end(wait)
        databases.idle()
        assertNotNull(main.lastMaintenance())
        main.close()
        assertFile(fresh, Databases.mainFile(folder))
    }

    @Test fun aProfileGetsItsOwnWhenItOpens() = withFolder { folder ->
        val databases = databases(folder)
        databases.main()
        databases.maintainDaily()
        pauses.end(wait)
        databases.idle()
        val profile = databases.database(work)!!
        assertEquals(1, pauses.lengths.size, "its file is not open yet")
        profile.fill()
        until { pauses.open == listOf(wait) }
        pauses.end(wait)
        databases.idle()
        assertEquals(fresh, profile.kept())
        databases.main().close()
        profile.close()
        assertFile(fresh, Databases.profileFolder(folder, work).resolve(Databases.FILE))
    }

    @Test fun whatWasOpenBeforeGetsItToo() = withFolder { folder ->
        val databases = databases(folder)
        val profile = databases.database(work)!!
        profile.fill()
        databases.maintainDaily()
        // The main database opens last.
        databases.main().fill()
        repeat(2) { pauses.end(wait) }
        databases.idle()
        for (database in listOf(databases.main(), profile)) {
            assertEquals(fresh, database.kept())
            database.close()
        }
    }

    @Test fun eachGetsItOnceInAProcess() = withFolder { folder ->
        val databases = databases(folder)
        val profile = databases.database(work)!!
        List(8) { async { databases.main(); profile.kept() } }.forEach { it.await() }
        repeat(3) { databases.maintainDaily() }
        // As when one that has rested opens again.
        for (id in listOf(work, Profile.defaultID)) databases.hasOpened(id)
        repeat(2) { pauses.end(wait) }
        databases.idle()
        databases.hasOpened(work)
        databases.idle()
        assertEquals(listOf(wait, wait), pauses.lengths)
        databases.main().close()
        profile.close()
    }

    @Test fun aDeletedProfileGetsNone() = withFolder { folder ->
        val databases = databases(folder)
        databases.maintainDaily()
        databases.database(work)!!.fill()
        until { pauses.open == listOf(wait) }
        assertTrue(databases.remove(work))
        val lines = logged {
            pauses.end(wait)
            databases.idle()
        }
        assertEquals(emptyList<String>(), lines)
        assertFalse(Databases.profileFolder(folder, work).exists())
    }

    /** The deletion waits for somebody who reads. The test has the upkeep's turn meanwhile, so a pass that comes at all stays and waits for it. */
    @Test fun nothingRunsBesideADeletion() = withFolder { folder ->
        val databases = databases(folder)
        databases.maintainDaily()
        val profile = databases.database(work)!!
        profile.fill()
        val reading = Signal()
        val goOn = Signal()
        val read = async {
            profile.writer.read {
                reading.fire()
                goOn.await()
            }
        }
        reading.await()
        val isHeld = CompletableDeferred<Unit>()
        val letGo = CompletableDeferred<Unit>()
        val turn = async {
            profile.maintenance.run {
                isHeld.complete(Unit)
                letGo.await()
            }
        }
        isHeld.await()
        val removal = async(start = CoroutineStart.UNDISPATCHED) { databases.remove(work) }
        try {
            pauses.end(wait)
            assertNotNull(withTimeoutOrNull(limit) { databases.idle() }, "a pass came")
        } finally {
            goOn.fire()
            letGo.complete(Unit)
        }
        read.await()
        turn.await()
        assertTrue(removal.await())
    }

    /** The pass is held as one statement begins, while its profile is deleted. That one ends, and none of the others begins. */
    @Test fun aPassStopsAtItsNextStatementWhenItsProfileIsDeleted() {
        val visits = "DELETE FROM historyVisit WHERE visitedAt"
        val pages = "SELECT url FROM historyPlace"
        val count = "SELECT count(*) FROM historyPlace"
        val page = "DELETE FROM historyPlace WHERE url"
        val picks = "DELETE FROM inputHistory WHERE url"
        val ages = "UPDATE inputHistory SET useCount"
        val faint = "DELETE FROM inputHistory WHERE useCount"
        val icons = "DELETE FROM favicon"
        val index = "INSERT INTO historyRanked(historyRanked)"
        val all = listOf(
            "VACUUM", visits, pages, count, page, "DELETE FROM historyVisit WHERE url", picks, ages, faint, icons, "DELETE FROM trackerBlock", index,
            "INSERT INTO historyLead(historyLead)", "PRAGMA optimize",
        )
        val compaction = "PRAGMA temp_store = FILE"
        // Two pages go, so the second time is the last one.
        val holds = listOf(compaction, visits, pages, count, page, ages, faint, icons, index).map { it to 1 } + (picks to 2)
        for ((held, time) in holds) withFolder { folder ->
            val databases = databases(folder)
            databases.maintainDaily()
            val profile = databases.database(work)!!
            profile.history.record(visit("https://older.example/").copy(visitedAt = now - FixedChoices.historyMaxAge - 2.days))
            profile.fill()
            if (held == compaction) profile.writer.write { DatabaseMaintenance.noteDue(it) }
            val begun = Collections.synchronizedList(ArrayList<String>())
            val times = AtomicInteger()
            val isThere = Signal()
            val goOn = Signal()
            profile.writer.writeWithoutTransaction { db ->
                db.trace { event ->
                    if (isThere.isFired) {
                        begun += all.filter(event.sql::startsWith)
                    } else if (event.sql.startsWith(held) && times.incrementAndGet() == time) {
                        isThere.fire()
                        goOn.await()
                    }
                }
            }
            val lines = logged {
                pauses.end(wait)
                isThere.await()
                val removal = async(start = CoroutineStart.UNDISPATCHED) { databases.remove(work) }
                goOn.fire()
                assertTrue(removal.await())
                databases.idle()
            }
            assertEquals(emptyList<String>(), begun.toList(), "after $held")
            assertEquals(emptyList<String>(), lines, held)
            assertFalse(Databases.profileFolder(folder, work).exists())
        }
    }

    /** Its turn comes while the profile opens again, and finds no file yet. The opening brings the next turn. */
    @Test fun aTurnInTheMiddleOfAnOpeningIsNotLost() = withFolder { folder ->
        val isOpening = Signal()
        val goOn = Signal()
        val isHeld = AtomicBoolean()
        val databases = Databases(RestoreGate.NothingToRestore, {
            if (isHeld.get()) {
                isOpening.fire()
                goOn.await()
            }
            folder
        }, {}, pauses::wait) { rests.wait(rest) }
        databases.maintainDaily()
        val profile = databases.database(work)!!
        profile.fill()
        rests.end(rest)
        withTimeout(limit) { while ((profile.writer as RestingDatabase).isOpen) yield() }
        isHeld.set(true)
        val use = async { profile.kept() }
        isOpening.await()
        pauses.end(wait)
        databases.idle()
        goOn.fire()
        assertEquals(all, use.await())
        pauses.end(wait)
        databases.idle()
        assertEquals(fresh, profile.kept())
        profile.close()
    }

    /** Nobody used the profile for a while. Its file stays closed, and the turn is not used up: the next opening brings it. */
    @Test fun oneThatRestsStaysClosedAndKeepsItsTurn() = withFolder { folder ->
        val databases = databases(folder)
        databases.maintainDaily()
        val profile = databases.database(work)!!
        profile.fill()
        val file = profile.writer as RestingDatabase
        rests.end(rest)
        withTimeout(limit) { while (file.isOpen) yield() }
        pauses.end(wait)
        databases.idle()
        assertFalse(file.isOpen)
        assertEquals(listOf(wait), pauses.lengths)

        assertEquals(all, profile.kept())
        pauses.end(wait)
        databases.idle()
        assertEquals(fresh, profile.kept())
        assertEquals(listOf(wait, wait), pauses.lengths, "and it had its turn")
        profile.close()
    }

    /** The idle time that runs as the pass begins is the one that runs when it has ended. */
    @Test fun aPassIsNoUseOfAProfile() = withFolder { folder ->
        val databases = databases(folder)
        databases.maintainDaily()
        val profile = databases.database(work)!!
        profile.fill()
        until { rests.open.size == 1 }
        val before = rests.lengths.size
        pauses.end(wait)
        databases.idle()
        assertEquals(before, rests.lengths.size)
        assertEquals(1, rests.open.size)
        assertEquals(fresh, profile.kept())
        profile.close()
    }

    /** The profile goes while its pass runs: no failure, and no folder made anew. */
    @Test fun aPassThatLosesItsDatabaseEndsInSilence() = withFolder { folder ->
        val profile = AppDatabase.open(folder.resolve("plain.sqlite"))
        profile.close()
        assertEquals(emptyList<String>(), logged { profile.maintainInTheBackground() })
    }

    /** All history goes while the pass waits for its turn. Each ends, and nothing comes back. */
    @Test fun aClearAndAPassDoNotHinderEachOther() = withFolder { folder ->
        val databases = databases(folder)
        val main = databases.main()
        main.fill()
        databases.maintainDaily()
        val writing = Signal()
        val goOn = Signal()
        val write = async {
            main.writer.write {
                writing.fire()
                goOn.await()
            }
        }
        writing.await()
        val lines = logged {
            val clear = async(start = CoroutineStart.UNDISPATCHED) { main.history.clearHistory() }
            pauses.end(wait)
            goOn.fire()
            write.await()
            clear.await()
            databases.idle()
            main.maintenance.idle()
        }
        assertEquals(emptyList<String>(), lines)
        assertEquals(emptyList<String>(), main.writer.read { it.texts("SELECT url FROM historyVisit") })
        assertNotNull(main.lastMaintenance())
        main.close()
    }

    @Test fun oneThatFailsIsToldAndDueAgain() = withFolder { folder ->
        val databases = databases(folder)
        val main = databases.main()
        main.fill()
        main.writer.write { it.execute("ALTER TABLE trackerBlock RENAME TO away") }
        databases.maintainDaily()
        val lines = logged {
            pauses.end(wait)
            databases.idle()
        }
        assertTrue(lines.size == 1 && "storage.dailyMaintenance" in lines[0], "$lines")
        assertNull(main.lastMaintenance())
        main.writer.write { it.execute("ALTER TABLE away RENAME TO trackerBlock") }
        assertEquals(all, main.kept(), "a pass is whole or not at all")
        main.close()
    }
}
