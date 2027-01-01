package com.plainbrowser.app

import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import java.util.UUID

/**
 * Every way in which a person closes tabs of a window (`closeTab`, `closeOtherTabs` and `galleryCloseAll` in the iPhone's shell). Main thread.
 *
 * Each says which batch brings the tabs back. Null: nothing does, for they were private or empty.
 *
 * @param wentOn the tab's page has one of its own to go back to
 */
internal class TabClosing(private val window: WindowID, private val store: () -> TabStore, private val wentOn: (TabID) -> Boolean) {
    fun close(tab: TabID): UUID? = batchOf {
        Signposter.interval(Signposts.tabClose) {
            // The tab that opened it shows next only after a child that is still on its first page.
            if (wentOn(tab)) it.forgetOpener(tab)
            it.close(tab)
        }
    }

    /** @param confirmed those that the person was asked about: one that came since stays */
    fun closeOthers(keeping: TabID, confirmed: List<TabID>): UUID? = batchOf {
        Signposter.event(Signposts.tabCloseOthers)
        val _ = it.closeOtherTabs(keeping, confirmed)
    }

    /** @param confirmed as for [closeOthers] */
    fun closeAll(isPrivate: Boolean, confirmed: List<TabID>): UUID? = batchOf {
        Signposter.event(Signposts.tabCloseAll)
        val hadOne = it.selectedTabID(window) != null
        it.closeAllTabs(window, isPrivate, confirmed = confirmed)
        // What stays, a pinned tab or one that came since, shows in the window.
        if (hadOne && it.selectedTabID(window) == null) it.tabs(window, isPrivate).firstOrNull()?.let { left -> it.select(left.id) }
    }

    private fun batchOf(close: (TabStore) -> Unit): UUID? {
        val store = store()
        val before = store.recentlyClosed.lastOrNull()?.id
        close(store)
        return store.recentlyClosed.lastOrNull()?.id.takeIf { it != before }
    }
}
