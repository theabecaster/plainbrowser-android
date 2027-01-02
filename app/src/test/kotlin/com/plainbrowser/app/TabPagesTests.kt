package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.core.browsercore.PageEntry
import com.plainbrowser.core.browsercore.TabEntry
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabRestorationState
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.VisitKind
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.browsercore.tabStateReadLimit
import com.plainbrowser.core.storage.ClearGeneration
import com.plainbrowser.core.storage.KeyLosses
import com.plainbrowser.core.storage.SealedFiles
import com.plainbrowser.core.storage.TabStateFiles
import com.plainbrowser.core.storage.privacyReport
import com.plainbrowser.core.storage.recentVisits
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.TabFile
import com.plainbrowser.engine.web.HostLookup
import com.plainbrowser.engine.web.PageFailure
import com.plainbrowser.engine.web.PageHistory
import com.plainbrowser.engine.web.PagePlace
import com.plainbrowser.engine.web.PageState
import com.plainbrowser.engine.web.StoppedTrackers
import java.io.IOException
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The stored tabs and their pages. The rules of the pages themselves: `EnginePoolTests`. */
class TabPagesTests : TabPagesCase() {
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

    /** Closed before its first page came, which the page's state does not say. */
    @Test fun aClosedTabTakesWhatWasTypedInItAlong() {
        val waiting = Job()
        val corrections = AddressCorrections(
            CoroutineScope(Dispatchers.Unconfined + waiting), Dispatchers.Unconfined, HostLookup { false }, { true }, { flowOf(true) }, { emptySet() }, { null }, { _, _, _ -> }, { }, { false }, { true }, { },
        )
        pages.closed = corrections::forget
        val failure = PageFailure("https://heron.clm/", LoadFailure.NotFound, false, 1)
        val ids = listOf(true, true, false).map { store.open(window = window, isPrivate = it) }
        for (id in ids) {
            pages.load(id, failure.address, VisitKind.Typed)
            corrections.typed(TypedLoad(id, "heron.clm", failure.address, isPrivate = id != ids[2], pages.tab(id)!!.state))
        }
        assertEquals(3, waiting.children.count())
        store.close(ids[0])
        assertNull(corrections.of(ids[0], failure))
        assertEquals(2, waiting.children.count())
        store.closeAllTabs(window, isPrivate = true)
        assertEquals("the private session is over", listOf(null, null, "heron.clm"), ids.map { corrections.typedFor(it, failure)?.text })
        store.close(ids[2])
        assertEquals("nobody waits for them", 0, waiting.children.count())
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

    /** Its opener is next only while it is on its first page. */
    @Test fun aWindowThatWentOnAndClosesItselfLeavesItsNeighbour() {
        val _ = store.open(url = "https://a.example/", window = window)
        val other = store.open(url = "https://b.example/", window = window, inBackground = true)
        show()
        Engine.pages[0].events.opensWindow()
        val child = store.window(window)!!.selectedTabID!!
        show()
        assertFalse(pages.wentOn(child))
        Engine.pages[1].events.changed(PageState("https://c.example/2", "C", canGoBack = true))
        assertTrue(pages.wentOn(child))
        Engine.pages[1].events.closesWindow()
        assertEquals(other, store.window(window)!!.selectedTabID)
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

    // --- Tabs that come back ---

    private val keys = TestKeys()

    /** One process of Plain: the tabs that are there as it begins come back from their files, unless [isFirst]. The files are real. */
    private inner class Process(thread: CoroutineScope, isFirst: Boolean = false, @Volatile var isBroken: Boolean = false, private val opens: CompletableJob? = null) {
        private val job = Job()
        private val scope = CoroutineScope(thread.coroutineContext + job)
        val generation = ClearGeneration { folder.root.resolve("phone") }
        val files = TabStateFiles(SealedFiles("tab-state", keys, KeyLosses { folder.root.resolve("phone") }, largest = 8_000_000) { if (isBroken) throw IOException("no room"); folder.root.resolve("phone/TabState") }, generation)

        /** The rest before a write is over. */
        var rest = CompletableDeferred<Unit>()

        /** The answer of its files is under way until then. */
        var holds: CompletableJob? = null

        /** How often its files were asked for a tab, and how often they have answered. */
        var asks = 0
        var answers = 0
        val states = TabStates(scope, generation, files, wait = { if (it != FixedChoices.tabStateReadLimit) rest.await() else if (opens == null) awaitCancellation() }) { id ->
            asks++
            opens?.join()
            files.read(id).also {
                answers++
                holds?.join()
            }
        }
        private val before = if (isFirst) emptySet() else store.tabs.keys.toSet()
        val pages = TabPages(pool, scope, visits, links, states) { _, id -> id !in before }.also { it.follow(store) }
        fun show() = shown.show(pages.shownIn(store.window(window)))
        suspend fun page(at: Int) = until("page $at") { Engine.pages.size > at }.let { Engine.pages[at] }

        /** The file that takes long is there. */
        suspend fun opensNow(id: TabID) {
            val tab = pages.tab(id)!!
            opens!!.complete()
            until("its file is read") { tab.file.mayWrite || tab.file.state == TabFile.State.Unreadable }
        }

        /** Returns once the sweep has gone by every file, or failed. */
        suspend fun sweeps(named: suspend () -> Set<TabID>) {
            val others = job.children.toSet()
            states.sweep(store, named)
            val sweep = job.children.toSet() - others
            until("the sweep is over") { sweep.all { it.isCompleted } }
        }

        /** Somebody clears website data. */
        suspend fun clears() {
            generation.load()
            folder.root.resolve("phone").mkdirs()
            folder.root.resolve("phone/clear-generation").writeText("${(generation.current ?: 0) + 1}")
            generation.load()
        }

        /** What the next process finds. */
        suspend fun file(id: TabID) = (files.read(id) as? TabStateFiles.Read.Found)?.state

        /**
         * Everything is written, and then it ends. On the main thread the store hears an address in the turn in which it comes. Here that is a
         * later turn, and [TabStates.flush] gives none when the disk was quick.
         */
        suspend fun leaves(tab: TabID) {
            until("the store has heard") { store.tabs[tab]!!.url == pages.tab(tab)!!.stored().first }
            states.flush()
            ends()
        }

        /** All at once: nothing more is written. */
        fun ends() {
            pages.follow(TabStore())
            job.cancel()
        }
    }

    @Test fun aTabComesBackWithItsList() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        val first = Process(this, isFirst = true)
        first.show()
        first.page(0).isAt("a.example/1")
        first.page(0).isAt("a.example/1", "a.example/2")
        first.page(0).events.placed(PagePlace.of("[0,900,5000,[[\"k\",\"v\"]]]")!!, "https://a.example", isAsked = false)
        assertEquals("not at every word", null, folder.root.resolve("phone/TabState").list())
        first.leaves(id)
        assertTrue(first.states.isAllWritten)

        val second = Process(this)
        second.show()
        val page = second.page(1)
        assertEquals("https://a.example/2" to true, page.address to page.isReturn)
        assertEquals("[0.0, 900.0] [[\"k\",\"v\"]]", page.given?.script()?.run { "${get("scroll")} ${get("storage")}" })
        assertEquals(listOf("https://a.example/1"), second.pages.tab(id)!!.back)
        assertEquals("https://a.example/2", store.tabs[id]!!.url)
        second.ends()
    }

    @Test fun aTabIsWrittenAfterARest() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        val now = Process(this)
        now.show()
        now.page(0).isAt("a.example/1")
        repeat(5) { yield() }
        assertFalse(now.states.isAllWritten || now.states.has(id))
        now.rest.complete(Unit)
        until("it is written") { now.states.has(id) && now.states.isAllWritten }
        now.ends()
    }

    @Test fun aTabThatIsOpenedAgainHasItsList() = runBlocking {
        val now = Process(this)
        val id = store.open(url = "https://a.example/1", window = window)
        now.show()
        now.page(0).isAt("a.example/1")
        now.page(0).isAt("a.example/1", "a.example/2")
        until("the store has heard") { store.tabs[id]!!.url == "https://a.example/2" }
        store.close(id)
        store.reopenLastClosed(window = window)
        now.show()
        assertEquals("https://a.example/2", now.page(1).address)
        assertEquals(listOf("https://a.example/1"), now.pages.tab(id)!!.back)
        now.ends()
    }

    @Test fun nothingOfAPrivateTabIsKept() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window, isPrivate = true)
        val now = Process(this)
        now.show()
        now.page(0).isAt("a.example/1")
        now.states.flush()
        store.close(id)
        now.states.flush()
        assertFalse(now.states.has(id))
        assertNull(folder.root.resolve("phone/TabState").list())
        now.ends()
    }

    /** Its tab comes by its address, and its list is there again at a later start. */
    @Test fun aFileThatDoesNotOpenIsKeptUntilThePersonGoesOn() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        val first = Process(this)
        first.show()
        first.page(0).isAt("a.example/1", "a.example/2")
        first.leaves(id)
        suspend fun listAtTheNextStart() = Process(this).let { (it.files.read(id) as? TabStateFiles.Read.Found)?.state?.entries?.size.also { _ -> it.ends() } }
        // The next process: nothing of the key is in its memory.
        keys.isPhoneUnlocked = false
        suspend fun Process.unlocked(): Int? {
            val before = asks
            states.flush()
            until("its file was asked for") { asks > before && asks == answers }
            keys.isPhoneUnlocked = true
            return listAtTheNextStart().also { keys.isPhoneUnlocked = false }
        }
        val second = Process(this)
        second.show()
        assertEquals("https://a.example/2", second.page(1).address)
        second.page(1).isAt("a.example/2", isAsked = true)
        assertEquals("what comes by itself takes nothing's place", 2, second.unlocked())
        second.page(1).events.visited("https://a.example/9", "9")
        second.page(1).isAt("a.example/2", "a.example/9")
        assertEquals("nor does what the page does by itself", 2, second.unlocked())
        second.page(1).follows()
        second.page(1).isAt("a.example/2", "a.example/3", "a.example/4")
        second.states.flush()
        assertFalse("the phone is still locked", second.states.isAllWritten)
        keys.isPhoneUnlocked = true
        second.states.prepare()
        until("it is written once the phone is unlocked") { second.states.isAllWritten }
        assertEquals(3, listAtTheNextStart())
        second.ends()
    }

    /** The phone was locked as the tab came back, and the person has only looked at it. */
    @Test fun aFileThatOpensAfterAllPutsItsPagesBehind() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        val first = Process(this)
        first.show()
        first.page(0).isAt("a.example/1", "a.example/2")
        first.leaves(id)
        keys.isPhoneUnlocked = false
        val second = Process(this)
        second.show()
        second.page(1).isAt("a.example/2", isAsked = true)
        keys.isPhoneUnlocked = true
        second.states.prepare()
        until("its list is there") { second.pages.tab(id)!!.back == listOf("https://a.example/1") }
        second.page(1).isAt("a.example/2", "a.example/3")
        second.states.flush()
        assertEquals(3, second.file(id)?.entries?.size)
        second.ends()
    }

    /** The answer that it does not open is under way as the phone is unlocked. */
    @Test fun aFileThatOpensJustAfterItWasAskedForIsReadAgain() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        val first = Process(this)
        first.show()
        first.page(0).isAt("a.example/1", "a.example/2")
        first.leaves(id)
        keys.isPhoneUnlocked = false
        val second = Process(this)
        second.holds = Job()
        second.show()
        until("the answer is there") { second.answers == 1 }
        second.states.prepare()
        second.holds!!.complete()
        until("one wish is one look") { second.pages.tab(id)!!.file.state == TabFile.State.Unreadable && second.answers == 2 }
        repeat(50) { yield() }
        // The next look would be asked for at once, and its answer may take longer than this.
        assertEquals(2, second.asks)
        second.holds = Job()
        second.states.prepare()
        until("the answer is there") { second.answers == 3 }
        keys.isPhoneUnlocked = true
        second.states.prepare()
        second.holds!!.complete()
        until("its list is there") { second.pages.tab(id)!!.back == listOf("https://a.example/1") }
        assertEquals("once more, and not over and over", 4, second.answers)
        second.ends()
    }

    /** One tab's page does not answer, and another one comes back. Nobody waits for what is not its own. */
    @Test fun aTabWaitsForNoOtherOne() = runBlocking {
        val now = Process(this)
        store.open(url = "https://a.example/1", window = window)
        now.show()
        now.page(0).isAt("a.example/1", isAsked = true)
        now.page(0).asked = mutableListOf()
        val leaving = launch(start = CoroutineStart.UNDISPATCHED) { now.states.flush() }
        store.open(url = "https://b.example/", window = window)
        now.show()
        assertEquals("https://b.example/", now.page(1).address)
        leaving.cancel()
        now.ends()
    }

    /** The tab before it waits for a file that never comes. */
    @Test fun aTabThatIsOpenedAgainWaitsNoLongerThanAnyOther() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        val now = Process(this, opens = Job())
        now.show()
        now.page(0).isAt("a.example/1", isAsked = true)
        now.page(0).isAt("a.example/1", "a.example/2")
        until("the store has heard") { store.tabs[id]!!.url == "https://a.example/2" }
        store.close(id)
        assertFalse("nobody knows what its file says", now.states.isAllWritten)
        store.reopenLastClosed(window = window)
        now.show()
        assertEquals("https://a.example/2", now.page(1).address)
        now.opensNow(id)
        assertEquals("what the closed one had came first", listOf("https://a.example/1"), now.pages.tab(id)!!.back)
        now.ends()
    }

    @Test fun aFileThatComesTooLatePutsItsPagesBehindAndLoadsNothing() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        val first = Process(this)
        first.show()
        first.page(0).isAt("a.example/1", "a.example/2")
        first.leaves(id)
        val second = Process(this, opens = Job())
        second.show()
        assertEquals("https://a.example/2", second.page(1).address)
        second.page(1).isAt("a.example/2", isAsked = true)
        second.page(1).isAt("a.example/2")
        second.page(1).isAt("a.example/2", "a.example/3")
        assertTrue("leaving waits for no file", withTimeoutOrNull(5.seconds) { second.states.flush() } != null)
        second.opensNow(id)
        assertEquals("behind those that the engine has", listOf("https://a.example/1"), second.pages.tab(id)!!.back)
        assertEquals(2, Engine.pages.size)
        assertFalse(second.states.has(id))
        second.rest.complete(Unit)
        until("it is written, though nothing changes any more") { second.states.has(id) }
        second.states.flush()
        assertEquals(3, second.file(id)?.entries?.size)
        second.page(1).isAt("a.example/2", "a.example/3", "a.example/4")
        second.states.flush()
        assertEquals("it is written like any other", 4, second.file(id)?.entries?.size)
        second.ends()
    }

    /** Nobody has seen the tab yet, so no load has begun. */
    @Test fun aFileThatComesLateToATabInTheBackCounts() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        val first = Process(this)
        first.show()
        first.page(0).isAt("a.example/1", "a.example/2")
        first.leaves(id)
        val second = Process(this, opens = Job())
        val tab = second.pages.shownIn(store.window(window)).single()!!
        second.opensNow(id)
        assertEquals(listOf("https://a.example/1"), tab.back)
        second.show()
        second.page(1).isAt("a.example/2", isAsked = true)
        second.page(1).isAt("a.example/2")
        second.page(1).isAt("a.example/2", "a.example/3")
        second.states.flush()
        assertEquals("it is written like any other", 3, (second.files.read(id) as? TabStateFiles.Read.Found)?.state?.entries?.size)
        second.ends()
    }

    @Test fun aTabWithoutAFileIsWrittenAlsoWhenThatIsKnownLate() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        val only = Process(this, opens = Job())
        only.show()
        only.page(0).isAt("a.example/1")
        only.opensNow(id)
        only.page(0).isAt("a.example/1", "a.example/2")
        only.states.flush()
        assertEquals(2, (only.files.read(id) as? TabStateFiles.Read.Found)?.state?.entries?.size)
        only.ends()
    }

    @Test fun theFilesOfTabsThatAreGoneGo() = runBlocking {
        val (open, named, gone) = List(3) { store.open(url = "https://a.example/$it", window = window) }
        val first = Process(this, isFirst = true)
        val state = TabRestorationState("https://a.example/", "A")
        for (tab in listOf(open, named, gone)) first.files.save(tab, isPrivate = false, state, capturedAt = 0)
        first.files.flush()
        first.ends()
        listOf(named, gone).forEach(store::close)
        fun there() = listOf(open, named, gone).map { folder.root.resolve("phone/TabState/${it.iosText}").exists() }
        val now = Process(this)
        now.rest.complete(Unit)
        now.sweeps { throw IOException("the database does not answer") }
        assertEquals(listOf(true, true, true), there())
        now.sweeps { setOf(named) }
        assertEquals(listOf(true, true, false), there())
        now.ends()
    }

    @Test fun aDiskThatGivesNothingStopsNoPage() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        val now = Process(this, isBroken = true)
        now.show()
        assertEquals("https://a.example/1", now.page(0).address)
        now.states.flush()
        assertFalse(now.states.has(id))
        now.page(0).isAt("a.example/1", isAsked = true)
        now.states.flush()
        assertTrue("nobody knows what its file has, and nobody went on from there", now.states.isAllWritten)
        now.page(0).follows()
        now.page(0).isAt("a.example/1", "a.example/2")
        now.states.flush()
        assertFalse("it is owed", now.states.isAllWritten)
        store.close(id)
        now.states.flush()
        assertFalse("also once it is closed", now.states.isAllWritten)
        now.isBroken = false
        now.states.flush()
        assertTrue(now.states.isAllWritten)
        assertEquals("https://a.example/2", now.file(id)?.address)
        now.ends()
    }

    /** The first one of two windows that leave has asked the page already, and the page takes its time. */
    @Test fun aWriteThatIsUnderWayIsWaitedFor() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        val now = Process(this)
        now.show()
        now.page(0).isAt("a.example/1")
        store.open(url = "https://b.example/", window = window)
        now.show()
        now.page(0).asked = mutableListOf()
        val leaving = launch(start = CoroutineStart.UNDISPATCHED) { now.states.flush() }
        assertFalse(now.states.isAllWritten)
        now.states.flush()
        assertTrue(now.states.isAllWritten && now.states.has(id))
        leaving.join()
        now.ends()
    }

    /** The page rests as soon as the window is gone. */
    @Test fun thePageOnScreenIsAskedBeforeAnythingIsWaitedFor() = runBlocking {
        val now = Process(this)
        val other = store.open(url = "https://a.example/1", window = window)
        now.show()
        now.page(0).isAt("a.example/1")
        store.open(url = "https://b.example/", window = window)
        now.show()
        now.page(1).isAt("b.example/")
        val asked = mutableListOf<() -> Unit>().also { now.page(1).asked = it }
        store.close(other)
        val leaving = launch(start = CoroutineStart.UNDISPATCHED) { now.states.flush() }
        assertEquals(1, asked.size)
        leaving.join()
        now.ends()
    }

    /** A page that is busy is being asked for an earlier write, and another window leaves. */
    @Test fun nobodyWaitsForTheQuestionOfBefore() = runBlocking {
        val now = Process(this)
        store.open(url = "https://a.example/1", window = window)
        now.show()
        now.page(0).isAt("a.example/1")
        val asked = mutableListOf<() -> Unit>().also { now.page(0).asked = it }
        now.rest.complete(Unit)
        until("the page is asked") { asked.size == 1 }
        val leaving = launch(start = CoroutineStart.UNDISPATCHED) { now.states.flush() }
        assertEquals(2, asked.size)
        asked.forEach { it() }
        leaving.join()
        now.ends()
    }

    /** The disk was full, and has room again. Nothing of the tab has changed since, and it is saved once more. */
    @Test fun aSaveWithoutAChangeTriesAgainWhatFailed() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        val now = Process(this, isBroken = true)
        now.show()
        until("nobody asks for the file") { now.asks == now.answers }
        now.page(0).isAt("a.example/1", isAsked = true)
        now.page(0).follows()
        now.page(0).isAt("a.example/1", "a.example/2")
        now.states.flush()
        assertFalse(now.states.isAllWritten)
        now.isBroken = false
        now.rest.complete(Unit)
        now.page(0).isAt("a.example/1", "a.example/2")
        until("it is written") { now.states.isAllWritten }
        assertEquals("https://a.example/2", now.file(id)?.address)
        now.ends()
    }

    /** What kept the file from opening is over, and nobody has said so. */
    @Test fun aSaveAsksAgainForAFileThatDidNotOpen() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        val first = Process(this)
        first.show()
        first.page(0).isAt("a.example/1", "a.example/2")
        first.leaves(id)
        keys.isPhoneUnlocked = false
        val second = Process(this)
        second.show()
        second.page(1).isAt("a.example/2", isAsked = true)
        until("nobody asks for the file") { second.asks == second.answers }
        keys.isPhoneUnlocked = true
        val asks = second.asks
        second.rest.complete(Unit)
        second.page(1).isAt("a.example/2")
        until("its list is there") { second.pages.tab(id)!!.back == listOf("https://a.example/1") }
        assertEquals(asks + 1, second.asks)
        second.ends()
    }

    /** It is closed while its page is asked. Who reads its file now would write over what the next tab of its id has. */
    @Test fun aClosedTabAsksForNoFile() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        val now = Process(this, isBroken = true)
        now.show()
        until("nobody asks for the file") { now.asks == now.answers }
        now.page(0).isAt("a.example/1", isAsked = true)
        val asked = mutableListOf<() -> Unit>().also { now.page(0).asked = it }
        now.rest.complete(Unit)
        until("the page is asked") { asked.size == 1 }
        store.close(id)
        val asks = now.asks
        asked.forEach { it() }
        repeat(20) { yield() }
        assertEquals(asks, now.asks)
        now.ends()
    }

    @Test fun theKeyIsThereWhenThePhoneLocks() = runBlocking {
        val now = Process(this)
        val id = store.open(url = "https://a.example/1", window = window)
        now.show()
        now.states.prepare()
        keys.isPhoneUnlocked = false
        now.page(0).isAt("a.example/1")
        now.states.flush()
        assertTrue(now.states.isAllWritten)
        keys.isPhoneUnlocked = true
        assertEquals("https://a.example/1", now.file(id)?.address)
        now.ends()
    }

    /** Website data is cleared while the page is asked, or before anybody has asked it again. */
    @Test fun whatWasClearedIsNotWrittenAgain() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        val now = Process(this)
        now.show()
        now.page(0).isAt("a.example/1")
        now.states.prepare()
        suspend fun placed(value: Int) = now.page(0).events.placed(PagePlace.of("[0,900,5000,[[\"k\",\"$value\"]]]")!!, "https://a.example", isAsked = false)
        val page = now.page(0)
        placed(1)
        now.states.flush()
        assertEquals("[[\"k\",\"1\"]]", now.file(id)?.storage?.values)
        page.asked = mutableListOf()
        val leaving = launch(start = CoroutineStart.UNDISPATCHED) { now.states.flush() }
        now.clears()
        leaving.join()
        page.events.placed(PagePlace.of("[0,950,5000]")!!, "https://a.example", isAsked = false)
        now.states.flush()
        assertEquals("950.0 null", now.file(id)!!.run { "${scroll?.y} $storage" })
        page.asked = null
        placed(2)
        now.states.flush()
        assertEquals("[[\"k\",\"2\"]]", now.file(id)?.storage?.values)
        // The page has emptied it and filled it anew, and its file is from before.
        now.clears()
        placed(3)
        placed(2)
        now.states.flush()
        assertEquals("[[\"k\",\"2\"]]", now.file(id)?.storage?.values)
        now.ends()
    }

    /** Its page takes its time to tell its place, and the tab is closed and opened again meanwhile. */
    @Test fun whatAClosedTabHadIsNotWrittenOverTheNewOne() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        val now = Process(this, isFirst = true)
        now.show()
        now.page(0).isAt("a.example/1", "a.example/2")
        val asked = mutableListOf<() -> Unit>().also { now.page(0).asked = it }
        val leaving = launch(start = CoroutineStart.UNDISPATCHED) { now.states.flush() }
        until("the store has heard") { store.tabs[id]!!.url == "https://a.example/2" }
        store.close(id)
        store.reopenLastClosed(window = window)
        now.show()
        now.page(1).isAt("a.example/2", isAsked = true)
        now.page(1).isAt("a.example/2")
        now.page(1).isAt("a.example/2", "a.example/3")
        now.states.flush()
        asked.forEach { it() }
        leaving.join()
        now.states.flush()
        assertEquals(3, now.file(id)?.entries?.size)
        now.ends()
    }

    @Test fun whatWasKeptBeforeAClearIsOldAlsoWhenTheFilesOpenLater() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        val now = Process(this, isBroken = true)
        now.show()
        now.page(0).isAt("a.example/1")
        now.page(0).follows()
        now.page(0).isAt("a.example/1", "a.example/2")
        now.page(0).events.placed(PagePlace.of("[0,900,5000,[[\"k\",\"1\"]]]")!!, "https://a.example", isAsked = false)
        now.states.flush()
        now.clears()
        now.isBroken = false
        now.states.flush()
        assertEquals("900.0 null", now.file(id)!!.run { "${scroll?.y} $storage" })
        now.ends()
    }

    @Test fun nothingIsGivenBackWhileNobodyKnowsOfAClear() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        assertTrue(folder.root.resolve("phone").mkdirs())
        folder.root.resolve("phone/clear-generation").writeText("damaged")
        val now = Process(this)
        now.show()
        now.page(0).isAt("a.example/1")
        now.page(0).events.placed(PagePlace.of("[0,900,5000,[[\"k\",\"1\"]]]")!!, "https://a.example", isAsked = false)
        suspend fun comesAgain(): String {
            val before = Engine.pages.size
            Engine.pages.last().events.died()
            now.pages.tab(id)!!.reload()
            return now.page(before).given.let { "${it?.scroll?.y} ${it?.storage?.values}" }.also { now.page(before).isAt("a.example/1") }
        }
        assertEquals("900.0 null", comesAgain())
        now.ends()
    }

    /** As the app makes it. */
    @Test fun theStoreSaysWhichTabsAreFromBefore() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        val first = Process(this)
        first.show()
        first.page(0).isAt("a.example/1", "a.example/2")
        first.leaves(id)
        val next = TabStore(store.session)
        val states = TabStates(this, first.generation, first.files)
        val pages = TabPages(pool, this, visits, links, states).also { it.follow(next) }
        val back = pages.tab(id)!!
        until("its file is read") { back.back.isNotEmpty() }
        assertEquals("https://a.example/2", back.state.value.address)
        val new = pages.tab(next.open(url = "https://b.example/", window = next.windows[0].id))!!
        assertEquals("nobody looks for its file", TabFile.State.Here, new.file.state)
        pages.follow(TabStore())
        coroutineContext.cancelChildren()
    }

    /** The database is written before the file, and Plain may end between the two: the file brings back a page that is whole. */
    @Test fun aNewerAddressInTheDatabaseDoesNotCount() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        val first = Process(this)
        first.show()
        first.page(0).isAt("a.example/1", "a.example/2")
        first.leaves(id)
        store.updatePage(id, "https://a.example/3", "3")
        val second = Process(this)
        second.show()
        assertEquals("https://a.example/2", second.page(1).address)
        assertEquals(listOf("https://a.example/1"), second.pages.tab(id)!!.back)
        second.ends()
    }

    /** The database may know its address already, and nothing else says that it is not to be asked for. */
    @Test fun aPageOfAFormIsWrittenAtOnce() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        val now = Process(this)
        now.show()
        now.states.prepare()
        now.page(0).run {
            events.listed(listOf(PageHistory.Entry("1", "https://a.example/1")), 0, isAnother = true, isForm = true)
            events.changed(PageState("https://a.example/1", "1"))
        }
        until("nobody rests") { now.states.has(id) }
        assertEquals(PageEntry.Kind.Form, now.file(id)?.entries?.single()?.kind)
        now.ends()
    }

    @Test fun thePageThatShowsIsStoredAndNotTheOneOnItsWay() {
        val id = store.open(url = "https://a.example/1", window = window)
        show()
        Engine.pages[0].isAt("a.example/1")
        pages.tab(id)!!.load("https://b.example/file.zip")
        assertEquals("https://a.example/1" to "1", store.tabs[id]!!.run { url to title })
    }

    /** Such an address is the page itself. */
    @Test fun thePageInAnAddressIsNotStored() = runBlocking {
        val id = store.open(url = "https://a.example/1", window = window)
        val now = Process(this)
        now.show()
        now.page(0).run {
            events.listed(listOf(PageHistory.Entry("1", "https://a.example/1"), PageHistory.Entry("Bittern", "data:text/html,heron")), 1)
            events.changed(PageState("data:text/html,heron", "Bittern"))
        }
        assertEquals("data:text/html,heron", now.pages.tab(id)!!.state.value.address)
        until("the store has heard") { store.tabs[id]!!.title != null }
        assertEquals("data:" to "Bittern", store.tabs[id]!!.run { url to title })
        now.states.flush()
        val file = now.file(id)!!
        assertEquals("data:" to "Bittern", file.run { address to title })
        assertEquals(listOf("https://a.example/1", "data:"), file.entries.map { it.address })
        now.ends()
        val next = Process(this)
        next.show()
        until("it is there") { next.pages.tab(id)!!.state.value.isExpired }
        assertEquals("Bittern", next.pages.tab(id)!!.state.value.title)
        assertEquals(1, Engine.pages.size)
        next.ends()
        // Its file is lost, and the database has the empty address alone.
        assertTrue(folder.root.resolve("phone/TabState").deleteRecursively())
        val last = Process(this)
        last.show()
        until("it is gone") { last.pages.tab(id)!!.state.value.isExpired }
        assertEquals(1, Engine.pages.size)
        last.ends()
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

    @Test fun whatCannotBeWrittenDoesNotComeAfterAClear() = runBlocking {
        var isBroken = true
        val visits = Visits(writing) { if (isBroken) throw IOException("no") else databases.main().history }
        visits.visited(TabEntry(createdAt = began), "https://a.example/", "A", VisitKind.Link)
        visits.forgetWaiting()
        assertTrue(visits.isAllWritten)
        isBroken = false
        visits.visited(TabEntry(createdAt = began), "https://b.example/", "B", VisitKind.Link)
        assertTrue(visits.writeAll())
        assertEquals(listOf("https://b.example/"), databases.main().recentVisits(9).map { it.url })
    }

    /** One whose database cannot be written holds up no other. */
    @Test fun whatIsToldOfOneProfileSettlesAlone() = runBlocking {
        val (here, other) = TabEntry(createdAt = began) to TabEntry(createdAt = began, profileID = UUID.randomUUID())
        val visits = Visits(writing) { if (it == other.profileID) throw IOException("no") else databases.main().history }
        for (tab in listOf(other, here)) visits.visited(tab, "https://a.example/", "A", VisitKind.Link)
        assertEquals(false to true, visits.settle(other.profileID) to visits.settle(here.profileID))
        assertEquals(1, databases.main().recentVisits(9).size)
    }

    /** The one may make a recent page, the other may not. */
    @Test fun aVisitAndATitleAreToldApart() {
        val told = ArrayList<String>()
        val visits = Visits(writing) { null }
        visits.noted = { _, address, title -> told += "visit $address $title" }
        visits.renamed = { _, address, title -> told += "title $address $title" }
        val tab = TabEntry(createdAt = began)
        visits.visited(tab, "https://a.example/", "", VisitKind.Link)
        visits.named(tab, "https://a.example/", "A")
        assertEquals(listOf("visit https://a.example/ ", "title https://a.example/ A"), told)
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

    /** What was stopped in a private tab is in no report but that of its page. */
    @Test fun whatWasStoppedIsInTheReportAndNothingOfAPrivateTab() = runBlocking {
        for (isPrivate in listOf(false, true)) {
            val _ = store.open(url = "https://$isPrivate.example/", window = window, isPrivate = isPrivate)
            show()
            Engine.pages.last().events.stopped(StoppedTrackers(mapOf("$isPrivate.tracker.example" to Clock.System.now()), "www.$isPrivate.example"))
        }
        visits.flush()
        val report = databases.main().privacyReport()
        assertEquals(listOf("false.tracker.example") to listOf("false.example"), report.trackers.map { it.name } to report.sites.map { it.name })
    }

    /** The last ones of a page are judged when it has gone, and its tab may be closed by then. A clear takes those alone that were stopped before it. */
    @Test fun whatAClosedTabHadStoppedIsInTheReport() = runBlocking {
        val before = Clock.System.now()
        val gone = listOf(false, true).map { isPrivate ->
            val id = store.open(url = "https://$isPrivate.example/", window = window, isPrivate = isPrivate)
            show()
            val page = Engine.pages.last().events
            store.close(id)
            isPrivate to page
        }
        visits.flush()
        databases.main().history.clearHistory()
        for ((isPrivate, page) in gone) {
            page.stopped(StoppedTrackers(mapOf("old.example" to before, "$isPrivate.tracker.example" to Clock.System.now()), "$isPrivate.example"))
        }
        visits.flush()
        assertEquals(listOf("false.tracker.example"), databases.main().privacyReport().trackers.map { it.name })
    }

    @Test fun whatATabThatTheNextStoreHasNotHadStoppedIsInTheReport() = runBlocking {
        val _ = store.open(url = "https://a.example/", window = window)
        show()
        pages.follow(TabStore())
        Engine.pages.single().events.stopped(StoppedTrackers(mapOf("t.example" to Clock.System.now()), "a.example"))
        visits.flush()
        assertEquals(listOf("t.example"), databases.main().privacyReport().trackers.map { it.name })
    }

    /** The engine has the view of such a tab before the store has the tab. */
    @Test fun whatATabThatAPageOpenedHadStoppedIsInTheReportAfterItsEndToo() = runBlocking {
        for (isPrivate in listOf(false, true)) {
            val _ = store.open(url = "https://$isPrivate.example/", window = window, isPrivate = isPrivate)
            show()
            Engine.pages.last().events.opensWindow()
            val child = store.window(window)!!.selectedTabID!!
            val page = Engine.pages.last()
            assertEquals(isPrivate, store.tabs[child]!!.isPrivate)
            store.close(child)
            assertTrue(page.isClosed)
            page.events.stopped(StoppedTrackers(mapOf("$isPrivate.tracker.example" to Clock.System.now()), "child.example"))
        }
        visits.flush()
        assertEquals(listOf("false.tracker.example"), databases.main().privacyReport().trackers.map { it.name })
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
        val later = pages { false }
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
