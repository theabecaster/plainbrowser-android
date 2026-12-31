package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.SharedPage
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** iOS's `ShareSavesTests`, without its files, and the table of plan 04, D15: each step fails or ends the process, then the screen comes back. */
class ShareSavesTests {
    private val a = "https://example.com/articles/the-long-way-home"
    private val b = "https://swift.org/blog"
    private val t0 = Instant.fromEpochMilliseconds(1_765_000_000_123)

    private fun page(url: String = a, title: String? = "A", at: Instant = t0) = SharedPage.of(url, title, at)!!

    private suspend fun AppDatabase.has(place: SharePlace, url: String = a) = marks(url).let { if (place == SharePlace.ReadingList) it.isSaved else it.isFavorite }
    private suspend fun AppDatabase.remove(place: SharePlace, url: String = a) = if (place == SharePlace.ReadingList) removeFromReadingList(url) else removeFavorite(url)

    /** While somebody reads an older state nothing can be made durable. */
    private suspend fun CoroutineScope.withoutSync(database: AppDatabase, body: suspend () -> Unit) {
        val (reading, release) = Signal() to Signal()
        val long = async(Dispatchers.IO) {
            database.writer.read {
                val _ = it.long("SELECT count(*) FROM favorite")
                reading.fire()
                release.await()
            }
        }
        reading.await()
        try {
            body()
        } finally {
            release.fire()
            long.await()
        }
    }

    private suspend fun AppDatabase.pages(most: Long?) = writer.writeWithoutTransaction { db ->
        db.execute("PRAGMA max_page_count = ${most ?: 1_000_000}")
    }

    @Test fun eachPlaceTakesThePageWithTheTimeOfTheShare() = withDatabase { database ->
        val saves = ShareSaves { database }
        database.addFavorite("https://first.example/", "First")
        assertEquals(ShareAnswer.Added, saves.save(page(title = "  The long way home "), SharePlace.ReadingList))
        assertEquals(ShareAnswer.Added, saves.save(page(b, "Swift Blog"), SharePlace.Favorites))
        assertEquals(ShareAnswer.Added, saves.save(page(a, null), SharePlace.Favorites))
        assertEquals(listOf("The long way home", t0, false), database.readingListItem(a)!!.run { listOf(title, addedAt, isRead) })
        assertEquals(listOf("First", "Swift Blog", null), database.favorites().map { it.title })
        assertFalse(database.has(SharePlace.ReadingList, b))
    }

    @Test fun theSameShareTwiceChangesNothing() = withDatabase { database ->
        database.addFavorite(b, "Mine")
        for (place in SharePlace.entries) {
            val (url, page) = if (place == SharePlace.ReadingList) a to page() else b to page(b, "Shared")
            assertEquals(ShareAnswer.Added, ShareSaves { database }.save(page, place))
            if (place == SharePlace.ReadingList) database.markReadingListRead(url, t0 + 10.seconds)
            // The process has ended and noted nothing: the person taps again.
            assertEquals(ShareAnswer.Added, ShareSaves { database }.save(page, place))
        }
        assertEquals(listOf(a to t0 + 10.seconds), database.readingList().map { it.url to it.readAt })
        assertEquals(listOf(b to "Mine"), database.favorites().map { it.url to it.title })
    }

    @Test fun aLaterShareMovesThePageUpAndMakesItUnread() = withDatabase { database ->
        val saves = ShareSaves { database }
        saves.save(page(), SharePlace.ReadingList)
        saves.save(page(b, at = t0 + 1.seconds), SharePlace.ReadingList)
        database.markReadingListRead(a, t0 + 2.seconds)
        assertEquals(listOf(b, a), database.readingList().map { it.url })
        saves.save(page(title = null, at = t0 + 3.seconds), SharePlace.ReadingList)
        assertEquals(listOf(a to null, b to null), database.readingList().map { it.url to it.readAt })
        assertEquals("A", database.readingListItem(a)?.title)
    }

    /** Only the sync is due again: what the person removed meanwhile stays away, also for a screen that was made anew. */
    @Test fun aPageThatWasStoredIsNeverStoredAgain() {
        for (place in SharePlace.entries) for (isNewProcess in listOf(false, true)) withDatabase { database ->
            var saves = ShareSaves { database }
            val page = page()
            assertEquals(emptySet<SharePlace>(), saves.stored(page.share))
            withoutSync(database) {
                assertEquals(ShareAnswer.Failed, saves.save(page, place), "it is not said to be added")
                assertTrue(database.has(place))
                database.remove(place)
                assertEquals(ShareAnswer.Failed, saves.save(page, place))
                assertFalse(database.has(place))
            }
            val noted = saves.stored(page.share)
            assertEquals(setOf(place), noted)
            if (isNewProcess) saves = ShareSaves { database }
            // A screen that was made anew in the same process may bring a note from before the save.
            saves.restore(page.share, if (isNewProcess) noted else emptySet())
            assertEquals(ShareAnswer.Added, saves.save(page, place))
            assertFalse(database.has(place), "$place, a new process: $isNewProcess")
            // The other place was never asked for, and another share of the page is a wish of its own.
            assertEquals(ShareAnswer.Added, saves.save(page, SharePlace.entries.first { it != place }))
            assertTrue(database.has(SharePlace.entries.first { it != place }))
            assertEquals(ShareAnswer.Added, saves.save(page(at = t0 + 1.seconds), place))
            assertTrue(database.has(place))
        }
    }

    @Test fun aFullDiskIsSaidAndTheNextTryStores() = withDatabase { database ->
        val saves = ShareSaves { database }
        for (place in SharePlace.entries) {
            val url = "https://example.com/?$place=" + "a".repeat(60_000)
            val page = page(url)
            database.pages(most = 1)
            assertEquals(ShareAnswer.DiskFull, saves.save(page, place))
            assertEquals(emptySet<SharePlace>(), saves.stored(page.share))
            database.pages(most = null)
            assertFalse(database.has(place, url))
            assertEquals(ShareAnswer.Added, saves.save(page, place))
            assertTrue(database.has(place, url))
        }
    }

    @Test fun anyOtherFailureIsSaidAndTheNextTryStores() = withDatabase { database ->
        var isGone = true
        val saves = ShareSaves { if (isGone) throw java.io.IOException("no") else database }
        val page = page()
        assertEquals(ShareAnswer.Failed, saves.save(page, SharePlace.Favorites))
        isGone = false
        database.writer.write { it.execute("CREATE TRIGGER refuses BEFORE INSERT ON favorite BEGIN SELECT RAISE(ABORT, 'no'); END") }
        assertEquals(ShareAnswer.Failed, saves.save(page, SharePlace.Favorites))
        assertEquals(emptySet<SharePlace>(), saves.stored(page.share))
        database.writer.write { it.execute("DROP TRIGGER refuses") }
        assertEquals(ShareAnswer.Added, saves.save(page, SharePlace.Favorites))
        assertEquals(listOf(a), database.favorites().map { it.url })
    }

    /** The second waits for the first, so a page removed between the two does not come back. */
    @Test fun twoTapsOnOneButtonStoreOnce() = withDatabase { database ->
        for (place in SharePlace.entries) {
            val gate = CompletableDeferred<Unit>()
            var asked = 0
            val saves = ShareSaves { asked++; gate.await(); database }
            val page = page()
            val taps = List(2) { async(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { saves.save(page, place) } }
            assertEquals(1, asked, "one after the other")
            gate.complete(Unit)
            assertEquals(List(2) { ShareAnswer.Added }, taps.awaitAll())
            assertTrue(database.has(place))
        }
        assertEquals(1 to 1, database.readingList().size to database.favorites().size)
    }

    /** The screen goes while the page is written. */
    @Test fun aSaveThatBeganIsFinished() = withDatabase { database ->
        val gate = CompletableDeferred<Unit>()
        val saves = ShareSaves { gate.await(); database }
        val page = page()
        val saving = launch(start = CoroutineStart.UNDISPATCHED) { val _ = saves.save(page, SharePlace.ReadingList) }
        saving.cancel()
        assertFalse(saves.isIdle, "whoever ends the process has to know")
        gate.complete(Unit)
        saving.cancelAndJoin()
        assertTrue(saves.isIdle)
        assertTrue(database.has(SharePlace.ReadingList))
        assertEquals(setOf(SharePlace.ReadingList), saves.stored(page.share))
    }

    @Test fun aListIsOneImport() = withDatabase { database ->
        val saves = ShareSaves { database }
        database.addFavorite(b, "Mine")
        val many = List(500) { "https://example.com/$it" }
        assertEquals(ShareListAnswer(ShareAnswer.Added, ImportedFavorites(500, 0)), saves.saveList("one", listOf(b) + many))
        assertEquals(listOf(b to "Mine") + many.map { it to null }, database.favorites().map { it.url to it.title })
        assertEquals(ShareListAnswer(ShareAnswer.Added, ImportedFavorites(0, 0)), saves.saveList("two", many))
        assertTrue(database.readingList().isEmpty())
    }

    /** As for a page: once stored only the sync is due, and what the first try counted is what is said. */
    @Test fun aListThatWasStoredIsNeverStoredAgain() {
        for (isNewProcess in listOf(false, true)) withDatabase { database ->
            var saves = ShareSaves { database }
            val counted = ImportedFavorites(2, 0)
            withoutSync(database) {
                assertEquals(ShareListAnswer(ShareAnswer.Failed, counted), saves.saveList("share", listOf(a, b)))
                database.removeFavorite(a)
            }
            if (isNewProcess) saves = ShareSaves { database }.also { it.restoreList("share", saves.storedList("share")!!) }
            assertEquals(ShareListAnswer(ShareAnswer.Added, counted), saves.saveList("share", listOf(a, b)))
            assertEquals(listOf(b), database.favorites().map { it.url })
            saves.forget("share")
            assertNull(saves.storedList("share"))
        }
    }

    @Test fun aListOnAFullDiskIsNotCutInTwo() = withDatabase { database ->
        val saves = ShareSaves { database }
        val urls = List(50) { "https://example.com/$it?" + "a".repeat(5_000) }
        database.pages(most = 1)
        assertEquals(ShareListAnswer(ShareAnswer.DiskFull, null), saves.saveList("share", urls))
        database.pages(most = null)
        assertTrue(database.favorites().isEmpty())
        assertEquals(ShareListAnswer(ShareAnswer.Added, ImportedFavorites(50, 0)), saves.saveList("share", urls))
    }

    @Test fun aShareThatIsOverIsForgotten() = withDatabase { database ->
        val saves = ShareSaves { database }
        val page = page()
        saves.save(page, SharePlace.ReadingList)
        saves.forget(page.share)
        assertEquals(emptySet<SharePlace>(), saves.stored(page.share))
    }

    @Test fun aPageAlwaysGoesToPersonal() = withFolder { folder ->
        val databases = Databases(RestoreGate.NothingToRestore) { folder }
        val other = databases.database(UUID.randomUUID())!!
        val saves = ShareSaves(databases)
        for (place in SharePlace.entries) assertEquals(ShareAnswer.Added, saves.save(page(), place))
        for (place in SharePlace.entries) assertTrue(databases.main().has(place) && !other.has(place))
        assertNull(other.readingListItem(a))
        databases.main().close()
        other.close()
    }
}
