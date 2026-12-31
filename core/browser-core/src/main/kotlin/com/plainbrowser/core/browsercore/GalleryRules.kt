package com.plainbrowser.core.browsercore

/** The gallery's list and what it can do, in the terms of docs/state-rules.md §6 (iOS). */
data class GalleryState(
    /** Cards in the shown list, empty tabs included. */
    val listCount: Int = 0,
    /** Cards Close All Tabs would close (pinned tabs stay). */
    val closableCount: Int = 0,
    val isPrivateList: Boolean = false,
    /** The tab on screen is a card in the shown list. */
    val selectionInList: Boolean = false,
    val hasClosed: Boolean = false,
    val hasArchived: Boolean = false,
    /** Profiles there are; 0 where the data source has none (previews, tests). */
    val profileCount: Int = 0,
    /** The data source can search its tabs (the shell's can; previews can't). */
    val canSearch: Boolean = false,
    /** Another device sent open tabs of the shown list's profile, as last read off the main thread. */
    val hasOtherDevices: Boolean = false,
)

/** Where the gallery goes after its last card in the shown list closes (§6). */
enum class GalleryAfterLastCard {
    /** The tab on screen still exists (it is in the other list): the gallery opens it. */
    OpenScreenTab,
    /** The other list has tabs: the gallery switches to it. */
    SwitchList,
    /** Nothing left: the search field. */
    Search,
}

/** Which controls of the tab gallery show (`GalleryRules` in ControlRules.swift). */
@JvmInline
value class GalleryRules(val state: GalleryState) {
    /** In an empty list, the empty state's button is the one New Tab (principle 8). */
    val newTabButton: Boolean get() = state.listCount > 0

    /** Done returns to the tab on screen, so it shows only when that tab is in the list. */
    val done: Boolean get() = state.selectionInList

    val reopenClosedTab: Boolean get() = state.hasClosed && !state.isPrivateList
    val archivedTabs: Boolean get() = state.hasArchived && !state.isPrivateList

    /** With one card, its swipe or menu closes it. The private list offers it with any card: it is how people expect to end private browsing. */
    val closeAllTabs: Boolean get() = state.closableCount >= if (state.isPrivateList) 1 else 2

    /** The profile switcher above the cards: only with a second profile, and never over private tabs, which belong to no profile's data. */
    val profileSwitcher: Boolean get() = state.profileCount >= 2 && !state.isPrivateList

    /** New Profile in the More menu while Personal is the only profile; from the second one on it lives in the switcher's menu. */
    val newProfile: Boolean get() = state.profileCount == 1 && !state.isPrivateList

    /** Search Tabs (More, Ctrl+F) once there is something to look through: a second card, or (the regular list) an archived tab. */
    val searchTabs: Boolean get() = state.canSearch && (state.listCount >= 2 || archivedTabs)

    /** On Other Devices in More: the window's own regular list only. */
    val otherDevices: Boolean get() = state.hasOtherDevices && !state.isPrivateList

    /** A menu button with an empty menu is a dead end; one with an item always shows. */
    val more: Boolean get() = searchTabs || reopenClosedTab || archivedTabs || otherDevices || closeAllTabs || newProfile

    /** Whether a card's close offers Reopen: private tabs never come back, and an empty tab has nothing to bring back. */
    fun reopenToastAfterClose(cardHasPage: Boolean): Boolean = !state.isPrivateList && cardHasPage

    companion object {
        /**
         * The list the gallery opens on (true: private), or null when it must not open (no tab to switch to). Opening the switcher never
         * changes the mode: with a tab on screen, its list, even when that list is empty (owner, 2026-11-29). With no tab on screen, the
         * regular list while it has tabs, else the private one.
         */
        fun listToOpen(screenTabIsPrivate: Boolean?, regularCount: Int, privateCount: Int): Boolean? =
            if (regularCount + privateCount <= 0) null else screenTabIsPrivate ?: (regularCount == 0)

        /** The last card of the shown list just closed. Never an empty gallery. */
        fun afterLastCard(screenTabStillOpen: Boolean, otherListCount: Int): GalleryAfterLastCard = when {
            screenTabStillOpen -> GalleryAfterLastCard.OpenScreenTab
            otherListCount > 0 -> GalleryAfterLastCard.SwitchList
            else -> GalleryAfterLastCard.Search
        }
    }
}
