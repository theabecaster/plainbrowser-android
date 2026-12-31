package com.plainbrowser.engine.browserimport

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.ImportRules
import com.plainbrowser.core.sqlite.ColumnType
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.Row
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.isPlainTable
import com.plainbrowser.core.sqlite.readStrangersFile
import com.plainbrowser.core.storage.ImportedFavorite
import com.plainbrowser.core.storage.ImportedPage
import java.io.File
import kotlin.time.Duration
import kotlin.time.Instant

// Firefox's own files (docs/plan/04, D10). Not on the iPhone. The favorites are the toolbar, then the menu, other and mobile bookmarks, each with its
// folders laid flat. A title there is plain text, so nothing in it is taken for a tag.

/** The backup of the bookmarks (`bookmarks-*.json`, and what is in a `.jsonlz4`). */
internal class FirefoxBackup(private val json: JsonFile, private val kept: Kept, private val limit: Int = FixedChoices.importMaxRecords) {
    private val favorites = ArrayList<ImportedFavorite>()

    /** Null when the file is no such backup. */
    fun favorites(): List<ImportedFavorite>? {
        if (kind(json.root) != FOLDER) return null
        val roots = HashMap<String, Int>()
        eachChild(json.root) { folder ->
            val name = json.member(folder, "root")?.let { json.text(it, JsonFile.LONGEST_NAME) }
            // A made file can have millions of others.
            if (name != null && name in rootNames) roots.putIfAbsent(name, folder)
        }
        for (name in rootNames) roots[name]?.let(::collect)
        return favorites
    }

    /** No deeper than [JsonFile.DEEPEST]. */
    private fun collect(folder: Int) {
        eachChild(folder) { child ->
            if (favorites.size >= limit) return
            when (kind(child)) {
                FOLDER -> collect(child)
                BOOKMARK -> {
                    val url = json.member(child, "uri")?.let { json.text(it, LONGEST) }?.let(ImportRules::page)
                    if (url != null) {
                        val title = json.member(child, "title")?.let { json.title(it, hasTags = false) }
                        kept.add(url, title)
                        favorites += ImportedFavorite(url, title)
                    }
                }
            }
        }
    }

    private inline fun eachChild(folder: Int, use: (Int) -> Unit) {
        json.member(folder, "children")?.let { list -> json.eachElement(list, use) }
    }

    private fun kind(at: Int): String? = json.member(at, "type")?.let { json.text(it, JsonFile.LONGEST_NAME) }

    private companion object {
        const val FOLDER = "text/x-moz-place-container"
        const val BOOKMARK = "text/x-moz-place"
        const val LONGEST = 64 * 1024

        /** The order in which their bookmarks become favorites. */
        val rootNames = listOf("toolbarFolder", "bookmarksMenuFolder", "unfiledBookmarksFolder", "mobileFolder")
    }
}

/**
 * `places.sqlite`, with the bookmarks and the history. What Firefox still had in the log beside it is not in the file, and nobody can tell from the file
 * whether there was something: the screen says that Firefox has to be closed first.
 *
 * It asks for whole tables without an order, so that SQLite has nothing to sort in memory, and counts every row.
 */
internal class FirefoxPlaces(private val now: Instant, private val kept: Kept, private val time: Duration, private val limit: Int = FixedChoices.importMaxRecords) {
    private class Bookmark(val id: Long, val parent: Long, val position: Long, val place: Long?, val title: String?)

    class Found(val favorites: List<ImportedFavorite>, val pages: List<ImportedPage>)

    private class Page(val url: String, val title: String?)

    /** Null for another program's database. */
    suspend fun read(file: File): Found? = try {
        readStrangersFile(file, time) { db ->
            if (!tables.all { db.isPlainTable(it, key = "id") }) return@readStrangersFile null
            val favorites = favorites(db)
            Found(favorites, history(db))
        }
    } catch (_: DatabaseException) {
        // Damaged, or without a column that Firefox's has.
        refuse()
    }

    private fun favorites(db: Database): List<ImportedFavorite> {
        val before = kept.now()
        val children = HashMap<Long, ArrayList<Bookmark>>()
        val roots = HashMap<String, Long>()
        eachRow(db, "SELECT id, type, fk, parent, position, substr(title, 1, $LONGEST_TITLE), guid FROM moz_bookmarks") { row ->
            val isFolder = row.long(1) == FOLDER
            if (isFolder) row.text(6)?.let { if (it in rootNames) roots.putIfAbsent(it, row.long(0)) }
            if (isFolder || row.long(1) == BOOKMARK) {
                val title = if (isFolder) null else ImportRules.plainTitle(row.text(5))
                kept.add(title)
                // The list it may be alone in.
                kept.add()
                children.getOrPut(row.long(3)) { ArrayList(1) } +=
                    Bookmark(row.long(0), row.long(3), row.long(4), if (isFolder) null else row.long(2), title)
            }
        }
        val favorites = ArrayList<ImportedFavorite>()
        val find = pages(db, "")
        // A made file can put a folder into itself. Each is opened once.
        val opened = HashSet<Long>()
        for (root in rootNames) {
            val open = ArrayDeque(listOf((roots[root] ?: continue).let { Bookmark(it, 0, 0, null, null) }))
            while (open.isNotEmpty()) {
                val next = open.removeLast()
                if (next.place == null) {
                    if (opened.add(next.id)) open += children[next.id].orEmpty().sortedByDescending { it.position }
                    continue
                }
                val url = find(next.place)?.url ?: continue
                kept.add(url)
                favorites += ImportedFavorite(url, next.title)
            }
        }
        kept.back(before)
        for (favorite in favorites) kept.add(favorite.url, favorite.title)
        return favorites
    }

    /** Each visit of the time that Plain keeps, but none to a page that Firefox hides, such as one that only led on to another. */
    private fun history(db: Database): List<ImportedPage> {
        val visits = SingleVisits(kept)
        val find = pages(db, "AND hidden = 0")
        // Its texts are those of the visits, or a made file could fill the memory with a million copies.
        val known = HashMap<Long, Page?>()
        val oldest = now - FixedChoices.historyMaxAge
        // The last written first: if there are more than the limit, the oldest stay out.
        eachRow(db, "SELECT place_id, visit_date FROM moz_historyvisits ORDER BY rowid DESC") { row ->
            val date = if (row.type(1) == ColumnType.INTEGER) ImportRules.microseconds(row.long(1).toDouble(), now) else null
            if (date != null && date >= oldest) {
                val id = row.long(0)
                if (id in known) {
                    known[id]?.let { val _ = visits.add(it.url, it.title, date) }
                } else {
                    kept.add()
                    known[id] = find(id)?.let { page -> visits.add(page.url, page.title, date) }?.let { Page(it.url, it.title) }
                }
            }
        }
        return visits.newest()
    }

    /** Finds a page by its number if it is a [kind] of page; null for one that is no page on the web. */
    private fun pages(db: Database, kind: String): (Long) -> Page? {
        val find = db.makeStatement("SELECT url, substr(title, 1, $LONGEST_TITLE) FROM moz_places WHERE id = ? $kind")
        return { id ->
            find.fetchOne(arguments(id)) { row -> row.text(0)?.let(ImportRules::page)?.let { Page(it, ImportRules.plainTitle(row.text(1))) } }
        }
    }

    /** Stops at the limit: a file can give more rows than it has bytes. */
    private inline fun eachRow(db: Database, sql: String, use: (Row) -> Unit) {
        db.makeStatement(sql).use { statement ->
            statement.cursor().use { row ->
                var left = limit
                while (left-- > 0 && row.next()) use(row)
            }
        }
    }

    companion object {
        val magic = "SQLite format 3\u0000".toByteArray()
        private val tables = listOf("moz_places", "moz_bookmarks", "moz_historyvisits")
        private const val BOOKMARK = 1L
        private const val FOLDER = 2L
        private const val LONGEST_TITLE = 16 * 1024

        /** The four folders at the top, in the order in which their bookmarks become favorites. */
        private val rootNames = listOf("toolbar_____", "menu________", "unfiled_____", "mobile______")
    }
}
