package com.plainbrowser.app

import android.content.Context
import android.view.View
import com.plainbrowser.core.browsercore.PressedElement
import com.plainbrowser.core.browsercore.TabEntry
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.VisitKind
import com.plainbrowser.core.storage.Databases
import com.plainbrowser.core.storage.RestoreGate
import com.plainbrowser.core.storage.recentVisits
import com.plainbrowser.engine.web.AuxiliaryView
import com.plainbrowser.engine.web.EngineFactory
import com.plainbrowser.engine.web.EnginePool
import com.plainbrowser.engine.web.EngineProfile
import com.plainbrowser.engine.web.EngineProfiles
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.EngineTrouble
import com.plainbrowser.engine.web.EngineView
import com.plainbrowser.engine.web.EngineViewEvents
import com.plainbrowser.engine.web.HistoryStep
import com.plainbrowser.engine.web.Later
import com.plainbrowser.engine.web.PageLook
import com.plainbrowser.engine.web.PageParent
import com.plainbrowser.engine.web.PageQuestion
import com.plainbrowser.engine.web.PageState
import com.plainbrowser.engine.web.PageWord
import com.plainbrowser.engine.web.PhoneAccess
import com.plainbrowser.engine.web.PopupNotice
import com.plainbrowser.engine.web.ProfileGate
import com.plainbrowser.engine.web.SiteList
import com.plainbrowser.engine.web.SiteLists
import com.plainbrowser.engine.web.SitePermissions
import com.plainbrowser.engine.web.StoredAnswers
import com.plainbrowser.engine.web.TabShell
import com.plainbrowser.engine.web.scripts.ScriptView
import com.plainbrowser.platform.android.SystemFeature
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.io.path.createTempDirectory
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The stored tabs and their pages. The rules of the pages themselves: `EnginePoolTests`. */
class TabPagesTests {
    private class Page(val events: EngineViewEvents) : EngineView {
        var address: String? = null
        var isClosed = false
        override val view: View get() = error("no Android here")
        override val holdsKeys = false
        override fun hostIn(parent: PageParent?) = Unit
        override fun stand(look: PageLook) = Unit
        override fun keepDrawn(isOn: Boolean) = Unit
        override fun rest(isResting: Boolean) = Unit
        override fun waive(isWaived: Boolean) = Unit
        override fun takeKeys() = Unit
        override fun whenDrawn(then: () -> Unit) = Unit
        override fun drawAgain() = Unit
        var isReturn = false
        override fun load(address: String, isReturn: Boolean) {
            this.address = address
            this.isReturn = isReturn
        }
        override fun stop() = Unit
        override fun loadFromNobody(address: String) = Unit
        override fun reload() = Unit
        override fun goBack() = Unit
        override fun goForward() = Unit
        override fun canGo(forward: Boolean) = false
        override fun tellList() = Unit
        override fun letGoOfList() = Unit
        override fun leaveRefused() = false
        override fun reloadFromOrigin() = Unit
        override fun loadFromOrigin(address: String, isReturn: Boolean) = Unit
        override fun historySteps(forward: Boolean, limit: Int) = emptyList<HistoryStep>()
        override fun go(step: HistoryStep) = Unit
        override fun close() { isClosed = true }
    }

    private object Engine : EngineFactory {
        val pages = mutableListOf<Page>()
        override fun prepare(done: (EngineTrouble?) -> Unit) = done(null)
        override fun view(events: EngineViewEvents, profile: String, isPrivate: Boolean) = Page(events).also { pages += it }
        override fun auxiliary(kind: ScriptView, profile: String, died: () -> Unit): AuxiliaryView = error("no page here is another than a tab's")
        override fun pauseTimers(isPaused: Boolean) = Unit
    }

    private object Never : Later {
        override fun after(wait: Duration, act: () -> Unit) = Later.Cancel { }
        override fun afterFrame(act: () -> Unit) = Later.Cancel { }
        override fun whenIdle(act: () -> Unit) = Later.Cancel { }
    }

    private object NoShell : TabShell {
        override fun ask(tab: EngineTab, word: PageWord, answer: (Boolean) -> Unit) = Unit
        override fun <A> ask(tab: EngineTab, question: PageQuestion<A>, answer: (A) -> Unit): () -> Unit = {}
        var opened: (EngineTab, EngineTab) -> Boolean = { _, _ -> false }
        var closes: (EngineTab) -> Unit = {}
        override fun opened(tab: EngineTab, from: EngineTab) = opened.invoke(tab, from)
        override fun wantsToClose(tab: EngineTab) = closes(tab)
        override fun tell(tab: EngineTab, word: PageWord) = Unit
        override fun pressed(tab: EngineTab, element: PressedElement) = Unit
        override val searchEngine = null
        override fun openInApp(tab: EngineTab, address: String) = false
        override val permissions = SitePermissions(CoroutineScope(Dispatchers.Unconfined), StoredAnswers { error("no page asks here") }, object : PhoneAccess {
            override suspend fun state(tab: EngineTab, feature: SystemFeature) = error("no page asks here")
            override suspend fun ask(tab: EngineTab, features: List<SystemFeature>) = Unit
        }) { _, _ -> false }
        override fun openOutside(tab: EngineTab, address: String) = false
        override fun followOwn(tab: EngineTab, address: String) = Unit
        override val popupSites = SiteLists(object : SiteList {
            override fun contains(site: String) = true
            override fun set(site: String, isIn: Boolean) = Unit
        })
        override fun heldBack(tab: EngineTab, notice: PopupNotice) = null
    }

    private object Ground : PageParent {
        override val windowContext: Context get() = error("no Android here")
        override fun add(page: EngineView, pane: Int, below: Boolean) = Unit
        override fun move(page: EngineView, pane: Int) = Unit
        override fun remove(page: EngineView) = Unit
        override fun cover(pane: Int, tab: EngineTab) = Unit
        override fun uncover(tab: EngineTab) = Unit
    }

    private object Profiles : EngineProfiles {
        val wiped = mutableListOf<String>()
        override fun names() = emptySet<String>()
        override fun make(name: String) = object : EngineProfile {
            override suspend fun marks() = emptyList<String>()
            override suspend fun markSince(mark: String) = emptyList<Long>()
            override suspend fun putMark(mark: String) = true
            override suspend fun write() = Unit
            override suspend fun wipe() = true.also { wiped += name }
        }
        override fun delete(name: String) = false
        override suspend fun forgetSites(listed: Set<String>?) = Unit
    }

    private companion object {
        val folder: File = createTempDirectory("profiles").toFile().apply { deleteOnExit() }

        /** There is one in a process, so also for all tests here. */
        val pool = EnginePool(Engine, Never, NoShell, ProfileGate(Profiles, CoroutineScope(Dispatchers.Unconfined), { folder }, disk = Dispatchers.Unconfined)).also { it.prepare() }
    }

    private val store = TabStore()
    private val window = store.windows[0].id
    private val told = Job()
    private val links = AppLinks(TestTimeSource(), { null }) { _, _ -> false }
    private val began = Clock.System.now()
    @get:Rule val folder = TemporaryFolder()
    private val databases by lazy { Databases(RestoreGate.NothingToRestore) { folder.root.resolve("Plain") } }
    private val writing = CoroutineScope(Job())
    private val visits = Visits(writing) { databases.main().history }
    private val pages = pages(began).also { it.follow(store) }
    private fun pages(began: Instant) = TabPages(pool, CoroutineScope(Dispatchers.Unconfined + told), visits, began, links)
    private val shown = pool.window(Ground).also { it.isSeen = true }

    init {
        Engine.pages.clear()
        NoShell.opened = pages::take
        NoShell.closes = pages::end
    }

    @After fun end() {
        shown.leave()
        store.closeAllTabs(window, isPrivate = true)
        store.closeAllTabs(window, isPrivate = false)
        writing.cancel()
    }

    private fun show() = shown.show(pages.shownIn(store.window(window)))

    @Test fun aStoredTabShowsItsPage() {
        store.open(url = "https://a.example/", title = "a", window = window)
        show()
        assertEquals("https://a.example/", Engine.pages.single().address)
        show()
        assertEquals(1, Engine.pages.size)
    }

    @Test fun whatThePageSaysIsStored() {
        val id = store.open(window = window)
        show()
        pages.tab(id)!!.load("https://b.example/")
        assertEquals("on its way", "https://b.example/", store.tabs[id]!!.url)
        Engine.pages.single().events.changed(PageState("https://b.example/home", "Home"))
        assertEquals("https://b.example/home" to "Home", store.tabs[id]!!.run { url to title })
        Engine.pages.single().events.changed(PageState("https://b.example/bare"))
        assertNull("a page without a title has none", store.tabs[id]!!.title)
    }

    @Test fun aClosedTabTakesItsPageAlong() {
        val id = store.open(url = "https://a.example/", window = window)
        show()
        store.close(id)
        assertTrue(Engine.pages.single().isClosed)
        assertNull(pages.tab(id))
        assertEquals("nobody listens to it any more", 0, told.children.count())
        // Reopened, it is a page of its own.
        store.reopenLastClosed(window = window)
        show()
        assertEquals(2, Engine.pages.size)
    }

    @Test fun ofASplitThePaneInUseIsShown() {
        val (a, b) = List(2) { store.open(url = "https://$it.example/", window = window) }
        store.split(window, showing = a)
        assertEquals(listOf(b, a), store.window(window)!!.panes)
        assertEquals(listOf(a), pages.shownIn(store.window(window)).map { it?.id })
        store.select(b)
        assertEquals(listOf(b), pages.shownIn(store.window(window)).map { it?.id })
    }

    @Test fun aWindowThatIsGoneShowsNothing() = assertEquals(emptyList<EngineTab?>(), pages.shownIn(null))

    /** The session ends with the last private tab of the app, also when one of them never had a page. */
    @Test fun theLastPrivateTabEndsTheSession() {
        Profiles.wiped.clear()
        val first = store.open(url = "https://a.example/", window = window, isPrivate = true)
        val second = store.open(url = "https://b.example/", window = window, inBackground = true, isPrivate = true)
        show()
        val name = Profiles.wiped.single()
        Engine.pages.single().events.visited("https://a.example/", "A")
        store.close(first)
        assertEquals("the other one is still there", listOf(name), Profiles.wiped)
        store.close(second)
        assertEquals(listOf(name, name), Profiles.wiped)
        assertEquals("and nothing of it in the history", emptyList<String>(), history())
    }

    @Test fun aTabOfAnotherProfileHasNoPageYet() {
        val work = store.addProfile("Work")!!
        val id = store.open(url = "https://a.example/", window = window, profile = work)
        assertNull(pages.tab(id))
        store.close(id)
    }

    // --- Windows of a page ---

    @Test fun aWindowOfThePageInFrontComesToTheFrontBesideIt() {
        val from = store.open(url = "https://a.example/", window = window)
        val other = store.open(url = "https://b.example/", window = window, inBackground = true)
        show()
        Engine.pages[0].events.opensWindow()
        val child = store.window(window)!!.selectedTabID!!
        assertEquals(listOf(from, child, other), store.window(window)!!.tabIDs.takeLast(3))
        show()
        assertEquals("the view that the engine fills", 2, Engine.pages.size)
        Engine.pages[1].events.changed(PageState("https://c.example/", "C"))
        assertEquals("https://c.example/", store.tabs[child]!!.url)
        Engine.pages[1].events.visited("https://c.example/", "C")
        assertEquals(listOf("https://c.example/ C Link"), history())
        Engine.pages[1].events.closesWindow()
        assertEquals("back at the page that opened it", from, store.window(window)!!.selectedTabID)
        assertTrue(Engine.pages[1].isClosed)
    }

    @Test fun aWindowOfAPageBehindWaitsInTheList() {
        val from = store.open(url = "https://a.example/", window = window)
        show()
        val front = store.open(url = "https://b.example/", window = window)
        show()
        Engine.pages[0].events.opensWindow()
        assertEquals(front, store.window(window)!!.selectedTabID)
        assertEquals(1, store.tabs.values.count { it.openerID == from })
    }

    @Test fun aTabWhoseLinkWentToAnAppLeavesTheOneBefore() {
        val before = store.open(url = "https://a.example/", window = window)
        val other = store.open(url = "https://b.example/", window = window)
        store.select(before)
        val made = UUID.randomUUID()
        links.madeFor(made, before)
        store.open(url = "https://t.example/1", window = window, id = made)
        show()
        pages.end(pages.tab(made)!!)
        assertEquals("tabs: $other", before, store.window(window)!!.selectedTabID)
        assertNull(store.tabs[made])
        assertFalse(links.offersRedirects(made))
    }

    // --- History ---

    /** What is in the database, the oldest first. */
    private fun history() = runBlocking {
        visits.flush()
        databases.main().recentVisits(99).reversed().map { "${it.url} ${it.title} ${it.kind}" }
    }

    /** A flush of a window that is left has begun already, and holds what it took. */
    @Test fun whoEndsTheProcessWaitsForAWriteThatHasBegun() = runBlocking {
        val isOpen = CompletableDeferred<Unit>()
        val visits = Visits(writing) { isOpen.await(); databases.main().history }
        assertTrue("nobody told anything", visits.isAllWritten && visits.writeAll())
        visits.visited(TabEntry(createdAt = began), "https://a.example/", "A", VisitKind.Link)
        assertFalse(visits.isAllWritten)
        val leaving = launch(Dispatchers.Unconfined) { visits.flush() }
        val again = launch(Dispatchers.Unconfined) { visits.flush() }
        val ending = async(Dispatchers.Unconfined) { visits.writeAll() }
        assertFalse(leaving.isCompleted || again.isCompleted || ending.isCompleted)
        isOpen.complete(Unit)
        assertTrue(ending.await())
        assertEquals(1, databases.main().recentVisits(9).size)
    }

    @Test fun aHistoryThatCannotBeWrittenIsNotDone() = runBlocking {
        var isBroken = true
        val visits = Visits(writing) { if (isBroken) throw IOException("no") else databases.main().history }
        visits.visited(TabEntry(createdAt = began), "https://a.example/", "A", VisitKind.Link)
        assertFalse(visits.writeAll())
        visits.visited(TabEntry(createdAt = began), "https://b.example/", "B", VisitKind.Link)
        assertFalse(visits.writeAll() || visits.isAllWritten)
        isBroken = false
        assertTrue(visits.writeAll())
        assertEquals(setOf("https://a.example/", "https://b.example/"), databases.main().recentVisits(9).mapTo(HashSet()) { it.url })
    }

    @Test fun aVisitAndItsLaterTitleAreWritten() {
        val id = store.open(window = window)
        show()
        pages.load(id, "https://a.example/", VisitKind.Typed)
        val page = Engine.pages.single().events
        page.visited("https://a.example/", "")
        page.changed(PageState("https://a.example/"))
        page.named("https://a.example/", "A")
        page.visited("https://a.example/two", "Two")
        assertEquals(listOf("https://a.example/ A Typed", "https://a.example/two Two Link"), history())
    }

    @Test fun aTypedLoadThatCameToNothingMakesNoLinkATypedOne() {
        val id = store.open(window = window)
        show()
        pages.load(id, "https://a.example/", VisitKind.Typed)
        val page = Engine.pages.single().events
        page.changed(PageState("https://a.example/", isLoading = true, isOnItsWay = true))
        page.changed(PageState("https://a.example/"))
        page.visited("https://b.example/", "B")
        assertEquals(listOf("https://b.example/ B Link"), history())
    }

    @Test fun aTitleNamesNoOtherVisit() {
        val id = store.open(window = window)
        show()
        pages.load(id, "https://a.example/", VisitKind.Link)
        val page = Engine.pages.single().events
        page.visited("https://a.example/", "A")
        page.named("https://a.example/#part", "Part")
        page.visited("https://b.example/", "B")
        page.named("https://a.example/", "Late")
        assertEquals(listOf("https://a.example/ A Link", "https://b.example/ B Link"), history())
    }

    /** Its page has no way to here before step 7.6, so the rule is asked itself. */
    @Test fun nothingOfAPrivateTabIsWritten() {
        val (own, other) = listOf(true, false).map { TabEntry(isPrivate = it, createdAt = began) }
        visits.visited(own, "https://secret.example/", "Secret", VisitKind.Typed)
        visits.named(own, "https://secret.example/", "Secret name")
        assertEquals(emptyList<String>(), history())
        // Not under the visit of a regular tab to the same page either.
        visits.visited(other, "https://a.example/", "A", VisitKind.Link)
        visits.named(own, "https://a.example/", "Signed in as somebody")
        assertEquals(listOf("https://a.example/ A Link"), history())
    }

    @Test fun onlyPagesOfTheWebAreWritten() {
        val tab = TabEntry(createdAt = began)
        for (address in listOf("about:blank", "data:text/html,x", "blob:https://a.example/1", "HTTPS://a.example/")) visits.visited(tab, address, "", VisitKind.Link)
        assertEquals(listOf("HTTPS://a.example/ null Link"), history())
    }

    @Test fun aLinkFromOutsideIsAVisitAndATabFromBeforeIsNone() {
        store.open(url = "https://new.example/", window = window)
        show()
        assertFalse("nobody has seen it", Engine.pages[0].isReturn)
        val later = pages(Clock.System.now() + 1.seconds)
        later.follow(store)
        store.open(url = "https://old.example/", window = window)
        shown.show(later.shownIn(store.window(window)))
        assertTrue("older than the process", Engine.pages[1].isReturn)
        later.follow(TabStore())
    }

    @Test fun aTabThatIsOpenedAgainBringsItsPageBack() {
        val id = store.open(url = "https://a.example/", window = window)
        show()
        Engine.pages[0].events.visited("https://a.example/", "A")
        store.close(id)
        store.reopenLastClosed(window = window)
        show()
        assertEquals(listOf(false, true), Engine.pages.map { it.isReturn })
    }

    /** What it did not take comes with the next one. */
    @Test fun aDatabaseThatDoesNotOpenStopsNothing() {
        var isThere = false
        val visits = Visits(writing) { if (isThere) databases.main().history else throw IOException("no room") }
        val tab = TabEntry(createdAt = began)
        visits.visited(tab, "https://a.example/", "A", VisitKind.Link)
        runBlocking { visits.flush() }
        isThere = true
        visits.visited(tab, "https://b.example/", "B", VisitKind.Link)
        runBlocking { visits.flush() }
        assertEquals(listOf("https://a.example/ A Link", "https://b.example/ B Link"), history())
    }

    /** The stored tabs are read: the same tabs in another store, and one that is not in it. */
    @Test fun anotherStoreKeepsThePagesOfItsTabs() {
        val kept = store.open(url = "https://a.example/", window = window)
        show()
        val gone = store.open(url = "https://b.example/", window = window)
        show()
        val next = TabStore()
        next.open(url = "https://a.example/", id = kept)
        pages.follow(next)
        assertEquals(listOf(false, true), Engine.pages.map { it.isClosed })
        assertNull(pages.tab(gone))
        Engine.pages[0].events.changed(PageState("https://a.example/", "New"))
        assertEquals("New", next.tabs[kept]!!.title)
        store.close(kept)
        assertFalse("the store before has no say", Engine.pages[0].isClosed)
        next.close(kept)
        assertTrue(Engine.pages[0].isClosed)
    }
}
