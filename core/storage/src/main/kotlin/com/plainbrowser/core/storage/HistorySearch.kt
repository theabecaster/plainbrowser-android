package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.AddressBarSuggestions
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.FrecencyOrder
import com.plainbrowser.core.browsercore.HistoryQuery
import com.plainbrowser.core.browsercore.PageCandidate
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.Row
import com.plainbrowser.core.sqlite.Statement
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.doubleOrNull

// The address bar's search through history (iOS: Storage/History.swift). It runs at every letter typed, and reads about as many rows for a
// history of 100,000 pages as for one of 1,000 (docs/research/sp3-sqlite-2026-12-27.md). Stored values are read as SQLite converts them, so a
// damaged one spoils its own row and never the search.

/** What the address bar suggests for a text, for `AddressBarSuggestions.merge`. */
data class AddressBarCandidates(
    val history: List<PageCandidate>,
    val favorites: List<PageCandidate>,
    /** From the reading list. */
    val saved: List<PageCandidate>,
)

/** All of it is read from one state of the database. */
suspend fun AppDatabase.addressBarCandidates(text: String, historyLimit: Int = FixedChoices.maxPageSuggestions): AddressBarCandidates {
    val query = HistoryQuery(text)
    return writer.read { db ->
        AddressBarCandidates(HistorySearch.candidates(db, query, historyLimit), FavoriteSearch(db, query).matches(), readingListMatches(db, query, historyLimit))
    }
}

/**
 * Brings the index of first words into the system's memory, opens a reader and searches once. A file that nobody read for hours makes the first letter
 * wait for the phone's storage else (docs/research/sp3-sqlite-2026-12-27.md). A letter typed before it ends takes another reader.
 */
suspend fun AppDatabase.readAddressSearchAhead() {
    val _ = writer.read(HistorySearch::readLeads)
    val _ = writer.read { HistorySearch.matches(it, HistoryQuery(HistorySearch.AHEAD_TEXT), FixedChoices.maxPageSuggestions) }
}

/**
 * Pages whose title or address has a word beginning with each typed one. Those whose address begins with the text come first, then the others, each
 * by frecency.
 */
suspend fun AppDatabase.searchHistory(text: String, limit: Int = FixedChoices.maxPageSuggestions): List<PageCandidate> {
    val query = HistoryQuery(text)
    return writer.read { HistorySearch.matches(it, query, limit) }
}

internal object HistorySearch {
    /** Twice the pages wanted almost always holds enough of them once the variants of one page are one. */
    private const val FIRST_FETCH = 2

    /** When it does not, the window grows so much that one or two more tries do. */
    private const val FETCH_GROWTH = 4

    /** The last byte brings in all of a block. `length` would leave a part of some unread: FTS5 makes a few a byte or two too long for one page of the file. */
    const val LEADS_SQL = "SELECT count(substr(block, -1)) FROM historyLead_data"

    /** Two letters, for one leaves the index of all words alone. Hardly a word begins with them, so the search reads next to nothing but what each one needs. */
    const val AHEAD_TEXT = "zq"

    /** How many blocks of the index were read. */
    fun readLeads(db: Database): Long = db.cachedStatement(LEADS_SQL).fetchOne(arguments()) { it.long(0) } ?: 0

    /** [matches], the site itself, and the pages picked before after text like this. */
    fun candidates(db: Database, query: HistoryQuery, limit: Int): List<PageCandidate> {
        val pages = LinkedHashMap<String, PageCandidate>()
        for (page in matches(db, query, limit)) pages[AddressBarSuggestions.addressKey(page.url)] = page
        // So that it can be the top hit even when deeper pages of it rank higher.
        siteMatch(db, query)?.let { val _ = pages.putIfAbsent(AddressBarSuggestions.addressKey(it.url), it) }
        for (picked in InputHistory.matches(db, query.inputKey)) {
            val key = AddressBarSuggestions.addressKey(picked.url)
            val known = pages[key]
            pages[key] = known?.copy(adaptiveUse = maxOf(known.adaptiveUse ?: 0.0, picked.adaptiveUse ?: 0.0)) ?: picked
        }
        return pages.values.toList()
    }

    /**
     * The best page without a path (`github.com`) whose address begins with the text, as long as that can still be a host. Reads the range of such
     * pages in an index that holds no others.
     */
    fun siteMatch(db: Database, query: HistoryQuery): PageCandidate? {
        val prefix = query.addressPrefix?.lowercase()?.takeUnless { '/' in it || '?' in it } ?: return null
        // The `instr` terms are the index's own, or SQLite could not use it.
        val statement = db.cachedStatement(
            """
            |SELECT url, title, frecency FROM historyPlace INDEXED BY historyPlace_sites
            |WHERE address >= ? AND address < ? AND instr(address, '/') = 0 AND instr(address, '?') = 0
            |ORDER BY frecency DESC LIMIT 1
            """.trimMargin(),
        )
        return statement.fetchOne(arguments(prefix, prefix + LAST_CODE_POINT)) {
            PageCandidate(it.text(0).orEmpty(), it.text(1), it.doubleOrNull(2), isFavorite = false)
        }
    }

    /** The variants of one page (http and https, with and without `www.`, a slash at the end, fragments) are one, as in `AddressBarSuggestions`. */
    fun matches(db: Database, query: HistoryQuery, limit: Int): List<PageCandidate> {
        val pattern = query.pattern
        if (limit <= 0 || pattern == null) return emptyList()
        var fetch = FIRST_FETCH * limit
        while (true) {
            val rows = rankedRows(db, query, pattern, fetch)
            val pages = rows.distinctBy { AddressBarSuggestions.addressKey(it.url) }
            if (pages.size >= limit || rows.size < fetch) {
                return pages.take(limit).map { PageCandidate(it.url, it.title, it.frecency, isFavorite = false) }
            }
            fetch *= FETCH_GROWTH
        }
    }

    /** What the search reads of a page, by place: url, title, frecency, searchOrder. */
    class MatchRow(row: Row) {
        val url = row.text(0).orEmpty()
        val title = row.text(1)
        val frecency = row.double(2)
        val order = row.long(3)
    }

    /**
     * The best [fetch] rows, in two walks down an index that is ordered by frecency: pages whose address begins with the text, then the others. Each
     * walk stops at its limit, and the second runs only when the first came up short. For one word of up to four letters (eight in a host's
     * first word) FTS5 reads its list of pages as it goes, so this reads about [fetch] of them.
     *
     * It reads whole lists for a longer word, for two words that few pages share, and in the way out of [addressRows].
     */
    fun rankedRows(db: Database, query: HistoryQuery, pattern: String, fetch: Int): List<MatchRow> {
        val prefix = query.addressPrefix
        val like = query.addressLike
        val lead = query.leadPattern
        val rows = if (prefix == null || like == null || lead == null) emptyList() else addressRows(db, prefix, lead, like, fetch)
        if (rows.size >= fetch) return rows
        // One letter asks for addresses only, and the leads hold those.
        val leadsOnly = query.matchesAddressesOnly
        return rows + otherRows(db, if (leadsOnly) "historyLead" else "historyRanked", if (leadsOnly) lead ?: pattern else pattern, like, fetch - rows.size)
    }

    /** `searchOrder` finds the page of an entry. CROSS JOIN keeps the index outside, so its order is the result's and nothing is sorted. */
    private const val PLACE = "CROSS JOIN historyPlace p ON p.searchOrder = s.rowid"
    const val ADDRESS_SQL = "SELECT p.url, p.title, p.frecency, p.searchOrder, (p.address LIKE ? ESCAPE '\\') AS starts " +
        "FROM historyLead s $PLACE WHERE historyLead MATCH ? ORDER BY s.rowid LIMIT ?"
    const val RANGE_SQL = "SELECT url, title, frecency, searchOrder FROM historyPlace INDEXED BY historyPlace_on_address " +
        "WHERE address >= ? COLLATE NOCASE AND address < ? COLLATE NOCASE AND address LIKE ? ESCAPE '\\' ORDER BY frecency DESC LIMIT ?"

    /** `LIKE NULL` is NULL: for a text that cannot begin an address every match is one of the others. */
    private const val IS_OTHER = "(p.address LIKE ? ESCAPE '\\') IS NOT 1"

    fun otherSQL(table: String) = "SELECT p.url, p.title, p.frecency, p.searchOrder FROM $table s $PLACE " +
        "WHERE $table MATCH ? AND $IS_OTHER ORDER BY s.rowid LIMIT ?"

    private fun tailSQL(table: String, condition: String) = "SELECT p.url, p.title, p.frecency, p.searchOrder " +
        "FROM (SELECT rowid FROM $table WHERE $table MATCH ? AND rowid BETWEEN ? AND ? ORDER BY rowid LIMIT ?) s $PLACE WHERE $condition"

    /**
     * The best [limit] pages whose address begins with [prefix]. The walk reads at most `addressWalkScan` times as many leads: a lead stands for every
     * page of a host's first word, so a text that goes on past it ("github.io"), or has a sign that the words do not keep ("github-"), may pass
     * over many. Where that many are not enough, the pages come from the index of addresses instead: all those that begin with the text, sorted.
     */
    fun addressRows(db: Database, prefix: String, pattern: String, like: String, limit: Int): List<MatchRow> {
        val scan = FixedChoices.addressWalkScan * limit
        val rows = ArrayList<MatchRow>(limit)
        var read = 0
        db.cachedStatement(ADDRESS_SQL).cursor(arguments(like, pattern, scan)).use { row ->
            while (rows.size < limit && row.next()) {
                read++
                if (row.long(4) == 1L) rows += MatchRow(row)
            }
        }
        if (rows.size == limit) return withTail(rows, limit) { tail(db, "historyLead", "p.address LIKE ? ESCAPE '\\'", pattern, like, it) }
        if (read < scan) return byFrecency(rows)
        val (low, high) = addressRange(prefix)
        return rows(db.cachedStatement(RANGE_SQL), low, high, like, limit)
    }

    private fun otherRows(db: Database, table: String, pattern: String, like: String?, limit: Int): List<MatchRow> =
        withTail(rows(db.cachedStatement(otherSQL(table)), pattern, like, limit), limit) { tail(db, table, IS_OTHER, pattern, like, it) }

    /**
     * [rows] by their exact frecency. The index knows it only in steps. So where the window is full, the rest of its last step is read too, which is
     * almost always nothing: a page a hair better that came into that step later would stay outside.
     */
    private inline fun withTail(rows: List<MatchRow>, limit: Int, tail: (LongRange) -> List<MatchRow>): List<MatchRow> {
        if (rows.size < limit) return byFrecency(rows)
        val last = rows.last().order
        val end = FrecencyOrder.last(last)
        return byFrecency(if (end > last) rows + tail(last + 1..end) else rows).take(limit)
    }

    /** The first `quantumTailScan` matches in [places], less those that fail [condition]: many pages of one step that fail it cost no more. */
    private fun tail(db: Database, table: String, condition: String, pattern: String, like: String?, places: LongRange): List<MatchRow> =
        rows(db.cachedStatement(tailSQL(table, condition)), pattern, places.first, places.last, FixedChoices.quantumTailScan, like)

    private fun rows(statement: Statement, vararg values: Any?): List<MatchRow> = statement.fetchAll(arguments(*values), ::MatchRow)

    private fun byFrecency(rows: List<MatchRow>) = rows.sortedWith(compareByDescending(MatchRow::frecency).thenBy(MatchRow::order))

    /**
     * Between which two texts all those lie that begin with [prefix], in the order `NOCASE`: the prefix with ASCII's capitals made small, and the same
     * with its last character one higher.
     */
    fun addressRange(prefix: String): Pair<String, String> {
        val low = String(CharArray(prefix.length) { prefix[it].let { c -> if (c in 'A'..'Z') c + 0x20 else c } })
        val points = low.codePoints().toArray()
        for (at in points.indices.reversed()) {
            val next = when (val point = points[at] + 1) {
                // No character is there.
                0xD800 -> 0xE000
                // A capital counts as its small letter: the next sign after "@" that is none is "[".
                'A'.code -> '['.code
                else -> point
            }
            if (next <= Character.MAX_CODE_POINT) return low to String(points, 0, at) + Character.toString(next)
        }
        return low to low + LAST_CODE_POINT + LAST_CODE_POINT
    }
}
