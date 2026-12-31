package com.plainbrowser.bench.sqlite

/** iOS's address-bar query over history, `searchHistory(_:limit:)`, with its SQL and its rules at the pin. */
object HistorySearch {
    private const val LIMIT = 4
    private const val WALK_SCAN = 8
    private const val TAIL_SCAN = 64

    private class Match(val url: String, val title: String?, val frecency: Double, val order: Long)

    private class Query(typed: String) {
        val text = typed.trim().removePrefix("https://").removePrefix("http://").removePrefix("www.")
        val prefix = text.takeIf { it.isNotEmpty() && it.none(Char::isWhitespace) }
        private val words = text.split(Regex("\\s+")).filter { word -> word.any(Char::isLetterOrDigit) }.map { "\"" + it.replace("\"", "\"\"") + "\"*" }
        val addressesOnly = text.length < 2
        val pattern = if (words.isEmpty()) null else if (addressesOnly) "address : ^ ${words[0]}" else words.joinToString(" ")
        val leadPattern: String?
        val like = prefix?.let { it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%" }

        init {
            val (lead, isWhole) = Schema.leadOf(text)
            leadPattern = if (prefix == null || words.size != 1 || lead.none(Char::isLetterOrDigit)) null
            else "^ \"" + lead.replace("\"", "\"\"") + "\"" + (if (isWhole) "*" else "")
        }
    }

    /** The titles found, best first. */
    fun search(db: Queries, typed: String): List<String?> {
        val query = Query(typed)
        val pattern = query.pattern ?: return emptyList()
        var fetch = 2 * LIMIT
        while (true) {
            val rows = ranked(db, query, pattern, fetch)
            val seen = HashSet<String>()
            val pages = ArrayList<String?>(LIMIT)
            for (row in rows) {
                if (!seen.add(key(row.url))) continue
                pages += row.title
                if (pages.size == LIMIT) return pages
            }
            if (rows.size < fetch) return pages
            fetch *= 4
        }
    }

    private fun key(url: String) = url.substringAfter("://").removePrefix("www.").substringBefore('#').removeSuffix("/")

    private fun ranked(db: Queries, query: Query, pattern: String, fetch: Int): List<Match> {
        var rows = emptyList<Match>()
        if (query.like != null && query.prefix != null && query.leadPattern != null) {
            rows = addressRows(db, query.prefix, query.leadPattern, query.like, fetch)
        }
        if (rows.size < fetch) {
            val (table, match) = if (query.addressesOnly) "historyLead" to (query.leadPattern ?: pattern) else "historyRanked" to pattern
            rows = rows + walk(db, match, table, query.like, fetch - rows.size)
        }
        return rows
    }

    private val read = { row: Columns -> Match(row.text(0)!!, row.text(1), row.double(2), row.long(3)) }

    private const val ADDRESSES = """
        SELECT p.url, p.title, p.frecency, p.searchOrder, (p.address LIKE ? ESCAPE '\') AS starts
        FROM historyLead s CROSS JOIN historyPlace p ON p.searchOrder = s.rowid
        WHERE historyLead MATCH ? ORDER BY s.rowid LIMIT ?"""
    private const val RANGE = """
        SELECT url, title, frecency, searchOrder FROM historyPlace INDEXED BY historyPlace_on_address
        WHERE address >= ? COLLATE NOCASE AND address < ? COLLATE NOCASE AND address LIKE ? ESCAPE '\'
        ORDER BY frecency DESC LIMIT ?"""

    private fun addressRows(db: Queries, prefix: String, pattern: String, like: String, limit: Int): List<Match> {
        val scan = WALK_SCAN * limit
        val rows = ArrayList<Match>()
        var scanned = 0
        db.walk(ADDRESSES, like, pattern, scan) { row ->
            scanned++
            if (row.long(4) != 0L) rows += read(row)
            rows.size < limit
        }
        if (rows.size == limit) {
            rows += tail(db, pattern, "historyLead", like, rows.last().order, true)
            return sorted(rows).take(limit)
        }
        if (scanned < scan) return sorted(rows)
        val low = prefix.lowercase()
        return db.all(RANGE, low, low.dropLast(1) + (low.last() + 1), like, limit, read = read)
    }

    private fun walk(db: Queries, match: String, table: String, like: String?, limit: Int): List<Match> {
        val sql = """
            SELECT p.url, p.title, p.frecency, p.searchOrder FROM $table s CROSS JOIN historyPlace p ON p.searchOrder = s.rowid
            WHERE $table MATCH ? AND (p.address LIKE ? ESCAPE '\') IS NOT 1 AND s.rowid BETWEEN ? AND ? ORDER BY s.rowid LIMIT ?"""
        val rows = db.all(sql, match, like, Long.MIN_VALUE, Long.MAX_VALUE, limit, read = read)
        if (rows.size < limit) return sorted(rows)
        return sorted(rows + tail(db, match, table, like, rows.last().order, false)).take(limit)
    }

    private fun tail(db: Queries, match: String, table: String, like: String?, last: Long, starts: Boolean): List<Match> {
        val end = Math.floorDiv(last, Schema.SLOTS) * Schema.SLOTS + Schema.SLOTS - 1
        if (end <= last) return emptyList()
        val address = if (starts) "p.address LIKE ? ESCAPE '\\'" else "(p.address LIKE ? ESCAPE '\\') IS NOT 1"
        val sql = """
            SELECT p.url, p.title, p.frecency, p.searchOrder
            FROM (SELECT rowid AS r FROM $table WHERE $table MATCH ? AND rowid BETWEEN ? AND ? ORDER BY rowid LIMIT ?) s
            CROSS JOIN historyPlace p ON p.searchOrder = s.r WHERE $address"""
        return db.all(sql, match, last + 1, end, TAIL_SCAN, like, read = read)
    }

    private fun sorted(rows: List<Match>) = rows.sortedWith(compareByDescending(Match::frecency).thenBy(Match::order))

    /** The History screen: its newest visits, and its search. */
    const val NEWEST = "SELECT ${HistoryVisit.COLUMNS} FROM historyVisit ORDER BY visitedAt DESC LIMIT ?"
    const val VISITS = """
        SELECT v.id, v.url, v.title, v.visitedAt, v.kind FROM historyVisit v WHERE v.url IN (
            SELECT p.url FROM historyRanked s JOIN historyPlace p ON p.searchOrder = s.rowid WHERE historyRanked MATCH ?)
        ORDER BY v.visitedAt DESC LIMIT ?"""
}
