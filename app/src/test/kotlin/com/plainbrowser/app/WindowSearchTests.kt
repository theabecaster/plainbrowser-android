package com.plainbrowser.app

import com.plainbrowser.core.browsercore.AddressBarSuggestion
import com.plainbrowser.core.browsercore.DefaultBrowserAsks
import com.plainbrowser.core.browsercore.EarlyResult
import com.plainbrowser.core.browsercore.PageCandidate
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.storage.AddressBarCandidates
import com.plainbrowser.platform.android.BrowserRole
import com.plainbrowser.ui.shell.FoundRows
import com.plainbrowser.ui.shell.SearchRow
import com.plainbrowser.core.storage.EmptyFieldContent
import com.plainbrowser.core.storage.KeptPage
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.coroutines.CoroutineContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a window's field is told, and what its rows do. Which tabs match: `OpenTabRowsTests`. Which pages: `LocalPagesTests`. */
class WindowSearchTests {
    private var store = TabStore()
    private val here = store.windows[0].id
    private var isPrivate = false
    private val asked = ArrayList<String>()
    private val told = ArrayList<FoundRows>()
    private var slow: CompletableDeferred<Unit>? = null
    /** The texts whose read was stopped. */
    private val cut = ArrayList<String>()
    private val live = HashSet<WindowID>()
    private var ahead: suspend (ProfileID) -> Unit = {}

    private val places = object : SearchPlaces {
        override fun load(address: String, learned: String?) { asked += "load $address for $learned" }
        override fun search(words: String) { asked += "search $words" }
        override fun isEmpty(tab: TabID) = store.tabs[tab]?.url == null
        override fun comeForward(window: WindowID) = (window in live).also { if (it) asked += "forward" }
        override fun nothingThere() { asked += "bump" }
        override fun windowIsGone() { asked += "gone" }
        override fun address(tab: TabID) = store.tabs[tab]?.url
        override fun reopen(batch: UUID) { asked += "reopen ${store.reopenClosed(batch).isNotEmpty()}" }
        override fun untypedChanged() { asked += "other rows" }
        override fun editFavorites() { asked += "edit" }
        override var areTabsRead = true
    }

    private val role = MutableStateFlow<BrowserRole?>(BrowserRole.Open)
    private val reminder = BrowserReminder(CoroutineScope(Dispatchers.Unconfined), role, Clock.System::now, EarlyResult(), { DefaultBrowserAsks(metAt = it - 3.days) }, {}).apply { begin() }
    private val row = ReminderRow(reminder, CoroutineScope(Dispatchers.Unconfined)) { awaitCancellation() }.apply { attach(object : ReminderPlaces {
        override val isRegular get() = !isPrivate
        override val isFreshSearch get() = false
        override val isEmpty get() = true
        override val isInSight get() = true
        override fun changed() { asked += "other rows" }
        override fun ask() = BrowserQuestion.Way.Question.also { asked += "asks" }
        override fun openList() = false
        override fun isDone() = Unit
    }) }

    private val search = WindowSearch(here, { isPrivate }, { store }, CoroutineScope(Dispatchers.Unconfined), { _, typed ->
        try { slow?.await() } catch (stopped: CancellationException) { cut += typed; throw stopped }
        AddressBarCandidates(listOf(PageCandidate("https://$typed.example/", null, 1.0, isFavorite = false)), emptyList(), emptyList())
    }, { ahead(it) }, places, Dispatchers.Unconfined, row) { told += it }

    private fun tab(name: String, window: WindowID = here, isPrivate: Boolean = false) = store.open(url = "https://$name.example/", title = name, window = window, isPrivate = isPrivate)
    private fun FoundRows.said() = "$typed: ${tabs.map { it.candidate.title }} ${suggestions.map { (it as AddressBarSuggestion.Page).url }}"
    private fun page() = SearchRow.Suggested(AddressBarSuggestion.Page("https://heron.example/", null, isFavorite = false))
    private fun row() = SearchRow.OpenTab(told.last().tabs.single().candidate)

    @Test fun aTextIsAnsweredWithTabsAndPages() {
        tab("heron")
        tab("front")
        search.opened(comesBack = false)
        search.find("her")
        assertEquals(listOf("her: [heron] [https://her.example/]"), told.map { it.said() })
    }

    /** The pages that are there already come again with the other tabs, and nothing is told before there are pages. */
    @Test fun aTabThatClosesTakesItsRowAway() {
        val heron = tab("heron")
        tab("front")
        search.opened(comesBack = false)
        slow = CompletableDeferred()
        search.find("her")
        store.close(heron)
        assertEquals(0, told.size)
        slow!!.complete(Unit)
        tab("herring")
        tab("front2")
        assertEquals(listOf("her: [] [https://her.example/]", "her: [herring] [https://her.example/]"), told.map { it.said() })
    }

    @Test fun theReminderStandsThereUntilSomethingIsTyped() {
        val reminds = SearchRow.DefaultBrowser(isDone = false)
        search.opened(comesBack = false)
        assertEquals(listOf(reminds), search.untyped)
        search.find("her")
        search.stop()
        assertEquals(emptyList<SearchRow>(), search.untyped)
        search.closed()
        isPrivate = true
        search.opened(comesBack = false)
        assertEquals(emptyList<SearchRow>(), search.untyped)
    }

    @Test fun theReminderGoesAsTheFieldListens() {
        search.opened(comesBack = false)
        asked.clear()
        search.listens()
        assertEquals(emptyList<SearchRow>(), search.untyped)
        assertEquals("the field is told, once", listOf("other rows"), asked.toList())
        search.listens()
        assertEquals(1, asked.size)
    }

    /** Its view goes, and the next one shows the same rows. */
    @Test fun theReminderOutlivesTheViewOfItsField() {
        search.opened(comesBack = false)
        search.end()
        reminder.end()
        search.opened(comesBack = true)
        assertEquals("that ask is over", emptyList<SearchRow>(), search.untyped)
        search.closed()
        role.value = BrowserRole.Held
        role.value = BrowserRole.Open
        search.opened(comesBack = false)
        search.end()
        search.closed()
        assertEquals("the view that went closes the field of no other", 1, search.untyped.size)
        search.opened(comesBack = true)
        search.closed()
        assertEquals(0, search.untyped.size)
    }

    @Test fun theRemindersRowKeepsTheField() {
        val reminds = SearchRow.DefaultBrowser(isDone = false)
        search.opened(comesBack = false)
        assertFalse(search.pick(reminds, null))
        assertEquals(listOf("asks"), asked)
        search.closed()
        assertEquals(emptyList<SearchRow>(), search.untyped)
        search.opened(comesBack = false)
        assertEquals("nobody knows that the question was seen", listOf(reminds), search.untyped)
    }

    @Test fun itsCloseTakesTheReminderAway() {
        search.opened(comesBack = false)
        search.dismiss(SearchRow.DefaultBrowser(isDone = false))
        assertEquals(listOf("other rows") to emptyList<SearchRow>(), asked to search.untyped)
    }

    // What stands there before anything is typed.

    private val reads = EmptyFieldStub()
    private val kept = EmptyFieldPages(CoroutineScope(Dispatchers.Unconfined), reads)
    private val offering by lazy {
        WindowSearch(here, { isPrivate }, { store }, CoroutineScope(Dispatchers.Unconfined), { _, _ -> null }, {}, places, Dispatchers.Unconfined, row, kept) { told += it }
    }
    private val WindowSearch.said get() = favorites.map { it.url } + "|" + untyped.map { if (it is SearchRow.DefaultBrowser) "reminder" else it.said() }
    private fun keep(vararg recent: String, favorites: List<String> = emptyList()) { reads.content = EmptyFieldContent(favorites.map(::kept), recent.map(::kept), emptyList()) }

    /** The reminder would be pushed down by the favorites that come after it. */
    @Test fun untilThePagesAreReadNothingStandsThereAndThenAllOfIt() {
        keep("a", favorites = listOf("f"))
        reads.gate = CompletableDeferred()
        offering.opened(comesBack = false)
        assertEquals(listOf("|"), offering.said)
        reads.gate!!.complete(Unit)
        assertEquals(listOf("other rows"), asked)
        assertEquals(listOf(kept("f").url, "|", "reminder", "a"), offering.said)
    }

    @Test fun anOpenFieldKeepsItsRowsAndTheNextOneHasTheNewest() {
        keep("a")
        offering.opened(comesBack = false)
        kept.visited(store.profileID(here), kept("b").url, null)
        keep("c", "b", "a", favorites = listOf("f"))
        reads.changed()
        assertEquals("nothing moves under a finger", listOf("|", "reminder", "a"), offering.said)
        assertEquals(emptyList<String>(), asked)
        offering.closed()
        offering.opened(comesBack = false)
        assertEquals(listOf(kept("f").url, "|", "reminder", "c", "b", "a"), offering.said)
    }

    @Test fun whoErasesWhatTheyTypedFindsTheNewest() {
        keep("a")
        offering.opened(comesBack = false)
        offering.find("her")
        keep("b", "a", favorites = listOf("f"))
        reads.changed()
        assertEquals("nobody sees them", emptyList<String>(), asked)
        offering.stop()
        assertEquals(listOf(kept("f").url, "|", "b", "a"), offering.said)
    }

    @Test fun whatIsDeletedLeavesAnOpenFieldAtOnce() {
        keep("a")
        offering.opened(comesBack = false)
        keep()
        reads.gate = CompletableDeferred()
        reads.deleted()
        assertEquals("before anything is read again", listOf("|", "reminder"), offering.said)
        assertEquals(listOf("other rows"), asked)
        reads.gate!!.complete(Unit)
        assertEquals("now it is known that nothing is left", listOf("|", "reminder", "hint"), offering.said)
    }

    /** What another window visited meanwhile does not come in between. */
    @Test fun whatADeleteLeavesStandsInItsOrderAgain() {
        keep("a", "b", "c", "d", "e")
        offering.opened(comesBack = false)
        keep("x", "a", "c", "d", "e")
        reads.gate = CompletableDeferred()
        reads.deleted()
        assertEquals(listOf("|", "reminder"), offering.said)
        reads.gate!!.complete(Unit)
        assertEquals(listOf("|", "reminder", "a", "c", "d"), offering.said)
        keep("e")
        reads.deleted()
        assertEquals("none of them is left, and another one is", listOf("|", "reminder", "e"), offering.said)
    }

    @Test fun aCloseThatIsGoneLeavesWithWhatWasDeleted() {
        keep("a")
        val heron = tab("heron")
        tab("front")
        store.close(heron)
        offering.opened(comesBack = false)
        assertEquals(listOf("|", "reminder", "a", "closed heron 1"), offering.said)
        val _ = store.reopenClosed(store.recentlyClosed.last().id)
        reads.deleted()
        assertEquals(listOf("|", "reminder", "a"), offering.said)
    }

    /** Erased between the delete and the read after it. */
    @Test fun whoErasesInTheMiddleOfADeleteFindsWhatIsLeft() {
        keep("a", "b")
        offering.opened(comesBack = false)
        offering.find("her")
        keep("b")
        reads.gate = CompletableDeferred()
        reads.deleted()
        offering.stop()
        assertEquals("and nothing says that there is none", listOf("|"), offering.said)
        reads.gate!!.complete(Unit)
        assertEquals(listOf("|", "b"), offering.said)
    }

    @Test fun pagesThatCouldNotBeReadComeIntoTheNextFieldThatOpens() {
        reads.fails = true
        offering.opened(comesBack = false)
        assertEquals(listOf("|", "reminder"), offering.said)
        offering.closed()
        reads.fails = false
        keep("a")
        reads.gate = CompletableDeferred()
        offering.opened(comesBack = false)
        reads.gate!!.complete(Unit)
        assertEquals("a", offering.said.last())
    }

    /** The store may say so before the window has another screen. */
    @Test fun anotherProfileTakesItsOwnRowsAndNoneOfTheLast() {
        keep("a", favorites = listOf("f"))
        offering.opened(comesBack = false)
        val before = store.profileID(here)
        keep("w")
        reads.gate = CompletableDeferred()
        val _ = store.open(url = "https://front.example/", window = here, profile = store.addProfile("Work"))
        assertTrue("the control", store.profileID(here) != before)
        assertEquals("at once", listOf("|"), offering.said)
        reads.gate!!.complete(Unit)
        assertEquals(listOf("|", "reminder", "w"), offering.said)
        asked.clear()
        kept.visited(before, kept("z").url, null)
        assertEquals("the one before is not heard any more", emptyList<String>(), asked)
        assertEquals(listOf("|", "reminder", "w"), offering.said)
    }

    /** Whoever asks in the middle of a change gets nothing. */
    @Test fun aFieldThatWentPrivateShowsNothingOfBefore() {
        keep("a", favorites = listOf("f"))
        offering.opened(comesBack = false)
        isPrivate = true
        assertEquals(listOf("|"), offering.said)
    }

    /** A window that Android brings back has its field before its tabs. */
    @Test fun untilTheStoredTabsAreReadTheFieldTakesLettersAndHasNoRows() {
        keep("a", favorites = listOf("f"))
        places.areTabsRead = false
        offering.opened(comesBack = true)
        assertEquals(listOf("|"), offering.said)
        assertEquals("nobody's pages are read", 0, reads.asked.size)
        offering.find("her")
        offering.stop()
        assertEquals(listOf("|"), offering.said)
        places.areTabsRead = true
        offering.storeChanged()
        assertEquals(listOf(kept("f").url, "|", "a"), offering.said)
        assertEquals("other rows", asked.last())
    }

    @Test fun whoEditsTheFavoritesSeesItAlsoIfItIsWrittenLate() {
        keep("a", favorites = listOf("f", "g"))
        offering.opened(comesBack = false)
        offering.editFavorites()
        keep("b", "a", favorites = listOf("g"))
        reads.changed()
        assertEquals("and the rows stay", listOf(kept("g").url, "|", "reminder", "a"), offering.said)
        offering.closed()
        offering.opened(comesBack = false)
        keep("b", "a", favorites = listOf("g", "h"))
        reads.changed()
        assertEquals("the next field has edited nothing", listOf(kept("g").url), offering.favorites.map { it.url })
    }

    @Test fun aClosedFieldIsToldNothing() {
        keep("a")
        offering.opened(comesBack = false)
        offering.closed()
        reads.deleted()
        assertEquals(emptyList<String>(), asked)
        assertEquals(emptyList<AddressBarSuggestion.Page>() to emptyList<SearchRow>(), offering.favorites to offering.untyped)
    }

    @Test fun thePageOnTheScreenIsNotAmongThem() {
        keep("a", "b")
        val _ = store.open(url = kept("a").url, window = here)
        offering.opened(comesBack = false)
        assertEquals(listOf("|", "reminder", "b"), offering.said)
    }

    /** What was visited and closed in ordinary tabs is not told to a private one. */
    @Test fun aPrivateFieldHasTheFavoritesAlone() {
        keep("a", favorites = listOf("f"))
        val closed = tab("heron")
        tab("front")
        store.close(closed)
        isPrivate = true
        offering.opened(comesBack = false)
        assertEquals(listOf(kept("f").url, "|"), offering.said)
    }

    @Test fun aClosedTabComesBackOnce() {
        keep()
        val heron = tab("heron")
        tab("front")
        store.close(heron)
        offering.opened(comesBack = false)
        val row = offering.untyped.last()
        assertEquals(SearchRow.Closed(store.recentlyClosed.last().id, "https://heron.example/", "heron", 1), row)
        assertTrue(offering.pick(row, null))
        assertTrue("the field closes for one that is gone too", offering.pick(row, null))
        assertEquals(listOf("reopen true", "reopen false"), asked)
        assertTrue(heron in store.tabs)
    }

    @Test fun aSentenceLeadsNowhere() {
        keep()
        offering.opened(comesBack = false)
        assertFalse(offering.pick(offering.untyped.last(), null))
        assertEquals(emptyList<String>(), asked)
    }

    @Test fun theIndexIsReadAheadAsTheFieldOpensAndNobodyWaitsForIt() {
        val read = ArrayList<ProfileID>()
        val ends = CompletableDeferred<Unit>()
        ahead = { read += it; ends.await() }
        search.opened(comesBack = false)
        assertEquals(listOf(store.profileID(here)), read)
        search.find("her")
        assertEquals(1, told.size)
    }

    @Test fun aReadingAheadEndsWithTheFieldAndMayFail() {
        var stopped = 0
        ahead = { try { CompletableDeferred<Unit>().await() } finally { stopped++ } }
        search.opened(comesBack = false)
        search.closed()
        assertEquals(1, stopped)
        ahead = { error("no file") }
        search.opened(comesBack = false)
        search.find("her")
        assertEquals(1, told.size)
    }

    @Test fun afterTheFieldHasClosedNothingIsTold() {
        search.opened(comesBack = false)
        slow = CompletableDeferred()
        search.find("her")
        search.closed()
        assertEquals(listOf("her"), cut)
        slow!!.complete(Unit)
        tab("heron")
        tab("front")
        assertEquals(0, told.size)
    }

    @Test fun thePagesOfTheTextBeforeAreNotToldForTheNext() {
        tab("front")
        search.opened(comesBack = false)
        search.find("he")
        slow = CompletableDeferred()
        search.find("her")
        tab("heron")
        tab("front2")
        assertEquals(listOf("he: [] [https://he.example/]"), told.map { it.said() })
        slow!!.complete(Unit)
        assertEquals("her: [heron] [https://her.example/]", told.last().said())
    }

    @Test fun anEmptiedFieldIsToldNothing() {
        search.opened(comesBack = false)
        search.find("her")
        told.clear()
        search.stop()
        tab("heron")
        tab("front")
        search.storeChanged()
        assertEquals(0, told.size)
    }

    @Test fun theTabsOfTheStoreBeforeAreNotFoldedOn() {
        val job = Job()
        val never = object : CoroutineDispatcher() { override fun dispatch(context: CoroutineContext, block: Runnable) = Unit }
        val search = WindowSearch(here, { false }, { store }, CoroutineScope(Dispatchers.Unconfined + job), { _, _ -> null }, {}, places, never) { told += it }
        tab("heron")
        tab("front")
        search.opened(comesBack = false)
        store = TabStore()
        val _ = store.addWindow(here)
        tab("heron")
        tab("front")
        search.storeChanged()
        assertEquals("those of the new one alone", 1, job.children.count { it.isActive })
        search.closed()
        assertEquals(0, job.children.count { it.isActive })
    }

    /** At a launch the field opens before the stored tabs are read. */
    @Test fun theStoredTabsAreOfferedOnceTheyAreRead() {
        search.opened(comesBack = false)
        search.find("her")
        store = TabStore()
        val _ = store.addWindow(here)
        tab("heron")
        tab("front")
        search.storeChanged()
        assertEquals("her: [heron] [https://her.example/]", told.last().said())
    }

    @Test fun aPageIsLearnedForWhatWasTyped() {
        search.opened(comesBack = false)
        assertTrue(search.pick(page(), "her"))
        assertTrue(search.pick(page(), null))
        assertTrue(search.pick(SearchRow.Suggested(AddressBarSuggestion.Search("heron nest")), "her"))
        assertEquals(listOf("load https://heron.example/ for her", "load https://heron.example/ for null", "search heron nest"), asked)
    }

    @Test fun aPrivateFieldTeachesNothing() {
        isPrivate = true
        search.opened(comesBack = false)
        assertTrue(search.pick(page(), "her"))
        assertEquals(listOf("load https://heron.example/ for null"), asked)
    }

    @Test fun aTabRowShowsItsTabAndAnEmptyOneGoes() {
        val heron = tab("heron")
        val empty = store.open(window = here)
        search.opened(comesBack = false)
        search.find("her")
        assertTrue(search.pick(row(), "her"))
        assertEquals(heron, store.selectedTabID(here))
        assertNull(store.tabs[empty])
        // One with a page in it stays.
        val front = tab("front")
        search.find("her")
        assertTrue(search.pick(row(), "her"))
        assertTrue(front in store.tabs)
        assertEquals(emptyList<String>(), asked)
    }

    @Test fun aTabThatIsGoneBumpsAndTheFieldStays() {
        val heron = tab("heron")
        tab("front")
        search.opened(comesBack = false)
        search.find("her")
        val row = row()
        store.close(heron)
        assertFalse(search.pick(row, "her"))
        assertEquals(listOf("bump"), asked)
    }

    /** It is on the screen by now, from another place than its row. */
    @Test fun aTabThatIsNotOfferedAnyMoreBumpsToo() {
        val heron = tab("heron")
        tab("front")
        search.opened(comesBack = false)
        search.find("her")
        val row = row()
        store.select(heron)
        assertFalse(search.pick(row, "her"))
        assertEquals(listOf("bump"), asked)
    }

    @Test fun aTabOfAnotherWindowBringsThatForward() {
        val there = store.addWindow()
        val heron = tab("heron", there)
        tab("front", there)
        tab("front")
        search.opened(comesBack = false)
        search.find("her")
        live += there
        assertTrue(search.pick(row(), "her"))
        assertEquals(heron, store.selectedTabID(there))
        assertEquals(listOf("forward"), asked)
        store.select(store.tabs(there).first { it.title == "front" }.id)
        live.clear()
        search.find("her")
        assertTrue(search.pick(row(), "her"))
        assertEquals(listOf("forward", "gone"), asked)
    }
}
