package com.plainbrowser.core.storage

import com.plainbrowser.core.sqlite.RecordTable
import com.plainbrowser.core.sqlite.arguments
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** iOS's `RecordTableTests`: each record names the columns of its table, that table's key, and the others in the table's own order. */
class RecordTableTests {
    private val tables: List<RecordTable> = listOf(
        HistoryVisit, HistoryPlace, Favorite, ReadingListItem, Favicon, DownloadRecords, ClosedTabRecord, TabRecord, ProfileRecord, TabWindowRecord,
    ).map { it.table }

    @Test fun eachMatchesTheSchema() = inMemory { database ->
        for (table in tables) {
            val columns = database.writer.read { db ->
                db.fetchAll("SELECT name, pk FROM pragma_table_xinfo(?) ORDER BY cid", arguments(table.name)) { it.text(0)!! to it.long(1) }
            }
            assertEquals(table.primaryKey, columns.filter { it.second > 0 }.sortedBy { it.second }.map { it.first }, table.name)
            val names = columns.map { it.first }
            assertTrue(names.containsAll(table.columns), table.name)
            assertEquals(names.filter { it in table.columns && it !in table.primaryKey }, table.updateColumns, table.name)
        }
    }

    /** They belong to others: the triggers, and the import. */
    @Test fun historyNeverWritesTheOrderOrTheCount() {
        assertTrue("searchOrder" !in HistoryPlace.table.columns)
        assertTrue("count" !in HistoryVisit.table.columns)
    }
}
