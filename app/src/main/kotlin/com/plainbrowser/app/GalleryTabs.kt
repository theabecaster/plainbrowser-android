package com.plainbrowser.app

import com.plainbrowser.core.browsercore.GalleryAfterLastCard
import com.plainbrowser.core.browsercore.GalleryRules
import com.plainbrowser.core.browsercore.TabEntry
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.canReopen
import com.plainbrowser.ui.tabgallery.GalleryTab
import java.util.UUID

/** One list of a window's tabs, as its gallery shows and changes it (GalleryTabs.swift). Main thread. */
internal class GalleryTabs(private val window: WindowID, val isPrivate: Boolean, private val closing: TabClosing, private val store: () -> TabStore) {
    private var made = HashMap<TabID, Pair<TabEntry, GalleryTab>>()

    /** A tab that did not change is the same object as before. */
    val tabs: List<GalleryTab>
        get() {
            val before = made
            made = HashMap()
            return tabsInStore().map { entry ->
                val known = before[entry.id]?.takeIf { it.first === entry } ?: (entry to card(entry))
                made[entry.id] = known
                known.second
            }
        }

    /** A list that holds nothing but the empty tab Plain made itself has no tab. */
    private fun tabsInStore() = if (store().userTabCount(window, isPrivate) == 0) emptyList() else store().tabs(window, isPrivate)

    private fun card(entry: TabEntry) = GalleryTab(entry.id, entry.url, entry.title.orEmpty(), entry.isPrivate, entry.thumbnail?.revision)

    val selected get() = store().selectedTabID(window)

    /** What the last close put away for coming back. An empty or a private tab leaves nothing. */
    var closed: UUID? = null
        private set

    fun close(id: TabID) {
        // One that is gone already takes no offer with it.
        if (id in store().tabs) closed = closing.close(id)
    }

    /** What [closeAll] would close. */
    val closable get() = if (store().userTabCount(window, isPrivate) == 0) emptyList() else store().tabsToClose(window, isPrivate)

    fun closeAll(confirmed: List<TabID>) { closed = closing.closeAll(isPrivate, confirmed) }

    fun others(id: TabID) = store().otherTabs(closedByCloseOthersOn = id)

    /** @return how many come back by [reopen] */
    fun closeOthers(keeping: TabID, confirmed: List<TabID>): Int {
        closed = closing.closeOthers(keeping, confirmed)
        return store().recentlyClosed.lastOrNull { it.id == closed }?.tabs?.size ?: 0
    }

    /** Private has no closed tabs. */
    val canReopen get() = !isPrivate && store().canReopen(window)

    /** Brings back exactly what was closed, once. */
    fun reopen(): List<TabID> {
        val batch = closed ?: return emptyList()
        closed = null
        return store().reopenClosed(batch, fallbackWindow = window, profile = store().profileID(window))
    }

    /** Brings back the last close of the window, and without one the last of its profile. */
    fun reopenLast(): List<TabID> {
        if (!canReopen) return emptyList()
        closed = null
        return store().reopenLastClosed(store().profileID(window), window)
    }

    /** The Reopen of the other list's gallery is offered here. */
    fun offer(batch: UUID?) { closed = batch }

    /** Always one more, but for the empty tab that Plain made itself: that one is theirs from now on. */
    fun new() {
        val lone = store().loneFallback(window, isPrivate)
        if (lone == null) {
            val _ = store().open(window = window, isPrivate = isPrivate)
            return
        }
        store().endFallback(lone)
        store().select(lone)
    }

    /** The way back from private: the tab seen last if that is empty, whoever opened it, so that going back and forth leaves one. Else as [new]. */
    fun emptyOrNew() {
        val last = store().tabs(window, isPrivate).maxByOrNull { it.lastActiveAt }
        if (last != null && last.url == null) store().select(last.id) else new()
    }

    /** @param showsPrivate the mode of the screen under the gallery */
    fun afterLastCard(showsPrivate: Boolean): GalleryAfterLastCard {
        // The window's own list ended: its screen without a tab is at rest, and no search opens by itself.
        val shown = selected
        return GalleryRules.afterLastCard(screenTabStillOpen = shown != null || showsPrivate == isPrivate, otherListCount = store().userTabCount(window, !isPrivate))
    }

    companion object {
        /** The list that a gallery opens on: true is the private one. Null: there is no tab, and it must not open. */
        fun listToOpen(store: TabStore, window: WindowID) = GalleryRules.listToOpen(
            store.selectedTabID(window)?.let { store.tabs[it]?.isPrivate },
            store.userTabCount(window, isPrivate = false), store.userTabCount(window, isPrivate = true),
        )
    }
}
