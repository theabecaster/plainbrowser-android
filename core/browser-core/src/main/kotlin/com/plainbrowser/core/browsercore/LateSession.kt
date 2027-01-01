package com.plainbrowser.core.browsercore

/** The same batches, each tab in the window that [home] names for its own. */
internal fun List<ClosedTabBatch>.movedToWindow(home: (WindowID) -> WindowID): List<ClosedTabBatch> =
    map { batch -> batch.copy(tabs = batch.tabs.map { it.copy(windowID = home(it.windowID)) }) }

/** The id under which [window] goes on after these takes, in their order: one may take what another took before it. */
fun List<WindowTable.Take>.homeOf(window: WindowID): WindowID = fold(window) { at, take -> if (at == take.stored) take.window else at }

/**
 * The store of the stored session, with all that was done in this store before the session could be read (iOS: `performLoad` in
 * ShellUI/AppTabs.swift). Tabs opened meanwhile stand behind the stored ones of their window, and what they show stays on screen. Closed tabs,
 * profiles made, named and deleted, and private tabs come along.
 *
 * A tab may be in both: a link whose tab was stored before the process died, and that came again before the session could be read. It is one tab, in its stored
 * place, with the page it shows now. If that is another window than the one where the link came, it is chosen there and the other window shows what it would
 * without it, as with the session in (`WindowRegistry.perform`). Closed meanwhile, it stays closed, and if it is a private tab now, it is that alone.
 *
 * [takes]: the stored windows that go on under the id of one claimed meanwhile, in the order of `WindowTable.look`. iOS renames the claimed window
 * at an ordinary start; here its Activity keeps the id it has, always.
 *
 * [make] makes the store. Nothing is written but what a deleted or a numbered profile needs: call `TabStore.save` next.
 */
fun TabStore.joining(stored: TabSession, takes: List<WindowTable.Take>, make: (TabSession) -> TabStore): TabStore {
    val early = session
    val gone = early.recentlyClosed.flatMapTo(HashSet()) { batch -> batch.tabs.map { it.entry.id } } + tabs.values.filter { it.isPrivate }.map { it.id }
    val now = early.tabs.associateBy { it.id }
    val saved = stored.copy(tabs = stored.tabs.filter { it.id !in gone }.map { tab -> now[tab.id]?.let { tab.copy(url = it.url, title = it.title ?: tab.title) } ?: tab })
    val twice = saved.tabs.mapTo(HashSet()) { it.id }

    val windows = saved.windows.mapTo(ArrayList()) { it.copy(id = takes.homeOf(it.id)) }
    val homes = windows.flatMap { window -> window.tabIDs.map { it to window.id } }.toMap()
    val away = early.windows.flatMap { window -> window.tabIDs.filter { homes[it] != null && homes[it] != takes.homeOf(window.id) } }.toSet()
    for (whole in early.windows) {
        val window = whole.without(away)
        val id = takes.homeOf(window.id)
        val new = window.tabIDs.filter { it !in twice }
        val at = windows.indexOfFirst { it.id == id }
        if (at < 0) {
            windows += window.copy(id = id, tabIDs = new)
            continue
        }
        val stored = windows[at]
        // Of any profile: one switched to meanwhile keeps its own.
        val shows = if (window.tabIDs.isNotEmpty() && id == window.id) window else stored
        windows[at] = stored.copy(
            tabIDs = stored.tabIDs + new, splits = stored.splits + window.splits, panes = shows.panes, focusedPane = shows.focusedPane,
            profileID = shows.profileID,
        )
    }

    val made = early.profiles.filter { profile -> saved.profiles.none { it.id == profile.id } }
    // A name given meanwhile, here or by a sync, is newer than the stored one.
    val names = early.profiles.filter { it.id in namedProfileIDs }.associate { it.id to it.name }
    val profiles = saved.profiles.map { it.copy(name = names[it.id] ?: it.name) }

    val joined = make(TabSession(
        windows, saved.tabs + early.tabs.filter { it.id !in twice }, (saved.recentlyClosed + early.recentlyClosed).movedToWindow(takes::homeOf), profiles + made,
    ))
    // A stored profile deleted meanwhile goes with its open and archived tabs, as it would have with the session in.
    for (profile in deletedProfileIDs) if (joined.profile(profile) != null) joined.deleteProfile(profile)
    // One made meanwhile under a stored one's name gets a number.
    if (made.isNotEmpty() || profiles != saved.profiles) joined.applyRemoteProfiles(emptyList())
    for (window in this.windows) joined.adoptPrivateTabs(window.id, this, takes.homeOf(window.id))
    // What was opened at home after it stays in front of it.
    for (tab in away) if (joined.selectedTabID(homes.getValue(tab))?.let(now::get)?.let { it.createdAt > now.getValue(tab).createdAt } != true) joined.select(tab)
    for (window in early.windows) for (tab in window.tabIDs) if (tab in overStoredPage) {
        val under = saved.windows.firstOrNull { takes.homeOf(it.id) == takes.homeOf(window.id) } ?: continue
        val seenLast = saved.tabs.filter { it.id in under.tabIDs }.maxByOrNull { it.lastActiveAt }?.id
        (under.panes.getOrNull(under.focusedPane) ?: seenLast)?.takeIf { joined.tabs[it]?.url != null }?.let { joined.openedLate(tab, opener = it) }
    }
    joined.alsoMade(madeTabIDs - twice)
    fallbackTabIDs.forEach(joined::markFallback)
    joined.keepEmptyHalves(this)
    return joined
}

/** A pane that showed one of [away] shows the tab before it, or after it. */
private fun WindowSession.without(away: Set<TabID>): WindowSession {
    if (tabIDs.none { it in away }) return this
    val left = tabIDs.filter { it !in away }
    val panes = panes.filter { it !in away }.ifEmpty {
        val shown = tabIDs.indexOf(panes.getOrNull(focusedPane))
        listOf(tabIDs.take(maxOf(shown, 0)).lastOrNull { it !in away } ?: left.firstOrNull())
    }
    return copy(tabIDs = left, panes = panes, focusedPane = focusedPane.coerceIn(panes.indices), splits = splits.filter { split -> split.tabs.none { it in away } })
}
