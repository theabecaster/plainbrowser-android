package com.plainbrowser.engine.browserimport

import com.plainbrowser.core.sqlite.DatabasePool
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Databases that say they are Firefox's and are made to harm. */
class HostilePlacesTests {
    private val tables = """
        CREATE TABLE moz_places (id INTEGER PRIMARY KEY, url LONGVARCHAR, title LONGVARCHAR, hidden INTEGER DEFAULT 0 NOT NULL);
        CREATE TABLE moz_bookmarks (id INTEGER PRIMARY KEY, type INTEGER, fk INTEGER DEFAULT NULL, parent INTEGER, position INTEGER, title LONGVARCHAR, guid TEXT);
        CREATE TABLE moz_historyvisits (id INTEGER PRIMARY KEY, place_id INTEGER, visit_date INTEGER);
        INSERT INTO moz_places VALUES (1, 'https://a.example/', 'A', 0), (2, 'https://b.example/', 'B', 0), (3, 'https://hidden.example/', 'C', 1);
        INSERT INTO moz_bookmarks VALUES (1, 2, NULL, 0, 0, '', 'root________'), (2, 2, NULL, 1, 0, 'menu', 'menu________'), (3, 2, NULL, 1, 1, 'toolbar', 'toolbar_____'),
          (4, 1, 1, 3, 1, 'second', 'a'), (5, 1, 2, 3, 0, 'first', 'b');
        INSERT INTO moz_historyvisits VALUES (1, 1, ${ago(1)}), (2, 3, ${ago(1)}), (3, 99, ${ago(1)}), (4, 1, 'text'), (5, 1, NULL), (6, 1, -5), (7, 1, 1e300);
    """

    private fun file(folder: File, sql: String): File = File(folder, "places.sqlite").also { file ->
        runBlocking { DatabasePool.open(file.path).let { pool -> try { pool.writeWithoutTransaction { it.execute(sql) } } finally { pool.close() } } }
    }

    private fun made(sql: String): ByteArray = inFolder { file(it, sql).readBytes() }

    private fun read(sql: String) = read(picked("a", made(sql)))
    private fun refusal(sql: String) = refusal(picked("a", made(sql)))

    @Test fun theOrderIsThatOfThePositionsAndOddRowsArePassedOver() {
        val contents = read(tables)
        assertEquals(listOf("first", "second"), contents.favorites.map { it.title })
        assertEquals(listOf("https://a.example/" to ago(1)), contents.pages.map { it.url to micros(it.date) })
    }

    @Test fun foldersThatHoldThemselvesAreOpenedOnce() {
        val contents = read(
            """$tables
            INSERT INTO moz_bookmarks VALUES (10, 2, NULL, 11, 0, 'x', 'x'), (11, 2, NULL, 10, 0, 'y', 'y'), (12, 2, NULL, 12, 0, 'z', 'z'), (13, 1, 1, 11, 1, 'inside', 'c');
            UPDATE moz_bookmarks SET parent = 10 WHERE id = 3;
            UPDATE moz_bookmarks SET parent = 3 WHERE id = 11;""",
        )
        assertEquals(listOf("inside", "first", "second").toSet(), contents.favorites.map { it.title }.toSet())
        assertEquals(3, contents.favorites.size)
    }

    @Test fun aTriggerAViewAndAnotherTableDoNothing() {
        val more = """
            CREATE TABLE more (x);
            CREATE TRIGGER t AFTER INSERT ON moz_places BEGIN DELETE FROM moz_bookmarks; END;
            CREATE VIEW v AS SELECT * FROM moz_places;"""
        assertEquals(2, read(tables + more).favorites.size)
    }

    @Test fun aViewInThePlaceOfATableIsNotRead() {
        val view = "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n)"
        for (name in listOf("moz_places", "moz_bookmarks")) {
            assertEquals(ImportFailure.Unreadable, refusal("$tables ALTER TABLE $name RENAME TO old; CREATE VIEW $name AS $view SELECT i AS id FROM n;"), name)
        }
        assertEquals(ImportFailure.Unreadable, refusal("$tables DROP TABLE moz_historyvisits; CREATE VIEW moz_historyvisits AS $view SELECT 1 AS id, 1 AS place_id, ${ago(1)} AS visit_date FROM n;"))
    }

    @Test fun aVirtualTableOrOneThatIsWorkedOutIsNotRead() {
        for (name in listOf("moz_places", "moz_bookmarks")) {
            assertEquals(ImportFailure.Unreadable, refusal("$tables DROP TABLE $name; CREATE VIRTUAL TABLE $name USING fts5(id, url, title, hidden, type, fk, parent, position, guid);"), name)
            for (kind in listOf("VIRTUAL", "STORED")) {
                val table = Regex("CREATE TABLE $name \\(").replace(tables, "CREATE TABLE $name (w GENERATED ALWAYS AS (1) $kind, ").lines().filter { "INSERT" !in it && "(4, 1, 1" !in it }.joinToString("\n")
                assertEquals(ImportFailure.Unreadable, refusal(table), "$name $kind")
            }
        }
    }

    /** Without its key SQLite would look through all pages for each visit, and sort all visits in memory. */
    @Test fun aTableWithoutItsKeyIsNotRead() {
        val million = "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n LIMIT 200000)"
        val rows = "$million INSERT INTO moz_places SELECT i, 'https://a.example/' || i, 'A', 0 FROM n; $million INSERT INTO moz_historyvisits (id, place_id, visit_date) SELECT i, i, ${ago(1)} FROM n;"
        val empty = tables.substringBefore("INSERT")
        assertEquals(ImportFailure.Unreadable, refusal(empty.replace("moz_places (id INTEGER PRIMARY KEY", "moz_places (id INTEGER") + rows))
        assertEquals(ImportFailure.Unreadable, refusal(empty.replace("visit_date INTEGER)", "visit_date INTEGER) WITHOUT ROWID") + rows))
        assertEquals(ImportFailure.Unreadable, refusal(empty.replace("visit_date INTEGER)", "visit_date INTEGER, rowid)") + rows))
    }

    /** 280 MB of addresses in a heap of 256. */
    @Test fun hiddenPagesTakeNoMemory() {
        val pages = "WITH RECURSIVE n(i) AS (SELECT 10 UNION ALL SELECT i + 1 FROM n LIMIT 35000) INSERT INTO"
        val rows = "$pages moz_places SELECT i, printf('https://h%d.example/%.*c', i, 8000, 'x'), 'A', 1 FROM n; $pages moz_historyvisits (place_id, visit_date) SELECT i, ${ago(1)} FROM n;"
        // Not by way of the memory of the test.
        inFolder { folder ->
            val places = file(folder, tables + rows)
            assertEquals(1, read(ImportFile("a") { places.inputStream() }).pages.size)
        }
    }

    @Test fun aBookmarkOfAHiddenPageIsRead() {
        assertEquals(listOf("first", "hidden", "second"), read("$tables INSERT INTO moz_bookmarks VALUES (6, 1, 3, 3, 0, 'hidden', 'c');").favorites.map { it.title }.sortedBy { it })
    }

    @Test fun aSchemaOfTenThousandTablesIsRefused() {
        assertEquals(ImportFailure.Unreadable, refusal(tables + (1..10_000).joinToString("") { "CREATE TABLE t$it (x);" }))
    }

    @Test fun anotherProgramsDatabaseIsNoneThatPlainReads() {
        assertEquals(ImportFailure.Unreadable, refusal("CREATE TABLE cookies (x)"))
        assertEquals(ImportFailure.Unreadable, refusal("CREATE TABLE moz_places (x); CREATE TABLE moz_bookmarks (x);"))
        assertEquals(1, read(picked("a", made("CREATE TABLE cookies (x)")), picked("b", "<DL><A HREF=https://a.example/>")).favorites.size)
    }

    @Test fun aColumnThatMakesEndlessTextsIsRefused() {
        val much = tables.replace("title LONGVARCHAR, hidden", "x, title AS (hex(zeroblob(600000))), hidden").replace(Regex("INSERT INTO moz_places VALUES.*"), "INSERT INTO moz_places (id, url) VALUES (1, 'https://a.example/');")
        assertEquals(ImportFailure.Unreadable, refusal(much))
    }

    @Test fun aMillionVisitsAreReadInTheMemoryOfAnApp() {
        val many = "WITH RECURSIVE n(i) AS (SELECT 100 UNION ALL SELECT i + 1 FROM n LIMIT"
        val sql = """$tables
            INSERT INTO moz_places $many 100000) SELECT i, 'https://site' || i || '.example/some/path', 'The title of page ' || i, 0 FROM n;
            INSERT INTO moz_historyvisits $many 1100000) SELECT i, 100 + i % 100000, ${ago(1)} - i FROM n;"""
        val pages = read(sql).pages
        assertEquals(1_000_000 to 100_000, pages.size to pages.map { it.url }.toSet().size)
    }
}
