package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.AddressBarSuggestion
import com.plainbrowser.core.browsercore.AddressBarSuggestions
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.sqlite.DatabaseException
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** iOS's `ReadingListTests`, and what `ShareSavesTests` says of `keepShared`. */
class ReadingListTests {
    private val url = "https://news.example/a"

    private fun page(path: String, title: String?, copy: String? = null) =
        SavedPage("https://news.example/$path", title, "News", "First lines", copy?.encodeToByteArray(), copy?.length)

    @Test fun savingIsUnreadNewestFirstAndSavingAgainMovesItUp() = inMemory { database ->
        val first = database.saveForLater(page("a", "Alpha"), t0 - 60.seconds)
        database.saveForLater(page("b", "Beta"), t0)
        assertEquals(listOf("Beta", "Alpha"), database.readingList().map { it.title })
        // Those that were read come after.
        database.setReadingListItemRead(database.readingListItem("https://news.example/b")!!.id!!, t0)
        assertEquals(listOf("Alpha" to false, "Beta" to true), database.readingList().map { it.title to it.isRead })
        assertTrue(database.hasUnreadReadingList())
        database.setReadingListItemRead(first.id!!, t0 + 1.seconds)
        assertEquals(listOf("Alpha", "Beta"), database.readingList().map { it.title }, "the last read first")
        assertFalse(database.hasUnreadReadingList())

        val again = database.saveForLater(page("a", "Alpha 2"), t0 + 60.seconds)
        assertEquals(first.id, again.id)
        assertEquals(listOf("Alpha 2" to false, "Beta" to true), database.readingList().map { it.title to it.isRead })
        assertEquals(1, database.readingList(limit = 1).size)
    }

    @Test fun savingAgainKeepsWhatItHasNoValueFor() = inMemory { database ->
        database.saveForLater(page("a", "Alpha", "text"), t0)
        val again = database.saveForLater(SavedPage(url, " \n"), t0 + 1.seconds)
        assertEquals(listOf("Alpha", "News", "First lines", 4), again.run { listOf(title, siteName, excerpt, copyLength) })
        assertEquals(again, database.readingListItem(url))
    }

    @Test fun theCopyRoundTripsCompressedAndGoesWithItsItem() = inMemory { database ->
        val article = "<p>Plain words for a long read.</p>".repeat(500)
        val item = database.saveForLater(page("a", "Alpha", article))
        assertEquals(maxOf(1, (article.length / 1250.0).roundToInt()), item.readingMinutes)
        assertArrayEquals(article.encodeToByteArray(), database.savedCopy(url))
        val stored = database.writer.read { it.long("SELECT length(data) FROM readingListCopy") }
        assertTrue(stored < article.length / 4, "$stored bytes")
        // Now without an article: the copy stays.
        database.saveForLater(page("a", "Alpha"))
        assertArrayEquals(article.encodeToByteArray(), database.savedCopy(url))
        assertNull(database.savedCopy("https://news.example/none"))
        database.removeFromReadingList(url)
        assertNull(database.readingListItem(url))
        assertEquals(0, database.count("readingListCopy"))
    }

    @Test fun aPageWithoutACopyHasNoMinutes() = inMemory { database ->
        val item = database.saveForLater(page("a", "Alpha"))
        assertEquals(listOf(false, null), listOf(item.hasCopy, item.readingMinutes))
        assertEquals(1, database.saveForLater(page("a", "Alpha", "")).readingMinutes)
    }

    /** From a later version, or damaged. It fails here and the page is shown from the web. */
    @Test fun aCopyPackedInAnUnknownWayIsRefused() = inMemory { database ->
        database.saveForLater(page("a", "Alpha", "text"))
        // The first is a whole copy under another number.
        for (damaged in listOf("CAST(x'02' || substr(data, 2) AS BLOB)", "x''", "x'01ffff'")) {
            database.writer.write { it.execute("UPDATE readingListCopy SET data = $damaged") }
            val _ = assertThrowsSuspending<java.io.IOException> { val _ = database.savedCopy(url) }
        }
    }

    @Test fun searchMatchesTitleAndAddressWithDiacriticsFolded() = inMemory { database ->
        database.saveForLater(page("cafe-guide", "Le Guide du Café"))
        database.saveForLater(page("tides", "How Tides Work"))
        for ((typed, titles) in listOf("cafe" to listOf("Le Guide du Café"), "news.example/tid" to listOf("How Tides Work"), "nothing" to listOf(), "\"" to listOf())) {
            assertEquals(titles, database.readingList(typed).map { it.title }, typed)
        }
        database.removeFromReadingList("https://news.example/tides")
        assertEquals(0, database.readingList("tides").size)
    }

    @Test fun marksReadOnlyWhenUnreadAndRemovesById() = inMemory { database ->
        val item = database.saveForLater(page("a", "Alpha"))
        val readAt = Instant.fromEpochSeconds(1_000_000)
        database.markReadingListRead(url, readAt)
        database.markReadingListRead(url, readAt + 500.seconds)
        assertEquals(readAt, database.readingListItem(url)?.readAt, "the first time counts")
        database.setReadingListItemRead(item.id!!, null)
        assertFalse(database.readingListItem(url)!!.isRead)
        database.removeReadingListItem(item.id)
        assertEquals(0, database.readingList().size)
    }

    @Test fun tellsOfItsChangesAndOfNoOtherList() = inMemory { database ->
        val told = Channel<Unit>(Channel.UNLIMITED)
        val watch = launch { database.readingListChanges().collect(told::send) }
        told.receive()
        val item = database.saveForLater(page("a", "Alpha"))
        withTimeout(5_000) { told.receive() }
        database.addFavorite(url, "A")
        assertNull(withTimeoutOrNull(200) { told.receive() })
        database.removeReadingListItem(item.id!!)
        withTimeout(5_000) { told.receive() }
        watch.cancel()
    }

    @Test fun marksReadBothListsInOneRead() = inMemory { database ->
        assertEquals(PageMarks(isFavorite = false, isSaved = false), database.marks(url))
        database.addFavorite(url, "A")
        assertEquals(PageMarks(isFavorite = true, isSaved = false), database.marks(url))
        database.saveForLater(page("a", "Alpha"))
        assertEquals(PageMarks(isFavorite = true, isSaved = true), database.marks(url))
    }

    @Test fun unreadSavedPagesRankRightAfterFavoritesInTheAddressBar() = inMemory { database ->
        database.apply(List(10) { change("https://ocean.example/tides-often", "Tides Often") })
        val slow = "https://slow.example/tides"
        database.saveForLater(SavedPage(slow, "Tides, Slowly"))
        val read = database.saveForLater(SavedPage("https://done.example/tides", "Tides Done"))
        database.setReadingListItemRead(read.id!!, t0)
        val found = database.addressBarCandidates("tides")
        assertEquals(listOf("Tides, Slowly" to true, "Tides Done" to false), found.saved.map { it.title to it.isSaved })
        val merged = AddressBarSuggestions.merge("tides", found.history, found.favorites, found.saved, searches = emptyList())
        assertEquals(AddressBarSuggestion.Page(slow, "Tides, Slowly", isFavorite = false, isSaved = true), merged.first())
        assertEquals(1, database.addressBarCandidates("tides", historyLimit = 1).saved.size)
    }

    /** A save that is done once more after a restart, and one that comes later than a newer one. */
    @Test fun aSharedPageIsKeptOnce() = inMemory { database ->
        val date = t0 + 1_600.microseconds
        val item = database.keepShared(url, "Alpha", date)
        database.markReadingListRead(url, t0 + 5.seconds)
        for (early in listOf(date, t0 - 60.seconds)) {
            val again = database.keepShared(url, "Other", early)
            assertEquals(item.copy(addedAt = again.addedAt, readAt = t0 + 5.seconds), again)
        }
        val later = database.keepShared(url, null, t0 + 60.seconds)
        assertEquals(listOf(item.id, "Alpha", null, t0 + 60.seconds), later.run { listOf(id, title, readAt, addedAt) })
        assertEquals(1, database.count("readingListItem"))
    }

    /** Every save so far is in the database file itself. While somebody reads an older state it fails, and works later. */
    @Test fun aSaveIsMadeDurable() = withDatabase { database ->
        val reading = Signal()
        val release = Signal()
        val long = async(Dispatchers.IO) {
            database.writer.read {
                val _ = it.long("SELECT count(*) FROM readingListItem")
                reading.fire()
                release.await()
            }
        }
        reading.await()
        database.keepShared(url, "Alpha", t0)
        val _ = assertThrowsSuspending<DatabaseException> { database.makeDurable() }
        release.fire()
        long.await()
        database.makeDurable()
        assertEquals("Alpha", database.readingListItem(url)?.title)
    }

    @Test fun theListHasALimit() = inMemory { database ->
        assertEquals(1000, FixedChoices.readingListLimit)
        database.writer.write { db ->
            for (at in 0..1000) ReadingListItem.save(db, ReadingListItem("https://$at.example/", "$at.example", title = "Page", addedAt = t0 + at.seconds))
        }
        for (list in listOf(database.readingList(), database.readingList("page"))) {
            assertEquals(1000, list.size)
            assertEquals("https://1.example/", list.last().url)
        }
        for (limit in listOf(0, -1)) assertEquals(emptyList<Any>(), database.readingList(limit = limit))
    }

    /** The article of the first takes long to pack. */
    @Test fun savesOfOnePageKeepTheirOrder() = inMemory { database ->
        val article = Random(1).nextBytes(4_000_000)
        val first = launch(Dispatchers.IO, CoroutineStart.UNDISPATCHED) { database.saveForLater(SavedPage(url, "First", copy = article, copyLength = 7), t0) }
        database.saveForLater(SavedPage(url, "Second"), t0 + 1.seconds)
        first.join()
        val item = database.readingListItem(url)!!
        assertEquals(listOf("Second", t0 + 1.seconds, 7), listOf(item.title, item.addedAt, item.copyLength))
        assertArrayEquals(article, database.savedCopy(url))
    }
}
