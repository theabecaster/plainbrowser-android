package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PrivacyReportSite
import com.plainbrowser.core.browsercore.historyRemovalsKept
import com.plainbrowser.core.signposts.WriteSites
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseWriter
import com.plainbrowser.core.sqlite.arguments
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** One change of history. A batch applies them in their order. */
internal sealed interface HistoryChange {
    data class Visit(val visit: HistoryVisit) : HistoryChange {
        override fun toString() = "Visit"
    }

    /**
     * A page said its title, mostly after its visit was recorded. With [visitedAt] it names that visit alone, and nothing when that visit is gone:
     * so a title never lands on an older visit. Without, it names the newest one.
     */
    data class Title(val title: String, val url: String, val visitedAt: Instant?) : HistoryChange {
        override fun toString() = "Title"
    }

    /** The person typed [input] and picked the page [url] from the suggestions. */
    data class Pick(val input: String, val url: String, val date: Instant) : HistoryChange {
        override fun toString() = "Pick"
    }

    /** For the Privacy Report. */
    data class Trackers(val trackers: List<String>, val site: String, val date: Instant) : HistoryChange {
        override fun toString() = "Trackers"
    }
}

/**
 * The one writer of a profile's history, of the picks in its address bar and of its Privacy Report (iOS: Storage/HistoryRecorder.swift).
 *
 * What it is told goes into a buffer, so it may be called on the main thread. The buffer is written in one transaction `historyFlushInterval`
 * after its first change, or as soon as it holds `historyFlushBatchSize`. A batch that fails is kept (docs/plan/04, D15). Call [flush] when the
 * app leaves the screen.
 *
 * A delete takes the same changes out of what waits, and runs behind what has begun. What is told after it and happened before it is not
 * written either. So nothing that was deleted comes back.
 *
 * It does not know about tabs: **nobody may tell it anything about a private one.**
 */
class HistoryRecorder internal constructor(
    private val writer: DatabaseWriter,
    interval: Duration = FixedChoices.historyFlushInterval,
    batchSize: Int = FixedChoices.historyFlushBatchSize,
    private val clock: () -> Instant = Clock.System::now,
    pause: suspend (Duration) -> Unit = { delay(it) },
    /** All of it was deleted, and the file is larger than it has to be. */
    private val onEmptied: () -> Unit = {},
) {
    private val trackersWritten = MutableStateFlow(0)

    private val queue = KeptBatches<HistoryChange>(WriteSites.historyBatch, interval, batchSize, pause = pause) { changes ->
        writer.write { db -> for (change in changes) if (!isOfEndedPage(db, change)) apply(db, change) }
        if (changes.any { it is HistoryChange.Trackers }) trackersWritten.update { it + 1 }
    }

    /**
     * The last deletes, for what is told late. One that says all that an older one said takes its place, and there are never more than
     * `historyRemovalsKept`. Its own lock.
     */
    private val removals = ArrayList<Removal>()

    /** How many deletes there were. An import takes it when it begins, and ends when it has changed. */
    @Volatile
    internal var generation = 0
        private set

    private val deleted = MutableStateFlow(0)

    /** How many deletes are done, whoever asked for them. What was read before the last one may have what is gone. */
    val deletes: StateFlow<Int> = deleted.asStateFlow()

    /** How many batches with blocked trackers were written. */
    val trackerWrites: StateFlow<Int> = trackersWritten.asStateFlow()

    /** The profile itself goes, and its rows with it. */
    internal fun goes() = deleted.update { it + 1 }

    private suspend fun delete(rows: (Database) -> Unit) {
        writer.write(rows)
        goes()
    }

    /** Always a new visit, also when it was read from here. */
    fun record(visit: HistoryVisit) = add(HistoryChange.Visit(visit.copy(id = null)))

    /** With the visit's own [visitedAt] the title names that visit only. */
    fun recordTitle(title: String, url: String, visitedAt: Instant? = null) = add(HistoryChange.Title(title, url, visitedAt))

    /** The person typed [input] and picked the page [url] from the suggestions. Not for a search. */
    fun recordPick(input: String, url: String, date: Instant = clock()) = add(HistoryChange.Pick(input, url, date))

    /** Trackers that were blocked on a page of [host]. */
    fun recordTrackers(trackers: List<String>, host: String, date: Instant = clock()) {
        if (trackers.isNotEmpty()) add(HistoryChange.Trackers(trackers.toList(), PrivacyReportSite.name(host), date))
    }

    /** Writes everything told so far. Returns when it is in the database, or failed and is kept. */
    suspend fun flush() = queue.flush()

    /** Nothing waits, is on its way or has failed. */
    val isAllWritten: Boolean get() = queue.isEmpty

    /** Runs [work] behind everything told so far, and before what is told later. */
    internal suspend fun <T> afterFlush(work: suspend () -> T): T {
        flush()
        return queue.after(operation = work)
    }

    /**
     * Runs one batch of an import behind every write that has begun, unless something was deleted since [begun]: then it throws, and has written
     * nothing. A batch that goes first is deleted with the rest.
     */
    internal suspend fun <T> importBatch(begun: Int, write: (Database) -> T): T = queue.after {
        if (begun != generation) throw HistoryImportStopped()
        writer.write(write)
    }

    /** Deletes every visit to [url], its picks, and its site in the Privacy Report, which knows no pages. */
    suspend fun deleteHistory(url: String) = remove(Removal(url, null, clock())) { deletePage(it, url) }

    /**
     * Deletes the visits from [start] on, or all history. A page that has older visits stays, and ranks as if the later ones had never been. All
     * of it: writes every row of history once. A part: reads and writes the visits of that time, and all visits of the pages they were on.
     */
    suspend fun clearHistory(start: Instant? = null) {
        remove(Removal(null, start, clock())) { clear(it, start) }
        if (start == null) onEmptied()
    }

    /**
     * Clear History and Data, in one transaction with [more]. All of it, or with [end] what happened up to then: that is for a start, before anybody
     * tells anything. Writes every row of history, and with [end] the indexes anew.
     */
    internal suspend fun clear(end: Instant?, more: (Database) -> Unit) {
        val rows = { db: Database ->
            if (end == null) clear(db, null) else clearUntil(db, end)
            more(db)
        }
        if (end == null) remove(Removal(null, null, clock()), rows) else queue.after { delete(rows) }
        onEmptied()
    }

    private suspend fun remove(removal: Removal, rows: (Database) -> Unit) {
        // First this, then the queue: whoever tells something from here on sees it, and what was told before is still in the queue.
        synchronized(removals) {
            removals.removeAll(removal::contains)
            removals += removal
            generation++
            if (removals.size > FixedChoices.historyRemovalsKept) removals.removeAt(0)
        }
        queue.after(removal::covers) { delete(rows) }
    }

    /** One step, or a delete could come between the look and the queue. */
    private fun add(change: HistoryChange) = synchronized(removals) {
        val now = clock()
        if (removals.none { it.comesTooLate(change, now) }) queue.add(change)
    }

    /**
     * A clear of the last hour ends a page that was seen in that hour only, and its picks, the older ones too. So a pick from before such a clear,
     * which waited, failed or is told late, is written only if its page is there: or the page's address would be offered again.
     */
    private fun isOfEndedPage(db: Database, change: HistoryChange): Boolean {
        if (change !is HistoryChange.Pick) return false
        val now = clock()
        if (synchronized(removals) { removals.none { it.isOfPart && it.isAfter(change.date, now) } }) return false
        return db.cachedStatement("SELECT 1 FROM historyPlace WHERE url = ?").fetchOne(arguments(change.url)) { true } == null
    }

    /** A delete made at [at]: of the page [url], or of everything from [start] on. */
    private class Removal(private val url: String?, private val start: Instant?, private val at: Instant) {
        private val site = url?.let(PrivacyReportSite::ofPage)
        val isOfPart get() = start != null

        /** It says all that [older] says. */
        fun contains(older: Removal) =
            at >= older.at && (url == null || url == older.url) && (start == null || (older.start != null && start <= older.start))

        fun covers(change: HistoryChange): Boolean = when (change) {
            is HistoryChange.Visit -> fits(change.visit.url, change.visit.visitedAt)
            is HistoryChange.Pick -> fits(change.url, change.date)
            is HistoryChange.Trackers -> if (url == null) isSince(change.date) else change.site == site
            // After a part was cleared it still finds the visit of its date, or none.
            is HistoryChange.Title -> start == null && (url == null || url == change.url)
        }

        /** It happened before the delete, and is told only now. */
        fun comesTooLate(change: HistoryChange, now: Instant): Boolean {
            val date = when (change) {
                is HistoryChange.Visit -> change.visit.visitedAt
                is HistoryChange.Pick -> change.date
                is HistoryChange.Trackers -> change.date
                is HistoryChange.Title -> return false
            }
            return isAfter(date, now) && covers(change)
        }

        /**
         * It came after what is dated [date]. What is dated later than [now] is from before the clock was set back, and counts as older than any delete.
         * While the clock stands before the delete, new things have earlier dates than it as well. Something older with such a date that is told late is
         * written: nothing tells it from what is new.
         */
        fun isAfter(date: Instant, now: Instant) = date > now || (date <= at && at <= now)

        private fun fits(page: String, date: Instant) = (url == null || url == page) && isSince(date)
        private fun isSince(date: Instant) = start == null || date >= start
    }

    internal companion object {
        fun apply(db: Database, change: HistoryChange) {
            when (change) {
                is HistoryChange.Visit -> {
                    HistoryVisit.insert(db, change.visit)
                    HistoryPlace.recordVisit(db, change.visit)
                }
                is HistoryChange.Pick -> InputHistory.recordPick(db, change.input, change.url, change.date)
                is HistoryChange.Trackers -> PrivacyReportRows.record(db, change.trackers, change.site, change.date)
                is HistoryChange.Title -> name(db, change)
            }
        }

        /** Writes the visit and its page, so that the History screen shows the title and the search finds it. */
        private fun name(db: Database, change: HistoryChange.Title) {
            if (change.title.isEmpty()) return
            if (change.visitedAt != null) {
                db.cachedStatement("UPDATE historyVisit SET title = ? WHERE url = ? AND visitedAt = ?")
                    .execute(arguments(change.title, change.url, change.visitedAt))
                // The visit is gone: its title must not name the page's others.
                if (db.changesCount == 0) return
            } else {
                db.cachedStatement(
                    "UPDATE historyVisit SET title = ? WHERE id = (SELECT id FROM historyVisit WHERE url = ? ORDER BY visitedAt DESC LIMIT 1)",
                ).execute(arguments(change.title, change.url))
            }
            db.cachedStatement("UPDATE historyPlace SET title = ? WHERE url = ?").execute(arguments(change.title, change.url))
        }

        private fun deletePage(db: Database, url: String) {
            db.execute("DELETE FROM historyVisit WHERE url = ?", arguments(url))
            db.execute("DELETE FROM historyPlace WHERE url = ?", arguments(url))
            InputHistory.delete(db, url)
            PrivacyReportSite.ofPage(url)?.let { PrivacyReportRows.delete(db, it) }
        }

        fun clear(db: Database, start: Instant?) {
            if (start == null) {
                for (table in listOf("historyVisit", "historyPlace", "inputHistory", "trackerBlock")) db.execute("DELETE FROM $table")
                emptyIndexes(db)
                DatabaseMaintenance.noteDue(db)
                return
            }
            db.execute("DELETE FROM trackerBlock WHERE lastBlockedAt >= ?", arguments(start))
            db.execute("DELETE FROM inputHistory WHERE lastUsedAt >= ?", arguments(start))
            val pages = db.fetchAll("SELECT DISTINCT url FROM historyVisit WHERE visitedAt >= ?", arguments(start)) { it.text(0).orEmpty() }
            db.execute("DELETE FROM historyVisit WHERE visitedAt >= ?", arguments(start))
            for (page in pages) HistoryPlace.rebuild(db, page)
        }

        /** Leaves the visits, picks and trackers after [end], and pages that know no others. A pick that stays counts as the first. */
        private fun clearUntil(db: Database, end: Instant) {
            clearDated(db, "historyVisit", "visitedAt", end)
            clearDated(db, "historyPlace", "lastVisitedAt", end)
            clearDated(db, "inputHistory", "lastUsedAt", end)
            clearDated(db, "trackerBlock", "lastBlockedAt", end)
            db.execute("UPDATE inputHistory SET useCount = 1")
            val left = db.fetchAll("SELECT url FROM historyPlace UNION SELECT url FROM historyVisit") { it.text(0).orEmpty() }
            for (page in left) HistoryPlace.rebuild(db, page)
            // No word of what went may stay in them.
            if (left.isEmpty()) emptyIndexes(db)
            else for (index in listOf("historyRanked", "historyLead")) db.execute("INSERT INTO $index($index) VALUES('rebuild')")
            DatabaseMaintenance.noteDue(db)
        }

        /**
         * For a history without pages: each page that went left a mark in the indexes, and the words stay in them until those are merged. This takes
         * out all of it at once, and compaction can give the room back.
         */
        fun emptyIndexes(db: Database) {
            for (index in listOf("historyRanked", "historyLead")) db.execute("INSERT INTO $index($index) VALUES('delete-all')")
        }
    }
}

/** History was deleted while an import ran. */
internal class HistoryImportStopped : Exception()
