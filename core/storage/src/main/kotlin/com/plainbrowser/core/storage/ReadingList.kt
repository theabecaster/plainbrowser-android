package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HistoryQuery
import com.plainbrowser.core.browsercore.OpenTabSearch
import com.plainbrowser.core.browsercore.PageCandidate
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseType
import com.plainbrowser.core.sqlite.RecordTable
import com.plainbrowser.core.sqlite.Row
import com.plainbrowser.core.sqlite.RowIDRecords
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.decode
import com.plainbrowser.core.sqlite.decodeOrNull
import com.plainbrowser.core.sqlite.doubleOrNull
import com.plainbrowser.core.sqlite.observe
import java.io.ByteArrayOutputStream
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A page to read later (iOS: Storage/ReadingList.swift). Its copy for the reader is stored apart ([savedCopy]), so no list reads it. */
data class ReadingListItem(
    val url: String,
    /** As it is searched for (`OpenTabSearch.searchableAddress`). */
    internal val address: String,
    val title: String? = null,
    /** The publication, if the article named one. */
    val siteName: String? = null,
    /** The article's first lines or its description. */
    val excerpt: String? = null,
    val addedAt: Instant,
    /** When it was opened from the list or marked read; null while it is unread. */
    val readAt: Instant? = null,
    /** The characters in the saved copy; null when only the address was saved. */
    val copyLength: Int? = null,
    val id: Long? = null,
) {
    override fun toString() = "ReadingListItem"

    val isRead: Boolean get() = readAt != null
    val hasCopy: Boolean get() = copyLength != null

    /** To read the saved copy, at least 1; null without one. */
    val readingMinutes: Int? get() = copyLength?.let { maxOf(1, (it.toDouble() / FixedChoices.readingCharactersPerMinute).roundToInt()) }

    internal companion object : RowIDRecords<ReadingListItem>(
        RecordTable(
            "readingListItem", listOf("id", "url", "address", "title", "siteName", "excerpt", "addedAt", "readAt", "copyLength"), listOf("id"),
            listOf("url", "address", "title", "siteName", "excerpt", "addedAt", "readAt", "copyLength"),
        ),
    ) {
        override fun decode(row: Row) = ReadingListItem(
            row.decode(DatabaseType.text, 1), row.decode(DatabaseType.text, 2), row.text(3), row.text(4), row.text(5),
            row.decode(DatabaseType.instant, 6), row.decodeOrNull(DatabaseType.instant, 7), row.decodeOrNull(DatabaseType.int, 8),
            row.decode(DatabaseType.long, 0),
        )

        override fun encode(record: ReadingListItem) =
            record.run { listOf(id, url, address, title, siteName, excerpt, addedAt, readAt, copyLength) }

        override fun withRowID(record: ReadingListItem, rowID: Long) = record.copy(id = rowID)

        fun of(db: Database, url: String) = fetchOne(db, """SELECT ${table.projection} FROM "readingListItem" WHERE "url" = ?""", arguments(url))
    }
}

/** What the page menu saves: the page, and its article when the reader found one. */
class SavedPage(
    val url: String,
    val title: String?,
    val siteName: String? = null,
    val excerpt: String? = null,
    /** The article, as the caller writes it. */
    val copy: ByteArray? = null,
    /** The characters of its text, for the reading time. */
    val copyLength: Int? = null,
)

/**
 * Saves [page], or saves it again: then it is unread and on top, and keeps what this time has no value for, the copy too. Writes one row, and one
 * more for the copy.
 *
 * Saves go one after another, in the order in which they were called: packing an article takes a while, and a later save must not be undone by an earlier one.
 */
@IgnorableReturnValue
suspend fun AppDatabase.saveForLater(page: SavedPage, date: Instant = Clock.System.now()): ReadingListItem = saves.withLock {
    val packed = page.copy?.let { withContext(Dispatchers.Default) { ArticlePacking.pack(it) } }
    writer.write { save(it, page, date, packed) }
}

/**
 * Saves a page that another app shared at [date] (docs/plan/04, "Save from another app"). A page that was added then or later is this very save, done once
 * more, or a newer one: it stays as it is, read or not.
 */
@IgnorableReturnValue
suspend fun AppDatabase.keepShared(url: String, title: String?, date: Instant): ReadingListItem = writer.write { db ->
    // Dates are kept in milliseconds.
    ReadingListItem.of(db, url)?.takeIf { it.addedAt > date - 1.milliseconds } ?: save(db, SavedPage(url, title), date, packed = null)
}

private fun save(db: Database, page: SavedPage, date: Instant, packed: ByteArray?): ReadingListItem {
    val known = ReadingListItem.of(db, page.url) ?: ReadingListItem(page.url, OpenTabSearch.searchableAddress(page.url), addedAt = date)
    val item = ReadingListItem.save(
        db,
        known.copy(
            title = page.title?.trim()?.ifEmpty { null } ?: known.title, siteName = page.siteName ?: known.siteName,
            excerpt = page.excerpt ?: known.excerpt, addedAt = date, readAt = null,
            copyLength = if (packed == null) known.copyLength else page.copyLength ?: 0,
        ),
    )
    if (packed != null) db.execute("INSERT OR REPLACE INTO readingListCopy (itemID, data) VALUES (?, ?)", arguments(item.id, packed))
    return item
}

/** Every commit so far survives a power cut, too. Fails as busy when a reader holds an old view for too long: try again later, and only this. */
suspend fun AppDatabase.makeDurable() = writer.makeDurable()

/** Null when the page is not saved. */
suspend fun AppDatabase.readingListItem(url: String): ReadingListItem? = writer.read { ReadingListItem.of(it, url) }

/** Whether a page is a favorite, and whether it is in the reading list. */
data class PageMarks(val isFavorite: Boolean, val isSaved: Boolean)

/** Both in one read: the page menu asks as it opens. */
suspend fun AppDatabase.marks(url: String): PageMarks = writer.read { db ->
    fun has(table: String) = db.fetchOne("SELECT EXISTS (SELECT 1 FROM $table WHERE url = ?)", arguments(url)) { it.long(0) } == 1L
    PageMarks(has("favorite"), has("readingListItem"))
}

/**
 * Unread pages first, the last saved on top; then those that were read, the last read on top. With a [text], those whose title or address has a word
 * beginning with each typed one.
 */
suspend fun AppDatabase.readingList(text: String = "", limit: Int = FixedChoices.readingListLimit): List<ReadingListItem> {
    if (limit <= 0) return emptyList()
    val order = IN_ORDER
    val columns = ReadingListItem.table.projection("r")
    if (text.isBlank()) return writer.read { newestSaved(it, limit) }
    val pattern = HistoryQuery(text).pattern ?: return emptyList()
    return writer.read { db ->
        ReadingListItem.fetchAll(
            db, "SELECT $columns FROM readingListSearch s JOIN readingListItem r ON r.id = s.rowid WHERE readingListSearch MATCH ? $order",
            arguments(pattern, limit),
        )
    }
}

private const val IN_ORDER = "ORDER BY r.readAt IS NOT NULL, r.readAt DESC, r.addedAt DESC LIMIT ?"

/** As [readingList] without a text. */
internal fun newestSaved(db: Database, limit: Int) =
    ReadingListItem.fetchAll(db, "SELECT ${ReadingListItem.table.projection("r")} FROM readingListItem r $IN_ORDER", arguments(limit))

/** Once at the start, then after each change of the list, whoever made it. */
fun AppDatabase.readingListChanges(): Flow<Unit> = writer.observe(setOf("readingListItem")) {}

suspend fun AppDatabase.hasUnreadReadingList(): Boolean =
    writer.read { db -> db.fetchOne("SELECT EXISTS (SELECT 1 FROM readingListItem WHERE readAt IS NULL)") { it.long(0) } == 1L }

/** Read at [date], or unread with null. */
suspend fun AppDatabase.setReadingListItemRead(id: Long, date: Instant?) =
    writer.write { it.execute("UPDATE readingListItem SET readAt = ? WHERE id = ?", arguments(date, id)) }

/** The page was opened. If it is saved and unread it is read now; the first time counts. */
suspend fun AppDatabase.markReadingListRead(url: String, date: Instant = Clock.System.now()) =
    writer.write { it.execute("UPDATE readingListItem SET readAt = ? WHERE url = ? AND readAt IS NULL", arguments(date, url)) }

/** With its copy. */
suspend fun AppDatabase.removeReadingListItem(id: Long) = writer.write { it.execute("DELETE FROM readingListItem WHERE id = ?", arguments(id)) }

/** With its copy. */
suspend fun AppDatabase.removeFromReadingList(url: String) = writer.write { it.execute("DELETE FROM readingListItem WHERE url = ?", arguments(url)) }

/** The article saved with a page, as the caller wrote it; null when it has none. */
suspend fun AppDatabase.savedCopy(url: String): ByteArray? {
    val packed = writer.read { db ->
        db.fetchOne("SELECT c.data FROM readingListCopy c JOIN readingListItem r ON r.id = c.itemID WHERE r.url = ?", arguments(url)) { it.blob(0) }
    } ?: return null
    return withContext(Dispatchers.Default) { ArticlePacking.unpack(packed) }
}

/**
 * How a saved article lies in the database: one byte that names the packing, then the packed bytes. The iPhone packs with LZFSE, which Android does not
 * have. Copies never leave the phone but in its backup, so the two need not agree.
 */
internal object ArticlePacking {
    private const val DEFLATE: Byte = 1

    fun pack(article: ByteArray): ByteArray = ByteArrayOutputStream(article.size / 3 + 16).also { out ->
        out.write(DEFLATE.toInt())
        DeflaterOutputStream(out).use { it.write(article) }
    }.toByteArray()

    /** Fails when the bytes are damaged, or packed in a way that this version does not know. */
    fun unpack(packed: ByteArray): ByteArray {
        if (packed.firstOrNull() != DEFLATE) throw java.util.zip.ZipException("a saved article is packed in an unknown way")
        return InflaterInputStream(packed.inputStream(1, packed.size - 1)).use { it.readBytes() }
    }
}

/** Saved pages for the address bar: the unread ones first, and marked, so that they rank right after favorites. */
internal fun readingListMatches(db: Database, query: HistoryQuery, limit: Int): List<PageCandidate> {
    val pattern = query.pattern ?: return emptyList()
    val statement = db.cachedStatement(
        """
        |SELECT r.url, r.title, r.readAt IS NULL AS unread, p.frecency
        |FROM readingListSearch s JOIN readingListItem r ON r.id = s.rowid LEFT JOIN historyPlace p ON p.url = r.url
        |WHERE readingListSearch MATCH ? ORDER BY unread DESC, r.addedAt DESC LIMIT ?
        """.trimMargin(),
    )
    return statement.fetchAll(arguments(pattern, maxOf(limit, 0))) {
        PageCandidate(it.text(0).orEmpty(), it.text(1), it.doubleOrNull(3), isFavorite = false, isSaved = it.long(2) == 1L)
    }
}
