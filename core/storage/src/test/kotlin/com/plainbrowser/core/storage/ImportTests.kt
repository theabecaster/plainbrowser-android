package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.Frecency
import com.plainbrowser.core.browsercore.VisitKind
import kotlin.math.ln
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** iOS's `ImportTests` and `ImportScenarios`. */
class ImportTests {
    private val batch = FixedChoices.importBatchSize
    private fun ago(days: Double): Instant = t0 - (days * 86_400).seconds
    private fun page(url: String, title: String? = null, daysAgo: Double = 1.0, count: Long? = null) = ImportedPage(url, title, ago(daysAgo), count)

    @Test fun favoritesGoBehindTheOwnOnesAndNeverDouble() = inMemory { database ->
        database.addFavorite("https://mine.example/", "Mine")
        val imported = listOf(
            ImportedFavorite("https://mine.example", "Mine again"),
            ImportedFavorite("https://a.example/#/inbox", "Inbox"),
            ImportedFavorite("https://a.example/#/settings", "Settings"),
            ImportedFavorite("https://a.example/#/inbox", "Inbox twice"),
        )
        assertEquals(ImportedFavorites(2, 0), runCatching { database.importFavorites(imported) }.getOrElse { it })
        assertEquals(listOf("Mine" to 0, "Inbox" to 1, "Settings" to 2), database.favorites().map { it.title to it.position })
        assertEquals(ImportedFavorites(0, 0), database.importFavorites(imported), "the same file again")
        val more = listOf("b", "c", "d").map { ImportedFavorite("https://$it.example/", null) }
        assertEquals(ImportedFavorites(1, 2), database.importFavorites(listOf(imported[1]) + more, limit = 1))
        assertEquals("https://b.example/", database.favorites().last().url)
        assertEquals(ImportedFavorites(0, 0), database.importFavorites(emptyList()))
    }

    @Test fun theReadingListKeepsWhatIsSaved() = inMemory { database ->
        val saved = database.saveForLater(SavedPage("https://news.example/a", "Mine"), ago(1.0))
        database.setReadingListItemRead(saved.id!!, t0)
        val items = listOf(
            ImportedReadingItem("https://news.example/a", "Theirs", ago(9.0)),
            ImportedReadingItem("https://news.example/tides", "Tides, Slowly", ago(3.0)),
            ImportedReadingItem("https://news.example/read", "Opened", ago(4.0), ago(2.0)),
            ImportedReadingItem("https://news.example/tides", "Twice", ago(2.0)),
        )
        assertEquals(ImportWrite(2), runCatching { database.importReadingList(items) }.getOrElse { it })
        assertEquals(
            listOf(
                Triple("Mine", ago(1.0), t0), Triple("Tides, Slowly", ago(3.0), null), Triple("Opened", ago(4.0), ago(2.0)),
            ),
            database.readingList().sortedByDescending { it.addedAt }.map { Triple(it.title, it.addedAt, it.readAt) },
        )
        assertEquals(listOf("Tides, Slowly"), database.readingList("tides").map { it.title }, "found by a search")
        assertEquals(ImportWrite(0), database.importReadingList(items))
    }

    @Test fun historyKeepsItsDatesAndWeighsPagesByTheirVisits() = inMemory { database ->
        val pages = listOf(page("https://daily.example/", "Daily", 2.0, 40), page("https://once.example/", "Once", 2.0, 1))
        assertEquals(ImportWrite(2), database.importHistory(pages))
        assertEquals(listOf(ago(2.0), ago(2.0)), database.recentVisits(10).map { it.visitedAt })
        assertTrue(database.recentVisits(10).all { it.kind == VisitKind.Link })
        assertEquals("https://daily.example/", database.searchHistory("example").first().url)
        val (daily, once) = database.places()
        assertEquals(40, daily.visitCount)
        assertEquals("Daily", daily.title)
        assertEquals(ln(FixedChoices.importVisitWeightCap.toDouble()), daily.frecency - once.frecency, 1e-6, "the weight has a limit")
    }

    @Test fun theSameExportChangesNothingAndANewerOneReplacesIt() = inMemory { database ->
        val first = listOf(page("https://a.example/", "A", 5.0, 3))
        assertEquals(1, database.importHistory(first).added)
        assertEquals(0, database.importHistory(first).added)
        assertEquals(0, database.importHistory(listOf(first[0].copy(title = "x", date = first[0].date + 2.milliseconds))).added)
        assertEquals(1, database.importHistory(listOf(page("https://a.example/", "A new", 1.0, 5_000_000_000))).added)
        assertEquals(1, database.count("historyVisit"))
        val place = database.places().single()
        assertEquals("A new" to FixedChoices.importMaxVisitCount, place.title to place.visitCount, "replaced and held to the limit, never added")
        assertEquals(ago(1.0), place.lastVisitedAt)
        assertEquals(0, database.importHistory(first).added, "an older export")
        assertEquals(1, database.importHistory(listOf(page("https://b.example/", null, 1.0, 0))).added)
        assertEquals(1L, database.places().last().visitCount, "at least one")
    }

    @Test fun singleVisitsAreAddedOnceAndOwnOnesStay() = inMemory { database ->
        val own = HistoryVisit("https://a.example/", "Mine, newer", ago(1.0), VisitKind.Typed)
        database.apply(HistoryChange.Visit(own))
        val visits = listOf(page("https://a.example/", "Older", 3.0), page("https://a.example/", "Oldest", 4.0), page("https://a.example/", "Mine there", 1.0))
        assertEquals(2, database.importHistory(visits).added, "the moment of a visit of one's own is that visit")
        assertEquals(0, database.importHistory(visits).added)
        assertEquals(0, database.importHistory(listOf(visits[0].copy(date = visits[0].date - 2.milliseconds))).added)
        assertEquals(1, database.importHistory(listOf(visits[0].copy(date = visits[0].date - 3.milliseconds))).added)
        val place = database.places().single()
        assertEquals("Mine, newer" to 4L, place.title to place.visitCount)
        assertEquals(listOf(own), database.recentVisits(10).filter { it.kind == VisitKind.Typed }.map { it.copy(id = null) })
        assertEquals(1, database.importHistory(listOf(page("https://a.example/", "Counted", 1.0, 7))).added, "a count beside single visits")
        assertEquals(11L, database.places().single().visitCount)
    }

    @Test fun severalBatchesAreAllWrittenAndTold() = inMemory { database ->
        val pages = List(batch + 3) { ImportedPage("https://multi.example/p$it", "Page $it zebra", t0 + it.seconds, if (it % 2 == 0) it + 1L else null) }
        val told = ArrayList<Int>()
        assertEquals(ImportWrite(batch + 3), database.importHistory(pages, progress = told::add))
        assertEquals(listOf(batch, batch + 3), told)
        val places = database.places().associateBy { it.url }
        for (page in pages) {
            val place = places.getValue(page.url)
            assertEquals(Triple(page.title, page.count ?: 1L, page.date), Triple(place.title, place.visitCount, place.lastVisitedAt))
        }
        assertEquals(KeptCounts(0, batch + 3L, 0), database.keptCounts())
        assertTrue(database.searchHistory("zebra").isNotEmpty())
        val items = List(batch * 2 + 1) { ImportedReadingItem("https://r.example/$it", null, ago(1.0)) }
        assertEquals(ImportWrite(batch * 2 + 1), database.importReadingList(items))
        assertEquals(KeptCounts(0, batch + 3L, batch * 2 + 1L), database.keptCounts())
    }

    @Test fun aClearOfAPartKeepsTheWeightOfAnOlderImport() = inMemory { database ->
        assertEquals(1, database.importHistory(listOf(page("https://a.example/", "A", 10.0, 8))).added)
        database.apply(change("https://a.example/", "A"))
        database.history.clearHistory(t0 - 1.hours)
        val place = database.places().single()
        assertEquals(8L, place.visitCount)
        assertEquals(Frecency.adding(ago(10.0), 8.0, null), place.frecency, 1e-6)
        database.history.clearHistory(ago(11.0))
        assertEquals(KeptCounts(0, 0, 0), database.keptCounts())
    }

    @Test fun aDeleteEndsAnImportThatBeganBefore() = inMemory { database ->
        val begun = database.importGeneration()
        val pages = List(batch * 3) { page("https://p$it.example/") }
        // Between two batches: the first goes with the rest.
        val result = database.importHistory(pages, begun) { done -> if (done == batch) kotlinx.coroutines.runBlocking { database.history.clearHistory() } }
        assertEquals(ImportWrite(batch, ImportWrite.Stop.HISTORY_CLEARED), result)
        assertEquals(0L, database.count("historyVisit"))
        for (delete in listOf<suspend () -> Unit>({ database.history.deleteHistory("https://x.example/") }, { database.history.clearHistory(ago(0.5)) })) {
            val before = database.importGeneration()
            delete()
            assertEquals(ImportWrite(0, ImportWrite.Stop.HISTORY_CLEARED), database.importHistory(pages, before))
        }
        assertEquals(1, database.importHistory(pages.take(1)).added, "one that begins afterwards")
    }

    @Test fun aBatchWaitsBehindWhatTheRecorderWrites() = inMemory { database ->
        val begun = CompletableDeferred<Unit>()
        val mayEnd = CompletableDeferred<Unit>()
        val earlier = async { database.history.afterFlush { begun.complete(Unit); mayEnd.await() } }
        begun.await()
        // As far as it goes without a wait: it has its place in some line now.
        val import = async(start = CoroutineStart.UNDISPATCHED) { database.importHistory(listOf(page("https://a.example/"))) }
        // Had it gone to the writer at once, it would be written before this.
        database.writer.write { }
        assertEquals(0L, database.keptCounts().historyPages)
        mayEnd.complete(Unit)
        earlier.await()
        assertEquals(1, import.await().added)
    }

    @Test fun stoppingEndsItBetweenTwoBatches() = inMemory { database ->
        val pages = List(batch * 3) { page("https://p$it.example/", count = 1) }
        var done = 0
        assertEquals(ImportWrite(batch, ImportWrite.Stop.CANCELLED), database.importHistory(pages, isStopped = { done == batch }) { done = it })
        assertEquals(batch.toLong(), database.keptCounts().historyPages, "what is written stays")
        var asked = 0
        val items = List(batch * 3) { ImportedReadingItem("https://r.example/$it", null, ago(1.0)) }
        assertEquals(ImportWrite(batch * 2, ImportWrite.Stop.CANCELLED), database.importReadingList(items) { asked++ == 2 })
    }

    @Test fun aCancelLeavesWholeBatches() = inMemory { database ->
        val pages = List(batch * 3) { page("https://p$it.example/", count = 1) }
        val import = async { database.importHistory(pages) { coroutineContext.cancel() } }
        assertTrue(runCatching { import.await() }.exceptionOrNull() is CancellationException)
        assertEquals(batch.toLong(), database.keptCounts().historyPages)
    }

    @Test fun aFailureLeavesTheBatchesBeforeItAndIsTheCallers() = inMemory { database ->
        val pages = List(batch + 2) { page("https://p$it.example/") }
        database.writer.write {
            it.execute("CREATE TEMP TRIGGER broken BEFORE INSERT ON main.historyVisit WHEN new.url = 'https://p${batch + 1}.example/' BEGIN SELECT RAISE(ABORT, 'no room'); END")
        }
        assertTrue(runCatching { database.importHistory(pages) }.isFailure)
        assertEquals(batch.toLong(), database.count("historyVisit"), "nothing of the batch that failed")
        assertNull(database.places().find { it.url == "https://p$batch.example/" })
        database.writer.write { it.execute("DROP TRIGGER temp.broken") }
        assertEquals(2, database.importHistory(pages).added, "and again: only what was missing")
    }
}
