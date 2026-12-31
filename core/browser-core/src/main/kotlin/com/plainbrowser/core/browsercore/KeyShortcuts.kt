package com.plainbrowser.core.browsercore

// The hardware keyboard's shortcuts (KeyShortcuts.swift). Each acts only where its control would: it asks the same `ControlRules` predicate as
// its button or menu item (principle 3), so a key never does what the screen does not offer.
//
// The iPhone's ⌘ and ⌃ are Ctrl here, ⇧ is Shift, ⌥ and ⌃⌘ are Alt with Ctrl: Meta is the system's key on Android (docs/plan/03, 2.2 item 15).

/** One combination: the key by the character on it, a small letter or a sign. Alt is the left one only; AltGr never counts. */
data class KeyChord(val key: Char, val ctrl: Boolean = false, val shift: Boolean = false, val alt: Boolean = false) {
    companion object {
        /** The key of Escape. */
        const val ESCAPE = '\u001B'
    }
}

private fun ctrl(key: Char, shift: Boolean = false, alt: Boolean = false) = KeyChord(key, ctrl = true, shift = shift, alt = alt)

/**
 * One keyboard shortcut and what it does, in the order the system's shortcuts helper lists them: tabs, the page, then the window.
 *
 * [identifier] names it as on the iPhone. [title] is the words of the menu item it stands for. [keys] are one or more: Ctrl+Tab and
 * Ctrl+Shift+] both go to the next tab.
 */
enum class KeyShortcut(val identifier: String, val title: Localized, vararg keys: KeyChord) {
    NewTab("newTab", Localized("New Tab"), ctrl('t')),
    NewPrivateTab("newPrivateTab", Localized("New Private Tab"), ctrl('n', shift = true)),
    CloseTab("closeTab", Localized("Close Tab"), ctrl('w')),
    CloseOtherTabs("closeOtherTabs", Localized("Close Other Tabs"), ctrl('w', alt = true)),
    ReopenClosedTab("reopenClosedTab", Localized("Reopen Closed Tab"), ctrl('t', shift = true)),
    /** Undoes the last close, or the last Split Tabs: the window's one undo stack. */
    UndoCloseTab("undoCloseTab", Localized("Undo Close Tab"), ctrl('z')),
    RedoTabChange("redoTabChange", Localized("Redo"), ctrl('z', shift = true)),
    NextTab("nextTab", Localized("Next Tab"), ctrl('\t'), ctrl(']', shift = true)),
    PreviousTab("previousTab", Localized("Previous Tab"), ctrl('\t', shift = true), ctrl('[', shift = true)),
    ShowAllTabs("showAllTabs", Localized("Show All Tabs"), ctrl('\\', shift = true)),
    OpenLocation("openLocation", Localized("Open Location"), ctrl('l')),
    Reload("reload", Localized("Reload Page"), ctrl('r')),
    ReloadFromOrigin("reloadFromOrigin", Localized("Reload Without Cache"), ctrl('r', alt = true)),
    Stop("stop", Localized("Stop Loading"), ctrl('.')),
    Back("back", Localized("Back"), ctrl('[')),
    Forward("forward", Localized("Forward"), ctrl(']')),
    Find("find", Localized("Find on Page"), ctrl('f')),
    FindNext("findNext", Localized("Find Next"), ctrl('g')),
    FindPrevious("findPrevious", Localized("Find Previous"), ctrl('g', shift = true)),
    AddFavorite("addFavorite", Localized("Add to Favorites"), ctrl('d')),
    ReadLater("readLater", Localized("Read Later"), ctrl('d', shift = true)),
    Reader("reader", Localized("Reader"), ctrl('r', shift = true)),
    ZoomIn("zoomIn", Localized("Zoom In"), ctrl('+'), ctrl('=')),
    ZoomOut("zoomOut", Localized("Zoom Out"), ctrl('-')),
    ActualSize("actualSize", Localized("Actual Size"), ctrl('0')),
    History("history", Localized("History"), ctrl('y')),
    SelectTab1("selectTab1", Localized("Tab %lld", 1), ctrl('1')),
    SelectTab2("selectTab2", Localized("Tab %lld", 2), ctrl('2')),
    SelectTab3("selectTab3", Localized("Tab %lld", 3), ctrl('3')),
    SelectTab4("selectTab4", Localized("Tab %lld", 4), ctrl('4')),
    SelectTab5("selectTab5", Localized("Tab %lld", 5), ctrl('5')),
    SelectTab6("selectTab6", Localized("Tab %lld", 6), ctrl('6')),
    SelectTab7("selectTab7", Localized("Tab %lld", 7), ctrl('7')),
    SelectTab8("selectTab8", Localized("Tab %lld", 8), ctrl('8')),
    /** The last tab, however many there are. */
    SelectTab9("selectTab9", Localized("Last Tab"), ctrl('9')),
    /** Escape: closes the search field. */
    Dismiss("dismiss", Localized("Close"), KeyChord(KeyChord.ESCAPE)),
    ;

    val keys: List<KeyChord> = java.util.List.of(*keys)

    /**
     * Has a line in the helper. The other keys of a shortcut and Escape work without a line of their own, so there is one line for each
     * action; so does the redo, as on the iPhone.
     */
    val isListed: Boolean get() = this != Dismiss && this != RedoTabChange

    /** The name where the key acts on what is on screen: over the tab switcher Ctrl+F searches its tabs. */
    fun title(overSwitcher: Boolean): Localized = if (overSwitcher && this == Find) searchTabs else title

    companion object {
        private val searchTabs = Localized("Search Tabs")

        fun of(identifier: String): KeyShortcut? = entries.firstOrNull { it.identifier == identifier }

        /** Ctrl+1 to Ctrl+9. */
        fun selectTab(number: Int): KeyShortcut = when (number) {
            in 1..9 -> entries[SelectTab1.ordinal + number - 1]
            else -> throw IllegalArgumentException("no key for tab $number")
        }
    }
}

/** The side pane's own keys. The iPhone has them in its shell (BrowserViewController+SidePaneDivider.swift), which says when they act. */
enum class SidePaneKey(val key: KeyChord) {
    Toggle(ctrl('s', alt = true)),
    Narrower(ctrl('[', alt = true)),
    Wider(ctrl(']', alt = true)),
}

/**
 * Whether [shortcut] acts now: the predicate of the control it stands for. A key that has nothing to do plays the "nothing there" bump in the
 * shell. [tabsInList] is how many tabs Ctrl+1 to Ctrl+9 pick from (the list on screen).
 */
fun ControlRules.allows(shortcut: KeyShortcut, tabsInList: Int = 0): Boolean {
    val editing = state.isEditing
    // The search field takes its own keys; the tab keys still work over it.
    return when (shortcut) {
        KeyShortcut.NewTab, KeyShortcut.NewPrivateTab, KeyShortcut.OpenLocation -> true
        KeyShortcut.CloseTab -> menuCloseTab
        KeyShortcut.CloseOtherTabs -> menuCloseOtherTabs
        KeyShortcut.ReopenClosedTab -> menuReopenClosedTab
        // The field undoes its own typing; the shell adds whether there is something to undo or redo.
        KeyShortcut.UndoCloseTab, KeyShortcut.RedoTabChange -> !editing && !state.isPrivate
        KeyShortcut.Reload -> !editing && reload == ReloadItem.Reload
        KeyShortcut.ReloadFromOrigin -> reloadFromOrigin
        KeyShortcut.Stop -> !editing && reload == ReloadItem.Stop
        KeyShortcut.Back -> !editing && back.isEnabled
        KeyShortcut.Forward -> !editing && forward.isEnabled
        KeyShortcut.Find -> !editing && findOnPage
        KeyShortcut.FindNext, KeyShortcut.FindPrevious -> state.isFindOpen
        KeyShortcut.AddFavorite, KeyShortcut.ReadLater -> !editing && favorite
        KeyShortcut.NextTab -> state.hasNext || state.isSwitchingTabs
        KeyShortcut.PreviousTab -> state.hasPrevious || state.isSwitchingTabs
        KeyShortcut.SelectTab1, KeyShortcut.SelectTab2, KeyShortcut.SelectTab3, KeyShortcut.SelectTab4, KeyShortcut.SelectTab5,
        KeyShortcut.SelectTab6, KeyShortcut.SelectTab7, KeyShortcut.SelectTab8,
        -> shortcut.ordinal - KeyShortcut.SelectTab1.ordinal < tabsInList
        KeyShortcut.SelectTab9 -> tabsInList > 0
        // Over the open field too: the field closes into the switcher.
        KeyShortcut.ShowAllTabs -> menuShowAllTabs
        KeyShortcut.Reader -> !editing && reader != ReaderItem.Hidden
        KeyShortcut.ZoomIn, KeyShortcut.ZoomOut, KeyShortcut.ActualSize -> !editing && zoom
        KeyShortcut.History -> !editing
        // Escape closes the field, or cancels Hide Distracting Items.
        KeyShortcut.Dismiss -> editing || state.isHidingItems
    }
}
