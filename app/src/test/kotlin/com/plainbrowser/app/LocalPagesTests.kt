package com.plainbrowser.app

import com.plainbrowser.core.browsercore.AddressBarSuggestion
import com.plainbrowser.core.browsercore.PageCandidate
import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.TabEntry
import com.plainbrowser.core.browsercore.VisitKind
import com.plainbrowser.core.storage.AddressBarCandidates
import com.plainbrowser.core.storage.Databases
import com.plainbrowser.core.storage.RestoreGate
import com.plainbrowser.core.storage.addressBarCandidates
import java.io.IOException
import kotlin.time.Clock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What the address field learns and what it offers from this phone. The order of the pages themselves: `AddressBarSuggestionsTests`. */
class LocalPagesTests {
    private val main = CoroutineScope(Dispatchers.Unconfined + Job())
    private val writing = CoroutineScope(Job())
    @get:Rule val folder = TemporaryFolder()
    private val databases by lazy { Databases(RestoreGate.NothingToRestore) { folder.root.resolve("Plain") } }
    private val visits = Visits(writing) { databases.main().history }
    private val answers = ArrayList<List<String>>()

    @After fun end() {
        main.cancel()
        writing.cancel()
    }

    private fun LocalPages.ask(typed: String) = ask(typed, Profile.defaultID) { rows -> answers += rows.map { (it as AddressBarSuggestion.Page).url } }
    private fun found(url: String) = AddressBarCandidates(listOf(PageCandidate(url, null, 1.0, isFavorite = false)), emptyList(), emptyList())

    /** Each read ends when the test says so, and even then when nobody waits for it any more, as a read of the database does. */
    private class Slow {
        val reads = HashMap<String, CompletableDeferred<AddressBarCandidates?>>()
        val pages = { scope: CoroutineScope -> LocalPages(scope) { _, typed -> withContext(NonCancellable) { reads.getOrPut(typed) { CompletableDeferred() }.await() } } }
    }

    @Test fun anOlderReadThatEndsLaterTellsNothing() {
        val slow = Slow()
        val pages = slow.pages(main)
        pages.ask("a")
        pages.ask("ab")
        slow.reads["ab"]!!.complete(found("https://ab.example/"))
        slow.reads["a"]!!.complete(found("https://a.example/"))
        assertEquals(listOf(listOf("https://ab.example/")), answers)
    }

    @Test fun aFieldThatClosedHearsNothing() {
        val slow = Slow()
        val pages = slow.pages(main)
        pages.ask("a")
        pages.stop()
        slow.reads["a"]!!.complete(found("https://a.example/"))
        assertEquals(emptyList<List<String>>(), answers)
    }

    @Test fun aDatabaseThatCannotBeReadAndADeletedProfileHaveNoPages() {
        var isThere = false
        LocalPages(main) { _, _ -> throw IOException("no room") }.ask("a")
        LocalPages(main) { _, _ -> null }.ask("a")
        val pages = LocalPages(main) { _, _ -> if (isThere) found("https://a.example/") else throw IOException("no room") }
        pages.ask("a")
        isThere = true
        pages.ask("a")
        assertEquals(listOf(emptyList(), emptyList(), emptyList(), listOf("https://a.example/")), answers)
    }

    // --- What is learned ---

    /** What the field offers for [typed], from the real database. */
    private fun offered(typed: String): List<String> = runBlocking {
        visits.flush()
        val candidates = databases.main().addressBarCandidates(typed)
        LocalPages(main) { _, _ -> candidates }.ask(typed)
        answers.last()
    }

    private fun visitBoth(tab: TabEntry) {
        repeat(3) { visits.visited(tab, "https://games.example/", "Games", VisitKind.Typed) }
        visits.visited(tab, "https://garden.example/", "Garden", VisitKind.Link)
    }

    @Test fun aPickComesFirstTheNextTime() {
        val tab = TabEntry(createdAt = Clock.System.now())
        visitBoth(tab)
        assertEquals("the control", "https://games.example/", offered("ga").first())
        visits.picked(tab, "ga", "https://garden.example/")
        assertEquals("https://garden.example/", offered("ga").first())
    }

    @Test fun aPrivateTabsPickIsNotLearned() {
        visitBoth(TabEntry(createdAt = Clock.System.now()))
        visits.picked(TabEntry(createdAt = Clock.System.now(), isPrivate = true), "ga", "https://garden.example/")
        visits.picked(TabEntry(createdAt = Clock.System.now(), isPrivate = true), "ga", "https://secret.example/")
        assertEquals(listOf("https://games.example/", "https://garden.example/"), offered("ga"))
    }

    @Test fun whatIsNoPageOfTheWebOrHasNoTextIsNotLearned() {
        val tab = TabEntry(createdAt = Clock.System.now())
        visitBoth(tab)
        visits.picked(tab, " ", "https://garden.example/")
        visits.picked(tab, "ga", "file:///garden")
        assertEquals(listOf("https://games.example/", "https://garden.example/"), offered("ga"))
    }
}
