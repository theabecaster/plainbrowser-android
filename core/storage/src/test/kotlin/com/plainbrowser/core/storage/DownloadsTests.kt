package com.plainbrowser.core.storage

import com.plainbrowser.core.sqlite.arguments
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private const val PLAIN = "com.plainbrowser.android"

/** iOS's `DownloadEntryTests`. Its migration to `v19` is one of Android's baseline (`SchemaTests`). */
class DownloadsTests {
    private fun entry(name: String, at: Int = 0, number: Long? = null) =
        DownloadEntry(UUID.randomUUID(), name, "https://example.com/$name", 5, t0 + at.seconds, number)

    private suspend fun AppDatabase.save(entry: DownloadEntry) = saveDownload(entry, downloadClears)

    @Test fun rowsRoundTripOldestFirstAndGo() = inMemory { database ->
        val first = entry("notes.txt", at = -60)
        val second = entry("a b 2.zip").copy(sourceURL = null, bytes = 5_000_000_000)
        for (entry in listOf(second, first, first)) database.save(entry)
        assertEquals(listOf(first, second), database.downloadEntries())
        val renamed = first.copy(fileName = "notes 2.txt")
        database.save(renamed)
        assertEquals(listOf(renamed, second), database.downloadEntries())
        database.deleteDownloads(emptyList())
        database.deleteDownloads(listOf(first.id, UUID.randomUUID()))
        assertEquals(listOf(second), database.downloadEntries())
        database.clearDownloads()
        assertEquals(emptyList<Any>(), database.downloadEntries())
    }

    @Test fun theFileNumberRoundTrips() = inMemory { database ->
        val entries = listOf(42L, Long.MAX_VALUE, -1L, null).mapIndexed { at, number -> entry("$at.pdf", at, number) }
        entries.forEach { database.save(it) }
        assertEquals(entries, database.downloadEntries())
        assertEquals(entries[0].id.toString().uppercase(), database.writer.read { it.texts("SELECT id FROM downloadEntry ORDER BY finishedAt") }.first())
    }

    /** The rows leave a clear by their date, so one that ended after a failed clear stays (docs/plan/04, D15). */
    @Test fun aClearTakesThoseThatEndedByThen() = inMemory { database ->
        val rows = listOf(entry("before", -1), entry("then", 0), entry("after", 1)).onEach { database.save(it) }
        database.writer.write { database.clearDownloads(it, t0) }
        assertEquals(rows.drop(2), database.downloadEntries())
    }

    /** It ended before the clear, and its row is written after it. One that ended after the clear is listed. */
    @Test fun aLateRowDoesNotComeBack() = inMemory { database ->
        for (clear in listOf<suspend () -> Unit>({ database.clearBrowsingData(null) }, { database.clearBrowsingData(t0) }, { database.clearDownloads() })) {
            val before = database.downloadClears
            clear()
            database.saveDownload(entry("before"), before)
            assertEquals(emptyList<Any>(), database.downloadEntries())
            val after = entry("after")
            database.save(after)
            assertEquals(listOf(after), database.downloadEntries())
        }
        // One that failed cleared nothing.
        val before = database.downloadClears
        val _ = runCatching {
            database.writer.write {
                database.clearDownloads(it, null)
                error("no")
            }
        }
        database.saveDownload(entry("another"), before)
        assertEquals(2, database.downloadEntries().size)
    }

    @Test fun privateAndHandedOffDownloadsHaveNoRow() {
        fun of(isPrivate: Boolean, isHandedOff: Boolean) =
            DownloadEntry.of(UUID.randomUUID(), "a.ics", null, 1, t0, 1, isPrivate = isPrivate, isHandedOff = isHandedOff)
        assertEquals("a.ics", of(isPrivate = false, isHandedOff = false)?.fileName)
        assertNull(of(isPrivate = true, isHandedOff = false))
        assertNull(of(isPrivate = false, isHandedOff = true))
    }

    /** Delete File: the number names another file now, or one of another app, or nobody ever knew it. Then only the row goes. */
    @Test fun aFileIsDeletedOnlyWhenAllOfItMatches() {
        val row = entry("report.pdf", number = 7)
        val file = DownloadEntry.SystemFile(7, PLAIN, "report.pdf", 5)
        assertTrue(row.isFile(file, PLAIN))
        val others = listOf(null, file.copy(number = 8), file.copy(owner = "com.other"), file.copy(owner = null), file.copy(name = "report (1).pdf"), file.copy(bytes = 6))
        for (other in others) assertFalse(row.isFile(other, PLAIN), "$other")
        assertFalse(row.copy(fileNumber = null).isFile(file, PLAIN))
    }

    /** What an earlier version kept, with no number. */
    @Test fun anOldRowIsRead() = inMemory { database ->
        database.writer.write {
            it.execute("INSERT INTO downloadEntry (id, fileName, bytes, finishedAt) VALUES (?, 'report.pdf', 7, '2026-11-01 10:00:00.000')",
                arguments("00000000-0000-4000-8000-000000000500"))
        }
        assertEquals(listOf(null, null), database.downloadEntries().single().run { listOf(sourceURL, fileNumber) })
    }
}
