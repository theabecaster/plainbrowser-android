package com.plainbrowser.core.browsercore

/** One tab before and after a change. No [before]: it opened. No [after]: it closed, or moved to the archive. */
data class TabDelta(val id: TabID, val before: TabEntry?, val after: TabEntry?) {
    override fun toString() = "TabDelta"

    val opened: Boolean get() = before == null
    val closed: Boolean get() = after == null
    /** Its address or title changed: what a row or a card writes. */
    val pageChanged: Boolean get() = before?.url != after?.url || before?.title != after?.title
    val thumbnailChanged: Boolean get() = before?.thumbnail != after?.thumbnail
    val pinChanged: Boolean get() = before?.isPinned != after?.isPinned
}

/** One window before and after a change. No [before]: it is new. No [after]: it is gone. */
data class WindowDelta(val id: WindowID, val before: TabWindow?, val after: TabWindow?) {
    /** The regular list: which tabs, or their order. */
    val tabsChanged: Boolean get() = differs { it.tabIDs }
    val privateTabsChanged: Boolean get() = differs { it.privateTabIDs }
    /** What is on screen, or which pane has the focus. */
    val shownChanged: Boolean get() = differs { it.panes } || differs { it.focusedPane }
    val profileChanged: Boolean get() = differs { it.profileID }
    val splitsChanged: Boolean get() = differs { it.splits }

    override fun toString() = "WindowDelta"

    private inline fun <T> differs(part: (TabWindow) -> T): Boolean {
        val old = before?.let(part)
        val new = after?.let(part)
        // A list that did not change is still the same object: most answers need no walk through 500 tabs.
        return old !== new && old != new
    }
}

/** What one call on `TabStore` changed: only the tabs and windows that are different now. */
class TabStoreChange internal constructor(
    val tabs: List<TabDelta>,
    val windows: List<WindowDelta>,
    val profilesChanged: Boolean,
    val recentlyClosedChanged: Boolean,
    /** A tab became, or stopped being, a fallback or an empty half. */
    val emptyMarksChanged: Boolean,
    /** What the archive holds changed (`TabStore.archiveRevision`): an open archive list reads it again. */
    val archiveChanged: Boolean,
)

/** Hears what changed in a `TabStore`, on its thread. */
fun interface TabStoreObserver {
    /**
     * Called once for each call that changed something, when the store is whole again: reading it is safe. A change made from here reaches
     * every observer after this one, never in the middle of it. [store] is as it is now, which may be ahead of [change] then.
     */
    fun changed(store: TabStore, change: TabStoreChange)
}

/** Runs work that reads only what it is given, away from the store's thread, and comes back to that thread. */
interface BackgroundWork {
    suspend fun <T> run(work: () -> T): T

    /** Where the caller stands: for tests. The app gives one that moves to a worker thread. */
    object InPlace : BackgroundWork {
        override suspend fun <T> run(work: () -> T): T = work()
    }
}

/** Collects, during one call on the store, what each tab and window was before it. Made only while someone observes. */
internal class ChangeRecorder {
    private val tabs = LinkedHashMap<TabID, TabEntry?>()
    private val windows = LinkedHashMap<WindowID, TabWindow?>()
    var profiles = false
    var recentlyClosed = false
    var emptyMarks = false
    var archive = false

    fun tab(id: TabID, before: TabEntry?) {
        if (!tabs.containsKey(id)) tabs[id] = before
    }

    fun window(id: WindowID, before: TabWindow?) {
        if (!windows.containsKey(id)) windows[id] = before
    }

    /** The change, or null when everything is as it was. */
    fun change(store: TabStore): TabStoreChange? {
        val tabDeltas = tabs.mapNotNull { (id, before) -> store.tabs[id].let { if (it == before) null else TabDelta(id, before, it) } }
        val windowDeltas = windows.mapNotNull { (id, before) -> store.window(id).let { if (it == before) null else WindowDelta(id, before, it) } }
        if (tabDeltas.isEmpty() && windowDeltas.isEmpty() && !profiles && !recentlyClosed && !emptyMarks && !archive) return null
        return TabStoreChange(tabDeltas, windowDeltas, profiles, recentlyClosed, emptyMarks, archive)
    }
}
