package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.TabChange
import com.plainbrowser.core.browsercore.TabEntry
import com.plainbrowser.core.signposts.WriteFailures
import com.plainbrowser.core.sqlite.CheckpointMode
import java.io.File
import java.nio.file.Path
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.pow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** iOS's `MaintenanceTests`, and what a compaction owes. */
class MaintenanceTests {
    private suspend fun AppDatabase.pass(now: Instant = t0, last: Instant? = null, maxPlaces: Int = FixedChoices.historyMaxPlaces) =
        maintenance.run {
            writer.write { db ->
                SettingKey.PicksAged.delete(db)
                if (last == null) SettingKey.LastMaintenance.delete(db) else SettingKey.LastMaintenance.write(db, "${last.epochSeconds}")
            }
            maintain(now, maxPlaces)
        }

    private suspend fun AppDatabase.counts() = listOf("historyVisit", "historyPlace", "inputHistory", "favicon").map { count(it) }

    private fun old(url: String) = HistoryChange.Visit(visit(url).copy(visitedAt = t0 - FixedChoices.historyMaxAge - 1.days))

    @Test fun oldVisitsAndPagesExpire() = inMemory { database ->
        database.apply(
            old("https://old.example/"),
            HistoryChange.Pick("o", "https://old.example/", t0),
            old("https://both.example/"), change("https://both.example/", at = -86_400),
            change("https://new.example/"),
        )
        val report = database.pass()
        assertEquals(MaintenanceReport(expiredVisits = 2, removedPlaces = 1, removedFavicons = 0), report)
        assertEquals(listOf("https://both.example/", "https://new.example/"), database.places().map { it.url })
        assertEquals(listOf(2L, 2, 0, 0), database.counts())
    }

    @Test fun historyIsCappedByDroppingTheLeastFrecent() = inMemory { database ->
        // The higher the number, the more visits.
        for (site in 0..5) repeat(site + 1) { database.apply(change("https://site$site.example/")) }
        database.apply(HistoryChange.Pick("s", "https://site0.example/", t0), old("https://old.example/"))
        assertEquals(3, database.pass(maxPlaces = 4).removedPlaces)
        assertEquals((2..5).map { "https://site$it.example/" }, database.places().map { it.url })
        assertEquals(listOf(18L, 4, 0, 0), database.counts())
    }

    @Test fun picksDecayByDaysSinceTheLastRunAndFadeOut() = inMemory { database ->
        val page = "https://a.example/"
        suspend fun use() = database.writer.read { it.uses() }[page]
        fun near(expected: Double, actual: Double?) = assertTrue(abs(actual!! - expected) < 1e-9, "$actual, not $expected")
        database.apply(change(page), HistoryChange.Pick("a", page, t0))
        database.pass(t0 + 10.days, last = t0)
        near(FixedChoices.inputHistoryDailyDecay.pow(10), use())
        // The clock was set back: nothing gets younger.
        database.pass(t0, last = t0 + 10.days)
        near(FixedChoices.inputHistoryDailyDecay.pow(10), use())
        database.pass(t0 + 10.days, last = null)
        near(FixedChoices.inputHistoryDailyDecay.pow(11), use())
        // Not used for half a year.
        database.pass(t0 + 200.days, last = t0 + 10.days)
        assertNull(use())
    }

    /** The picks have aged by then. The next pass, which is still due, must not age them by the same days again. */
    @Test fun aPassThatIsCutShortAgesThePicksOnce() = inMemory { database ->
        val page = "https://a.example/"
        database.apply(change(page), HistoryChange.Pick("a", page, t0))
        val statements = Collections.synchronizedList(ArrayList<String>())
        database.writer.write { db ->
            SettingKey.LastMaintenance.write(db, "4000000000")
            db.execute("CREATE TEMP TRIGGER cut BEFORE UPDATE ON main.setting WHEN NEW.key = 'maintenance.lastRun' BEGIN SELECT RAISE(ABORT, 'no room'); END")
        }
        assertTrue(runCatching { database.runDailyMaintenanceIfDue { t0 + 10.days } }.isFailure)
        assertEquals(t0, database.lastMaintenance())
        database.writer.write { db ->
            db.execute("DROP TRIGGER cut")
            db.trace { statements += it.sql }
        }
        assertNotNull(database.runDailyMaintenanceIfDue { t0 + 10.days })
        assertEquals(t0 + 10.days, database.lastMaintenance())
        val use = database.writer.read { it.uses() }[page]!!
        assertTrue(abs(use - FixedChoices.inputHistoryDailyDecay.pow(10)) < 1e-9, "$use")
        // Done means all of it.
        assertTrue(statements.indexOf("PRAGMA optimize") in 0..<statements.indexOfLast { "INTO setting" in it }, "$statements")
    }

    @Test fun staleIconsGo() = inMemory { database ->
        database.saveFavicon(Favicon("old.example", byteArrayOf(1), t0 - FixedChoices.faviconMaxAge - 1.seconds))
        database.saveFavicon(Favicon("new.example", byteArrayOf(1), t0 - FixedChoices.faviconMaxAge))
        assertEquals(1, database.pass().removedFavicons)
        assertNotNull(database.favicon("new.example"))
    }

    @Test fun runsAtMostOncePerInterval() = inMemory { database ->
        assertNull(database.lastMaintenance())
        assertNotNull(database.runDailyMaintenanceIfDue { t0 })
        assertEquals(t0, database.lastMaintenance())
        assertNull(database.runDailyMaintenanceIfDue { t0 + FixedChoices.maintenanceInterval - 1.seconds })
        assertNotNull(database.runDailyMaintenanceIfDue { t0 + FixedChoices.maintenanceInterval })
        // The clock was set back.
        assertNotNull(database.runDailyMaintenanceIfDue { t0 })
        for (damaged in listOf("soon", "1e2147483647", "-1e300", "NaN")) {
            database.writer.write { SettingKey.LastMaintenance.write(it, damaged) }
            assertNotNull(runCatching { database.runDailyMaintenanceIfDue { t0 } }.getOrNull(), damaged)
            assertEquals(t0, database.lastMaintenance())
        }
    }

    /** The iPhone's text for a date with a part of a second. */
    @Test fun theLastRunIsKeptToTheMillisecond() = inMemory { database ->
        val now = Instant.fromEpochMilliseconds(1_766_000_000_250)
        database.runDailyMaintenanceIfDue { now }
        assertEquals(listOf("1766000000.250"), database.writer.read { it.texts("SELECT value FROM setting WHERE key = 'maintenance.lastRun'") })
        assertEquals(now, database.lastMaintenance())
    }

    /** The second one's clock is later, as a real one would be: each looks at it when it has its turn. */
    @Test fun concurrentCallersRunItOnce() = inMemory { database ->
        val ticks = AtomicInteger()
        database.maintenance.run {
            val waits = async(start = CoroutineStart.UNDISPATCHED) { database.runDailyMaintenanceIfDue { t0 - 2.days + ticks.incrementAndGet().seconds } }
            assertEquals(0, ticks.get())
            waits
        }.await()
        val reports = List(2) { async { database.runDailyMaintenanceIfDue { t0 + ticks.incrementAndGet().seconds } } }.awaitAll()
        assertEquals(1, reports.filterNotNull().size)
    }

    @Test fun bufferedVisitsAreWrittenBeforePruning() = inMemory { database ->
        val page = "https://old.example/"
        database.apply(old(page))
        database.history.record(visit(page))
        assertEquals(MaintenanceReport(1, 0, 0), database.pass())
        assertEquals(2, database.places().single().visitCount)
    }

    /** They are the person's, however old (docs/plan/04, D15). */
    @Test fun nothingElseGrowsOld() = inMemory { database ->
        val others = database.writer.read { db -> db.texts("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE '%\\_%' ESCAPE '\\'") } -
            BrowsingDataTables.history - "favicon" - "setting"
        assertTrue("package" in others && "readingListItem" in others)
        val statements = ArrayList<String>()
        database.writer.writeWithoutTransaction { db -> db.trace { statements += it.sql } }
        database.pass(t0 + 3650.days, last = t0)
        for (table in others) assertTrue(statements.none { Regex("(FROM|INTO|UPDATE) \"?$table\\b").containsMatchIn(it) }, table)
    }

    // Compaction

    private fun onDisk(folder: Path, body: suspend (AppDatabase, File) -> Unit) = runBlocking {
        val file = folder.resolve("plain.sqlite").toFile()
        val database = AppDatabase.open(file)
        try {
            body(database, file)
        } finally {
            database.close()
        }
    }

    private suspend fun AppDatabase.isDue() = count("setting WHERE key = 'androidCompactionDue'") == 1L

    @Test fun clearingEverythingCompactsTheFile(@TempDir folder: Path) = onDisk(folder) { database, file ->
        val title = "A long page title for padding. ".repeat(20)
        database.apply(List(3_000) { change("https://site$it.example/page", "$title $it") })
        database.writer.writeWithoutTransaction { it.checkpoint(CheckpointMode.TRUNCATE) }
        val full = file.length()
        database.history.clearHistory()
        database.maintenance.idle()
        assertTrue(file.length() < full / 4, "${file.length()} of $full")
        assertEquals(0, File("${file.path}-wal").length())
        assertEquals(false, database.isDue())
        // What is temporary stays in memory again.
        assertEquals(0L, database.writer.writeWithoutTransaction { it.long("PRAGMA temp_store") })
    }

    /** The clear itself says so. The process may end before the compaction begins. */
    @Test fun aClearOwesACompactionAtOnce() = inMemory { database ->
        HistoryRecorder(database.writer).clearHistory()
        assertEquals(true, database.isDue())
    }

    @Test fun aClearOfAPartDoesNotCompact() = inMemory { database ->
        database.apply(change("https://a.example/"))
        database.history.clearHistory(start = t0)
        assertEquals(false, database.isDue())
        assertEquals(0, database.places().size)
    }

    @Test fun manyAsksAreOneCompaction() = inMemory { database ->
        val statements = Collections.synchronizedList(ArrayList<String>())
        database.writer.writeWithoutTransaction { db -> db.trace { statements += it.sql } }
        val waits = Collections.synchronizedList(ArrayList<Duration>())
        val maintenance = DatabaseMaintenance(database.writer) { waits += it }
        fun compactions() = statements.count { it == "VACUUM" }
        // None begins before this work has ended.
        suspend fun owe() = database.writer.write(DatabaseMaintenance::noteDue)
        owe()
        maintenance.run { repeat(5) { maintenance.scheduleCompaction() } }
        maintenance.idle()
        assertEquals(1, compactions())
        owe()
        maintenance.scheduleCompaction()
        maintenance.idle()
        assertEquals(2, compactions())
        assertEquals(List(2) { FixedChoices.compactionDelay }, waits.toList())
    }

    /** The daily pass came first, and has compacted. */
    @Test fun whatIsDoneIsNotDoneAgain() = inMemory { database ->
        val statements = Collections.synchronizedList(ArrayList<String>())
        val pauses = Pauses()
        val maintenance = DatabaseMaintenance(database.writer, pauses::wait)
        database.writer.write(DatabaseMaintenance::noteDue)
        maintenance.scheduleCompaction()
        database.runDailyMaintenanceIfDue { t0 }
        assertEquals(false, database.isDue())
        database.writer.writeWithoutTransaction { db -> db.trace { statements += it.sql } }
        pauses.end(FixedChoices.compactionDelay)
        maintenance.idle()
        assertEquals(0, statements.count { it == "VACUUM" })
    }

    /** The process ended before it, inside it, or right behind `VACUUM`: the rows of `tab` may have new numbers, and the index does not know. */
    @Test fun oneThatIsOwedComesAtTheNextStart(@TempDir folder: Path) {
        onDisk(folder) { database, _ ->
            val tab = TabEntry(url = "https://kept.example/", title = "Kept words", createdAt = t0, profileID = Profile.defaultID)
            database.tabs.enqueue(listOf(TabChange.Archive(listOf(tab), t0)))
            database.tabs.flush()
            database.writer.write { db ->
                DatabaseMaintenance.noteDue(db)
                db.execute("INSERT INTO tabSearch(tabSearch) VALUES('delete-all')")
            }
        }
        onDisk(folder) { database, _ ->
            suspend fun found() = database.writer.read { it.long("SELECT count(*) FROM tabSearch WHERE tabSearch MATCH 'kept'") }
            assertEquals(0, found())
            // A pass was made today. The compaction is due all the same.
            database.writer.write { SettingKey.LastMaintenance.write(it, "4000000000") }
            assertNull(database.runDailyMaintenanceIfDue { t0 + 1.hours })
            assertEquals(1, found())
            assertEquals(false, database.isDue())
        }
    }

    @Test fun theIndexesFitTheirRowsAfterwards(@TempDir folder: Path) = onDisk(folder) { database, _ ->
        database.apply(List(50) { change("https://site$it.example/", "Page $it") })
        for (page in 0..20) database.history.deleteHistory("https://site$page.example/")
        database.maintenance.run { database.maintenance.compact() }
        database.writer.write { db ->
            for (index in listOf("historyRanked", "historyLead", "readingListSearch", "tabSearch")) {
                db.execute("INSERT INTO $index($index, rank) VALUES ('integrity-check', 1)")
            }
        }
        assertEquals(29, database.places().size)
    }

    /** Without room for a new file the old one must not grow for ever. */
    @Test fun aCompactionThatFailsKeepsNoPassFromItsTurn() = inMemory { database ->
        database.apply(old("https://old.example/"))
        database.writer.write { db ->
            DatabaseMaintenance.noteDue(db)
            db.execute("DROP TABLE tabSearch")
        }
        val lines = logged { assertEquals(1, runCatching { database.runDailyMaintenanceIfDue { t0 } }.getOrNull()?.expiredVisits) }
        assertTrue(lines.single().contains("storage.compact"), "$lines")
        assertEquals(true, database.isDue())
        assertEquals(t0, database.lastMaintenance())
    }

    /** A write that fails is told, and the mark stays. */
    @Test fun oneThatFailsIsDueAgain() = inMemory { database ->
        database.writer.write { it.execute("DROP TABLE tabSearch") }
        val before = WriteFailures.count
        database.history.clearHistory()
        database.maintenance.idle()
        assertTrue(WriteFailures.count > before)
        assertEquals(true, database.isDue())
        assertEquals(0L, database.writer.writeWithoutTransaction { it.long("PRAGMA temp_store") })
    }
}
