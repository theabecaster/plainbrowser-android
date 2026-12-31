package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/**
 * The keyboard shortcuts (docs/research/gestures.md, "Keyboard"): Safari's keys, each acting only where its control would
 * (docs/state-rules.md, principle 3).
 */
class KeyShortcutsTests {
    private fun page(canGoBack: Boolean = false, canGoForward: Boolean = false, hasNext: Boolean = false, listCount: Int = 1) = ChromeState(
        hasTab = true, hasPage = true, isRecordable = true, isWebPage = true, canGoBack = canGoBack, canGoForward = canGoForward,
        hasNext = hasNext, listCount = listCount, closableInList = listCount,
    )

    @Test fun everyKeyIsUniqueAndNamed() {
        val seen = HashSet<KeyChord>()
        for (shortcut in KeyShortcut.entries) {
            expect(need(english(shortcut.title)).isNotEmpty())
            expect(KeyShortcut.of(identifier = shortcut.identifier) == shortcut)
            // The written-out names keep the ones key commands carried before (the case's name).
            expect(shortcut.identifier == shortcut.name.replaceFirstChar { it.lowercase() })
            for (key in shortcut.keys) expect(seen.add(key), "$shortcut reuses $key")
        }
    }

    /** Ctrl+F is named for what it does: Find on Page on a page, Search Tabs over the switcher. */
    @Test fun commandFIsNamedForWhereItActs() {
        expect(english(KeyShortcut.Find.title(overSwitcher = false)) == "Find on Page")
        expect(english(KeyShortcut.Find.title(overSwitcher = true)) == "Search Tabs")
        for (shortcut in KeyShortcut.entries.filter { it != KeyShortcut.Find }) {
            expect(shortcut.title(overSwitcher = true) == shortcut.title)
        }
    }

    /** Swift names ⌘, ⌃, ⇧ and ⌥: here Ctrl, Ctrl, Shift and Alt (plan 03, 2.2 item 15). */
    @Test fun safariKeysAreThere() {
        fun has(shortcut: KeyShortcut, key: Char, ctrl: Boolean = false, shift: Boolean = false, alt: Boolean = false) =
            KeyChord(key, ctrl, shift, alt) in shortcut.keys
        expect(has(KeyShortcut.NewTab, 't', ctrl = true))
        expect(has(KeyShortcut.NewPrivateTab, 'n', ctrl = true, shift = true))
        expect(has(KeyShortcut.CloseTab, 'w', ctrl = true))
        expect(has(KeyShortcut.ReopenClosedTab, 't', ctrl = true, shift = true))
        expect(has(KeyShortcut.OpenLocation, 'l', ctrl = true))
        expect(has(KeyShortcut.Reload, 'r', ctrl = true))
        expect(has(KeyShortcut.ReloadFromOrigin, 'r', ctrl = true, alt = true))
        expect(has(KeyShortcut.Back, '[', ctrl = true))
        expect(has(KeyShortcut.Forward, ']', ctrl = true))
        expect(has(KeyShortcut.Find, 'f', ctrl = true))
        expect(has(KeyShortcut.FindNext, 'g', ctrl = true))
        expect(has(KeyShortcut.FindPrevious, 'g', ctrl = true, shift = true))
        expect(has(KeyShortcut.AddFavorite, 'd', ctrl = true))
        expect(has(KeyShortcut.NextTab, '\t', ctrl = true))
        expect(has(KeyShortcut.PreviousTab, '\t', ctrl = true, shift = true))
        expect(has(KeyShortcut.ShowAllTabs, '\\', ctrl = true, shift = true))
        expect(has(KeyShortcut.selectTab(1), '1', ctrl = true))
        expect(has(KeyShortcut.selectTab(9), '9', ctrl = true))
        // Only the first key of each line shows in the shortcuts helper; Escape never.
        expect(!KeyShortcut.Dismiss.isListed)
        // The system's own keys for undo and redo. Swift does not list the redo: the iPhone's Edit menu names it.
        expect(has(KeyShortcut.UndoCloseTab, 'z', ctrl = true))
        expect(has(KeyShortcut.RedoTabChange, 'z', ctrl = true, shift = true))
        expect(!KeyShortcut.RedoTabChange.isListed)
    }

    @Test fun keysFollowTheirControls() {
        val start = ControlRules(ChromeState())
        // Nothing to close, reload or go back to on the start screen; a new tab always.
        expect(start.allows(KeyShortcut.NewTab))
        expect(!start.allows(KeyShortcut.CloseTab))
        expect(!start.allows(KeyShortcut.Reload))
        expect(!start.allows(KeyShortcut.Back))
        expect(!start.allows(KeyShortcut.AddFavorite))

        val page = ControlRules(page())
        expect(page.allows(KeyShortcut.CloseTab))
        expect(page.allows(KeyShortcut.Reload))
        expect(!page.allows(KeyShortcut.Stop))
        expect(page.allows(KeyShortcut.ReloadFromOrigin))
        expect(!start.allows(KeyShortcut.ReloadFromOrigin))
        expect(!page.allows(KeyShortcut.Back), "Back is dimmed, so Ctrl+[ does nothing")
        expect(!page.allows(KeyShortcut.Forward))
        expect(page.allows(KeyShortcut.Find))
        expect(!page.allows(KeyShortcut.FindNext), "Ctrl+G only while the find bar is open")
        expect(page.allows(KeyShortcut.AddFavorite))
        expect(!page.allows(KeyShortcut.NextTab))
        expect(page.allows(KeyShortcut.ShowAllTabs), "one page tab: its card, as the swipe up")

        val history = ControlRules(page(canGoBack = true, canGoForward = true, hasNext = true, listCount = 3))
        expect(history.allows(KeyShortcut.Back))
        expect(history.allows(KeyShortcut.Forward))
        expect(history.allows(KeyShortcut.NextTab))
        expect(!history.allows(KeyShortcut.PreviousTab))

        val loading = page().copy(condition = PageCondition.Loading)
        expect(ControlRules(loading).allows(KeyShortcut.Stop))
        expect(!ControlRules(loading).allows(KeyShortcut.Reload))
        expect(!ControlRules(loading).allows(KeyShortcut.ReloadFromOrigin))

        val finding = page().copy(isFindOpen = true)
        expect(ControlRules(finding).allows(KeyShortcut.FindNext))
        expect(ControlRules(finding).allows(KeyShortcut.FindPrevious))
    }

    @Test fun numberKeysPickFromTheListAndNineIsTheLast() {
        val rules = ControlRules(page(listCount = 3))
        expect(rules.allows(KeyShortcut.selectTab(1), tabsInList = 3))
        expect(rules.allows(KeyShortcut.selectTab(3), tabsInList = 3))
        expect(!rules.allows(KeyShortcut.selectTab(4), tabsInList = 3))
        expect(rules.allows(KeyShortcut.selectTab(9), tabsInList = 3))
        expect(!rules.allows(KeyShortcut.selectTab(9), tabsInList = 0))
    }

    @Test fun theFieldKeepsItsKeys() {
        val editing = page().copy(isEditing = true)
        val rules = ControlRules(editing)
        expect(rules.allows(KeyShortcut.Dismiss))
        expect(rules.allows(KeyShortcut.OpenLocation), "Ctrl+L selects the field's text")
        expect(rules.allows(KeyShortcut.NewTab))
        expect(!rules.allows(KeyShortcut.Reload))
        expect(!rules.allows(KeyShortcut.Back))
        expect(!rules.allows(KeyShortcut.Find))
        expect(!ControlRules(page()).allows(KeyShortcut.Dismiss), "Escape stays the page's")
        expect(rules.allows(KeyShortcut.ShowAllTabs), "Ctrl+Shift+\\ closes the field into the switcher")
        val newTab = ChromeState(hasTab = true, isEditing = true)
        expect(ControlRules(newTab).allows(KeyShortcut.ShowAllTabs), "a New Tab with its field up has its card")
        expect(!ControlRules(ChromeState()).allows(KeyShortcut.ShowAllTabs), "no tab at all: no switcher")
    }

    @Test fun closeAllTabsNeedsTwoItCanClose() {
        expect(!ControlRules(page(listCount = 1)).menuCloseAllTabs)
        expect(ControlRules(page(listCount = 2)).menuCloseAllTabs)
        val pinned = page(listCount = 3).copy(closableInList = 1)
        expect(!ControlRules(pinned).menuCloseAllTabs, "pinned tabs stay, so one closable tab is Close Tab's job")
    }

    @Test fun nextAndPreviousAllowedWhileSwitchingTabs() {
        var atStart = page(hasNext = true, listCount = 3)
        expect(!ControlRules(atStart).allows(KeyShortcut.PreviousTab))
        expect(ControlRules(atStart).allows(KeyShortcut.NextTab))

        // During a running or queued tab switch, both Next and Previous reach the queue and
        // resolve against the tab on screen when their turn comes; other shortcuts are unchanged.
        atStart = atStart.copy(isSwitchingTabs = true)
        val switchingAtStart = ControlRules(atStart)
        expect(switchingAtStart.allows(KeyShortcut.PreviousTab))
        expect(switchingAtStart.allows(KeyShortcut.NextTab))
        expect(!switchingAtStart.allows(KeyShortcut.Back))
        expect(!switchingAtStart.allows(KeyShortcut.FindNext))

        var atEnd = page(hasNext = false, listCount = 3).copy(hasPrevious = true)
        expect(!ControlRules(atEnd).allows(KeyShortcut.NextTab))
        atEnd = atEnd.copy(isSwitchingTabs = true)
        expect(ControlRules(atEnd).allows(KeyShortcut.NextTab))
        expect(ControlRules(atEnd).allows(KeyShortcut.PreviousTab))
    }

    @Test fun tabsMenuNextAndPreviousFollowSwitchingTabs() {
        var atStart = page(hasNext = true, listCount = 3)
        expect(ControlRules(atStart).menuPreviousTab == ControlVisibility.Dimmed)
        expect(ControlRules(atStart).menuNextTab == ControlVisibility.Shown)

        atStart = atStart.copy(isSwitchingTabs = true)
        expect(ControlRules(atStart).menuPreviousTab == ControlVisibility.Shown)
        expect(ControlRules(atStart).menuNextTab == ControlVisibility.Shown)

        var atEnd = page(hasNext = false, listCount = 3).copy(hasPrevious = true)
        expect(ControlRules(atEnd).menuPreviousTab == ControlVisibility.Shown)
        expect(ControlRules(atEnd).menuNextTab == ControlVisibility.Dimmed)

        atEnd = atEnd.copy(isSwitchingTabs = true)
        expect(ControlRules(atEnd).menuPreviousTab == ControlVisibility.Shown)
        expect(ControlRules(atEnd).menuNextTab == ControlVisibility.Shown)

        for (count in listOf(0, 1)) {
            val tooFew = page(hasNext = false, listCount = count).copy(isSwitchingTabs = true)
            expect(ControlRules(tooFew).menuPreviousTab == ControlVisibility.Hidden)
            expect(ControlRules(tooFew).menuNextTab == ControlVisibility.Hidden)
        }
    }
}
