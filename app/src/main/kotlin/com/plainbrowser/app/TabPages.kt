package com.plainbrowser.app

import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.TabEntry
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.TabThumbnail
import com.plainbrowser.core.browsercore.TabWindow
import com.plainbrowser.core.browsercore.VisitKind
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.engine.web.EnginePool
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.StoppedTrackers
import com.plainbrowser.engine.web.TabVisits
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The engine's tab of each stored tab. It is made when the tab is first shown, tells the store where its page is, and ends with the stored one, in whichever window or
 * task that happens. Main thread, [scope]'s.
 *
 * @param isOfNow the tab was opened in this process. The page of any other one comes back, and is no visit
 */
class TabPages(private val pool: EnginePool, private val scope: CoroutineScope, private val visits: Visits, private val links: AppLinks, private val states: TabStates, private val isOfNow: (TabStore, TabID) -> Boolean = { store, id -> id in store.madeTabIDs }) {
    private class Open(val tab: EngineTab, val told: Job, val last: Last)

    /** The stored tab as it was when it was closed: its page may have something to say after that. */
    private class Last { var entry: TabEntry? = null }

    /** Those with a load that the person typed, until its visit or its end. */
    private val typed = HashSet<TabID>()

    /** Those that had a visit: opened again, their page is none. */
    private val seen = HashSet<TabID>()

    private val open = HashMap<TabID, Open>()
    private lateinit var store: TabStore

    /** A tab is closed for good: nothing that belongs to it may stay. */
    var closed: (TabID) -> Unit = {}
    private var stop: () -> Unit = {}

    /** At the beginning, and when another store has taken the place of the last one. */
    fun follow(next: TabStore) {
        stop()
        val before = if (::store.isInitialized) store.tabs else emptyMap()
        store = next
        stop = next.observe { _, change ->
            change.tabs.forEach { if (it.closed) close(it.id, it.before) }
            if (change.tabs.any { it.closed }) endPrivateSession()
        }
        open.keys.filter { it !in next.tabs }.forEach { close(it, before[it]) }
        endPrivateSession()
    }

    /**
     * What the window shows, null for the start page: the pane in use, in the one place that the screen has. All panes come with the split (docs/plan/03, P3-26).
     * A window that the store does not have any more shows nothing.
     */
    fun shownIn(window: TabWindow?): List<EngineTab?> = if (window == null) emptyList() else listOf(window.selectedTabID?.let(::tab))

    /** With the last private tab of the app, in whichever window it was. */
    private fun endPrivateSession() { if (store.tabs.values.none { it.isPrivate }) pool.endPrivateSession() }

    /** Null for a tab that is not there, and for one of another profile, which has no page until its own step. */
    fun tab(id: TabID): EngineTab? {
        open[id]?.let { return it.tab }
        val entry = store.tabs[id]?.takeIf { it.isPrivate || it.profileID == Profile.defaultID } ?: return null
        val isOfNow = isOfNow(store, id)
        val comesBack = !entry.isPrivate && (!isOfNow || states.has(id))
        return pool.makeTab(id, entry.url, entry.title.orEmpty(), entry.isPrivate, isNew = isOfNow && id !in seen, isAwaited = comesBack).also {
            if (links.offersRedirects(id)) it.offersRedirects()
            listen(it, comesBack)
        }
    }

    /**
     * A tap in the page of [from] opened a window: its tab stands beside that one, and in front if that is in front.
     *
     * @return false: the tab that opened it is not there any more
     */
    fun take(tab: EngineTab, from: EngineTab): Boolean {
        if (open[from.id]?.tab !== from || from.id !in store.tabs) return false
        // Before the store tells of it, which makes the window look for its page.
        listen(tab)
        store.open(opener = from.id, inBackground = !store.isOnScreen(from.id), id = tab.id)
        return true
    }

    /** Whoever shows the picture of a tab looks for it again when this number is another. It only grows, so one that was seen is never taken for a later one, also after a start. */
    fun pictureChanged(id: TabID) {
        val was = store.tabs[id]?.thumbnail?.revision ?: 0
        store.setThumbnail(TabThumbnail("${id.iosText}.jpg", was + 1), id)
    }

    /** A page that a page opened closes itself, or an app took the link that the tab was made for: then the one before is in front again. */
    fun end(tab: EngineTab) {
        if (open[tab.id]?.tab !== tab) return
        val before = links.done(tab.id)?.takeIf { store.isOnScreen(tab.id) && it in store.tabs }
        if (wentOn(tab.id)) store.forgetOpener(tab.id)
        store.close(tab.id)
        before?.let(store::select)
    }

    private val privatePages get() = open.values.filter { it.tab.isPrivate }.map { it.tab.state.value }
    /** One shows an address, also of a page that is on its way or never came. */
    val showsPrivateAddress get() = privatePages.any { it.address != null }
    /** One can be heard, or plays in a small window. */
    val playsPrivateMedia get() = privatePages.any { it.use.isAudible || it.use.isInPictureInPicture }

    /** Its page has one of its own to go back to. */
    fun wentOn(id: TabID) = open[id]?.tab?.state?.value?.canGoBack == true

    private fun listen(tab: EngineTab, comesBack: Boolean = false) {
        val id = tab.id
        val last = Last()
        tab.visits = object : TabVisits {
            override fun visited(address: String, title: String) {
                seen += id
                val _ = links.done(id)
                val kind = if (typed.remove(id)) VisitKind.Typed else VisitKind.Link
                store.tabs[id]?.let { visits.visited(it, address, title, kind) }
            }

            override fun named(address: String, title: String) { store.tabs[id]?.let { visits.named(it, address, title) } }
            override fun stopped(trackers: StoppedTrackers) { (last.entry ?: store.tabs[id])?.let { visits.stopped(it, trackers) } }
        }
        val told = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            tab.state.collect {
                // It came to nothing: what comes later was not typed.
                if (!it.isLoading) typed -= id
                val (address, title) = tab.stored()
                store.updatePage(id, address, title.ifEmpty { null })
            }
        }
        open[id] = Open(tab, told, last)
        states.follow(tab, comesBack)
    }

    /** @param kind [VisitKind.Typed] if the address bar asked for it: such a visit weighs more */
    fun load(id: TabID, address: String, kind: VisitKind) {
        val tab = tab(id) ?: return
        tab.load(address)
        if (kind == VisitKind.Typed && tab.state.value.isLoading) typed += id else typed -= id
    }

    private fun close(id: TabID, entry: TabEntry?) {
        typed -= id
        val _ = links.done(id)
        val gone = open.remove(id) ?: return
        gone.last.entry = entry
        gone.told.cancel()
        states.closed(id)
        pool.close(gone.tab)
        closed(id)
    }
}
