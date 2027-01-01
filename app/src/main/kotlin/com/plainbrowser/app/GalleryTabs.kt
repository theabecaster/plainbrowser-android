package com.plainbrowser.app

import com.plainbrowser.core.browsercore.GalleryAfterLastCard
import com.plainbrowser.core.browsercore.GalleryRules
import com.plainbrowser.core.browsercore.TabEntry
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.ui.tabgallery.GalleryTab
import java.util.UUID

/** One list of a window's tabs, as its gallery shows and changes it (GalleryTabs.swift). Main thread. */
internal class GalleryTabs(private val window: WindowID, val isPrivate: Boolean, private val store: () -> TabStore) {
    private var made = HashMap<TabID, Pair<TabEntry, GalleryTab>>()

    /** A tab that did not change is the same object as before. */
    val tabs: List<GalleryTab>
        get() {
            val before = made
            made = HashMap()
            // A list that holds nothing but the empty tab Plain made itself has no tab.
            if (store().userTabCount(window, isPrivate) == 0) return emptyList()
            return store().tabs(window, isPrivate).map { entry ->
                val known = before[entry.id]?.takeIf { it.first === entry } ?: (entry to card(entry))
                made[entry.id] = known
                known.second
            }
        }

    // No tab has a picture yet.
    private fun card(entry: TabEntry) = GalleryTab(entry.id, entry.url, entry.title.orEmpty(), entry.isPrivate, picture = null)

    val selected get() = store().selectedTabID(window)

    /** What the last [close] put away for coming back. An empty or a private tab leaves nothing. */
    var closed: UUID? = null
        private set

    fun close(id: TabID) {
        // One that is gone already takes no offer with it.
        val tab = store().tabs[id] ?: return
        val leaves = !tab.isPrivate && tab.url != null
        store().close(id)
        closed = if (leaves) store().lastClosedBatch(tab.profileID)?.id else null
    }

    /** Brings back exactly what was closed, once. */
    fun reopen(): TabID? {
        val batch = closed ?: return null
        closed = null
        return store().reopenClosed(batch, fallbackWindow = window, profile = store().profileID(window)).run { firstOrNull { store().windowID(it) == window } ?: firstOrNull() }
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
