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
