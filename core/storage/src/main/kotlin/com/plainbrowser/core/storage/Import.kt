package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.ImportRules
import com.plainbrowser.core.browsercore.OpenTabSearch
import com.plainbrowser.core.browsercore.VisitKind
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseType
import com.plainbrowser.core.sqlite.Statement
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.decode
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

// Importing from another browser: the writes (iOS: Storage/Import.swift). :engine:import reads the files into these plain values; the writes
// merge them into a profile's database and never double what is there.

/** A bookmark to add to the favorites. */
data class ImportedFavorite(val url: String, val title: String?) {
    override fun toString() = "ImportedFavorite"
}

/** A page to add to the reading list. */
data class ImportedReadingItem(
    val url: String,
    val title: String?,
    val addedAt: Instant,
    /** When it was opened in the other browser; null keeps it unread. */
    val readAt: Instant? = null,
) {
    override fun toString() = "ImportedReadingItem"
}

/** A page from another browser's history. */
data class ImportedPage(
    val url: String,
    val title: String?,
    /** The visit's date; for a page with a [count], its latest visit. */
    val date: Instant,
    /**
     * How many visits the other browser counted (Safari's export): the page becomes one row that stands for them. Null for one real visit (Chrome and
     * Firefox list each visit).
     */
    val count: Long? = null,
) {
    override fun toString() = "ImportedPage"
}

/** What an import in batches wrote, and why it stopped early if it did. Batches that are written stay, so a stopped import still reports them. */
data class ImportWrite(val added: Int = 0, val stop: Stop? = null) {
    enum class Stop {
        /** The person stopped it, between two batches. */
        CANCELLED,

        /** History was deleted since the import began. */
        HISTORY_CLEARED,
    }
}

data class ImportedFavorites(
    val added: Int,
    /** New ones that the limit left out. */
    val overLimit: Int,
)

/** Stands for the moment in which an import begins. Give it to [importHistory], so that a delete at any point after it stops the import's history. */
fun AppDatabase.importGeneration(): Int = history.generation

/** Adds those that are no favorite yet, behind the others and in their order, at most [limit]. One transaction: favorites are a short list. */
suspend fun AppDatabase.importFavorites(favorites: List<ImportedFavorite>, limit: Int = FixedChoices.importMaxFavorites): ImportedFavorites {
    if (favorites.isEmpty()) return ImportedFavorites(0, 0)
    return writer.write { db ->
        val known = db.fetchAll("SELECT url FROM favorite") { ImportRules.favoriteKey(it.text(0).orEmpty()) }.toHashSet()
        val first = db.fetchOne("SELECT COALESCE(MAX(position) + 1, 0) FROM favorite") { it.long(0).toInt() } ?: 0
        var added = 0
        var overLimit = 0
        for (favorite in favorites) {
            if (!known.add(ImportRules.favoriteKey(favorite.url))) continue
            if (added < limit) {
                val _ = Favorite.insert(db, Favorite(favorite.url, favorite.title, first + added))
                added++
            } else {
                overLimit++
            }
        }
        ImportedFavorites(added, overLimit)
    }
}

/** Adds those that are not in the reading list yet. A page that is there keeps its state and its copy. [isStopped] is asked before each batch. */
suspend fun AppDatabase.importReadingList(items: List<ImportedReadingItem>, isStopped: () -> Boolean = { false }): ImportWrite {
    var added = 0
    for (batch in batches(items)) {
        if (isStopped()) return ImportWrite(added, ImportWrite.Stop.CANCELLED)
        added += whole {
            writer.write { db ->
                batch.count { item ->
                    val isNew = db.cachedStatement("SELECT 1 FROM readingListItem WHERE url = ?").fetchOne(arguments(item.url)) { true } == null
                    if (isNew) {
                        val _ = ReadingListItem.insert(
                            db,
                            ReadingListItem(item.url, OpenTabSearch.searchableAddress(item.url), item.title, addedAt = item.addedAt, readAt = item.readAt),
                        )
                    }
                    isNew
                }
            }
        }
    }
    return ImportWrite(added)
}

/**
 * Merges [pages] into history, `importBatchSize` at a time, each batch a short transaction in the line of the one writer of history. So page visits
 * and the address bar never wait long. Says how many pages were added or updated.
 *
 * Never doubles. A page with a count has one imported row, which only a newer one replaces (a later export). A single visit to the address and at the
 * moment of a stored one is skipped. Visits that Plain recorded itself are not touched. A delete of history since [generation] ends it: what it wrote
 * before is deleted with the rest, and nothing comes after. [isStopped] is asked before each batch, and [progress] hears after each how many pages
 * are done.
 */
suspend fun AppDatabase.importHistory(
    pages: List<ImportedPage>, generation: Int = importGeneration(), isStopped: () -> Boolean = { false }, progress: (Int) -> Unit = {},
): ImportWrite {
    var added = 0
    var done = 0
    for (batch in batches(pages)) {
        if (isStopped()) return ImportWrite(added, ImportWrite.Stop.CANCELLED)
        try {
            added += whole { history.importBatch(generation) { db -> writeImported(db, batch) } }
        } catch (_: HistoryImportStopped) {
            return ImportWrite(added, ImportWrite.Stop.HISTORY_CLEARED)
        }
        done += batch.size
        progress(done)
    }
    return ImportWrite(added)
}

private fun <T> batches(items: List<T>): Sequence<List<T>> =
    (items.indices step FixedChoices.importBatchSize).asSequence().map { items.subList(it, minOf(items.size, it + FixedChoices.importBatchSize)) }

/** A batch that has begun ends, and is counted. The caller's cancel comes between two of them. */
private suspend fun <T> whole(write: suspend () -> T): T {
    currentCoroutineContext().ensureActive()
    return withContext(NonCancellable) { write() }
}

private class ImportedVisit(val id: Long, val visitedAt: Instant)

private fun writeImported(db: Database, pages: List<ImportedPage>): Int {
    val findImported = db.cachedStatement("SELECT id, visitedAt FROM historyVisit WHERE url = ? AND count IS NOT NULL LIMIT 1")
    val findVisit = db.cachedStatement("SELECT 1 FROM historyVisit WHERE url = ? AND visitedAt BETWEEN ? AND ? LIMIT 1")
    val insert = db.cachedStatement("INSERT INTO historyVisit (url, title, visitedAt, kind, count) VALUES (?, ?, ?, ?, ?)")
    val update = db.cachedStatement("UPDATE historyVisit SET title = ?, visitedAt = ?, count = ? WHERE id = ?")
    var changed = 0
    val touched = LinkedHashSet<String>()
    for (page in pages) {
        val count = page.count?.coerceIn(1, FixedChoices.importMaxVisitCount)
        if (count != null) {
            val known = importedVisit(findImported, page.url)
            if (known == null) {
                insert.execute(arguments(page.url, page.title, page.date, VisitKind.Link.ordinal, count))
            } else {
                // The same export again, or an older one: nothing to change.
                if (page.date - known.visitedAt <= sameMoment) continue
                update.execute(arguments(page.title, page.date, count, known.id))
            }
        } else {
            val isKnown = findVisit.fetchOne(arguments(page.url, page.date - sameMoment, page.date + sameMoment)) { true } != null
            if (isKnown) continue
            insert.execute(arguments(page.url, page.title, page.date, VisitKind.Link.ordinal, null))
        }
        touched += page.url
        changed++
    }
    // Once for each page, however many of its visits the batch held.
    for (url in touched) HistoryPlace.rebuild(db, url)
    return changed
}

private fun importedVisit(find: Statement, url: String): ImportedVisit? =
    find.fetchOne(arguments(url)) { ImportedVisit(it.decode(DatabaseType.long, 0), it.decode(DatabaseType.instant, 1)) }

/** Dates are kept in milliseconds: two this close are one (iOS: `visitDateTolerance`). */
private val sameMoment = 2.milliseconds

data class KeptCounts(val favorites: Long, val historyPages: Long, val readingList: Long)

/** How much the database holds, for the start screen's offer to import. */
suspend fun AppDatabase.keptCounts(): KeptCounts = writer.read { db ->
    fun count(table: String) = db.fetchOne("SELECT count(*) FROM $table") { it.long(0) } ?: 0
    KeptCounts(count("favorite"), count("historyPlace"), count("readingListItem"))
}
