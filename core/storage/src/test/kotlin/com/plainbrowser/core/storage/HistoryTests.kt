package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.AddressBarSuggestion
import com.plainbrowser.core.browsercore.AddressBarSuggestions
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.Frecency
import com.plainbrowser.core.browsercore.HistoryQuery
import com.plainbrowser.core.browsercore.VisitKind
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** iOS's `HistoryTests`, `HistoryScreenTests`, `VisitKindTests`, `AdaptiveHistoryTests` and `SiteMatchTests`. */
class HistoryTests {
    @Test fun recordedVisitsComeBackNewestFirst() = inMemory { database ->
        database.apply(change("https://a.example", "A"), change("https://b.example", at = 60))
        val visits = database.recentVisits(10)
        assertEquals(listOf("https://b.example", "https://a.example"), visits.map { it.url })
        assertEquals(listOf(null, "A"), visits.map { it.title })
        assertTrue(visits.all { it.id != null })
        assertEquals(1, database.recentVisits(1).size)
    }

    @Test fun knownHostsAreThoseOfThePagesUsedMost() = inMemory { database ->
        database.apply(
            change("https://www.GitHub.com/apple/swift"), change("https://developer.apple.com/documentation", at = 60),
            change("http://localhost:8080/", at = 120),
            // The searchable address decodes `%2F`: the host is read from the address itself.
            change("https://lookalike.com%2F@actual.com/", at = 180), change("about:blank", at = 240),
        )
        assertEquals(setOf("www.github.com", "developer.apple.com", "localhost", "actual.com"), database.knownHosts())
        assertEquals(setOf("actual.com"), database.knownHosts(limit = 2))
    }

    @Test fun recentPagesAreDistinctNewestFirstWithTitles() = inMemory { database ->
        database.apply(
            change("https://a.example", "A"), change("https://b.example", "B", at = 10), change("https://b.example", at = 60),
            change("https://www.a.example/", "A again", at = 120), change("https://c.example", "C", at = 180),
        )
        val pages = database.recentPages(10)
        assertEquals(listOf("https://c.example", "https://www.a.example/", "https://b.example"), pages.urls)
        assertEquals(listOf("C", "A again", "B"), pages.map { it.title })
        assertEquals(2, database.recentPages(2).size)
        assertEquals(emptyList<Any>(), database.recentPages(0))
    }

    @Test fun theEmptyFieldHasAPageInOnePlaceOnly() = inMemory { database ->
        val _ = database.addFavorite("https://f.example/", "F")
        database.apply(listOf("a", "b", "c", "d", "e", "f", "g").mapIndexed { at, name -> change("https://$name.example", name, at = at) })
        for ((at, name) in listOf("old", "read", "new").withIndex()) {
            val _ = database.saveForLater(SavedPage("https://$name.example", name), kotlin.time.Instant.fromEpochSeconds(at.toLong()))
        }
        val content = database.emptyFieldContent()
        assertEquals(listOf("https://f.example/"), content.favorites.map { it.url })
        assertEquals(listOf("g", "e", "d", "c", "b", "a"), content.recent.map { it.title }, "more than are shown")
        assertEquals(listOf("new", "read"), content.unread.map { it.title })
        database.markReadingListRead("https://read.example")
        database.markReadingListRead("https://new.example")
        assertEquals(listOf("old"), database.emptyFieldContent().unread.map { it.title })
    }

    /** The iPhone's own answers, for accents, other scripts, signs and what FTS5 takes for its own words. */
    @Test fun typedTextFindsWhatItFindsOnTheIPhone() = inMemory { database ->
        val contract = storageContract("fts-normalization.json")
        val pages = (contract["pages"] as List<*>).map { it as Map<*, *> }
        database.apply(pages.map { change(it["url"] as String, it["title"] as String) })
        assertEquals(pages.map { it["address"] }.toSet(), database.places().map { it.address }.toSet())
        val searches = (contract["searches"] as List<*>).map { it as Map<*, *> }
        assertEquals(43, searches.size)
        for (search in searches) {
            val typed = search["typed"] as String
            assertEquals(search["finds"], database.searchHistory(typed, limit = 100).urls.sorted(), "<$typed>")
        }
    }

    @Test fun addressesAndLeadsAreCutAsOnTheIPhone() = inMemory { database ->
        val contract = storageContract("search-normalization.json")
        val addresses = (contract["addresses"] as List<*>).map { it as Map<*, *> }
        database.apply(addresses.map { change(it["url"] as String) })
        assertEquals(addresses.associate { it["url"] to it["searchable"] }, database.places().associate { it.url to it.address })
        for (lead in (contract["leads"] as List<*>).map { it as Map<*, *> }) {
            val cut = database.writer.read { db ->
                db.fetchOne("SELECT ${HistorySearchIndex.lead("?1")}", com.plainbrowser.core.sqlite.arguments(lead["text"])) { it.text(0) }
            }
            assertEquals(lead["sql_lead"], cut)
        }
    }

    @Test fun addressPrefixMatchesAreNotCrowdedOutByFrecency() = inMemory { database ->
        database.apply(List(60) { change("https://blog.example/git-tip-${it % 6}", "Git tip") } + change("https://github.com/", "GitHub", at = -30 * DAY))
        val found = database.searchHistory("git", limit = 4)
        assertEquals("https://github.com/", found.first().url)
        assertEquals(4, found.size)
        val merged = AddressBarSuggestions.merge("git", database.addressBarCandidates("git").history, emptyList(), searches = emptyList())
        assertEquals(AddressBarSuggestion.Page("https://github.com/", "GitHub", isFavorite = false), merged.first())
    }

    @Test fun urlVariantsDoNotShortenTheMergedList() = inMemory { database ->
        // Twenty variants of one page rank above all others.
        val top = List(100) { change("https://top.example/news#section-${it % 20}") }
        val others = listOf("a", "b", "c", "d").flatMap { host ->
            listOf("https://$host.example/news", "http://$host.example/news", "https://www.$host.example/news/").map { change(it, at = -DAY) }
        }
        database.apply(top + others)
        val history = database.addressBarCandidates("news").history
        assertEquals(FixedChoices.maxPageSuggestions, history.map { AddressBarSuggestions.addressKey(it.url) }.toSet().size)
        assertEquals(FixedChoices.maxPageSuggestions, AddressBarSuggestions.merge("news", history, emptyList(), searches = emptyList()).size)
    }

    /** Paths tell capitals apart: `/News` is a page of its own, the other two are one. */
    @Test fun historyDedupesWithTheMergeKey() = inMemory { database ->
        database.apply(
            change("https://a.example/news/?x=1"), change("http://www.A.example/news?x=1"), change("https://a.example/News?x=1"),
        )
        assertEquals(2, database.searchHistory("news", limit = 10).size)
    }

    @Test fun controlCharactersInInputAreHarmless() = inMemory { database ->
        database.apply(change("https://a.example/b", "A B"))
        assertEquals(listOf("A B"), database.searchHistory("a\u0000b").map { it.title })
        for (typed in listOf("\u0000", "\"a\" OR NEAR(b) *")) assertEquals(emptyList<Any>(), database.searchHistory(typed))
    }

    @Test fun resultsAreRankedByFrecency() = inMemory { database ->
        val often = "https://often.example/news"
        database.apply(
            change("https://once.example/news"), change(often), change(often, at = 10), change(often, at = 20),
            change("https://old.example/news", at = -365 * DAY),
        )
        val found = database.searchHistory("news", limit = 2)
        assertEquals(listOf(often, "https://once.example/news"), found.urls)
        assertTrue(found.all { it.frecency != null && !it.isFavorite })
    }

    @Test fun titleArrivingAfterTheVisitIsSearchable() = inMemory { database ->
        val url = "https://example.com/page"
        database.apply(change(url, at = -5), change(url), HistoryChange.Title("Quarterly Report", url, null))
        assertEquals(listOf("Quarterly Report"), database.searchHistory("quarter").map { it.title })
        assertEquals(listOf("Quarterly Report", null), database.recentVisits(2).map { it.title }, "the newest visit only")
        database.apply(HistoryChange.Title("Annual Report", url, null), HistoryChange.Title("", url, null))
        assertEquals(0, database.searchHistory("quarter").size)
        assertEquals(1, database.searchHistory("annual").size)
    }

    @Test fun aLaterVisitWithoutATitleKeepsThePages() = inMemory { database ->
        database.apply(change("https://a.example/", "A", at = 60), change("https://a.example/", "", at = 0))
        val place = database.places().single()
        assertEquals("A", place.title)
        assertEquals(2, place.visitCount)
        assertEquals(t0 + 60.seconds, place.lastVisitedAt)
    }

    @Test fun deleteAndClearRemoveFromSearch() = inMemory { database ->
        database.apply(change("https://a.example/x", "Alpha"), change("https://b.example/x", "Alpine"))
        database.history.deleteHistory("https://a.example/x")
        assertEquals(listOf("Alpine"), database.searchHistory("alp").map { it.title })
        database.history.clearHistory()
        assertEquals(0, database.searchHistory("alp").size)
        assertEquals(0, database.count("historyVisit") + database.count("historyPlace"))
        assertEquals(0, database.count("historyRanked_docsize") + database.count("historyLead_docsize"))
        assertEquals(0, database.count("historyRanked_idx") + database.count("historyLead_idx"), "no word is left in the files of the index")
    }

    @Test fun visitsMatchingSearchesTitleAndAddressNewestFirst() = inMemory { database ->
        val docs = "https://swift.org/documentation"
        database.apply(
            change(docs, "Swift Docs"), change("https://news.example/", "Café culture", at = 10), change(docs, "Swift Docs", at = 20),
            change("https://blog.example/swift-tips", "Tips", at = 30),
        )
        val swift = database.visits("swift", 10)
        assertEquals(listOf(30, 20, 0), swift.map { (it.visitedAt - t0).inWholeSeconds.toInt() }, "every visit, not one for each page")
        assertEquals(listOf("https://news.example/"), database.visits("cafe cul", 10).map { it.url })
        assertEquals(2, database.visits("swift", 2).size)
        for (typed in listOf("zzz", "\"*:(", "https://")) assertEquals(0, database.visits(typed, 10).size, typed)
        assertEquals(4, database.visits("  ", 10).size)
    }

    @Test fun clearSinceKeepsOlderVisitsAndRebuildsTheirPages() = inMemory { database ->
        val kept = "https://kept.example/"
        database.apply(
            change(kept, "Monday"), change(kept, "Secret", at = 100), change("https://new.example/", "New", at = 50),
            change("https://old.example/", "Old", at = -100),
        )
        val untouched = database.places().last()
        database.history.clearHistory(t0 + 50.seconds)
        assertEquals(listOf(kept, "https://old.example/"), database.recentVisits(10).map { it.url })
        val (place, old) = database.places()
        assertEquals(HistoryPlace(kept, "kept.example", "Monday", 1, t0, Frecency.adding(t0, to = null), place.id), place)
        assertEquals(untouched, old)
        for (typed in listOf("new", "secret")) assertEquals(0, database.searchHistory(typed).size, typed)
        assertEquals(1, database.searchHistory("monday").size)
    }

    @Test fun aTitleForAClearedVisitNamesNothing() = inMemory { database ->
        val url = "https://news.example/today"
        database.apply(change(url, "Monday Headlines"), change(url, "Today", at = 100))
        database.history.clearHistory(t0 + 50.seconds)
        // The page is still open and changes its title.
        database.apply(HistoryChange.Title("Secret Plans", url, t0 + 100.seconds))
        assertEquals(0, database.searchHistory("secret").size)
        assertEquals(listOf("Monday Headlines"), database.recentVisits(10).map { it.title })

        val later = t0 + 200.seconds + 400.microseconds
        database.apply(HistoryChange.Visit(HistoryVisit(url, null, later)), HistoryChange.Title("Evening Edition", url, later))
        assertEquals(listOf("Evening Edition", "Monday Headlines"), database.recentVisits(10).map { it.title })
        assertEquals(1, database.searchHistory("evening").size)
    }

    /** DA-018: of the visits of one moment the one with the lowest id names the page, if it has a title. */
    @Test fun rebuildPicksDeterministicTitleWhenVisitsShareATimestamp() = inMemory { database ->
        val tie = "https://tie.example/page"
        val untitled = "https://untitled.example/page"
        database.apply(change(tie, "First"), change(tie, "Second"), change(tie, "Cleared", at = 60))
        database.apply(change(untitled), change(untitled, "Second"), change(untitled, "Cleared", at = 60))
        database.history.clearHistory(t0 + 30.seconds)
        assertEquals(listOf("First", "Second"), database.places().map { it.title })
    }

    /** An imported visit stands for many. */
    @Test fun rebuildCountsAnImportedVisitForAsManyAsItSays() = inMemory { database ->
        val url = "https://a.example/"
        fun insert(count: Any?) = "INSERT INTO historyVisit (url, visitedAt, kind, count) VALUES ('$url', '2096-01-01 00:00:00.000', 9, $count)"
        database.writer.write { db ->
            for (count in listOf(null, 0, -5, 7, FixedChoices.importMaxVisitCount + 1)) db.execute(insert(count))
            HistoryPlace.rebuild(db, url)
        }
        assertEquals(1, database.count("historyPlace"))
        val place = database.places().single()
        assertEquals(10 + FixedChoices.importMaxVisitCount, place.visitCount)
        assertEquals(10.0 + FixedChoices.importVisitWeightCap, Frecency.score(place.frecency, place.lastVisitedAt), 1e-9)
        assertEquals("a.example", place.address, "a page that had no row gets one")
    }

    @Test fun typedVisitsWeighMoreInFrecency() = inMemory { database ->
        val a = "https://linked.example/"
        database.apply(change(a), change(a), HistoryChange.Visit(visit("https://typed.example/", kind = VisitKind.Typed)))
        fun scores(places: List<HistoryPlace>) = places.map { Frecency.score(it.frecency, t0) }
        val (linked, typed) = scores(database.places())
        assertEquals(2.0, linked, 1e-9)
        assertEquals(FixedChoices.typedVisitWeight, typed, 1e-9)
        assertEquals(listOf(0L, 0L, 1L), database.writer.read { db -> db.fetchAll("SELECT kind FROM historyVisit ORDER BY id") { it.long(0) } })

        // And when the page is worked out again.
        database.apply(change("https://typed.example/", at = 3600))
        database.history.clearHistory(t0 + 60.seconds)
        assertEquals(FixedChoices.typedVisitWeight, scores(database.places()).last(), 1e-9)
    }

    @Test fun pickedPageIsMarkedForInputThatStartsTheSameWay() = inMemory { database ->
        val notes = "https://gist.github.com/me/notes"
        database.apply(change("https://github.com/", "GitHub"), change(notes, "Notes"), HistoryChange.Pick("GI", notes, t0))
        // "g" begins "gi"; "gis" does not.
        val history = database.addressBarCandidates("g").history
        assertEquals(listOf(notes), history.filter { it.adaptiveUse != null }.urls)
        assertTrue(database.addressBarCandidates("gis").history.all { it.adaptiveUse == null })
        val merged = AddressBarSuggestions.merge("g", history, emptyList(), searches = emptyList())
        assertEquals(AddressBarSuggestion.Page(notes, "Notes", isFavorite = false), merged.first())
    }

    /** A page that the text does not match by itself comes along, with its title. One that is there already is only marked. */
    @Test fun aPickedPageIsAddedOnce() = inMemory { database ->
        database.apply(change("https://mail.example/", "Inbox"), HistoryChange.Pick("post", "https://mail.example/", t0))
        for (typed in listOf("post", "po")) {
            assertEquals(listOf("Inbox" to 1.0), database.addressBarCandidates(typed).history.map { it.title to it.adaptiveUse })
        }
        database.apply(HistoryChange.Pick("inbox", "http://www.mail.example", t0))
        assertEquals(listOf("https://mail.example/" to 1.0), database.addressBarCandidates("inbox").history.map { it.url to it.adaptiveUse })
    }

    @Test fun repeatedPicksGrowAndNewHabitsTakeOver() = inMemory { database ->
        database.apply(List(3) { HistoryChange.Pick("o", "https://old.example/", t0) } + HistoryChange.Pick("  ", "https://old.example/", t0))
        assertEquals(2.71, database.writer.read { it.uses() }.values.single()!!, 1e-9)
        database.apply(List(4) { HistoryChange.Pick("o", "https://other.example/", t0) })
        assertEquals(listOf("https://other.example/", "https://old.example/"), database.writer.read { InputHistory.matches(it, "o") }.urls)
    }

    @Test fun picksAreClearedWithHistory() = inMemory { database ->
        val (a, b) = listOf("https://a.example/", "https://b.example/")
        fun picks() = arrayOf(HistoryChange.Pick("a", a, t0), HistoryChange.Pick("b", b, t0 + 3600.seconds))
        database.apply(change(a), change(b), *picks())
        database.history.clearHistory(t0 + 60.seconds)
        assertEquals(setOf(a), database.writer.read { it.uses() }.keys)
        database.apply(*picks())
        database.history.deleteHistory(a)
        assertEquals(setOf(b), database.writer.read { it.uses() }.keys)
        database.history.clearHistory()
        assertEquals(0, database.count("inputHistory"))
    }

    /** A page that goes because its last visit was cleared takes its picks along, also older ones. */
    @Test fun aPageWithoutVisitsTakesItsPicksAlong() = inMemory { database ->
        database.apply(change("https://a.example/", at = 100), HistoryChange.Pick("a", "https://a.example/", t0))
        database.history.clearHistory(t0 + 60.seconds)
        assertEquals(0, database.count("inputHistory"))
    }

    @Test fun rootPageIsACandidateEvenWhenDeepPagesFillTheList() = inMemory { database ->
        val site = "https://github.com/"
        database.apply(List(50) { change("https://github.com/repo${it % 10}", "Repo") } + change(site, "GitHub", at = -40 * DAY))
        val history = database.addressBarCandidates("Git").history
        assertEquals(5, history.size)
        assertEquals(site, history.last().url)
        val merged = AddressBarSuggestions.merge("Git", history, emptyList(), searches = emptyList())
        assertEquals(AddressBarSuggestion.Page(site, "GitHub", isFavorite = false), merged.first())
        // Once the text has a path, nobody looks for the site.
        assertEquals(4, database.addressBarCandidates("github.com/r").history.size)
        assertNull(database.writer.read { HistorySearch.siteMatch(it, HistoryQuery("github.com?r")) })
    }

    @Test fun rootPageAlreadyInTheListIsNotRepeated() = inMemory { database ->
        database.apply(change("https://news.example/", "News"))
        assertEquals(1, database.addressBarCandidates("news").history.size)
    }

    /** A damaged number spoils the place of its page in the list, and nothing else. */
    @Test fun aStoredValueOfTheWrongTypeNeverFailsTheSearch() = inMemory { database ->
        database.apply(change("https://github.com/", "GitHub"), change("https://gitlab.com/", "GitLab"), HistoryChange.Pick("gith", "https://github.com/", t0))
        database.writer.write { it.execute("UPDATE historyPlace SET frecency = 'abc' WHERE title = 'GitHub'") }
        assertEquals(listOf("https://gitlab.com/", "https://github.com/"), database.addressBarCandidates("git").history.urls)
        assertEquals(1, database.addressBarCandidates("gith").history.size)
    }

    private companion object {
        const val DAY = 86_400
    }

    @Test fun historyTellsOfItsChangesAndOfNoOtherList() = inMemory { database ->
        val told = Channel<Unit>(Channel.UNLIMITED)
        val watch = launch { database.historyChanges().collect(told::send) }
        told.receive()
        database.apply(change("https://a.example/", "A"))
        withTimeout(5_000) { told.receive() }
        database.addFavorite("https://a.example/", "A")
        assertNull(withTimeoutOrNull(200) { told.receive() })
        database.history.deleteHistory("https://a.example/")
        withTimeout(5_000) { told.receive() }
        watch.cancel()
    }

    @Test fun aLimitOfNothingFindsNothing() = inMemory { database ->
        database.apply(change("https://example.com/", "Example"))
        for (limit in listOf(0, -1)) {
            assertEquals(emptyList<HistoryVisit>(), database.recentVisits(limit))
            for (text in listOf("", "example")) assertEquals(emptyList<HistoryVisit>(), database.visits(text, limit), "<$text>")
            assertEquals(emptyList<String>(), database.recentPages(limit).urls)
            assertEquals(emptyList<String>(), database.searchHistory("example", limit).urls)
            assertEquals(emptySet<String>(), database.knownHosts(limit))
        }
    }
}
