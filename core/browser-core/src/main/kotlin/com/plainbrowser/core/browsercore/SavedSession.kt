package com.plainbrowser.core.browsercore

/**
 * What persistence stores of a store's state. The one place where a session is made, and it asks every tab: a private one is left out of every
 * list, whatever list it stands in. A pane that shows one is saved empty, and a split with one is not saved.
 */
internal fun savedSession(
    windows: List<TabWindow>, tabs: Map<TabID, TabEntry>, recentlyClosed: List<ClosedTabBatch>, profiles: List<Profile>,
): TabSession {
    fun isPrivate(id: TabID?) = id != null && tabs[id]?.isPrivate != false
    val open = ArrayList<TabEntry>(tabs.size)
    val saved = windows.map { window ->
        var hides = false
        for (id in window.tabIDs) {
            val entry = tabs[id]
            if (entry == null || entry.isPrivate) hides = true else open += entry
        }
        // A list with nothing to leave out is saved as it is: no copy for each change.
        WindowSession(
            window.id, if (hides) window.tabIDs.filterNot(::isPrivate) else window.tabIDs,
            if (window.panes.any(::isPrivate)) window.panes.map { if (isPrivate(it)) null else it } else window.panes,
            window.focusedPane, window.profileID,
            if (window.splits.any { it.tabs.any(::isPrivate) }) window.splits.filter { it.tabs.none(::isPrivate) } else window.splits,
            window.task, window.isWithoutTask,
        )
    }
    val closed = if (recentlyClosed.none { batch -> batch.tabs.any { it.entry.isPrivate } }) recentlyClosed
        else recentlyClosed.map { batch -> batch.copy(tabs = batch.tabs.filterNot { it.entry.isPrivate }) }.filter { it.tabs.isNotEmpty() }
    return TabSession(saved, open, closed, profiles)
}
