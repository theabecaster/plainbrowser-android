package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/**
 * Close Other Tabs (docs/state-rules.md, "Closing a tab"; tab model F16): the rest of the tab's
 * own list goes as one batch, its split partner and pinned tabs stay, and nothing of the other
 * mode, another profile or another window is touched.
 */
class CloseOtherTabsTests : TabStoreTesting() {
    @Test fun closesTheRestOfTheListAsOneBatchThatReopensWhole() {
        val store = makeStore()
        val window = store.windows[0].id
        val ids = listOf("a", "b", "c", "d").map { store.open(url(it)) }
        expect(store.otherTabs(closedByCloseOthersOn = ids[1]) == listOf(ids[0], ids[2], ids[3]))
        val batches = store.recentlyClosed.size
        expect(store.closeOtherTabs(keeping = ids[1]) == listOf(ids[0], ids[2], ids[3]))
        expect(store.tabs(window).map { it.id } == listOf(ids[1]))
        expect(store.recentlyClosed.size == batches + 1, "one batch")
        expect(store.recentlyClosed.lastOrNull()?.tabs?.size == 3)
        // d was on screen: the kept tab takes the window.
        expect(store.windows[0].panes == listOf(ids[1]))
        expect(setOfAll(store.reopenLastClosed()) == setOf(ids[0], ids[2], ids[3]))
        expect(store.tabs(window).map { it.id } == ids, "back in their places")
    }

    @Test fun aTabOnScreenThatStaysKeepsTheWindow() {
        val store = makeStore()
        val ids = listOf("a", "b", "c").map { store.open(url(it)) }
        store.select(ids[2])
        store.closeOtherTabs(keeping = ids[2])
        expect(store.windows[0].panes == listOf(ids[2]))
        // Off screen: from a card while c shows, the shown tab closes and the kept one shows.
        val d = store.open(url("d"))
        store.closeOtherTabs(keeping = ids[2])
        expect(store.tabs[d] == null)
        expect(store.windows[0].panes == listOf(ids[2]))
    }

    @Test fun keepsTheOtherModeAndOtherProfiles() {
        val store = makeStore()
        val window = store.windows[0].id
        val work = need(store.addProfile(named = "Work"))
        val a = store.open(url("a"))
        val b = store.open(url("b"))
        val w = store.open(url("w"), profile = work)
        val p1 = store.open(url("p1"), isPrivate = true)
        val p2 = store.open(url("p2"), isPrivate = true)
        store.select(a, pickingProfile = true)
        // Regular: only Personal's regular tabs.
        expect(store.otherTabs(closedByCloseOthersOn = a) == listOf(b))
        store.closeOtherTabs(keeping = a)
        expect(store.tabs[w] != null && store.tabs[p1] != null && store.tabs[p2] != null)
        // Private: only private tabs, and it leaves no batch (private never comes back).
        val batches = store.recentlyClosed.size
        expect(store.otherTabs(closedByCloseOthersOn = p2) == listOf(p1))
        store.closeOtherTabs(keeping = p2)
        expect(store.tabs[p1] == null)
        expect(store.recentlyClosed.size == batches)
        expect(store.tabs(window).map { it.id } == listOf(a))
        expect(store.tabs(window = window, profile = work).map { it.id } == listOf(w))
        expect(store.windows[0].panes == listOf(a), "the regular tab on screen is untouched")
    }

    @Test fun keepsTheSplitPartnerAndPinnedTabs() {
        val store = makeStore()
        val window = store.windows[0].id
        val ids = listOf("a", "b", "c", "d", "e").map { store.open(url(it)) }
        store.select(ids[0])
        store.split(window, showing = ids[1])
        store.setPinned(true, id = ids[4])
        expect(setOfAll(store.tabsKept(byCloseOthersOn = ids[0])) == setOf(ids[0], ids[1]))
        expect(store.otherTabs(closedByCloseOthersOn = ids[0]) == listOf(ids[2], ids[3]))
        store.closeOtherTabs(keeping = ids[0])
        expect(setOfAll(store.tabs(window).map { it.id }) == setOf(ids[0], ids[1], ids[4]))
        expect(store.windows[0].panes == listOf(ids[0], ids[1]), "the split stays on screen whole")
        expect(store.windows[0].splits.map { it.tabs } == listOf(listOf(ids[0], ids[1])))
    }

    /** The entry's tabs stay (`TabStore.entry(of:)`): a split's empty half is kept with its page. */
    @Test fun keepsTheWholeEntryAnEmptyHalfToo() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a")); val b = store.open(url("b"))
        store.select(a)
        store.split(window, showing = null)
        val empty = need(store.windows[0].panes[1])
        expect(setOfAll(store.tabsKept(byCloseOthersOn = a)) == setOf(a, empty))
        expect(setOfAll(store.tabsKept(byCloseOthersOn = empty)) == setOf(a, empty))
        expect(store.otherTabs(closedByCloseOthersOn = empty) == listOf(b))
        store.closeOtherTabs(keeping = empty)
        expect(store.windows[0].panes == listOf(a, empty))
    }

    @Test fun aParkedSplitKeptFromOffScreenComesBackWhole() {
        val store = makeStore()
        val window = store.windows[0].id
        val ids = listOf("a", "b", "c").map { store.open(url(it)) }
        store.select(ids[0])
        store.split(window, showing = ids[1])
        store.select(ids[2])
        expect(store.windows[0].panes == listOf(ids[2]))
        store.closeOtherTabs(keeping = ids[1])
        expect(store.tabs[ids[2]] == null)
        expect(store.windows[0].panes == listOf(ids[0], ids[1]), "the kept split takes the window")
    }

    @Test fun closesOnlyWhatWasConfirmed() {
        val store = makeStore()
        val ids = listOf("a", "b", "c").map { store.open(url(it)) }
        val named = store.otherTabs(closedByCloseOthersOn = ids[0])
        // A tab opened while the question was up is not one the user agreed to close.
        val late = store.open(url("late"))
        store.closeOtherTabs(keeping = ids[0], confirmed = named)
        expect(store.tabs[ids[1]] == null && store.tabs[ids[2]] == null)
        expect(store.tabs[late] != null)
    }

    /** Close All Tabs asks too. */
    @Test fun closeAllTakesOnlyWhatWasConfirmed() {
        val store = makeStore()
        val window = store.windows[0].id
        for (isPrivate in listOf(false, true)) {
            val (pinned, a, b) = List(3) { store.open(url("$it"), isPrivate = isPrivate) }
            if (!isPrivate) store.setPinned(true, pinned)
            val named = store.tabsToClose(byCloseAllIn = window, isPrivate = isPrivate)
            expect(named == if (isPrivate) listOf(pinned, a, b) else listOf(a, b))
            val late = store.open(url("late"), isPrivate = isPrivate)
            store.close(b)
            store.closeAllTabs(window, isPrivate, confirmed = named)
            expect(store.tabs(window, isPrivate).map { it.id } == if (isPrivate) listOf(late) else listOf(pinned, late))
        }
    }

    @Test fun anotherSplitAroundAPinnedHalfEndsAndThePinnedHalfStays() {
        val store = makeStore()
        val window = store.windows[0].id
        val ids = listOf("a", "b", "c").map { store.open(url(it)) }
        store.select(ids[1])
        store.split(window, showing = ids[2])
        store.setPinned(true, id = ids[1])
        store.closeOtherTabs(keeping = ids[0])
        expect(store.tabs[ids[2]] == null)
        expect(store.windows[0].panes == listOf(ids[1]), "the pinned half on screen stays and takes the window")
        expect(store.windows[0].splits.isEmpty())
    }

    @Test fun neverTouchesAnotherWindow() {
        val store = makeStore()
        val first = store.windows[0].id
        val second = store.addWindow()
        val a = store.open(url("a"), window = first)
        store.open(url("b"), window = first)
        val c = store.open(url("c"), window = second)
        store.closeOtherTabs(keeping = a)
        expect(store.tabs(window = first).map { it.id } == listOf(a))
        expect(store.tabs(window = second).map { it.id } == listOf(c))
    }

    @Test fun nothingToCloseDoesNothing() {
        val store = makeStore()
        val a = store.open(url("a"))
        val batches = store.recentlyClosed.size
        expect(store.otherTabs(closedByCloseOthersOn = a).isEmpty())
        expect(store.closeOtherTabs(keeping = a).isEmpty())
        expect(store.recentlyClosed.size == batches)
    }

    @Test fun wording() {
        expect(english(CloseOthersWording.title(count = 7, isPrivate = false)) == "Close 7 Other Tabs")
        expect(english(CloseOthersWording.title(count = 1, isPrivate = false)) == "Close 1 Other Tab")
        expect(english(CloseOthersWording.title(count = 3, isPrivate = true)) == "Close 3 Other Private Tabs")
        expect(english(CloseOthersWording.reopen(count = 7)) == "Reopen 7 Tabs")
        expect(english(CloseOthersWording.reopen(count = 1)) == "Reopen Tab")
        expect(!CloseOthersWording.asks(count = 1))
        expect(CloseOthersWording.asks(count = 2))
    }

    @Test fun theRuleAndTheKey() {
        var state = ChromeState(hasTab = true, hasPage = true, listCount = 2, closableInList = 2)
        expect(!ControlRules(state).menuCloseOtherTabs)
        expect(!ControlRules(state).allows(KeyShortcut.CloseOtherTabs))
        state = state.copy(closableOthers = 1)
        expect(ControlRules(state).menuCloseOtherTabs)
        expect(ControlRules(state).allows(KeyShortcut.CloseOtherTabs))
        expect(KeyChord('w', ctrl = true, alt = true) in KeyShortcut.CloseOtherTabs.keys)
    }
}
