package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.AddressBarSuggestions
import com.plainbrowser.core.browsercore.FavoriteQuery
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HistoryQuery
import com.plainbrowser.core.browsercore.PageCandidate
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseType
import com.plainbrowser.core.sqlite.RecordTable
import com.plainbrowser.core.sqlite.Row
import com.plainbrowser.core.sqlite.RowIDRecords
import com.plainbrowser.core.sqlite.StatementArguments
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.decode
import com.plainbrowser.core.sqlite.doubleOrNull
import com.plainbrowser.core.sqlite.observe
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged

/** A page pinned above the keyboard (iOS: Storage/Favorites.swift). */
data class Favorite(
    val url: String,
    val title: String?,
    /** 0 is first. Every write keeps them without a gap. */
    val position: Int,
    val id: Long? = null,
) {
    override fun toString() = "Favorite"

    internal companion object : RowIDRecords<Favorite>(
        RecordTable("favorite", listOf("id", "url", "title", "position"), listOf("id"), listOf("url", "title", "position")),
    ) {
        override fun decode(row: Row) =
            Favorite(row.decode(DatabaseType.text, 1), row.text(2), row.decode(DatabaseType.int, 3), row.decode(DatabaseType.long, 0))

        override fun encode(record: Favorite) = record.run { listOf(id, url, title, position) }
        override fun withRowID(record: Favorite, rowID: Long) = record.copy(id = rowID)

        fun inOrder(db: Database) = fetchAll(db, """SELECT ${table.projection} FROM "favorite" ORDER BY "position"""")
        fun of(db: Database, url: String) = fetchOne(db, """SELECT ${table.projection} FROM "favorite" WHERE "url" = ?""", arguments(url))
    }
}

/** In the person's order. */
suspend fun AppDatabase.favorites(): List<Favorite> = writer.read(Favorite::inOrder)

/**
 * The favorites now, and again after each change, whoever made it. Never the same list twice. A change may be skipped when the next one is there
 * already.
 */
fun AppDatabase.favoritesChanges(): Flow<List<Favorite>> = writer.observe(setOf("favorite"), Favorite::inOrder).distinctUntilChanged()

/** Null when the page is no favorite. */
suspend fun AppDatabase.favorite(url: String): Favorite? = writer.read { Favorite.of(it, url) }

/** At the end. A page that is one already stays as it is, and is returned. */
@IgnorableReturnValue
suspend fun AppDatabase.addFavorite(url: String, title: String?): Favorite = writer.write { db ->
    Favorite.of(db, url)
        ?: Favorite.insert(db, Favorite(url, title, db.fetchOne("SELECT COALESCE(MAX(position) + 1, 0) FROM favorite") { it.long(0).toInt() } ?: 0))
}

suspend fun AppDatabase.renameFavorite(id: Long, title: String) =
    writer.write { it.execute("UPDATE favorite SET title = ? WHERE id = ?", arguments(title, id)) }

suspend fun AppDatabase.removeFavorite(id: Long) = writer.write { db ->
    Favorite.deleteByKey(db, id)
    renumber(db, favoriteIDs(db))
}

suspend fun AppDatabase.removeFavorite(url: String) = writer.write { db ->
    db.execute("DELETE FROM favorite WHERE url = ?", arguments(url))
    renumber(db, favoriteIDs(db))
}

/** To behind the first of [after] that is still there, or to the top: another app may have changed the list since the person saw it. */
suspend fun AppDatabase.moveFavorite(id: Long, after: List<Long>) = writer.write { db ->
    val others = favoriteIDs(db).toMutableList()
    if (others.remove(id)) {
        others.add(after.firstNotNullOfOrNull { before -> others.indexOf(before).takeIf { it >= 0 } }?.plus(1) ?: 0, id)
        renumber(db, others)
    }
}

private fun favoriteIDs(db: Database): List<Long> = db.fetchAll("SELECT id FROM favorite ORDER BY position") { it.long(0) }

/** Writes those rows whose place changed. */
private fun renumber(db: Database, ids: List<Long>) {
    val statement = db.cachedStatement("UPDATE favorite SET position = ?1 WHERE id = ?2 AND position <> ?1")
    for ((position, id) in ids.withIndex()) statement.execute(arguments(position, id))
}

/**
 * The favorites that a typed text finds (iOS: `AppDatabase.favoriteMatches`), at most [limit] pages and the top hit, in the order in which the
 * address bar ranks them: by the frecency that history knows, then in the person's own order.
 *
 * SQLite reads every favorite and leaves out most of those that cannot match. The exact test, which knows capitals and accents of all letters, is
 * [FavoriteQuery]'s. So a text that fits thousands of imported favorites stops at the limit.
 */
internal class FavoriteSearch(private val db: Database, query: HistoryQuery, private val limit: Int = FixedChoices.favoriteMatchLimit) {
    private class Condition(val sql: String, val values: List<String>, val isCached: Boolean = true)

    private class Found(var page: PageCandidate, val position: Long, val key: String)

    private val typed = FavoriteQuery(query)

    /** By their `addressKey`: the variants of one page are one, so they never push another favorite out. */
    private val kept = LinkedHashMap<String, Found>()

    fun matches(): List<PageCandidate> {
        if (typed.words.isEmpty()) return emptyList()
        val narrow = if (typed.addressOnly) firstLetter() else allWords()
        var lead: String? = null
        var isCut = false
        each(narrow) { found ->
            isCut = kept.size >= limit && found.key !in kept
            if (!isCut) {
                if (lead == null && typed.isLead(found.key)) lead = found.key
                keep(found)
            }
            !isCut
        }
        if (isCut) keepTopHit(narrow, lead)
        return kept.values.sortedWith(compareByDescending<Found> { it.page.frecency ?: Double.NEGATIVE_INFINITY }.thenBy(Found::position)).map { it.page }
    }

    /**
     * What the address bar would put on top is kept past the limit too: the best page whose address begins with the text, and that page's site. Reads
     * once more only for the one that is missing.
     */
    private fun keepTopHit(narrow: Condition?, found: String?) {
        val prefix = typed.prefix ?: return
        var lead = found
        if (lead == null) {
            val begins = if (isASCII(prefix)) begins(prefix) else null
            each(and(narrow, begins)) {
                val isLead = typed.isLead(it.key)
                if (isLead) keep(it).also { _ -> lead = it.key }
                !isLead
            }
        }
        val site = typed.site(lead ?: return) ?: return
        if (site in kept) return
        // In any spelling that the key makes that host of.
        each(Condition("f.url LIKE ? ESCAPE '\\'", listOf("%" + HistoryQuery.escaped(site) + "%"))) {
            val isSite = it.key == site
            if (isSite) keep(it)
            !isSite
        }
    }

    /** The first of a page's variants is the best. It only takes a title from a later one if it has none, as `AddressBarSuggestions.merge` does. */
    private fun keep(found: Found) {
        val known = kept.putIfAbsent(found.key, found) ?: return
        if (known.page.title.isNullOrEmpty()) known.page = known.page.copy(title = found.page.title)
    }

    /** The favorites that match, the best first, as long as [take] wants more. */
    private fun each(condition: Condition?, take: (Found) -> Boolean) {
        val sql = """
            |SELECT f.url, COALESCE(f.title, p.title), p.frecency, f.position
            |FROM favorite f LEFT JOIN historyPlace p ON p.url = f.url ${if (condition == null) "" else "WHERE " + condition.sql}
            |ORDER BY p.frecency IS NULL, p.frecency DESC, f.position
        """.trimMargin()
        val statement = if (condition?.isCached == false) db.makeStatement(sql) else db.cachedStatement(sql)
        try {
            statement.cursor(StatementArguments.of(condition?.values.orEmpty())).use { row ->
                while (row.next()) {
                    val url = row.text(0).orEmpty()
                    val title = row.text(1)
                    if (!typed.matches(url, title)) continue
                    val page = PageCandidate(url, title, row.doubleOrNull(2), isFavorite = true)
                    if (!take(Found(page, row.long(3), AddressBarSuggestions.addressKey(url)))) return
                }
            }
        } finally {
            if (condition?.isCached == false) statement.close()
        }
    }

    /** Null: SQLite cannot leave any out. It folds ASCII only, so a row with any other letter, or an escape in its address, goes on to the exact test. */
    private fun firstLetter(): Condition? = typed.words[0].takeIf(::isASCII)?.let(::begins)?.let {
        Condition("(${it.sql} OR f.url GLOB '*[^ -~]*' OR instr(f.url, '%') > 0)", it.values)
    }

    /** The same for whole words. Almost every favorite has a title of its own, and is then judged before SQLite looks for its page in history. */
    private fun allWords(): Condition? {
        val words = typed.words.filter(::isASCII)
        if (words.isEmpty()) return null
        fun fits(text: String) = "(${words.joinToString(" AND ") { "$text LIKE ? ESCAPE '\\'" }} OR $text GLOB '*[^ -~]*' OR instr(f.url, '%') > 0)"
        val patterns = words.map { "%" + HistoryQuery.escaped(it) + "%" }
        return Condition(
            "(f.title IS NULL OR ${fits("(f.url || ' ' || f.title)")}) AND (f.title IS NOT NULL OR ${fits("(f.url || ' ' || COALESCE(p.title, ''))")})",
            patterns + patterns, isCached = words.size <= FixedChoices.favoriteSearchCachedWordLimit,
        )
    }

    /** Addresses that begin with [text], right after the scheme or a name and its "@", or after a `www.` there. */
    private fun begins(text: String): Condition = listOf("%://", "%://www.", "%@", "%@www.").let { starts ->
        Condition("(${starts.joinToString(" OR ") { "f.url LIKE ? ESCAPE '\\'" }})", starts.map { it + HistoryQuery.escaped(text) + "%" })
    }

    private fun and(a: Condition?, b: Condition?): Condition? =
        if (a == null || b == null) a ?: b else Condition("${a.sql} AND ${b.sql}", a.values + b.values, a.isCached && b.isCached)

    private fun isASCII(text: String) = text.all { it < '\u0080' }
}
