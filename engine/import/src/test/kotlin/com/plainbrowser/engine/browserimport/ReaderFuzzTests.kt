package com.plainbrowser.engine.browserimport

import com.plainbrowser.core.sqlite.DatabasePool
import com.sun.management.GarbageCollectionNotificationInfo
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.management.ManagementFactory
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.zip.GZIPInputStream
import javax.management.Notification
import javax.management.NotificationEmitter
import javax.management.NotificationListener
import javax.management.openmbean.CompositeData
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty

/**
 * Made files for each reader: built from the pieces of its format with a random number of each, or a good file, and then often damaged. Whatever comes,
 * it is read or refused with an [ImportException], within its limits and a few seconds, in the heap of an app, and nothing of it stays.
 */
class ReaderFuzzTests {
    /** `-Pplain.fuzz`: the long run. Null: the short one of every run. */
    private val rounds: Int? = Integer.getInteger("plain.fuzz")
    private val reader = Executors.newSingleThreadExecutor { Thread(it).apply { isDaemon = true } }

    @AfterEach fun end() { val _ = reader.shutdownNow() }

    /** What an import may take, at a 64th of its real size. Every 200th file has up to a hundred times as much in it, and the real limits. */
    private fun limits(isLarge: Boolean, total: Long) = if (isLarge) Limits(time = 3.seconds) else Limits(total = total, entry = 4L shl 20, kept = 2L shl 20, work = 128L shl 20, time = 1.seconds)

    /** [part] of the long run, or [short] files. The files of the seeds that [found] a fault once are read in every run. */
    private fun fuzz(part: Int, kind: String, found: List<Int> = emptyList(), short: Int = 200, large: Int = 200, make: (Random, Int) -> Pair<String, ByteArray>) = inFolder { folder ->
        val count = rounds?.let { it / part } ?: short
        val seeds = (0 until count) + found.filter { it >= count }
        var taken = 0
        var longest = 0L to ""
        val memory = Memory()
        for (seed in seeds) {
            val random = Random(seed)
            val isLarge = seed % large == large - 1
            val (name, bytes) = make(random, if (isLarge) 100 else 1)
            // Often hardly more than the file itself.
            val limits = limits(isLarge, if (random.nextInt(4) == 0) bytes.size + random.nextLong(bytes.size * 3L / 2 + 1) else 8L shl 20)
            val what = "$kind, seed $seed, ${bytes.size} bytes"
            val read = reader.submit<ImportContents?> {
                try {
                    runBlocking { ImportReader.read(listOf(picked(name, bytes)), folder, now, limits) { done ->
                        // One step more is what it takes to see the end.
                        check(done <= limits.work + STEP) { "more work than the limit" }
                        check(folder.walk().sumOf { if (it.isFile) it.length() else 0 } <= limits.total) { "more on the disk than the limit" }
                    } }
                } catch (_: ImportException) {
                    null
                }
            }
            val from = System.nanoTime()
            val contents = try {
                read.get(if (isLarge) 30 else 5, TimeUnit.SECONDS)
            } catch (error: ExecutionException) {
                throw AssertionError("$what: ${error.cause}", error.cause)
            } catch (_: TimeoutException) {
                throw AssertionError("$what: no end")
            }
            val took = (System.nanoTime() - from) / 1_000_000
            if (took > longest.first) longest = took to what
            assertEquals(0, folder.list()!!.size, "$what: something stayed")
            if (contents == null) continue
            taken++
            val size = contents.favorites.sumOf { it.url.length + (it.title?.length ?: 0) } + contents.readingList.sumOf { it.url.length + (it.title?.length ?: 0) } +
                contents.historySources.sumOf { it.name.orEmpty().length }
            val visits = contents.historySources.flatMap { it.pages }
            // Visits to one page share its texts.
            val pages = HashSet<String>()
            assertTrue(size + visits.sumOf { page -> if (pages.add(page.url)) page.url.length else 0 } <= limits.kept, "$what: more than the limit")
            for (text in contents.favorites.map { it.title } + visits.map { it.title }) {
                if (text != null) assertTrue(text.isNotEmpty() && !text.first().isLowSurrogate() && !text.last().isHighSurrogate(), "$what: half a letter")
            }
        }
        memory.close()
        println("\nfuzz $kind: ${seeds.size} files, $taken read, the longest ${longest.first} ms (${longest.second}), at most ${memory.highest / 1_000_000} MB in use")
        assertTrue(taken >= count / 50, "$kind: only $taken of $count were read")
    }

    /** The heap in use right after a collection, at its highest: what one file held, with the file itself. Every file runs alone. */
    private class Memory : NotificationListener, AutoCloseable {
        private val collectors = ManagementFactory.getGarbageCollectorMXBeans().filterIsInstance<NotificationEmitter>().onEach { it.addNotificationListener(this, null, null) }
        @Volatile var highest = 0L
            private set

        override fun handleNotification(notification: Notification, back: Any?) {
            val after = GarbageCollectionNotificationInfo.from(notification.userData as CompositeData).gcInfo.memoryUsageAfterGc
            highest = maxOf(highest, after.filterKeys { "Eden" in it || "Survivor" in it || "Old" in it || "Tenured" in it }.values.sumOf { it.used })
        }

        override fun close() = collectors.forEach { it.removeNotificationListener(this) }
    }

    private companion object { const val STEP = 1 shl 20 }

    private fun Random.pick(from: List<String>) = from[nextInt(from.size)]
    private fun Random.count(scale: Int) = when (nextInt(6)) {
        0 -> scale * (1 + nextInt(20_000))
        1 -> 1 + nextInt(300)
        else -> 1 + nextInt(3)
    }

    /** Some pieces, each a number of times: "#" in one is its count, and all together no more than 2 or 6 million letters. */
    private fun Random.pieces(from: List<String>, scale: Int): String {
        val out = StringBuilder()
        repeat(1 + nextInt(12)) {
            val piece = pick(from)
            for (index in 0 until count(scale)) {
                if (out.length > minOf(scale * 2_000_000, 6_000_000)) return out.toString()
                out.append(if ('#' in piece) piece.replace("#", "$index") else piece)
            }
        }
        return out.toString()
    }

    /** Bytes changed, cut out, put in twice, or a number that lies. */
    private fun Random.damaged(whole: ByteArray): ByteArray {
        if (whole.isEmpty() || nextInt(3) == 0) return whole
        var bytes = whole.copyOf()
        repeat(1 + nextInt(4)) {
            if (bytes.size < 8) return bytes
            // A format says the most at its beginning and its end.
            val at = when (nextInt(3)) { 0 -> nextInt(minOf(200, bytes.size)); 1 -> bytes.size - 1 - nextInt(minOf(200, bytes.size)); else -> nextInt(bytes.size) }
            val other = nextInt(bytes.size)
            when (nextInt(7)) {
                0 -> bytes = bytes.copyOf(at)
                1 -> bytes[at] = nextInt().toByte()
                2 -> for (index in at until minOf(bytes.size, at + 4)) bytes[index] = if (nextInt(4) == 0) 0 else -1
                3 -> bytes = bytes.copyOf(at) + bytes.copyOfRange(at, minOf(bytes.size, at + nextInt(5_000))) + bytes.copyOfRange(at, bytes.size)
                4 -> bytes = bytes.copyOf(at) + bytes.copyOfRange(minOf(bytes.size, at + nextInt(5_000)), bytes.size)
                // One place of the file, such as the number of a page, at another one.
                else -> for (index in 0 until if (nextBoolean()) 4 else 2) if (at + index < bytes.size && other + index < bytes.size) bytes[at + index] = bytes[other + index]
            }
        }
        return bytes
    }

    private val tags = listOf(
        "<DL><p>", "</DL>", "<DT>", "<DT><H3>Folder</H3>", "<H3 PERSONAL_TOOLBAR_FOLDER=true>", "<H3 ", "name#=com.apple.ReadingList ", "></H3>", "<A HREF=\"https://a#.example/\">Title #</A>", "<A HREF=https://b.example/ ADD_DATE=0x1.9p30>",
        "<a x=\">\">", "<a x='", "\"", ">", "<", "&amp;", "&#x1F680;", " ", " ", "\u00E9", "\uD83D\uDE80", "word", "<b>", "</A>", "=", "x", "e\u0301", "\u0301",
    )

    private fun Random.html(scale: Int): ByteArray = ("<DL><A HREF=https://first.example/>A</A>" + pieces(tags, scale)).toByteArray()

    private val values = listOf(
        "[", "]", "{\"a\":", "}", "{\"root\":\"folder#\"},", "1", "0", "1e", ",", "-1.5,", "\"\\ud83d\\ude80\",", " ", "\"text\",", "\\u0020", "\u65E5",
        "{\"type\":\"text/x-moz-place\",\"uri\":\"https://a#.example/\",\"title\":\"T\"},", "{\"type\":\"text/x-moz-place-container\",\"children\":[", "]},",
    )

    private fun Random.json(scale: Int): ByteArray {
        if (nextInt(8) == 0) return backup(scale)
        val entries = "{\"url\":\"https://a#.example/\",\"title\":\"T #\",\"time_usec\":${ago(3)}},"
        // The rocket with a joiner behind it goes on as one character, however many there are.
        // Whole more often than not, or nothing behind the check of a JSON would ever be tried.
        fun title() = "{\"url\":\"https://title.example/\",\"title\":\"${pieces(listOf(" ", "<b>", "word", "\u65E5", "\\ud83d\\ude80", "\uD83D\uDE80", "\\\\", "&#32;", "\\n", "<", "e\u0301", "\uD83D\uDE80\u200D\uD83D\uDE80\u200D"), scale)}\",\"time_usec\":${ago(1)}},"
        val inside = when (nextInt(4)) { 0 -> pieces(values, scale); 1 -> title(); 2 -> pieces(listOf(entries, "{\"root\":\"r#\"},", "{\"type\":\"text/x-moz-place\",\"uri\":\"https://a#.example/\"},"), scale); else -> title() + pieces(listOf(entries), scale) }
        val text = when (nextInt(4)) {
            0 -> takeout(inside)
            1 -> "{\"type\":\"text/x-moz-place-container\",\"children\":[$inside{\"type\":\"text/x-moz-place-container\",\"root\":\"toolbarFolder\",\"children\":[$inside]}]}"
            else -> safari(inside)
        }
        return text.toByteArray(when (nextInt(8)) { 0 -> Charsets.UTF_16LE; 1 -> Charsets.UTF_16BE; else -> Charsets.UTF_8 })
    }

    /** A whole backup of Firefox's. */
    private fun Random.backup(scale: Int): ByteArray {
        val place = "{\"type\":\"text/x-moz-place\",\"uri\":\"https://a#.example/\",\"title\":\"T #\"},"
        val folder = "{\"type\":\"text/x-moz-place-container\",\"root\":\"folder#\",\"children\":[]},"
        val root = "{\"type\":\"text/x-moz-place-container\",\"root\":\"mobileFolder\",\"children\":["
        return "{\"type\":\"text/x-moz-place-container\",\"children\":[${pieces(listOf(folder), scale)}$root${pieces(listOf(place, folder), scale)}]}]}".toByteArray()
    }

    private val names = listOf("e\u0301e\u0301.json", "\u00E9\u00E9x.json", "\u00E9\u00E9.json", "History.json", "History - Work.json", "Bookmarks.html", "../../a.html", "__MACOSX/a.html", "Passwords.csv", "x/", ".json", "a.json")

    /** Pieces of a deflated file that give nothing, however many there are. */
    private fun nothing(size: Int) = ByteArray(size) { if (it % 5 >= 3) -1 else 0 }

    private fun Random.zipped(scale: Int, depth: Int = 0): ByteArray {
        fun data(): ByteArray = when (nextInt(if (depth < 2) 5 else 4)) {
            0 -> html(scale)
            1 -> json(scale)
            2 -> nothing(scale * 5 * (1 + nextInt(10_000)))
            3 -> safari("{\"url\":\"https://a.example/\",\"time_usec\":${ago(1)}}").toByteArray()
            else -> zipped(1, depth + 1)
        }
        val isLong = nextInt(6) == 0
        fun name() = pick(names).let { if (isLong) "x".repeat(20_000 + nextInt(40_000)) + it else if (nextInt(20) == 0) "x".repeat(nextInt(60_000)) + it else it }
        if (nextInt(3) == 0) {
            val list = List(1 + nextInt(70)) { name() }
            if (nextInt(4) == 0) return overlapping(list, nothing(3_000_000), 8, 0, 0)
            val data = data()
            return if (nextBoolean()) overlapping(list, data, 0, data.size.toLong(), sum(data)) else overlapping(list, if (nextBoolean()) data else deflated(data), 8, if (nextBoolean()) 0 else data.size.toLong(), if (nextBoolean()) 0 else sum(data))
        }
        return zip(*Array(1 + nextInt(if (scale > 1) 2 else 5)) { data().let { data -> Packed(name(), data, nextBoolean(), if (nextInt(10) == 0) nextLong(1L shl 32) else data.size.toLong(), if (nextInt(20) == 0) 1 else 0) } })
    }

    /** Runs of letters and copies, which may be long, and the size that they give or another one. */
    private fun Random.lz4(scale: Int): ByteArray {
        val out = ByteArrayOutputStream()
        var size = 0L
        fun length(length: Int) {
            var left = length - 15
            while (left >= 255) { out.write(255); left -= 255 }
            if (left >= 0) out.write(left)
        }
        fun piece(letters: ByteArray, copies: Int, back: Int) {
            out.write(minOf(15, letters.size) shl 4 or if (copies > 0) minOf(15, copies - 4) else 0)
            length(letters.size)
            out.write(letters)
            size += letters.size
            if (copies > 0) {
                out.write(back)
                out.write(back shr 8)
                length(copies - 4)
                size += copies
            }
        }
        val json = if (nextInt(4) == 0) json(scale) else backup(scale)
        val copies = nextInt(3) == 0
        var at = 0
        while (at < json.size) {
            val count = if (copies) minOf(json.size - at, 1 + nextInt(json.size)) else json.size
            at += count
            piece(json.copyOfRange(at - count, at), if (at == json.size) 0 else 4 + nextInt(if (nextInt(5) == 0) scale * 1_000_000 else 40), 1 + nextInt(minOf(65_535L, size + count).toInt()))
        }
        val said = if (nextInt(6) == 0) nextInt() else size.toInt()
        return Lz4.magic + ByteArray(4) { (said shr (8 * it)).toByte() } + out.toByteArray()
    }

    private val database = javaClass.getResourceAsStream("/firefox/current/places.sqlite.gz")!!.use { GZIPInputStream(it).readBytes() }

    /**
     * Puts four pages before the rows of one of the first tables. Each names the next one 400 times, so that a few kilobytes have more rows than anybody
     * can read.
     */
    private fun Random.deepened(whole: ByteArray): ByteArray {
        val size = ((whole[16].toInt() and 0xFF) shl 8) or (whole[17].toInt() and 0xFF)
        if (size != 4096 || whole.size % size != 0) return whole
        val root = nextInt(4)
        val head = if (root == 0) 100 else 0
        val pages = whole.size / size
        fun ByteArray.number(at: Int, value: Int, bytes: Int = 4) = repeat(bytes) { this[at + it] = (value shr (8 * (bytes - 1 - it))).toByte() }
        // The root as it was, as a page like any other.
        val old = whole.copyOfRange(root * size, (root + 1) * size)
        val moved = if (head == 0) old else ByteArray(size).also { old.copyInto(it, 0, 100, 1_500); old.copyInto(it, 1_500, 1_500) }
        fun layer(next: Int, from: Int) = ByteArray(size).also { page ->
            val cells = 400
            val start = size - cells * 6
            page[from] = 5
            page.number(from + 3, cells, 2)
            page.number(from + 5, start, 2)
            page.number(from + 8, next)
            for (cell in 0 until cells) {
                page.number(from + 12 + cell * 2, start + cell * 6, 2)
                page.number(start + cell * 6, next)
                page[start + cell * 6 + 4] = (0x80 or (cell shr 7)).toByte()
                page[start + cell * 6 + 5] = (cell and 0x7F).toByte()
            }
        }
        val out = whole + moved + layer(pages + 1, 0) + layer(pages + 2, 0) + layer(pages + 3, 0)
        val top = layer(pages + 4, head)
        top.copyInto(out, root * size + head, head)
        out.number(28, pages + 4)
        return out
    }

    /** Firefox's tables, each perhaps in another shape, and up to 100,000 or 400,000 rows. */
    private fun Random.places(folder: File, scale: Int): ByteArray {
        fun table(name: String, columns: String): String {
            val key = if (nextInt(6) == 0) pick(listOf("id INTEGER", "id INT PRIMARY KEY", "x INTEGER PRIMARY KEY, id INTEGER")) else "id INTEGER PRIMARY KEY"
            val more = if (nextInt(6) == 0) pick(listOf(", rowid", ", oid", ", big AS (hex(zeroblob(500000)))")) else ""
            return "CREATE TABLE $name ($key, $columns$more)" + (if (nextInt(12) == 0 && key.startsWith("id") && "PRIMARY" in key) " WITHOUT ROWID" else "") + ";"
        }
        val rows = if (scale > 1) 400_000 else if (nextInt(8) == 0) 100_000 else 1 + nextInt(200)
        // A title that SQLite works out anew for each row, as it would not without the row in it. Put in at the end, for it would do so for a new row too.
        val slow = if (nextInt(6) == 0) "ALTER TABLE moz_places ADD COLUMN title AS (substr(replace(hex(zeroblob(200000 + id % 2)), '0', 'ab'), 1, 9));" else null
        val from = "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n LIMIT $rows)"
        // Five or 25 megabytes at most.
        val length = 1 + nextInt(minOf(8_000, (if (scale == 1) 5_000_000 else 25_000_000) / rows))
        val sql = table("moz_places", "url LONGVARCHAR, hidden INTEGER" + if (slow == null) ", title LONGVARCHAR" else "") + table("moz_bookmarks", "type INTEGER, fk INTEGER, parent INTEGER, position INTEGER, title LONGVARCHAR, guid TEXT") +
            table("moz_historyvisits", "place_id INTEGER, visit_date INTEGER") + (if (nextInt(20) == 0) (1..2_000).joinToString("") { "CREATE TABLE t$it (x);" } else "") +
            "$from INSERT INTO moz_places (id, url, hidden${if (slow == null) ", title" else ""}) SELECT i, printf('https://p%d.example/%.*c', i, $length, 'x'), i % ${1 + nextInt(4)} = 0${if (slow == null) ", 'T'" else ""} FROM n;" +
            "INSERT INTO moz_bookmarks (id, type, fk, parent, position, title, guid) VALUES (1, 2, NULL, 0, 0, '', 'toolbar_____'), (2, 2, NULL, 1, 0, '', 'x');" +
            "$from INSERT INTO moz_bookmarks (id, type, fk, parent, position, title, guid) SELECT i + 2, 1 + (i % 7 = 0), i % 300, i % ${1 + nextInt(50)}, i, 'B', 'g' || i FROM n;" +
            "$from INSERT INTO moz_historyvisits (id, place_id, visit_date) SELECT i, i % ${1 + nextInt(rows)}, ${ago(2)} - i FROM n;" + slow.orEmpty()
        val file = File(folder, "places.sqlite")
        return try {
            runBlocking { DatabasePool.open(file.path).let { pool -> try { pool.writeWithoutTransaction { it.execute(sql) } } finally { pool.close() } } }
            file.readBytes()
        } finally {
            folder.listFiles()!!.forEach { val _ = it.delete() }
        }
    }

    /** 100 MB of one piece, in every place that has a list of its own: it is read or refused in the heap of an app. The long run's alone: the two that found a fault once are in [HostileFileTests]. */
    @EnabledIfSystemProperty(named = "plain.fuzz", matches = ".+")
    @Test fun onePieceInAnyNumber() {
        val container = "{\"type\":\"text/x-moz-place-container\",\"children\":["
        val tag = "<DL><A HREF=https://first.example/>A</A><DT>"
        val inTheLists = tags.filter { '#' in it || it.startsWith("<D") || it.startsWith("<H") } + "<DT><H3>#</H3><DL>"
        val inAList = values.filter { '#' in it || it == "[" || it.startsWith("{") } + "{\"url\":\"https://a#.example/\",\"time_usec\":${ago(1)}},"
        val files = inTheLists.map { Triple(tag, it, "") } + Triple("$tag<H3 ", "name#=com.apple.ReadingList ", "></H3><DL>") + Triple("$tag<A HREF=x ", "name#=\"\" ", ">") +
            listOf(safari("|"), "$container|{}]}", "$container{\"type\":\"text/x-moz-place-container\",\"root\":\"toolbarFolder\",\"children\":[|{}]}]}")
                .flatMap { whole -> inAList.map { Triple(whole.substringBefore('|'), it, whole.substringAfter('|')) } }
        var longest = 0L to ""
        for ((head, piece, tail) in files) {
            val file = ImportFile("a") { endless(head, { if ('#' in piece) piece.replace("#", "$it") else piece }, 100_000_000 / (piece.length + 7), tail) }
            val from = System.nanoTime()
            try {
                val _ = read(file)
            } catch (_: ImportException) {
            } catch (_: OutOfMemoryError) {
                throw AssertionError("$head and any number of $piece: the memory ran out")
            }
            val took = (System.nanoTime() - from) / 1_000_000
            if (took > longest.first) longest = took to "$head | $piece"
        }
        println("\nfuzz one piece in any number: ${files.size} files of 100 MB, the longest ${longest.first} ms (${longest.second})")
    }

    @Test fun bookmarkFiles() = fuzz(20, "html") { random, scale -> "a.html" to random.damaged(random.html(scale)) }

    @Test fun jsonFiles() = fuzz(20, "json", found = listOf(95, 1844)) { random, scale -> random.pick(names) to random.damaged(random.json(scale)) }

    @Test fun zips() = fuzz(20, "zip", found = listOf(106, 2292)) { random, scale -> "a.zip" to random.damaged(random.zipped(scale)) }

    @Test fun backups() = fuzz(20, "lz4") { random, scale -> "a.jsonlz4" to random.damaged(random.lz4(scale)) }

    @Test fun databases() = inFolder { folder ->
        fuzz(40, "places", found = listOf(29, 94), short = 100) { random, scale -> "places.sqlite" to when (random.nextInt(6)) {
            0, 1 -> random.damaged(database)
            2 -> random.deepened(random.places(folder, 1))
            else -> random.damaged(random.places(folder, scale))
        } }
    }
}
