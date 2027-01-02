package com.plainbrowser.app

import android.content.Context
import android.view.View
import com.plainbrowser.core.browsercore.PressedElement
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.storage.ClearGeneration
import com.plainbrowser.core.storage.KeyLosses
import com.plainbrowser.core.storage.SealedFiles
import com.plainbrowser.core.storage.TabStateFiles
import com.plainbrowser.core.storage.Databases
import com.plainbrowser.core.storage.RestoreGate
import com.plainbrowser.engine.web.AuxiliaryView
import com.plainbrowser.engine.web.DownloadWish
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
import com.plainbrowser.engine.web.PageHistory
import com.plainbrowser.engine.web.PageKept
import com.plainbrowser.engine.web.PageParent
import com.plainbrowser.engine.web.PageQuestion
import com.plainbrowser.engine.web.PageShown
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
import kotlin.io.path.createTempDirectory
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder

/** Tabs of a store on an engine that does what the test says, and nothing by itself. */
abstract class TabPagesCase {
    internal class Page(val events: EngineViewEvents) : EngineView {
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
            Engine.toldToLoad(this)
        }
        override fun stop() = Engine.toldToStop(this)
        override fun loadFromNobody(address: String) = Unit
        override fun reload(maySendForm: Boolean) = Engine.toldToReload(this)
        override fun goBack() = Engine.toldToGoBack(this)
        override fun goForward() = Engine.toldToGoForward(this)
        override fun canGo(forward: Boolean) = if (forward) at < list.lastIndex else at > 0
        override fun leaveFailure() = Engine.toldToLeaveFailure(this)
        override fun tellList() = Engine.toldToTellList(this)
        override fun settles() = Engine.toldToSettle(this)

        /** As it was told last. */
        var list = listOf<PageHistory.Entry>()
        var at = -1

        /** While the app's next load is under way the engine lets go of nothing. */
        var keepsList = false
        override fun letGoOfList() {
            if (!keepsList) {
                list = listOf(list[at])
                at = 0
            }
            events.listed(list, at)
        }
        var given: PageKept? = null
        override fun givesBack(kept: PageKept) { given = kept }
        /** Null: it answers at once. */
        var asked: MutableList<() -> Unit>? = null
        override fun askPlace(then: () -> Unit) { asked?.add(then) ?: then() }
        override fun reloadFromOrigin() = Unit
        override fun loadFromOrigin(address: String, isReturn: Boolean) = Unit
        override fun historySteps(forward: Boolean, limit: Int) = emptyList<HistoryStep>()
        override fun go(step: HistoryStep) = Unit
        override fun close() { isClosed = true }
    }

    internal object Engine : EngineFactory {
        val pages = mutableListOf<Page>()

        /** What a view does as it is told to: nothing, unless a test says more. */
        var toldToLoad: (Page) -> Unit = {}
        var toldToStop: (Page) -> Unit = {}
        var toldToReload: (Page) -> Unit = {}
        var toldToGoBack: (Page) -> Unit = {}
        var toldToGoForward: (Page) -> Unit = {}
        var toldToTellList: (Page) -> Unit = {}
        var toldToSettle: (Page) -> Unit = {}
        var toldToLeaveFailure: (Page) -> Boolean = { false }
        override fun prepare(done: (EngineTrouble?) -> Unit) = done(null)
        override fun view(events: EngineViewEvents, profile: String, isPrivate: Boolean) = Page(events).also { pages += it }
        override fun auxiliary(kind: ScriptView, profile: String, isPrivate: Boolean, died: () -> Unit): AuxiliaryView = error("no page here is another than a tab's")
        override fun pauseTimers(isPaused: Boolean) = Unit
    }

    internal object Never : Later {
        /** Until a test lets them come. */
        val frames = mutableListOf<() -> Unit>()
        override fun after(wait: Duration, act: () -> Unit) = Later.Cancel { }
        override fun afterFrame(act: () -> Unit): Later.Cancel {
            frames += act
            return Later.Cancel { frames -= act }
        }
        override fun whenIdle(act: () -> Unit) = Later.Cancel { }
    }

    internal object NoShell : TabShell {
        override fun isInFront(tab: EngineTab) = true
        override fun privateSessionEnded() = Unit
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
            override fun mayAsk(tab: EngineTab) = true
            override suspend fun untilItMayAsk(tab: EngineTab) = true
            override suspend fun ask(tab: EngineTab, features: List<SystemFeature>) = Unit
        }) { _, _ -> false }
        override fun openOutside(tab: EngineTab, address: String) = false
        override fun followOwn(tab: EngineTab, address: String) = Unit
        override fun brings(tab: EngineTab, file: DownloadWish, mayAsk: Boolean) = Unit
        override val popupSites = SiteLists(object : SiteList {
            override fun contains(site: String) = true
            override fun set(site: String, isIn: Boolean) = Unit
        })
        override fun heldBack(tab: EngineTab, notice: PopupNotice) = null
    }

    internal object Ground : PageParent {
        override val windowContext: Context get() = error("no Android here")
        override fun add(page: EngineView, pane: Int, below: Boolean) = Unit
        override fun move(page: EngineView, pane: Int) = Unit
        override fun remove(page: EngineView) = Unit
        override fun cover(pane: Int, tab: EngineTab, comes: Boolean, isDrawn: Boolean) = Unit
        override fun uncover(tab: EngineTab) = Unit
        override fun drawsAnew(page: EngineView) = Unit
        override val mayHoldPrivate get() = false
        override fun showing(page: EngineView) = PageShown.NotYet
    }

    internal object Profiles : EngineProfiles {
        var wipesWork = true
        val wiped = mutableListOf<String>()
        override fun names() = emptySet<String>()
        override fun make(name: String) = object : EngineProfile {
            override suspend fun marks() = emptyList<String>()
            override suspend fun markSince(mark: String) = emptyList<Long>()
            override suspend fun putMark(mark: String) = true
            override suspend fun write() = Unit
            override suspend fun wipe() = wipesWork.also { if (it) wiped += name }
        }
        override fun delete(name: String) = false
        override suspend fun forgetSites(listed: Set<String>?) = Unit
    }

    internal companion object {
        val folder: File = createTempDirectory("profiles").toFile().apply { deleteOnExit() }

        val clock = TestTimeSource()

        /** There is one in a process, so also for all tests here. */
        val pool = EnginePool(Engine, Never, NoShell, ProfileGate(Profiles, CoroutineScope(Dispatchers.Unconfined), { folder }, disk = Dispatchers.Unconfined), clock = clock).also { it.prepare() }
    }

    internal val store = TabStore()
    internal val window = store.windows[0].id
    internal val told = Job()
    internal val links = AppLinks(TestTimeSource(), { null }) { _, _ -> false }
    internal val began = Clock.System.now()
    @get:Rule val folder = TemporaryFolder()
    internal val databases by lazy { Databases(RestoreGate.NothingToRestore) { folder.root.resolve("Plain") } }
    internal val writing = CoroutineScope(Job())
    internal val visits = Visits(writing) { databases.main().history }
    internal val writingStates = Job()
    internal val pages = pages { true }.also { it.follow(store) }

    /** Without files: a tab from before comes by its address at once. */
    internal fun pages(isOfNow: () -> Boolean) = TabPages(pool, CoroutineScope(Dispatchers.Unconfined + told), visits, links, ClearGeneration { folder.root }.let { generation ->
        TabStates(CoroutineScope(Dispatchers.Unconfined + writingStates), generation, TabStateFiles(SealedFiles("tab-state", TestKeys(), KeyLosses { folder.root }) { throw IOException("none here") }, generation)) { TabStateFiles.Read.Unreadable }
    }) { _, _ -> isOfNow() }
    private fun window() = pool.window(Ground).also { it.isSeen = true }
    internal var shown = window()
        private set
    private var isPrivate: Boolean? = null

    init {
        Engine.pages.clear()
        Never.frames.clear()
        NoShell.opened = pages::take
        NoShell.closes = pages::end
    }

    @After fun end() {
        Engine.toldToLoad = {}
        Engine.toldToStop = {}
        Engine.toldToReload = {}
        Engine.toldToGoBack = {}
        Engine.toldToGoForward = {}
        Engine.toldToTellList = {}
        Engine.toldToSettle = {}
        Engine.toldToLeaveFailure = { false }
        shown.leave()
        store.closeAllTabs(window, isPrivate = true)
        store.closeAllTabs(window, isPrivate = false)
        writing.cancel()
        writingStates.cancel()
    }

    /** As Plain's own window: another mode has a window of its own for the engine. */
    internal fun show() {
        val tabs = pages.shownIn(store.window(window))
        tabs.firstNotNullOfOrNull { it?.isPrivate }?.let {
            if (isPrivate == !it) {
                shown.leave()
                shown = window()
            }
            isPrivate = it
        }
        shown.show(tabs)
    }

    internal suspend fun until(what: String, isSo: () -> Boolean) { assertTrue("never: $what", withTimeoutOrNull(5.seconds) { while (!isSo()) yield() } != null) }

    internal fun Page.isAt(vararg addresses: String, isAsked: Boolean = false) {
        list = addresses.map { PageHistory.Entry(it.takeLast(1), "https://$it") }
        at = list.lastIndex
        val navigation = Any()
        events.begins(isByPage = !isAsked, navigation = navigation)
        events.listed(list, addresses.lastIndex, isAnother = true, isAsked = isAsked, navigation = navigation)
        events.changed(PageState("https://${addresses.last()}", addresses.last().takeLast(1)))
    }

    /** A finger on a link. */
    internal fun Page.follows() {
        events.tapped()
        assertFalse(events.appTakes("https://link.example/", hasGesture = true, isRedirect = false, isSameLoad = false))
        events.followsLink()
    }

    internal val EngineTab.back get() = historySteps(forward = false).map { it.address }
}
