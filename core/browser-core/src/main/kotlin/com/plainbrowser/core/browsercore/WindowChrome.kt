package com.plainbrowser.core.browsercore

/** What the engine says of the page in the tab on screen, as far as the bars ask. */
data class PageFacts(val address: String? = null, val isLoading: Boolean = false, val canGoBack: Boolean = false, val canGoForward: Boolean = false, val isFailed: Boolean = false, val hasStopped: Boolean = false) {
    override fun toString() = "PageFacts"
}

/**
 * The state that the bars' rules are asked about, from the store and the page (BrowserViewController+Rules.swift: `chromeState`). Made once for each change; what the
 * window itself knows (its width, an open field, TalkBack) the screen adds. What has no source yet keeps its default: Reader, Find, downloads, Messages.
 *
 * @param isPrivate the mode that the window shows, for a window without a tab
 * @param page null where the tab has no page of the engine's
 */
fun TabStore.chromeState(window: WindowID, isPrivate: Boolean, page: PageFacts?): ChromeState {
    val selected = selectedTabID(window)?.let { tabs[it] }
    val empty = ChromeState(isPrivate = selected?.isPrivate ?: isPrivate, others = othersIn(window, selected?.id), hasClosed = canReopen(window))
    if (selected == null) return empty
    val list = tabs(window, selected.isPrivate)
    val at = list.indexOfFirst { it.id == selected.id }
    val kept = tabsKept(byCloseOthersOn = selected.id).toHashSet()
    val address = page?.address ?: selected.url
    val isWeb = address?.let(::isRecordable) == true
    fun closes(tab: TabEntry) = tab.isPrivate || !(FixedChoices.closeAllKeepsPinnedTabs && tab.isPinned)
    return empty.copy(
        hasTab = true,
        isFallback = isFallback(selected.id),
        // A load that was asked for and has no address yet is not nothing.
        hasPage = address != null || page?.isLoading == true,
        isRecordable = isWeb,
        // Also of one that failed: what the person chose for its site may be why.
        isWebPage = isWeb,
        condition = if (page?.isLoading == true) PageCondition.Loading else if (page?.hasStopped == true) PageCondition.Crashed else if (page?.isFailed == true) PageCondition.Failed else PageCondition.Loaded,
        canGoBack = page?.canGoBack == true || openerOf(selected) != null,
        canGoForward = page?.canGoForward == true,
        listCount = list.size,
        closableInList = list.count(::closes),
        closableOthers = list.count { it.id !in kept && !it.isPinned },
        hasPrevious = at > 0,
        hasNext = at in 0 until list.size - 1,
    )
}

/** A closed tab of the window's profile can come back, in whichever window it was closed. */
fun TabStore.canReopen(window: WindowID) = lastClosedBatch(profileID(window)) != null

/** Only pages of the web go into the history and the lists, and none of the app's own (`LiveAddressBarData.isRecordable`). */
fun isRecordable(address: String) = address.startsWith("https://", ignoreCase = true) || address.startsWith("http://", ignoreCase = true)

/** The tab that this one was opened from, while it is open: Back on the first page closes this one and shows that one again. */
fun TabStore.openerOf(tab: TabEntry): TabID? = tab.openerID?.takeIf { it in tabs }

/** Open tabs besides [id], regular and private together, and those of other profiles: the switcher is the way to them. A list that holds only its fallback holds none. */
private fun TabStore.othersIn(window: WindowID, id: TabID?): Int {
    val found = window(window) ?: return 0
    var count = 0
    for (isPrivate in listOf(false, true)) {
        if (loneFallback(window, isPrivate) != null) continue
        count += tabCount(window, isPrivate)
        if (id != null && tabs[id]?.isPrivate == isPrivate) count -= 1
    }
    return count + found.tabIDs.count { other -> tabs[other]?.let { it.profileID != found.profileID } == true && !isFallback(other) }
}
