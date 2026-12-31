package com.plainbrowser.bench.sqlite

import com.plainbrowser.core.sqlite.CheckpointMode
import com.plainbrowser.core.sqlite.DatabasePool
import com.plainbrowser.core.sqlite.arguments

import java.io.File
import kotlin.math.ln
import kotlin.math.pow
import kotlin.random.Random

/** History as a person leaves it, always the same: few hosts with most pages, words that repeat, accents, long paths. */
class Data(private val pageCount: Int) {
    private val random = Random(20_261_228)
    private val syllables = listOf(
        "ka", "ro", "mi", "ne", "ta", "lo", "shi", "ver", "an", "dor", "el", "un", "pra", "ce", "gu", "bri", "sto", "fen", "ly", "qua",
    )
    private val common = listOf(
        "news", "the", "how", "to", "best", "guide", "for", "review", "2026", "video", "home", "account", "search", "recipe", "swift",
        "kotlin", "android", "weather", "map", "café", "Málaga", "receta", "niño", "über", "straße", "crème", "日本", "地図", "coffee",
        "release", "issue", "pull", "request", "docs", "order", "sign", "in", "watch", "live", "score", "travel", "hotel", "flight",
    )
    private val words = common + List(9_000) { word() }
    private val hosts = listOf(
        "github.com", "youtube.com", "google.com", "wikipedia.org", "reddit.com", "x.com", "amazon.com", "nytimes.com",
        "stackoverflow.com", "developer.android.com", "news.ycombinator.com", "mail.google.com", "maps.google.com", "apple.com",
    ) + List(6_000) { word() + listOf(".com", ".org", ".net", ".io", ".dev", ".es", ".co.uk", ".de")[random.nextInt(8)] }.distinct()

    private fun word() = buildString { repeat(2 + random.nextInt(3)) { append(syllables.random(random)) } }

    /** Small numbers far more often than large ones. */
    private fun skewed(count: Int, power: Double = 3.0) = (random.nextDouble().pow(power) * count).toInt()

    /** What was typed to reach the pages, a letter at a time. */
    val typed = mutableListOf<String>()

    private data class Page(val url: String, val address: String, val title: String, val visits: Int, val last: Double)

    private fun page(index: Int): Page {
        val host = hosts[skewed(hosts.size)]
        val path = when {
            index < hosts.size -> ""
            random.nextInt(4) == 0 -> "/${words[skewed(words.size)]}?id=$index"
            else -> "/" + List(1 + random.nextInt(4)) { words[skewed(words.size)] }.joinToString("/") + "/$index"
        }
        val site = if (index < hosts.size) hosts[index] else host
        val title = List(2 + random.nextInt(8)) { words[skewed(words.size)] }.joinToString(" ").replaceFirstChar(Char::uppercase)
        return Page("https://${if (index % 3 == 0) "www." else ""}$site$path", site + path, "$title | ${site.substringBefore('.')}", 1 + skewed(12), NOW - random.nextDouble() * YEAR)
    }

    /** Fills [file], through the triggers as the app would, unless it holds just that already. */
    fun fill(file: File) {
        val pages = List(pageCount, ::page)
        val picks = Random(5)
        repeat(60) {
            val page = pages[(picks.nextDouble().pow(3.0) * pages.size).toInt()]
            val titleWords = page.title.split(" ")
            typed += when (it % 4) {
                0 -> page.address.substringBefore('/')
                1 -> page.address.take(24)
                2 -> titleWords.take(2).joinToString(" ")
                else -> titleWords.random(picks)
            }
        }
        val visits = pages.sumOf { minOf(it.visits, VISITS) }
        if (file.exists() && isWhole(file, visits)) return
        listOf("", "-wal", "-shm").forEach { File(file.path + it).delete() }
        val start = System.nanoTime()
        val pool = DatabasePool.bootstrapOpen(file.path)
        pool.bootstrapWrite { it.execute(Schema.create) }
        for (chunk in pages.withIndex().chunked(10_000)) {
            pool.bootstrapWrite { db ->
                db.execute("BEGIN IMMEDIATE")
                val place = db.cachedStatement(
                    "INSERT INTO historyPlace (url, address, title, visitCount, lastVisitedAt, frecency) VALUES (?, ?, ?, ?, ?, ?)",
                )
                val visit = db.cachedStatement("INSERT INTO historyVisit (url, title, visitedAt, kind) VALUES (?, ?, ?, ?)")
                for ((_, page) in chunk) {
                    // As `Frecency`: a key that does not change as time passes, half as much worth after a month.
                    val frecency = page.last / (30 * DAY) + ln(page.visits.toDouble()) / ln(2.0)
                    place.execute(arguments(page.url, page.address, page.title, page.visits, StoredDate.text(page.last), frecency))
                    repeat(minOf(page.visits, VISITS)) {
                        visit.execute(arguments(page.url, page.title, StoredDate.text(page.last - it * DAY), if (it % 3 == 0) 1 else 0))
                    }
                }
                db.execute("COMMIT")
            }
        }
        pool.bootstrapWrite { db ->
            db.execute("ANALYZE")
            db.execute("PRAGMA user_version = $VERSION")
            db.checkpoint(CheckpointMode.TRUNCATE)
        }
        pool.bootstrapClose()
        check(isWhole(file, visits)) { "the data is not what was asked for" }
        println("data: ${file.length() / 1_000_000} MB, made in ${(System.nanoTime() - start) / 1_000_000_000} s")
    }

    /** Whether [file] has this version of the data, whole: a run that was stopped leaves less. */
    private fun isWhole(file: File, visits: Int): Boolean {
        val pool = DatabasePool.bootstrapOpen(file.path)
        try {
            val found = pool.bootstrapRead { db ->
                listOf("PRAGMA user_version", "SELECT count(*) FROM historyPlace", "SELECT count(*) FROM historyVisit").map { sql ->
                    runCatching { db.fetchOne(sql) { it.long(0) } }.getOrNull()
                }
            }
            println("data: version, pages, visits: ${found.joinToString()}")
            return found == listOf(VERSION, pageCount.toLong(), visits.toLong())
        } finally {
            pool.bootstrapClose()
        }
    }

    companion object {
        /** Raised with every change of the schema or of what is generated. */
        const val VERSION = 2L

        /** The visits kept of one page. */
        const val VISITS = 4
        const val DAY = 86_400.0
        const val YEAR = 365 * DAY
        const val NOW = 1_798_400_000.0
    }
}
