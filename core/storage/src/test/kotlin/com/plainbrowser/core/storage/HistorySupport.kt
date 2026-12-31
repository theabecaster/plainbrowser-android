package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.Frecency
import com.plainbrowser.core.browsercore.HistoryQuery
import com.plainbrowser.core.browsercore.JsonText
import com.plainbrowser.core.browsercore.OpenTabSearch
import com.plainbrowser.core.browsercore.PageCandidate
import com.plainbrowser.core.browsercore.VisitKind
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.doubleOrNull
import java.io.File
import kotlin.math.pow
import kotlin.random.Random
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope

/** In the year 2096. What a test tells of this moment is later than whatever it deletes "now", in every year in which it runs. */
val t0 = Instant.fromEpochSeconds(4_000_000_000)

fun visit(url: String, title: String? = null, at: Int = 0, kind: VisitKind = VisitKind.Link) = HistoryVisit(url, title, t0 + at.seconds, kind)

internal fun change(url: String, title: String? = null, at: Int = 0) = HistoryChange.Visit(visit(url, title, at))

/** Runs [body] with an empty database without a file. */
internal fun inMemory(body: suspend CoroutineScope.(AppDatabase) -> Unit) = runBlocking(Dispatchers.Default) {
    val database = AppDatabase.inMemory()
    try {
        supervisorScope { body(database) }
    } finally {
        database.close()
    }
}

/** In one transaction, beside the recorder. */
internal suspend fun AppDatabase.apply(vararg changes: HistoryChange) = apply(changes.asList())

internal suspend fun AppDatabase.apply(changes: List<HistoryChange>) =
    writer.write { db -> changes.forEach { HistoryRecorder.apply(db, it) } }

/** Every page, by its address. */
internal suspend fun AppDatabase.places(): List<HistoryPlace> =
    writer.read { HistoryPlace.fetchAll(it, "SELECT ${HistoryPlace.table.projection} FROM historyPlace ORDER BY url") }

internal suspend fun AppDatabase.count(table: String): Long = writer.read { it.long("SELECT count(*) FROM $table") }

internal val List<PageCandidate>.urls get() = map { it.url }

/** One of the files of the iPhone's rules for storage. */
internal fun storageContract(name: String): Map<*, *> = JsonText(File(System.getProperty("plain.vectors"), name).readText()).read() as Map<*, *>

/** The search as it was before the index by frecency: it reads every match and sorts. Slow, and plain to see that it is right. */
internal object PlainSearch {
    /** iOS's first index of history, over what is there. */
    fun prepare(db: Database) {
        db.execute(
            "CREATE VIRTUAL TABLE historySearch USING fts5(title, address, content='historyPlace', content_rowid='id', " +
                "tokenize='unicode61 remove_diacritics 2')",
        )
        db.execute("INSERT INTO historySearch(historySearch) VALUES('rebuild')")
    }

    fun matches(db: Database, typed: String, limit: Int): List<String> {
        val query = HistoryQuery(typed)
        val pattern = query.pattern ?: return emptyList()
        return db.fetchAll(
            "SELECT p.url FROM historySearch s JOIN historyPlace p ON p.id = s.rowid WHERE historySearch MATCH ? " +
                "ORDER BY (p.address LIKE ? ESCAPE '\\') DESC, p.frecency DESC, p.searchOrder",
            arguments(pattern, query.addressLike),
        ) { it.text(0)!! }.distinctBy(com.plainbrowser.core.browsercore.AddressBarSuggestions::addressKey).take(limit)
    }
}

/** A history as a person leaves it, always the same: few hosts with most pages, words that repeat (iOS: `OmniboxPerformanceTests.seed`). */
internal class SeededHistory(seed: Int) {
    val random = Random(seed)
    private val syllables = listOf("ka", "lo", "mi", "ne", "ru", "ta", "vo", "zi", "pe", "sa", "do", "fu", "gri", "hel", "jun", "bro", "cle", "dra", "fen", "mor")
    val words = listOf(
        "github", "google", "youtube", "news", "swift", "apple", "developer", "wikipedia", "reddit", "amazon", "docs", "music", "maps", "mail", "weather",
        "recipes", "stack", "overflow", "medium", "twitter", "ui", "kit", "documentation", "tutorial", "guide", "review", "sports", "video", "shop", "travel",
    ) + List(3_970) { List(random.nextInt(2, 5)) { syllables.random(random) }.joinToString("") }

    /** The first words far more often than the last. */
    private fun word() = words[(words.size.toDouble().pow(random.nextDouble()).toInt() - 1).coerceIn(words.indices)]

    fun fill(db: Database, pages: Int) {
        val insert = db.cachedStatement("INSERT INTO historyPlace (url, address, title, visitCount, lastVisitedAt, frecency) VALUES (?, ?, ?, ?, ?, ?)")
        val seen = HashSet<String>()
        while (seen.size < pages) {
            val host = word() + "." + listOf("com", "org", "net", "io", "dev", "co.uk").random(random)
            val path = List(random.nextInt(4)) { word() }.joinToString("/")
            // One page in twenty is a site's own, up to as many as there are hosts for.
            val isSite = seen.size % 20 == 0 && seen.size < 100_000
            val address = if (isSite) host else "$host/$path${if (path.isEmpty()) "" else "-"}${random.nextInt(1_000)}"
            if (!seen.add(address)) continue
            val title = List(random.nextInt(2, 8)) { word().replaceFirstChar(Char::uppercase) }.joinToString(" ")
            val last = t0 - (365 * random.nextDouble()).days
            var frecency: Double? = null
            val visits = random.nextInt(1, 21)
            repeat(visits) { frecency = Frecency.adding(last, to = frecency) }
            insert.execute(arguments("https://www.$address", OpenTabSearch.searchableAddress("https://www.$address"), title, visits, last, frecency))
        }
    }

    /** Every beginning of common and rare words, two words, hosts with a dot and a path, capitals, and what is not there. */
    fun typed(): List<String> {
        val some = words.take(30) + List(30) { words[random.nextInt(30, words.size)] }
        return some.flatMap { word -> (1..minOf(8, word.length)).map(word::take) } +
            List(40) { words[random.nextInt(300)] + " " + words[random.nextInt(300)].let { it.take(random.nextInt(1, it.length + 1)) } } +
            listOf("github.co", "github.com/", "github.com/swift", "GitHub", "SWI", "https://www.git", "www.you", "zzzz", "q", "0")
    }
}

internal fun Database.plan(sql: String, vararg values: Any?): List<String> =
    fetchAll("EXPLAIN QUERY PLAN $sql", arguments(*values)) { it.text(3).orEmpty() }

internal fun Database.uses(): Map<String, Double?> = fetchAll("SELECT url, useCount FROM inputHistory") { it.text(0)!! to it.doubleOrNull(1) }.toMap()
