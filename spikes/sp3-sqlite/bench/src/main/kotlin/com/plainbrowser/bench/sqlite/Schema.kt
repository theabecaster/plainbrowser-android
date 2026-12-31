package com.plainbrowser.bench.sqlite

/** iOS's history tables, indexes and triggers at the pin (`Schema.swift`, `HistorySearchIndex.swift`), v12 and later. */
object Schema {
    private const val LEAD_ENDS = "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~"

    private fun quoted(text: String) = "'" + text.replace("'", "''") + "'"

    private fun lead(address: String): String {
        val ends = LEAD_ENDS.map { it.toString() }.sorted()
            .joinToString { "CASE instr(t, ${quoted(it)}) WHEN 0 THEN length(t) + 1 ELSE instr(t, ${quoted(it)}) END" }
        return """
            (SELECT CASE WHEN word GLOB '*[A-Za-z0-9]*' THEN word ELSE a END FROM (
                SELECT a, substr(t, 1, min($ends) - 1) AS word FROM (
                    SELECT $address AS a, ltrim($address, ${quoted(LEAD_ENDS)}) AS t)))
            """
    }

    private fun base(frecency: String) = "(-(CAST(max(-4096.0, min(4096.0, $frecency)) * 67108864.0 AS INTEGER) * $SLOTS))"

    private fun order(frecency: String): String {
        val base = base(frecency)
        return """
            (SELECT CASE
                WHEN max(searchOrder) IS NULL THEN $base
                WHEN max(searchOrder) < $base + ${SLOTS - 1} THEN max(searchOrder) + 1
                ELSE (SELECT max(searchOrder) + 1 FROM historyPlace)
             END FROM historyPlace
             WHERE searchOrder BETWEEN $base AND $base + ${SLOTS - 1})
            """
    }

    const val SLOTS = 16_777_216L

    fun leadOf(text: String): Pair<String, Boolean> {
        val rest = text.dropWhile { it in LEAD_ENDS }
        val label = rest.takeWhile { it !in LEAD_ENDS }
        if (label.none { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }) return text to true
        return label to (label.length == rest.length)
    }

    private val add = """
        INSERT INTO historyRanked(rowid, title, address) SELECT searchOrder, title, address FROM historyPlace WHERE id = new.id;
        INSERT INTO historyLead(rowid, lead) SELECT searchOrder, ${lead("address")} FROM historyPlace WHERE id = new.id;
        """
    private val remove = """
        INSERT INTO historyRanked(historyRanked, rowid, title, address)
            SELECT 'delete', old.searchOrder, old.title, old.address WHERE old.searchOrder IS NOT NULL;
        INSERT INTO historyLead(historyLead, rowid, lead)
            SELECT 'delete', old.searchOrder, ${lead("old.address")} WHERE old.searchOrder IS NOT NULL;
        """

    val create = """
        CREATE TABLE historyVisit (id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT NOT NULL, title TEXT, visitedAt DATETIME NOT NULL,
            kind INTEGER NOT NULL DEFAULT 0);
        CREATE INDEX historyVisit_on_visitedAt ON historyVisit(visitedAt);
        CREATE INDEX historyVisit_on_url ON historyVisit(url);
        CREATE TABLE historyPlace (id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT NOT NULL UNIQUE, address TEXT NOT NULL,
            title TEXT, visitCount INTEGER NOT NULL, lastVisitedAt DATETIME NOT NULL, frecency DOUBLE NOT NULL, searchOrder INTEGER);
        CREATE INDEX historyPlace_on_frecency ON historyPlace(frecency);
        CREATE UNIQUE INDEX historyPlace_on_searchOrder ON historyPlace(searchOrder);
        CREATE INDEX historyPlace_on_address ON historyPlace(address COLLATE NOCASE);
        CREATE INDEX historyPlace_sites ON historyPlace(address) WHERE instr(address, '/') = 0 AND instr(address, '?') = 0;
        CREATE VIEW historyRankedContent AS SELECT searchOrder, title, address, ${lead("address")} AS lead FROM historyPlace;
        CREATE VIRTUAL TABLE historyRanked USING fts5(title, address, content='historyRankedContent',
            content_rowid='searchOrder', tokenize='unicode61 remove_diacritics 2', prefix='1 2 3 4');
        CREATE VIRTUAL TABLE historyLead USING fts5(lead, content='historyRankedContent',
            content_rowid='searchOrder', tokenize='unicode61 remove_diacritics 2', prefix='1 2 3 4 5 6 7 8');
        CREATE TRIGGER historyRanked_ai AFTER INSERT ON historyPlace BEGIN
            UPDATE historyPlace SET searchOrder = ${order("new.frecency")} WHERE id = new.id;
            $add
        END;
        CREATE TRIGGER historyRanked_ad AFTER DELETE ON historyPlace WHEN old.searchOrder IS NOT NULL BEGIN $remove END;
        CREATE TRIGGER historyRanked_frecency AFTER UPDATE OF frecency ON historyPlace WHEN new.frecency IS NOT old.frecency BEGIN
            $remove
            UPDATE historyPlace SET searchOrder = ${order("new.frecency")} WHERE id = new.id;
            $add
        END;
        CREATE TRIGGER historyRanked_text AFTER UPDATE OF title, address ON historyPlace
        WHEN new.frecency IS old.frecency AND old.searchOrder IS NOT NULL BEGIN $remove $add END;
        """
}
