package com.plainbrowser.engine.browserimport

import com.plainbrowser.core.sqlite.DatabasePool
import java.io.File
import java.lang.management.ManagementFactory
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What an import really holds, against what [Kept] counts: files that are made to hold the most for each byte that is counted, with as many rows as just pass
 * the limit, so that all that is built on them at the end comes too. On a phone the rest of Plain is in the same heap.
 */
class HeldTests {
    /** The live heap at its highest while [file] is read, without what was there before. No file is in it: each comes as a stream. */
    private fun held(file: ImportFile): Long {
        val heap = ManagementFactory.getMemoryMXBean()
        fun live(): Long {
            System.gc()
            return heap.heapMemoryUsage.used
        }
        val before = live()
        var highest = before
        val reading = thread { try { val _ = read(file) } catch (_: ImportException) {} }
        // A look stops the reading, so it gets some time after each.
        while (reading.isAlive) {
            highest = maxOf(highest, live())
            reading.join(8)
        }
        return highest - before
    }

    private fun rows(count: Int) = "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n LIMIT $count)"

    private fun <T> places(sql: String, use: (ImportFile) -> T): T = inFolder { folder ->
        val file = File(folder, "places.sqlite")
        val whole = "CREATE TABLE moz_places (id INTEGER PRIMARY KEY, url LONGVARCHAR, title LONGVARCHAR, hidden INTEGER);" +
            "CREATE TABLE moz_bookmarks (id INTEGER PRIMARY KEY, type INTEGER, fk INTEGER, parent INTEGER, position INTEGER, title LONGVARCHAR, guid TEXT);" +
            "CREATE TABLE moz_historyvisits (id INTEGER PRIMARY KEY, place_id INTEGER, visit_date INTEGER);" +
            "INSERT INTO moz_bookmarks (id, type, parent, position, guid) VALUES (1, 2, 0, 0, 'toolbar_____');" + sql
        runBlocking { DatabasePool.open(file.path).let { pool -> try { pool.writeWithoutTransaction { it.execute(whole) } } finally { pool.close() } } }
        use(ImportFile("places.sqlite") { file.inputStream() })
    }

    /** All of them in the long run (`-Pplain.fuzz`). Those that held the most, in every one. */
    @Test fun noFileHoldsMuchMoreThanIsCounted() {
        fun folders(count: Int) = "${rows(count)} INSERT INTO moz_bookmarks (id, type, parent, position) SELECT i + 1, 2, i, 0 FROM n;"
        fun addresses(count: Int) = "${rows(count)} INSERT INTO moz_places (id, url, hidden) SELECT i, 'http://' || i || '.de', 0 FROM n;"
        fun visits(count: Int) = "${rows(count)} INSERT INTO moz_historyvisits (place_id, visit_date) SELECT i, ${ago(1)} - i FROM n;"
        fun text(head: String, count: Int, tail: String, piece: (Int) -> String) = held(ImportFile("a") { endless(head, piece, count, tail) })
        val container = "{\"type\":\"text/x-moz-place-container\",\"children\":["
        val held = mutableMapOf(
            "folders in one another" to places(folders(524_000), ::held),
            "more folders than are read" to places(folders(1_000_000), ::held),
        )
        if (Integer.getInteger("plain.fuzz") != null) held += mapOf(
            "folders side by side" to places(folders(524_000).replace("2, i, 0", "2, 1, i"), ::held),
            "bookmarks" to places("${addresses(299_000)} ${rows(299_000)} INSERT INTO moz_bookmarks (id, type, fk, parent, position) SELECT i + 1, 1, i, 1, i FROM n;", ::held),
            "visits to as many pages" to places(addresses(419_000) + visits(419_000), ::held),
            "visits to hidden pages" to places(addresses(1_000_000).replace(", 0 FROM", ", 1 FROM") + visits(1_000_000), ::held),
            "visits to one page" to places("INSERT INTO moz_places VALUES (1, 'http://a.de', 't', 0); ${visits(1_000_000).replace("SELECT i,", "SELECT 1,")}", ::held),
            "links" to text("<DL>", 699_000, "") { "<A HREF=http://$it.de></A>" },
            "lists that stay open" to text("<DL><A HREF=http://a.de>A</A>", 1_040_000, "") { "<DL>" },
            "names in a tag" to text("<DL><A HREF=x></A><DT><H3 ", 720_000, "></H3><DL>") { "a$it=com.apple.ReadingList " },
            "Safari's pages" to text("{\"metadata\":{\"data_type\":\"history\"},\"history\":[", 1_000_000, "{}]}") { "{\"url\":\"http://$it.de\",\"time_usec\":${ago(1) + it}}," },
            "Takeout's visits" to text("{\"Browser History\":[", 699_000, "{}]}") { "{\"url\":\"http://$it.de\",\"time_usec\":${ago(1) + it}}," },
            "a backup" to text("$container{\"type\":\"text/x-moz-place-container\",\"root\":\"toolbarFolder\",\"children\":[", 699_000, "{}]}]}") { "{\"type\":\"text/x-moz-place\",\"uri\":\"http://$it.de\"}," },
        )
        println("\nheld " + held.entries.joinToString { (name, bytes) -> "$name ${bytes / 1_000_000} MB" })
        assertTrue(held.values.all { it <= 160_000_000 }, "$held")
    }
}
