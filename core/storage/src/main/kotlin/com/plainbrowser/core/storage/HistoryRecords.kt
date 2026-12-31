package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.Frecency
import com.plainbrowser.core.browsercore.OpenTabSearch
import com.plainbrowser.core.browsercore.VisitKind
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseType
import com.plainbrowser.core.sqlite.RecordTable
import com.plainbrowser.core.sqlite.Row
import com.plainbrowser.core.sqlite.RowIDRecords
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.decode
import com.plainbrowser.core.sqlite.decodeOrNull
import kotlin.time.Instant

// The rows of history (iOS: Storage/HistoryRecords.swift).

/** A page that the person saw. Never one of a private tab. */
data class HistoryVisit(
    val url: String,
    val title: String?,
    val visitedAt: Instant,
    /** How the person came to it: a typed visit weighs more. */
    val kind: VisitKind = VisitKind.Link,
    val id: Long? = null,
) {
    override fun toString() = "HistoryVisit"

    internal companion object : RowIDRecords<HistoryVisit>(
        RecordTable("historyVisit", listOf("id", "url", "title", "visitedAt", "kind"), listOf("id"), listOf("url", "title", "visitedAt", "kind")),
    ) {
        override fun decode(row: Row) = HistoryVisit(
            row.decode(DatabaseType.text, 1), row.text(2), row.decode(DatabaseType.instant, 3), row.visitKind(4), row.decode(DatabaseType.long, 0),
        )

        override fun encode(record: HistoryVisit) = record.run { listOf(id, url, title, visitedAt, kind.ordinal) }
        override fun withRowID(record: HistoryVisit, rowID: Long) = record.copy(id = rowID)
    }
}

/** A number that no version knows is a link. */
private fun Row.visitKind(column: Int): VisitKind = VisitKind.entries.getOrNull(decode(DatabaseType.int, column)) ?: VisitKind.Link

/** One row for each address: what the address bar ranks and searches. Its `searchOrder` belongs to the triggers of [HistorySearchIndex]. */
internal data class HistoryPlace(
    val url: String,
    val address: String,
    val title: String?,
    val visitCount: Long,
    val lastVisitedAt: Instant,
    /** The key of [Frecency]. */
    val frecency: Double,
    val id: Long? = null,
) {
    override fun toString() = "HistoryPlace"

    companion object : RowIDRecords<HistoryPlace>(
        RecordTable(
            "historyPlace", listOf("id", "url", "address", "title", "visitCount", "lastVisitedAt", "frecency"), listOf("id"),
            listOf("url", "address", "title", "visitCount", "lastVisitedAt", "frecency"),
        ),
    ) {
        override fun decode(row: Row) = HistoryPlace(
            row.decode(DatabaseType.text, 1), row.decode(DatabaseType.text, 2), row.text(3), row.decode(DatabaseType.long, 4),
            row.decode(DatabaseType.instant, 5), row.decode(DatabaseType.double, 6), row.decode(DatabaseType.long, 0),
        )

        override fun encode(record: HistoryPlace) = record.run { listOf(id, url, address, title, visitCount, lastVisitedAt, frecency) }
        override fun withRowID(record: HistoryPlace, rowID: Long) = record.copy(id = rowID)

        /** Adds one visit to its page. Reads and writes one row, and that row's two entries in the search index. */
        fun recordVisit(db: Database, visit: HistoryVisit) {
            val title = visit.title?.ifEmpty { null }
            val known = db.cachedStatement("""SELECT ${table.projection} FROM "historyPlace" WHERE "url" = ?""").fetchOne(arguments(visit.url), ::decode)
            val frecency = Frecency.adding(visit.visitedAt, visit.kind.weight, known?.frecency)
            if (known == null) {
                insert(db, HistoryPlace(visit.url, OpenTabSearch.searchableAddress(visit.url), title, 1, visit.visitedAt, frecency))
                return
            }
            update(
                db,
                known.copy(
                    title = title ?: known.title, visitCount = known.visitCount + 1, lastVisitedAt = maxOf(known.lastVisitedAt, visit.visitedAt),
                    frecency = frecency,
                ),
            )
        }

        /**
         * Works the page of [url] out again from the visits it has: their number, the last one, the frecency, and the title of the newest visit that
         * has one. A page without visits goes, with its picks. A page that has no row yet gets one.
         *
         * An imported visit stands for as many as its count says, and weighs as much, up to `importVisitWeightCap`. Reads the page's visits, all of
         * them, and writes one row.
         */
        fun rebuild(db: Database, url: String) {
            var last: Instant? = null
            var count = 0L
            var frecency: Double? = null
            var title: String? = null
            // Of the titled visits of one moment the lowest id comes last, and so wins (iOS: the same).
            val visits = db.cachedStatement("SELECT visitedAt, kind, count, title FROM historyVisit WHERE url = ? ORDER BY visitedAt ASC, id DESC")
            visits.cursor(arguments(url)).use { row ->
                while (row.next()) {
                    val visitedAt = row.decode(DatabaseType.instant, 0)
                    val standsFor = (row.decodeOrNull(DatabaseType.long, 2) ?: 1).coerceIn(1, FixedChoices.importMaxVisitCount)
                    val weight = row.visitKind(1).weight * minOf(standsFor, FixedChoices.importVisitWeightCap.toLong())
                    last = visitedAt
                    count += standsFor
                    frecency = Frecency.adding(visitedAt, weight, frecency)
                    row.text(3)?.ifEmpty { null }?.let { title = it }
                }
            }
            val lastVisitedAt = last
            val key = frecency
            if (lastVisitedAt == null || key == null) {
                db.cachedStatement("DELETE FROM historyPlace WHERE url = ?").execute(arguments(url))
                InputHistory.delete(db, url)
                return
            }
            db.cachedStatement("UPDATE historyPlace SET visitCount = ?, lastVisitedAt = ?, frecency = ?, title = ? WHERE url = ?")
                .execute(arguments(count, lastVisitedAt, key, title, url))
            if (db.changesCount == 0) insert(db, HistoryPlace(url, OpenTabSearch.searchableAddress(url), title, count, lastVisitedAt, key))
        }
    }
}
