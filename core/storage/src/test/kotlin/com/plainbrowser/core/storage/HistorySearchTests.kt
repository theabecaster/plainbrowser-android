package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HistoryQuery
import com.plainbrowser.core.browsercore.OpenTabSearch
import com.plainbrowser.core.browsercore.VisitKind
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseFunction
import com.plainbrowser.core.sqlite.DatabaseValue
import com.plainbrowser.core.sqlite.arguments
import java.util.UUID
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** iOS's `SearchIndexTests` without the move of an old index, which Android never had, and `OpenTabParityTests`. */
class HistorySearchTests {
    private fun Database.matches(typed: String, limit: Int = 4) = HistorySearch.matches(this, HistoryQuery(typed), limit).urls

    private fun Database.assertAgrees(typed: String, limit: Int = 4) = assertEquals(PlainSearch.matches(this, typed, limit), matches(typed, limit), "<$typed>")

    @Test fun theIndexByFrecencyFindsWhatReadingEverythingFinds() = inMemory { database ->
        database.writer.write { db ->
            val history = SeededHistory(7)
            history.fill(db, 10_000)
            PlainSearch.prepare(db)
            val typed = history.typed()
            var found = 0
            for (text in typed) for (limit in listOf(4, 16)) {
                db.assertAgrees(text, limit)
                val query = HistoryQuery(text)
                val rows = query.pattern?.let { HistorySearch.rankedRows(db, query, it, limit) }.orEmpty().map { it.url }
                assertEquals(rows.distinct(), rows, "no walk finds a page of the other: <$text>")
                found += minOf(1, db.matches(text, limit).size)
            }
            assertTrue(found > typed.size, "it says something only if most texts find pages: $found of ${2 * typed.size}")
        }
    }

    @Test fun plansWalkTheIndexInOrderWithoutSorting() = inMemory { database ->
        database.writer.read { db ->
            val walks = listOf(
                db.plan(HistorySearch.ADDRESS_SQL, "g%", "^ \"g\"*", 64), db.plan(HistorySearch.otherSQL("historyLead"), "^ \"g\"*", "g%", 8),
                db.plan(HistorySearch.otherSQL("historyRanked"), "\"gi\"*", null, 8),
            )
            for (plan in walks) {
                assertTrue(plan.first().startsWith("SCAN s VIRTUAL TABLE"), "$plan")
                assertEquals("SEARCH p USING INDEX historyPlace_on_searchOrder (searchOrder=?)", plan[1])
                assertEquals(2, plan.size, "nothing is sorted: $plan")
            }
            val range = db.plan(HistorySearch.RANGE_SQL, "a", "b", "a%", 8)
            assertEquals("SEARCH historyPlace USING INDEX historyPlace_on_address (address>? AND address<?)", range.first())
        }
    }

    @Test fun theReadingAheadReadsTheWholeIndexOfLeads() = inMemory { database ->
        database.writer.write { SeededHistory(7).fill(it, 10_000) }
        database.writer.read { db ->
            assertEquals(listOf("SCAN historyLead_data"), db.plan(HistorySearch.LEADS_SQL))
            val blocks = db.fetchOne("SELECT count(*) FROM historyLead_data") { it.long(0) }!!
            assertTrue(blocks > 50, "$blocks blocks")
            assertEquals(blocks, HistorySearch.readLeads(db))
        }
    }

    /** The index first: a letter that comes early needs it most. */
    @Test fun theReadingAheadEndsWithASearchInBothIndexes() = inMemory { database ->
        val seen = ArrayList<String>()
        database.writer.write { db -> db.trace { event -> if ("SELECT" in event.sql) seen += event.sql } }
        database.readAddressSearchAhead()
        database.writer.write { db -> db.trace(null) }
        assertTrue(HistorySearch.LEADS_SQL in seen.first(), "$seen")
        for (index in listOf("historyLead", "historyRanked")) assertTrue(seen.drop(1).any { "$index MATCH" in it }, "$index: $seen")
    }

    /** It asks for the beginnings of addresses only. The index of all words, seven times as large, is not touched. */
    @Test fun oneLetterReadsOnlyTheSmallIndex() = inMemory { database ->
        database.apply(change("https://github.com/", "GitHub"))
        database.writer.write { db ->
            fun read(typed: String) = ArrayList<String>().also { seen ->
                db.trace { event -> seen += event.sql }
                val _ = db.matches(typed)
                db.trace(null)
            }.any { "historyRanked" in it }
            assertEquals(listOf(false, true), listOf(read("g"), read("gi")))
        }
    }

    /** A frecency that the index cannot tell from its neighbours', and that came last. */
    @Test fun pagesInOneQuantumRankByExactFrecency() = inMemory { database ->
        database.writer.write { db ->
            for ((index, frecency) in listOf(230.0, 230.0, 230.000000001).withIndex()) {
                HistoryPlace.insert(db, HistoryPlace("https://same$index.example/", "same$index.example", "Same", 1, t0, frecency))
            }
            for (typed in listOf("same", "s", "same example")) {
                assertEquals(listOf("https://same2.example/"), HistorySearch.matches(db, HistoryQuery(typed), 1).urls, typed)
            }
        }
    }

    @Test fun pagesWithTheSameFrecencyGetTheirOwnPlaces() = inMemory { database ->
        database.apply(List(50) { change("https://same$it.example/", "Same $it") })
        val orders = database.writer.read { db -> db.fetchAll("SELECT searchOrder FROM historyPlace ORDER BY id") { it.long(0) } }
        assertEquals(orders.sorted().distinct(), orders)
        assertEquals(50, database.searchHistory("same", limit = 50).size)
    }

    @Test fun lettersInsideAddressesAndTitlesAreNotAddressStarts() = inMemory { database ->
        database.apply(
            List(2_000) { change("https://example.com/github/$it", "Git $it", at = it) } +
                // A first word without an ASCII letter, and a mark that combines right after a dot.
                listOf("https://gitlab.com/", "https://my-site.example/", "https://%E2%80%94.foo@example.com/", "https://foo.%CC%81bar@example.com/",
                    "https://xn--r8jz45g.jp/").map { change(it, "Page", at = -86_400) },
        )
        database.writer.write { db ->
            PlainSearch.prepare(db)
            for (typed in listOf("g", "gi", "git", "gitl", "gitlab.c", "e", "exa", "example.com/g", "m", "my-s", "my-site.e", "site", "G", "f", "fo", "\u2014",
                "\u2014.f", "foo.\u0301bar", "foo.\u0301", "x", "xn--r")) db.assertAgrees(typed)
            assertEquals(listOf("https://gitlab.com/"), db.matches("g"))
        }
    }

    /**
     * "github.com/a-": the words drop the dash, so every page of github.com fits the lead and fails the address. The walk gives up after its scan, and the
     * index of addresses finds the one page that begins so.
     */
    @Test fun punctuationTheIndexDropsFallsBackToTheAddressIndex() = inMemory { database ->
        database.apply(
            List(2_000) { change("https://github.com/apple/$it", "Repo $it", at = it) } + change("https://github.com/a-team", "The A-Team", at = -86_400) +
                // The last character there is, right after the text: still in the range.
                change("https://github.com/a-%F4%8F%BF%BF", "Edge", at = -2 * 86_400),
        )
        database.writer.write { db ->
            PlainSearch.prepare(db)
            for (typed in listOf("github.com/a-", "github.com/a-t", "github.com/A-", "github.com/a", "github.com/apple/19", "github.com/a@", "github.com/A_")) {
                db.assertAgrees(typed)
            }
            assertEquals(listOf("https://github.com/a-team", "https://github.com/a-%F4%8F%BF%BF"), db.matches("github.com/a-").take(2))
        }
    }

    @Test fun theRangeOfAPrefixEndsRightAfterItsTexts() {
        assertEquals("ab" to "ac", HistorySearch.addressRange("aB"))
        assertEquals("a@" to "a[", HistorySearch.addressRange("a@"))
        assertEquals("a\uD7FF" to "a\uE000", HistorySearch.addressRange("a\uD7FF"))
        assertEquals("a\uDBFF\uDFFF" to "b", HistorySearch.addressRange("a\uDBFF\uDFFF"))
        assertEquals("\u00C9" to "\u00CA", HistorySearch.addressRange("\u00C9"))
    }

    /** Visits, titles and deletes in any order: each page is in the index once, under its present title and in the order of its frecency. */
    @Test fun triggersKeepTheIndexCurrent() = inMemory { database ->
        val random = Random(11)
        for (step in 0 until 300) {
            val url = "https://site${random.nextInt(40)}.example/p${random.nextInt(5)}"
            when (random.nextInt(10)) {
                0 -> database.history.deleteHistory(url)
                1 -> database.apply(HistoryChange.Title("Title $step", url, null))
                2 -> if (step % 7 == 0) database.history.clearHistory(t0 + (step * 60 - 600).seconds)
                else -> database.apply(HistoryChange.Visit(visit(url, "Page $step", step * 60, VisitKind.entries.random(random))))
            }
        }
        database.writer.write { db ->
            for (index in listOf("historyRanked", "historyLead")) db.execute("INSERT INTO $index($index, rank) VALUES ('integrity-check', 1)")
            val places = db.fetchAll("SELECT title, frecency, searchOrder FROM historyPlace ORDER BY searchOrder") { Triple(it.text(0), it.double(1), it.long(2)) }
            assertTrue(places.size > 50)
            assertEquals(places.sortedByDescending { it.second }.map { it.second }, places.map { it.second })
            for ((title, _, order) in places) {
                assertEquals(1, db.long("SELECT count(*) FROM historyRanked WHERE historyRanked MATCH ? AND rowid = ?", "title : \"$title\"", order), title)
            }
        }
    }

    /** The next letter ends the read of the one before: the database stops in the middle of its walk, and the next read is a whole one. */
    @Test fun aStaleKeystrokesReadStopsTheSearch() = inMemory { database ->
        database.apply(List(200) { change("https://github.com/apple/$it", "Repo $it", at = it) })
        val looks = Looks()
        database.writer.write { it.add(looks.function) }
        suspend fun search() = database.addressBarCandidates("github.com/a-")
        val _ = search()
        val whole = looks.count
        val walk = FixedChoices.addressWalkScan * 8
        assertTrue(whole in walk..walk + 16, "the walk ends, and the eight others are found: $whole")

        val (begun, goOn) = listOf(Signal(), Signal())
        looks.count = 0
        looks.onLook = { if (it == 5) begun.fire().also { goOn.await() } }
        val read = async { search() }
        begun.await()
        read.cancel()
        goOn.fire()
        val _ = assertThrowsSuspending<CancellationException> { val _ = read.await() }
        assertTrue(looks.count in 5..6, "it went on to ${looks.count} of $whole")

        looks.count = 0
        looks.onLook = {}
        val _ = search()
        assertEquals(whole, looks.count)
    }

    /**
     * What a letter costs: how many pages the search looks at for each text, all its walks together. With -Pplain.pages=100000 it prints the numbers
     * of docs/research/sp3-sqlite-2026-12-27.md.
     */
    @Test fun aLetterLooksAtFewPages() = inMemory { database ->
        val told = System.getProperty("plain.pages")?.toInt()
        database.writer.write { db ->
            val history = SeededHistory(42)
            history.fill(db, told ?: 5_000)
            val typed = history.typed()
            val found = typed.map { db.matches(it) }
            val looks = Looks()
            db.add(looks.function)
            assertEquals(found, typed.map { db.matches(it) }, "the counting LIKE is SQLite's")
            val costs = typed.map { text ->
                looks.count = 0
                val _ = db.matches(text)
                text to looks.count
            }.sortedBy { it.second }
            fun part(percent: Int) = costs[costs.size * percent / 100].second
            if (told != null) {
                println("$told pages, ${costs.size} texts. Pages looked at: p50 ${part(50)}, p95 ${part(95)}, most ${costs.last().second}")
                println("The most: ${costs.takeLast(12).reversed()}")
                for ((sql, values) in listOf(HistorySearch.ADDRESS_SQL to 3, HistorySearch.otherSQL("historyRanked") to 3, HistorySearch.RANGE_SQL to 4)) {
                    println(sql + db.plan(sql, *arrayOfNulls(values)).joinToString("") { "\n    $it" })
                }
            }
            assertTrue(part(50) in 1..16 && part(95) <= FixedChoices.addressWalkScan * 8 + 8, "${costs.takeLast(20)}")
        }
    }

    /** SQLite's LIKE for the beginning of a text, counted. Every walk of the search asks it once for each page that it looks at. */
    private class Looks {
        var count = 0
        var onLook: (Int) -> Unit = {}
        val function = DatabaseFunction("like", 3, isPure = true) { (pattern, text) ->
            onLook(++count)
            if (pattern !is DatabaseValue.Text || text !is DatabaseValue.Text) null
            else text.value.small().startsWith(pattern.value.removeSuffix("%").replace(ESCAPED, "$1").small())
        }

        private fun String.small() = String(CharArray(length) { this[it].let { c -> if (c in 'A'..'Z') c + 0x20 else c } })

        private companion object {
            val ESCAPED = Regex("""\\(.)""", RegexOption.DOT_MATCHES_ALL)
        }
    }

    /** Open tabs are found in memory, by the rules by which the index finds pages (the iPhone's docs/decisions.md, "Find an open tab"). */
    @Test fun openTabsMatchWhatHistoryWouldMatch() = inMemory { database ->
        val tabs = openPages.map { (url, title) -> OpenTabSearch.Candidate(UUID.randomUUID(), url, title, t0) }
        database.apply(openPages.map { (url, title) -> change(url, title) })
        for (typed in openQueries) {
            val pattern = HistoryQuery(typed).pattern
            val expected = if (pattern == null) emptySet() else database.writer.read { db ->
                db.fetchAll(
                    "SELECT p.url FROM historyRanked s JOIN historyPlace p ON p.searchOrder = s.rowid WHERE historyRanked MATCH ?", arguments(pattern),
                ) { it.text(0) }.toSet()
            }
            assertEquals(expected, OpenTabSearch.matches(typed, tabs, 100).map { it.candidate.url }.toSet(), "<$typed>")
        }
    }

    private companion object {
        val openPages = listOf(
            "https://github.com/apple/swift" to "apple/swift: The Swift Programming Language", "https://www.github.com/" to "GitHub",
            "https://gitlab.com/explore" to "Explore projects · GitLab", "https://news.ycombinator.com/item?id=1" to "Show HN: Café crème — a tiny café app",
            "http://localhost:8080/admin" to null, "https://de.wikipedia.org/wiki/M%C3%BCnchen" to "München – Wikipedia",
            "https://example.com/a-b_c.d/e?x=1&y=two#frag" to "Résumé tips (2026)", "https://www.apple.com/iphone/" to "iPhone - Apple",
            "https://developer.apple.com/documentation/uikit" to "UIKit | Apple Developer Documentation",
            "https://example.org/%C3%BCber/stra%C3%9Fe" to "Über die Straße", "https://192.168.1.10/status" to "Router status",
            "https://xn--caf-dma.example/" to "Ñandú ñu", "https://docs.swift.org/swift-book/" to "The Swift Programming Language (6)",
            "https://mail.example.com/inbox" to "Inbox (3) - mail", "https://el.example/athina" to "Αθήνα — Ακρόπολη",
            "https://ru.example/moskva" to "Москва и Йошкар-Ола", "https://vi.example/" to "Tiếng Việt Đà Nẵng", "https://ja.example/" to "東京タワー",
            "https://el.example/decomposed" to "Αθη\u0301να e\u0301te\u0301",
        )
        val openQueries = listOf(
            "g", "gi", "git", "github", "github.com", "github.com/ap", "https://www.github.com/apple/sw", "www.gi", "swift", "swift prog", "programming swift",
            "apple swift", "cafe", "CAFÉ CRÈME", "creme", "show hn", "muenchen", "münchen", "munchen", "wiki/m", "resume", "résumé tips", "2026", "a-b", "a-b_c",
            "c.d/e", "über", "uber str", "strasse", "localhost", "localhost:8080", "192.168", "192.168.1.10/st", "nandu", "ñu", "inbox (3", "doc",
            "documentation uikit", "dev apple", "x=1", "two", "frag", "l", "lo", "e", "ex", "xn", "a\u0000b", "tips\ttips", "the swift", "the programming",
            "αθηνα", "αθήνα", "ΑΘΉΝΑ", "ακρο", "москва", "йош", "иош", "tieng", "tiếng viet", "da nang", "đà", "東京", "タワー", "ete", "e\u0301te", "été",
        )
    }
}
