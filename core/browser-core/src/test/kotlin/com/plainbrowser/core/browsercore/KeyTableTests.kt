package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The one Android shortcut table (docs/plan/03, 2.2 item 15), written out: ⌘ and ⌃ are Ctrl, ⇧ Shift, ⌥ and ⌃⌘ Ctrl+Alt. */
class KeyTableTests {
    private val table = mapOf(
        "newTab" to "Ctrl+T", "newPrivateTab" to "Ctrl+Shift+N", "closeTab" to "Ctrl+W", "closeOtherTabs" to "Ctrl+Alt+W",
        "reopenClosedTab" to "Ctrl+Shift+T", "undoCloseTab" to "Ctrl+Z", "redoTabChange" to "Ctrl+Shift+Z",
        "nextTab" to "Ctrl+Tab, Ctrl+Shift+]", "previousTab" to "Ctrl+Shift+Tab, Ctrl+Shift+[", "showAllTabs" to "Ctrl+Shift+\\",
        "openLocation" to "Ctrl+L", "reload" to "Ctrl+R", "reloadFromOrigin" to "Ctrl+Alt+R", "stop" to "Ctrl+.", "back" to "Ctrl+[",
        "forward" to "Ctrl+]", "find" to "Ctrl+F", "findNext" to "Ctrl+G", "findPrevious" to "Ctrl+Shift+G", "addFavorite" to "Ctrl+D",
        "readLater" to "Ctrl+Shift+D", "reader" to "Ctrl+Shift+R", "zoomIn" to "Ctrl++, Ctrl+=", "zoomOut" to "Ctrl+-", "actualSize" to "Ctrl+0",
        "history" to "Ctrl+Y", "selectTab1" to "Ctrl+1", "selectTab2" to "Ctrl+2", "selectTab3" to "Ctrl+3", "selectTab4" to "Ctrl+4",
        "selectTab5" to "Ctrl+5", "selectTab6" to "Ctrl+6", "selectTab7" to "Ctrl+7", "selectTab8" to "Ctrl+8", "selectTab9" to "Ctrl+9",
        "dismiss" to "Esc",
    )

    private val paneTable = mapOf("toggle" to "Ctrl+Alt+S", "narrower" to "Ctrl+Alt+[", "wider" to "Ctrl+Alt+]")

    private fun name(key: KeyChord): String {
        val last = when (key.key) {
            '\t' -> "Tab"
            KeyChord.ESCAPE -> "Esc"
            else -> key.key.uppercase()
        }
        return (if (key.ctrl) "Ctrl+" else "") + (if (key.alt) "Alt+" else "") + (if (key.shift) "Shift+" else "") + last
    }

    @Test fun theTableOfThePlan() {
        val mine = KeyShortcut.entries.associate { it.identifier to it.keys.joinToString(transform = ::name) }
        assertEquals(table.entries.joinToString("\n"), mine.entries.joinToString("\n"))
        assertEquals(paneTable, SidePaneKey.entries.associate { it.name.lowercase() to name(it.key) })
    }

    /** Ctrl+Z and Ctrl+Shift+Z are the one undo stack of tabs and splits, so they stand once. */
    @Test fun noTwoActionsShareAChord() {
        val keys = KeyShortcut.entries.flatMap { it.keys } + SidePaneKey.entries.map { it.key }
        assertEquals(emptyList<KeyChord>(), keys.groupBy { it }.filterValues { it.size > 1 }.keys.toList())
    }

    /** The names a person reads in the system's shortcuts helper. */
    @Test fun theNames() {
        val names = listOf(
            "New Tab", "New Private Tab", "Close Tab", "Close Other Tabs", "Reopen Closed Tab", "Undo Close Tab", "Redo", "Next Tab",
            "Previous Tab", "Show All Tabs", "Open Location", "Reload Page", "Reload Without Cache", "Stop Loading", "Back", "Forward",
            "Find on Page", "Find Next", "Find Previous", "Add to Favorites", "Read Later", "Reader", "Zoom In", "Zoom Out", "Actual Size",
            "History", "Tab 1", "Tab 2", "Tab 3", "Tab 4", "Tab 5", "Tab 6", "Tab 7", "Tab 8", "Last Tab", "Close",
        )
        assertEquals(names, KeyShortcut.entries.map { english(it.title) })
        assertEquals(listOf(KeyShortcut.RedoTabChange, KeyShortcut.Dismiss), KeyShortcut.entries.filterNot { it.isListed })
        assertEquals(null, KeyShortcut.of("selectTab10"))
    }

    /** Every key in the states of a page, the field and the picker: what the ported tests leave out. */
    @Test fun theOtherKeysFollowTheirControls() {
        val page = ChromeState(hasTab = true, hasPage = true, isWebPage = true, isRecordable = true, isReaderAvailable = true, hasClosed = true)
        fun allowed(state: ChromeState) = KeyShortcut.entries.filter { ControlRules(state).allows(it, tabsInList = 2) }.map { it.identifier }.toSet()
        val always = setOf("newTab", "newPrivateTab", "openLocation", "selectTab1", "selectTab2", "selectTab9")
        val tab = always + setOf("closeTab", "reopenClosedTab", "showAllTabs")
        val zoom = setOf("zoomIn", "zoomOut", "actualSize")
        val undo = setOf("undoCloseTab", "redoTabChange")
        assertEquals(tab + zoom + undo + setOf("reload", "reloadFromOrigin", "find", "addFavorite", "readLater", "reader", "history"), allowed(page))
        assertEquals(tab + "dismiss", allowed(page.copy(isEditing = true)))
        assertEquals(always + setOf("history") + undo, allowed(ChromeState()))
        expect("dismiss" in allowed(page.copy(isHidingItems = true)))
        assertEquals(tab + undo + setOf("reload", "history"), allowed(page.copy(condition = PageCondition.Failed)))
        expect("reader" in allowed(page.copy(isReaderOpen = true)) && "zoomIn" !in allowed(page.copy(isReaderOpen = true)))
        expect("undoCloseTab" !in allowed(page.copy(isPrivate = true)) && "redoTabChange" !in allowed(page.copy(isPrivate = true)))
        assertEquals(tab + "dismiss", allowed(page.copy(isEditing = true, condition = PageCondition.Loading)))
    }
}
