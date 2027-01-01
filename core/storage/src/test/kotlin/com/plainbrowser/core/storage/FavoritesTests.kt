package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.AddressBarSuggestion
import com.plainbrowser.core.browsercore.AddressBarSuggestions
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HistoryQuery
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** iOS's `FavoritesTests`, and what `ImportTests` and `ChangeStreamTests` say of favorites. */
class FavoritesTests {
    private suspend fun AppDatabase.fill(favorites: List<Pair<String, String?>>) = writer.write { db ->
        for ((position, favorite) in favorites.withIndex()) Favorite.insert(db, Favorite(favorite.first, favorite.second, position))
    }

    private suspend fun AppDatabase.find(typed: String) = writer.read { FavoriteSearch(it, HistoryQuery(typed)).matches() }

    @Test fun addIsOrderedAndIdempotent() = inMemory { database ->
        val a = database.addFavorite("https://a.example", "A")
        database.addFavorite("https://b.example", "B")
        assertEquals(a, runCatching { database.addFavorite("https://a.example", "A2") }.getOrNull())
        assertEquals(listOf("A" to 0, "B" to 1), database.favorites().map { it.title to it.position })
        assertEquals(a, database.favorite("https://a.example"))
        assertNull(database.favorite("https://c.example"))
    }

    @Test fun moveRenameAndRemoveKeepPositionsDense() = inMemory { database ->
        val ids = listOf("a", "b", "c", "d").map { database.addFavorite("https://$it.example", it).id!! }
        suspend fun titles() = database.favorites().also { assertEquals(it.indices.toList(), it.map(Favorite::position)) }.map { it.title }
        database.moveFavorite(ids[3], emptyList())
        assertEquals(listOf("d", "a", "b", "c"), titles())
        database.moveFavorite(ids[3], listOf(ids[2], ids[1], ids[0]))
        assertEquals(listOf("a", "b", "c", "d"), titles())
        database.moveFavorite(12_345, emptyList())
        assertEquals(listOf("a", "b", "c", "d"), titles())
        database.removeFavorite(ids[1])
        database.renameFavorite(ids[2], "C")
        assertEquals(listOf("a", "C", "d"), titles())
        database.removeFavorite("https://a.example")
        assertEquals(listOf("C", "d"), titles())
    }

    /** Another window took the row before the new place away, and put one on top, while the finger held this one. */
    @Test fun aMoveGoesBehindTheNearestRowThatIsStillThere() = inMemory { database ->
        val (a, b, c, d) = listOf("a", "b", "c", "d").map { database.addFavorite("https://$it.example", it).id!! }
        suspend fun titles() = database.favorites().map { it.title }
        val e = database.addFavorite("https://e.example", "e").id!!
        database.moveFavorite(e, emptyList())
        database.removeFavorite(c)
        database.moveFavorite(a, after = listOf(c, b))
        assertEquals(listOf("e", "b", "a", "d"), titles())
        database.removeFavorite(b)
        database.moveFavorite(d, after = listOf(b, c))
        assertEquals(listOf("d", "e", "a"), titles(), "none is left: on top")
    }

    @Test fun addressBarCandidatesIncludeMatchingFavoritesWithFrecency() = inMemory { database ->
        val news = "https://news.example/"
        database.fill(listOf(news to "Morning Café", "https://other.example/" to "Other"))
        database.apply(change(news, "News"))
        val found = database.addressBarCandidates("cafe morn")
        assertEquals(listOf(news), found.favorites.urls)
        assertTrue(found.favorites.single().isFavorite)
        assertNotNull(found.favorites.single().frecency)
        assertEquals(emptyList<Any>(), found.history)
        // One letter finds the start of the address only, never the words of a title.
        assertEquals(emptyList<Any>(), database.addressBarCandidates("m").favorites)
        assertEquals(listOf(news), database.addressBarCandidates("N").favorites.urls)
        val byAddress = database.addressBarCandidates("news")
        assertEquals(listOf(news) to listOf(news), byAddress.favorites.urls to byAddress.history.urls)
    }

    @Test fun favoritesChangesSkipsAnEqualListAndEndsWhenCancelled() = inMemory { database ->
        val lists = Channel<List<String?>>(Channel.UNLIMITED)
        val watch = launch { database.favoritesChanges().collect { lists.send(it.map(Favorite::title)) } }
        assertEquals(emptyList<String>(), lists.receive())
        database.addFavorite("https://a.example/", "A")
        assertEquals(listOf("A"), lists.receive())
        // It changes the table and leaves the list equal. The next change waits until that list was read.
        val isRead = CompletableDeferred<Unit>()
        database.writer.write { db ->
            db.execute("UPDATE favorite SET title = 'A'")
            db.trace { if ("FROM \"favorite\" ORDER BY" in it.sql) isRead.complete(Unit) }
        }
        isRead.await()
        database.addFavorite("https://b.example/", "B")
        assertEquals(listOf("A", "B"), lists.receive())
        watch.cancel()
        watch.join()
        assertTrue(lists.tryReceive().isFailure)
    }

    /** SQLite leaves none out that the exact test keeps: folded letters, escapes in addresses, LIKE's own signs. */
    @Test fun narrowedFavoritesStillMatchLikeBefore() = inMemory { database ->
        database.fill(
            listOf(
                "https://cafe.example/menu" to "Café Menu", "https://www.shop.example/caf%C3%A9" to "Shop",
                "https://deals.example/" to "50% off_today", "https://other.example/" to "Other", "https://%C3%A9toile.example/" to null,
                "https://band.example/" to "AC\\DC live",
            ),
        )
        database.apply(change("https://%C3%A9toile.example/", "Star"))
        val expected = listOf(
            "café menu" to listOf("Café Menu"), "cafe" to listOf("Café Menu", "Shop"), "50% off_" to listOf("50% off_today"),
            "50_ off" to listOf(), "sh" to listOf("Shop"), "ot" to listOf("Other"), "s" to listOf("Shop"), "e" to listOf("Star"), "star" to listOf("Star"),
            "ac\\dc" to listOf("AC\\DC live"), "  " to listOf(),
        )
        for ((typed, titles) in expected) assertEquals(titles, database.find(typed).map { it.title }, "<$typed>")
    }

    /** More words than a prepared statement is kept for, and still found. */
    @Test fun manyWordsAreFoundToo() = inMemory { database ->
        database.fill(listOf("https://a.example/" to "one two three four five six", "https://b.example/" to "one two three"))
        assertEquals(listOf("https://a.example/"), database.find("six five four three two one").urls)
    }

    /** What the address bar makes its top hit is there, even behind many that match by their title only. */
    @Test fun theCutKeepsAnAddressThatStartsWithTheText() = inMemory { database ->
        database.fill(List(LIMIT + 10) { "https://page$it.example/" to "Tide table $it" } + ("https://tides.example/" to "Harbor"))
        val found = database.find("tide")
        assertEquals(LIMIT + 1, found.size)
        assertEquals("https://tides.example/", found.last().url)
        assertEquals("Tide table 0", found.first().title, "in the favorites' own order")
    }

    @Test fun addressStartsDoNotCrowdOutBetterRankedFavorites() = inMemory { database ->
        database.fill(listOf("https://charts.example/" to "Tide charts") + List(LIMIT + 5) { "https://tide$it.example/" to "Harbor $it" })
        val found = database.find("tide")
        assertEquals("Tide charts", found.first().title)
        assertEquals(LIMIT, found.size)
    }

    /** The key of an address has no user name. */
    @Test fun theTopHitWithAUserNameSurvivesTheCut() = inMemory { database ->
        database.fill(List(LIMIT + 1) { "https://page$it.example/" to "Tide table $it" } + ("https://reader@tides.example/" to "Tide reader"))
        assertTrue("https://reader@tides.example/" in database.find("tide").urls)
    }

    /** While the text is still a host, the page of that host comes with the top hit, however its address is written. */
    @Test fun theTopHitsSitePageSurvivesTheCut() = inMemory { database ->
        val (charts, home) = listOf("https://tides.example/charts", "https://www.tides.example//#top")
        database.fill(List(LIMIT + 5) { "https://page$it.example/" to "Tides table $it" } + (charts to "Charts") + (home to "Tides home"))
        assertEquals(listOf(charts, home), database.find("tides").urls.takeLast(2))
        assertFalse(home in database.find("tides.example/ch").urls)
    }

    @Test fun variantsOfOnePageNeverCrowdOutAnother() = inMemory { database ->
        database.fill(
            List(LIMIT + 10) { "https://inbox.example/#/tide$it" to "Tide view $it" } + ("https://www.inbox.example/" to "Tide inbox") +
                ("https://charts.example/" to "Tide charts"),
        )
        assertEquals(listOf("Tide view 0", "Tide charts"), database.find("tide").map { it.title })
    }

    /** The best variant has no title of its own: it takes that of the next. */
    @Test fun aVariantLendsItsTitle() = inMemory { database ->
        database.fill(listOf("https://tide.example/" to null, "https://www.tide.example/" to "Tide"))
        assertEquals(listOf("https://tide.example/" to "Tide"), database.find("tide").map { it.url to it.title })
    }

    /** Also when the list is full by then. */
    @Test fun aVariantBehindTheLastPlaceLendsItsTitle() = inMemory { database ->
        val pages = List(LIMIT - 1) { "https://tide$it.example/" to "Harbor $it" }
        database.fill(listOf("https://tide.example/" to null) + pages + ("https://www.tide.example/" to "Tide"))
        val found = database.find("tide")
        assertEquals(LIMIT to "Tide", found.size to found.first().title)
    }

    @Test fun favoritesOfTheMostUsedPagesComeFirst() = inMemory { database ->
        database.fill(listOf("https://a.example/" to "Tide A", "https://b.example/" to "Tide B", "https://c.example/" to "Tide C"))
        database.apply(change("https://c.example/"), change("https://b.example/"), change("https://b.example/"))
        assertEquals(listOf("Tide B", "Tide C", "Tide A"), database.find("tide").map { it.title })
    }

    /** They are places that a person knows, for the correction of a mistyped host. */
    @Test fun knownHostsHaveTheFavorites() = inMemory { database ->
        database.addFavorite("https://Tide.example/a", null)
        database.apply(change("https://news.example/"))
        assertEquals(setOf("tide.example", "news.example"), database.knownHosts())
    }

    /** A favorite that history knows stands once in the address bar, as a favorite. */
    @Test fun theAddressBarShowsAFavoriteOnce() = inMemory { database ->
        database.addFavorite("https://tide.example/", "Tide")
        database.apply(change("http://www.tide.example", "Tides"))
        val found = database.addressBarCandidates("tide")
        val rows = AddressBarSuggestions.merge("tide", found.history, found.favorites, found.saved, searches = emptyList())
        assertEquals(listOf(true), rows.filterIsInstance<AddressBarSuggestion.Page>().map { it.isFavorite })
    }

    private companion object {
        const val LIMIT = FixedChoices.favoriteMatchLimit
    }
}
