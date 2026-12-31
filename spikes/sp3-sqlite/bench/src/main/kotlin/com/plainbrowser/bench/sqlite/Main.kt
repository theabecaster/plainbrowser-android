package com.plainbrowser.bench.sqlite

import com.plainbrowser.core.sqlite.DatabasePool
import com.plainbrowser.core.sqlitenative.NativeFunction
import com.plainbrowser.core.sqlitenative.SQLiteNative
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** `<folder> <what>...`: fill, gate, ahead, back (as ahead, the ways in the reverse order), or search, rows, cache, hooks, or all of these four. Data is made in the folder once and used again. */
fun main(args: Array<String>) {
    val folder = File(args[0]).also { it.mkdirs() }
    val what = args.drop(1).ifEmpty { listOf("search", "rows", "cache", "hooks") }
    val file = File(folder, "history.sqlite")
    val data = Data(100_000)
    data.fill(file)
    println("${System.getProperty("java.vm.name")} ${System.getProperty("java.vm.version")}, SQLite ${SQLiteNative.version()}, load ${load()}")
    val keystrokes = data.typed.flatMap { text -> (1..text.length).map(text::take) }
    if ("gate" in what) gate(file, data.typed, keystrokes)
    if ("ahead" in what) ahead(file, data.typed, Ahead.entries)
    if ("back" in what) ahead(file, data.typed, Ahead.entries.reversed())
    if ("search" in what) search(file.path, keystrokes)
    if ("rows" in what) rows(file.path)
    if ("cache" in what) cache(file.path, keystrokes)
    if ("hooks" in what) hooks(folder)
    println("done, load ${load()}")
}

private fun load() = runCatching { File("/proc/loadavg").readText().trim() }.getOrElse {
    // Android has no such class.
    runCatching { "%.1f".format(java.lang.management.ManagementFactory.getOperatingSystemMXBean().systemLoadAverage) }.getOrDefault("not known")
}

private fun ms(nanoseconds: Long) = "%.3f".format(nanoseconds / 1e6)

private fun LongArray.at(share: Double) = this[((size - 1) * share).toInt()]

/** Percentiles of one run of times, in milliseconds. */
private class Run(times: LongArray, /** How many reads each reader beside it ended meanwhile. */ val beside: List<Long>) {
    val sorted: LongArray = times.sortedArray()
    val p50 = sorted.at(0.50)
    val p95 = sorted.at(0.95)
    val p99 = sorted.at(0.99)
    val max = sorted.last()
}

private fun spread(runs: List<Run>, of: (Run) -> Long): String {
    val values = runs.map(of).sorted()
    return "${ms(values[values.size / 2])} (${ms(values.first())} to ${ms(values.last())})"
}

private const val RUNS = 5

// MARK: Search beside two busy readers

private fun search(path: String, keystrokes: List<String>) {
    println("\nsearch: ${keystrokes.size} keystrokes a round, two readers busy, $RUNS runs; median of runs (lowest to highest), ms")
    val sources = listOf<() -> Source>(
        { PlainSource("Plain", DatabasePool.bootstrapOpen(path)) }, { AndroidxSource(path) },
    )
    val results = LinkedHashMap<String, MutableList<Run>>()
    var expected: Int? = null
    for (run in 1..RUNS) for (open in sources) {
        val source = open()
        results.getOrPut(source.name) { mutableListOf() } += beside(source) { reads -> measureSearch(source, keystrokes, rounds = 3, reads) { found ->
            check(expected == null || expected == found) { "${source.name} finds other pages" }
            expected = found
        } }
        source.close()
    }
    for ((name, runs) in results) {
        println("  %-26s p50 %s  p95 %s  p99 %s  max %s  reads beside %s".format(name, spread(runs, Run::p50), spread(runs, Run::p95), spread(runs, Run::p99), spread(runs, Run::max),
            runs.flatMap(Run::beside).let { "${it.min()} to ${it.max()}" }))
    }
}

/** Runs [measure] while two coroutines read the History screen without a pause. It can ask how many reads each has done. */
private fun beside(source: Source, measure: suspend (reads: () -> List<Long>) -> Run): Run = runBlocking(Dispatchers.Default) {
    val stop = AtomicBoolean()
    val reads = List(2) { AtomicLong() }
    val busy = List(2) { reader ->
        launch {
            var turn = 0
            while (!stop.get()) {
                source.read { db ->
                    if ((turn++ + reader) % 2 == 0) db.all(HistorySearch.NEWEST, 200, read = HistoryVisit.read)
                    else db.all(HistorySearch.VISITS, "\"${"ab"[reader % 2]}${"nre"[turn % 3]}\"*", 200, read = HistoryVisit.read)
                }
                reads[reader].incrementAndGet()
            }
        }
    }
    val run = async { measure { reads.map(AtomicLong::get) } }.await()
    stop.set(true)
    busy.forEach { it.join() }
    run
}

private suspend fun measureSearch(
    source: Source, keystrokes: List<String>, rounds: Int, reads: () -> List<Long>, found: (Int) -> Unit,
): Run {
    val times = LongArray(keystrokes.size * rounds)
    // One round to warm up; what a cold start costs is a question for the phone.
    var hash = 0
    var before = emptyList<Long>()
    for (round in 0..rounds) for ((index, typed) in keystrokes.withIndex()) {
        if (round == 1 && index == 0) before = reads()
        val start = System.nanoTime()
        val titles = source.read { HistorySearch.search(it, typed) }
        if (round > 0) times[(round - 1) * keystrokes.size + index] = System.nanoTime() - start
        else hash = hash * 31 + titles.hashCode()
    }
    val beside = reads().zip(before) { after, first -> after - first }
    check(beside.all { it > 0 }) { "a reader stood still while the search was measured: $beside" }
    found(hash)
    return Run(times, beside)
}

// MARK: Gate G4: the search as the app has it, cold and then warm

/** Drops the file from the system's memory with the program beside it (`evict`), and returns the share of its pages that stayed there. */
private fun evict(file: File): Double {
    val program = checkNotNull(System.getProperty("evict")) { "-Devict=<program>" }
    val process = ProcessBuilder(program, file.path, file.path + "-wal").redirectErrorStream(true).start()
    val said = process.inputStream.bufferedReader().readText().trim()
    check(process.waitFor() == 0) { "evict failed: $said" }
    val (left, all) = said.split(" ").map(String::toDouble)
    return left / all
}

private fun gate(file: File, typed: List<String>, keystrokes: List<String>) {
    val limit = 16.0
    val settings = DatabasePool.bootstrapOpen(file.path)
    // The app's own pool sets up each connection, and nothing is set here.
    val values = settings.bootstrapRead { db ->
        listOf("journal_mode", "synchronous", "cache_size", "mmap_size", "page_size", "secure_delete", "foreign_keys").map { name ->
            "$name ${db.fetchOne("PRAGMA $name") { it.text(0) }}"
        }
    }
    val options = settings.bootstrapRead { db -> db.fetchAll("PRAGMA compile_options") { it.text(0)!! } }
    settings.bootstrapClose()
    println("\na reader of the app's DatabasePool: ${values.joinToString()}; file ${file.length() / 1_000_000} MB")
    println("built with: ${options.joinToString(" ")}")

    // Cold: for each word a new pool, and the file read from the phone's storage. Typed a letter at a time, with no reader beside it.
    val first = ArrayList<Long>()
    val every = ArrayList<Long>()
    val stayed = ArrayList<Double>()
    for (word in typed) {
        stayed += evict(file)
        val source = PlainSource("cold", DatabasePool.bootstrapOpen(file.path))
        runBlocking {
            for (length in 1..word.length) {
                val start = System.nanoTime()
                source.read { HistorySearch.search(it, word.take(length)) }
                val time = System.nanoTime() - start
                if (length == 1) first += time
                every += time
            }
        }
        source.close()
    }
    println("cold: ${typed.size} words, the file's pages still in memory before a word: at most ${"%.1f".format(stayed.max() * 100)} %")
    for ((name, times) in listOf("first letter, reader opened" to first, "every letter" to every)) {
        val run = Run(times.toLongArray(), emptyList())
        println("  %-28s p50 %s  p95 %s  p99 %s  max %s ms".format(name, ms(run.p50), ms(run.p95), ms(run.p99), ms(run.max)))
    }

    // Warm: beside two readers that never pause, as G4 says. First as the app is, then with the cache AP-212 proposes.
    val cold = Run(every.toLongArray(), emptyList()).p95 / 1e6
    println("G4, p95 against %.0f ms: cold %.3f %s".format(limit, cold, if (cold <= limit) "PASS" else "FAIL"))
    for ((name, size) in listOf("as the app is" to null, "cache_size 2,000 KiB" to 2_000)) {
        val pool = DatabasePool.bootstrapOpen(file.path) { db -> if (size != null) db.execute("PRAGMA cache_size = -$size") }
        val source = PlainSource("warm", pool)
        val runs = List(RUNS) { beside(source) { reads -> measureSearch(source, keystrokes, rounds = 3, reads) {} } }
        val used = pool.bootstrapRead { it.fetchOne("PRAGMA cache_size") { row -> row.text(0) } }
        val open = File("/proc/self/fd").listFiles().orEmpty().count { runCatching { it.canonicalPath == file.canonicalPath }.getOrDefault(false) }
        source.close()
        println("warm, $name (cache_size $used): ${keystrokes.size * 3} letters a run, two readers busy, $RUNS runs, median (lowest to highest); $open connections open at the end")
        println("  p50 ${spread(runs, Run::p50)}  p95 ${spread(runs, Run::p95)}  p99 ${spread(runs, Run::p99)}  max ${spread(runs, Run::max)} ms")
        val warm = runs.maxOf(Run::p95) / 1e6
        println("G4, p95 against %.0f ms: warm, worst run %.3f %s".format(limit, warm, if (warm <= limit) "PASS" else "FAIL"))
    }
}

// MARK: The cold file, with and without the reading ahead at the focus

/** What is read before the first letter. Its end is waited for: a person needs longer from the tap to the first letter. */
private enum class Ahead(val said: String) { Nothing("nothing ahead"), Leads("historyLead ahead"), LeadsAndSearch("historyLead and one search ahead") }

private const val LEADS_SQL = "SELECT count(substr(block, -1)) FROM historyLead_data"

private fun ahead(file: File, typed: List<String>, order: List<Ahead>) {
    val first = Ahead.entries.associateWith { ArrayList<Long>() }
    val every = Ahead.entries.associateWith { ArrayList<Long>() }
    val took = Ahead.entries.associateWith { ArrayList<Long>() }
    val again = ArrayList<Long>()
    val slow = ArrayList<Pair<Long, String>>()
    var stayed = 0.0
    // Each word in all three ways, one way further at the front for each word.
    for ((at, word) in typed.withIndex()) for (turn in order.indices) {
        val way = order[(at + turn) % order.size]
        stayed = maxOf(stayed, evict(file))
        val source = PlainSource("cold", DatabasePool.bootstrapOpen(file.path))
        runBlocking {
            suspend fun time(body: suspend () -> Unit): Long = System.nanoTime().let { start -> body(); System.nanoTime() - start }
            suspend fun leads() = source.read { db -> check(db.all(LEADS_SQL) { it.long(0) }.single() > 0) }
            if (way != Ahead.Nothing) took.getValue(way) += time {
                leads()
                // A letter that begins no word typed here.
                if (way == Ahead.LeadsAndSearch) source.read { HistorySearch.search(it, "zq") }
            }
            for (length in 1..word.length) {
                val time = time { source.read { HistorySearch.search(it, word.take(length)) } }
                if (length == 1) first.getValue(way) += time
                every.getValue(way) += time
                if (way == Ahead.LeadsAndSearch) slow += time to word.take(length)
            }
            if (way == Ahead.Leads) again += time { leads() }
        }
        source.close()
    }
    println("cold: ${typed.size} words in each way, the file's pages still in memory before a word: at most ${"%.1f".format(stayed * 100)} %")
    fun say(name: String, times: List<Long>) = Run(times.toLongArray(), emptyList()).let {
        println("  %-46s p50 %s  p95 %s  p99 %s  max %s ms".format(name, ms(it.p50), ms(it.p95), ms(it.p99), ms(it.max)))
    }
    for (way in Ahead.entries) {
        say("${way.said}, first letter", first.getValue(way))
        say("${way.said}, every letter", every.getValue(way))
        if (way != Ahead.Nothing) say("${way.said}, the reading itself", took.getValue(way))
    }
    say("historyLead once more, in memory", again)
    println("the slowest twentieth of the letters, with one search ahead: " + slow.sortedByDescending { it.first }.take(slow.size / 20).joinToString { (time, text) -> "${ms(time)} <$text>" })
}

// MARK: Rows

private fun rows(path: String) {
    println("\nrows: the five columns of the newest visits, not decoded, one read alone, $RUNS runs; median of runs (lowest to highest), microseconds")
    // One layer at a time: two copies of SQLite in one process break each other's file locks.
    val sources = listOf<() -> Source>(
        { PlainSource("Plain", DatabasePool.bootstrapOpen(path)) },
        { AndroidxSource(path) },
    )
    for (count in listOf(20, 1_000)) {
        val medians = LinkedHashMap<String, MutableList<Double>>()
        val repeats = if (count == 20) 20_000 else 1_500
        // The first run warms up and is not kept.
        for (run in 0..RUNS) for (open in sources) {
            val source = open()
            val median = runBlocking {
                source.read { db ->
                    val times = LongArray(repeats) {
                        val start = System.nanoTime()
                        val list = db.all(HistorySearch.NEWEST, count) { Visit(it.long(0), it.text(1)!!, it.text(2), it.text(3)!!, it.long(4)) }
                        check(list.size == count)
                        System.nanoTime() - start
                    }
                    times.sort()
                    times[repeats / 2] / 1e3
                }
            }
            source.close()
            if (run > 0) medians.getOrPut(source.name) { mutableListOf() } += median
        }
        val base = medians.values.first().sorted()[RUNS / 2]
        for ((name, values) in medians) {
            val sorted = values.sorted()
            println("  %5d rows  %-26s %.1f (%.1f to %.1f), %+.0f%% against Plain".format(
                count, name, sorted[RUNS / 2], sorted.first(), sorted.last(), (sorted[RUNS / 2] / base - 1) * 100,
            ))
        }
    }
}

private data class Visit(val id: Long, val url: String, val title: String?, val visitedAt: String, val kind: Long)

// MARK: cache_size

private fun cache(path: String, keystrokes: List<String>) {
    println("\ncache_size: the same search beside two readers, 3 runs; memory of one reader's cache after 2 rounds")
    val sizes = listOf(500, 1_000, 2_000, 4_000, 8_000, 16_000)
    val results = sizes.associateWith { mutableListOf<Run>() }
    val memory = HashMap<Int, Long>()
    repeat(3) {
        for (size in sizes) {
            val pool = DatabasePool.bootstrapOpen(path) { it.execute("PRAGMA cache_size = -$size") }
            val source = PlainSource("", pool)
            results.getValue(size) += beside(source) { reads -> measureSearch(source, keystrokes, rounds = 2, reads) {} }
            memory[size] = runBlocking { pool.read { it.cacheBytes } }
            source.close()
        }
    }
    for ((size, runs) in results) {
        println("  %6d KiB  p50 %s  p95 %s  p99 %s  cache %d KiB".format(size, spread(runs, Run::p50), spread(runs, Run::p95), spread(runs, Run::p99), memory.getValue(size) / 1024))
    }
}

// MARK: Hooks

private fun hooks(folder: File) {
    println("\nhooks: 20,000 inserts into a table with a trigger, in one transaction, $RUNS runs; nanoseconds for a row")
    class Case(val name: String, val hooks: Boolean, val observed: List<String>, val function: Boolean)
    val cases = listOf(
        Case("no hooks", false, emptyList(), false),
        Case("hooks, nothing observed", true, emptyList(), false),
        Case("hooks, this table observed", true, listOf("t", "log"), false),
        Case("hooks, 8 tables observed", true, List(6) { "table$it" } + listOf("t", "log"), false),
        Case("as before, and a Kotlin function in the trigger", true, List(6) { "table$it" } + listOf("t", "log"), true),
    )
    val results = cases.associateWith { mutableListOf<Double>() }
    for (run in 0..RUNS) for (case in cases) {
        val file = File(folder, "hooks.sqlite")
        listOf("", "-wal", "-shm", "-journal").forEach { File(file.path + it).delete() }
        val time = inserts(file.path, case.hooks, case.observed, case.function)
        if (run > 0) results.getValue(case) += time
        listOf("", "-wal", "-shm", "-journal").forEach { File(file.path + it).delete() }
    }
    for ((case, values) in results) {
        val sorted = values.sorted()
        println("  %-50s %.0f (%.0f to %.0f)".format(case.name, sorted[RUNS / 2], sorted.first(), sorted.last()))
    }
}

private fun inserts(path: String, hooks: Boolean, observed: List<String>, function: Boolean): Double {
    val out = LongArray(3)
    check(SQLiteNative.open(path, 6, hooks, out) == 0)
    val db = out[0]
    fun prepare(sql: String): Long {
        check(SQLiteNative.prepare(db, sql.encodeToByteArray(), 0, true, out) == 0) { SQLiteNative.errorMessage(db) }
        return out[0]
    }
    fun run(sql: String) {
        val statement = prepare(sql)
        while (SQLiteNative.step(db, statement) == 100) {}
        SQLiteNative.finalizeStatement(statement)
    }
    if (function) check(SQLiteNative.createFunction(db, "plain_sync_tracking", 0, false, NativeFunction { 1L }) == 0)
    observed.forEachIndexed { slot, table -> SQLiteNative.setObservedTable(db, slot, table) }
    run("PRAGMA journal_mode = WAL")
    run("CREATE TABLE t (id INTEGER PRIMARY KEY, url TEXT, title TEXT)")
    run("CREATE TABLE log (id INTEGER PRIMARY KEY, row INTEGER)")
    val condition = if (function) "WHEN plain_sync_tracking() = 1" else "WHEN new.id > 0"
    run("CREATE TRIGGER logs AFTER INSERT ON t $condition BEGIN INSERT INTO log (row) VALUES (new.id); END")
    val insert = prepare("INSERT INTO t (url, title) VALUES (?, ?)")
    val count = 20_000
    val start = System.nanoTime()
    run("BEGIN")
    for (row in 0 until count) {
        SQLiteNative.bindText(insert, 1, "https://example.com/some/path/$row")
        SQLiteNative.bindText(insert, 2, "A title of the usual length")
        SQLiteNative.step(db, insert)
        SQLiteNative.reset(db, insert)
    }
    run("COMMIT")
    val time = (System.nanoTime() - start).toDouble() / count
    SQLiteNative.finalizeStatement(insert)
    check(SQLiteNative.close(db) == 0)
    return time
}
