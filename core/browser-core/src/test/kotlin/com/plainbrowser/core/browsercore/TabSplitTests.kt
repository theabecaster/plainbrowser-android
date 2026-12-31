package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/**
 * Splits as pairs the store keeps (docs/research/split-tab-entry.md): two tabs on screen are a
 * split, the split stays while another tab shows, and one function keeps panes and splits in step.
 */
class TabSplitTests : TabStoreTesting() {
    /** Tabs a, b, c, d in order with a | b on screen, b focused. */
    fun splitStore(): Triple<TabStore, WindowID, List<TabID>> {
        val store = makeStore()
        val window = store.windows[0].id
        val ids = listOf("a", "b", "c", "d").map { store.open(url(it)) }
        store.select(ids[0])
        store.split(window, showing = ids[1])
        return Triple(store, window, ids)
    }

    // Forming, parking, returning

    @Test fun twoTabsOnScreenAreASplit() {
        val (store, _, t) = splitStore()
        val window = store.windows[0]
        expect(window.panes == listOf(t[0], t[1]))
        expect(window.splits.size == 1)
        expect(window.splits[0].tabs == listOf(t[0], t[1]))
        expect(window.splits[0].focused == 1)
        expect(window.shownSplit?.id == window.splits[0].id)
        expect(window.split(of = t[1])?.id == window.splits[0].id)
        expect(window.split(of = t[2]) == null)
    }

    @Test fun anotherTabShowsAloneAndTheSplitStays() {
        val (store, window, t) = splitStore()
        val split = store.windows[0].splits[0]
        store.select(t[2])
        expect(store.windows[0].panes == listOf(t[2]))
        expect(store.windows[0].focusedPane == 0)
        expect(store.windows[0].splits == listOf(split), "the pair is kept, off screen")
        expect(store.windows[0].shownSplit == null)
        expect(store.selectedTabID(window) == t[2])
    }

    @Test fun choosingAHalfBringsTheSplitBackWithThatHalfFocused() {
        val (store, _, t) = splitStore()
        val id = store.windows[0].splits[0].id
        store.select(t[2])
        store.select(t[0])
        expect(store.windows[0].panes == listOf(t[0], t[1]))
        expect(store.windows[0].focusedPane == 0)
        expect(store.windows[0].splits.map { it.id } == listOf(id), "the same split, not a new one")
        expect(store.windows[0].splits[0].focused == 0)
        store.select(t[3])
        store.select(t[1])
        expect(store.windows[0].panes == listOf(t[0], t[1]))
        expect(store.windows[0].focusedPane == 1)
    }

    @Test fun aNewTabFromASplitIsATabOfItsOwn() {
        val (store, _, t) = splitStore()
        val new = store.open(url("new"))
        expect(store.windows[0].panes == listOf(new))
        expect(store.windows[0].splits.map { it.tabs } == listOf(listOf(t[0], t[1])))
    }

    @Test fun aParkedSplitComesWholeIntoAWindowWithAStartPagePane() {
        val (store, window, t) = splitStore()
        store.select(t[2])
        store.split(window, showing = null)
        val empty = need(store.windows[0].panes[1])
        expect(store.windows[0].panes == listOf(t[2], empty))
        expect(store.tabs[empty]?.url == null, "a split's empty pane is an empty tab (section 4)")
        // The focused pane is the empty one: the half does not pair with c, it brings its split.
        store.select(t[1])
        expect(store.windows[0].panes == listOf(t[0], t[1]))
        expect(store.windows[0].splits.size == 2, "c and its empty half stay an entry")
    }

    @Test fun aTabChosenIntoAStartPagePaneMakesASplit() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a")); val b = store.open(url("b"))
        store.select(a)
        store.split(window, showing = null)
        store.select(b)
        expect(store.windows[0].panes == listOf(a, b))
        expect(store.windows[0].splits.map { it.tabs } == listOf(listOf(a, b)))
    }

    @Test fun severalSplitsLiveSideBySide() {
        val (store, window, t) = splitStore()
        store.select(t[2])
        store.split(window, showing = t[3])
        expect(store.windows[0].panes == listOf(t[2], t[3]))
        expect(store.windows[0].splits.map { it.tabs } == listOf(listOf(t[0], t[1]), listOf(t[2], t[3])))
        store.select(t[0])
        expect(store.windows[0].panes == listOf(t[0], t[1]))
        expect(store.windows[0].splits.size == 2)
    }

    @Test fun splittingACurrentTabNeverTakesAHalfOfAnotherSplit() {
        val (store, window, t) = splitStore()
        store.select(t[2])
        // c moves to the new pane; pane 0 takes d, not a or b (they are a split).
        store.close(t[3])
        store.split(window, showing = t[2])
        val empty = need(store.windows[0].panes[0])
        expect(store.windows[0].panes == listOf(empty, t[2]), "an empty half, not a half of a or b's split")
        expect(store.windows[0].splits.map { it.tabs } == listOf(listOf(t[0], t[1]), listOf(empty, t[2])))
    }

    // Replacing a half

    @Test fun openInOtherPaneReplacesAHalfAndFreesTheOldOne() {
        val (store, _, t) = splitStore()
        // b is focused (pane 1): c goes into the other pane, pane 0.
        store.select(t[2], pane = 0)
        expect(store.windows[0].panes == listOf(t[2], t[1]))
        expect(store.windows[0].splits.map { it.tabs } == listOf(listOf(t[2], t[1])))
        expect(store.windows[0].split(of = t[0]) == null, "a is a tab of its own again")
    }

    @Test fun aHalfOfAParkedSplitPutInAPaneLeavesItsOldSplit() {
        val (store, window, t) = splitStore()
        store.select(t[2])
        store.split(window, showing = t[0])
        expect(store.windows[0].panes == listOf(t[2], t[0]))
        expect(store.windows[0].splits.map { it.tabs } == listOf(listOf(t[2], t[0])))
        expect(store.windows[0].split(of = t[1]) == null)
    }

    // Ending a split

    @Test fun closingAHalfEndsTheSplitAndTheOtherFillsTheWindow() {
        val (store, window, t) = splitStore()
        store.close(t[1])
        expect(store.windows[0].panes == listOf(t[0]))
        expect(store.windows[0].focusedPane == 0)
        expect(store.windows[0].splits.isEmpty())
        expect(store.selectedTabID(window) == t[0])
    }

    @Test fun closingTheUnfocusedHalfKeepsTheFocusedOne() {
        val (store, window, t) = splitStore()
        store.close(t[0])
        expect(store.windows[0].panes == listOf(t[1]))
        expect(store.selectedTabID(window) == t[1])
        expect(store.windows[0].splits.isEmpty())
    }

    @Test fun closingAHalfOfAParkedSplitEndsIt() {
        val (store, _, t) = splitStore()
        store.select(t[2])
        store.close(t[0])
        expect(store.windows[0].panes == listOf(t[2]))
        expect(store.windows[0].splits.isEmpty())
        store.select(t[1])
        expect(store.windows[0].panes == listOf(t[1]), "b is a tab of its own")
    }

    @Test fun separateShowsTheFocusedTabAlone() {
        val (store, window, t) = splitStore()
        store.separate(store.windows[0].splits[0].id, window = window)
        expect(store.windows[0].panes == listOf(t[1]))
        expect(store.windows[0].splits.isEmpty())
        expect(store.windows[0].tabIDs == t, "both stay open, in place")
        store.select(t[0])
        expect(store.windows[0].panes == listOf(t[0]))
    }

    @Test fun separatingAParkedSplitLeavesTheScreenAlone() {
        val (store, window, t) = splitStore()
        store.select(t[2])
        store.separate(store.windows[0].splits[0].id, window = window)
        expect(store.windows[0].panes == listOf(t[2]))
        expect(store.windows[0].splits.isEmpty())
    }

    @Test fun closePaneEndsTheSplit() {
        val (store, window, t) = splitStore()
        store.closePane(1, window = window)
        expect(store.windows[0].panes == listOf(t[0]))
        expect(store.windows[0].splits.isEmpty(), "or the remaining tab would bring it back")
        expect(store.tabs[t[1]] != null)
    }

    @Test fun closingTheTabBeforeASplitHandsThePaneToTheWholeSplit() {
        val (store, _, t) = splitStore()
        // d, c, then a | b: closing c (shown alone) hands its pane to the next tab, a half.
        store.move(t[3], to = 0)
        store.move(t[2], to = 1)
        store.select(t[2])
        store.close(t[2])
        expect(store.windows[0].panes == listOf(t[0], t[1]))
    }

    @Test fun aCloseNeverLeavesTwoStartPages() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a"))
        store.split(window, showing = null)
        val empty = need(store.windows[0].panes[1])
        store.close(a)
        expect(store.windows[0].panes == listOf(empty), "the empty half fills the window")
        expect(store.windows[0].focusedPane == 0)
        expect(store.windows[0].splits.isEmpty())
    }

    @Test fun anEmptyTabLeavingASplitTakesItsPaneToo() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a"))
        store.split(window, showing = null)
        val half = need(store.windows[0].panes[1])
        val empty = store.open()
        expect(store.windows[0].panes == listOf(a, empty))
        expect(store.tabs[half] == null, "the untouched empty half went, as the empty pane did")
        store.discard(empty)
        expect(store.windows[0].panes == listOf(a), "no empty pane where the tab was")
    }

    // Swap and focus

    @Test fun swapSidesSwapsPanesAndPlaces() {
        val (store, window, t) = splitStore()
        val id = store.windows[0].splits[0].id
        store.swapSplit(id, window = window)
        expect(store.windows[0].panes == listOf(t[1], t[0]))
        expect(store.windows[0].focusedPane == 0, "the focus follows its tab")
        expect(store.windows[0].splits[0].tabs == listOf(t[1], t[0]))
        expect(store.windows[0].splits[0].id == id)
        expect(store.windows[0].tabIDs.take(2) == listOf(t[1], t[0]), "left then right in the list too")
    }

    @Test fun swapSidesOfAParkedSplit() {
        val (store, window, t) = splitStore()
        val id = store.windows[0].splits[0].id
        store.select(t[2])
        store.swapSplit(id, window = window)
        expect(store.windows[0].panes == listOf(t[2]))
        expect(store.windows[0].splits[0].tabs == listOf(t[1], t[0]))
        expect(store.windows[0].splits[0].focused == 0)
        store.select(t[0])
        expect(store.windows[0].panes == listOf(t[1], t[0]))
        expect(store.windows[0].focusedPane == 1)
    }

    @Test fun focusIsRememberedForTheWayBack() {
        val (store, window, t) = splitStore()
        store.focusPane(0, window = window)
        expect(store.windows[0].splits[0].focused == 0)
        store.select(t[2])
        expect(store.windows[0].splits[0].focused == 0)
    }

    // Seating

    @Test fun aSplitsTabsSitTogetherLeftThenRight() {
        val store = makeStore()
        val window = store.windows[0].id
        val ids = listOf("a", "b", "c", "d").map { store.open(url(it)) }
        store.select(ids[0])
        store.split(window, showing = ids[3])
        expect(store.windows[0].tabIDs == listOf(ids[0], ids[3], ids[1], ids[2]))
        // A split from the later tab: at the place of the first of the two.
        store.select(ids[2])
        store.split(window, showing = ids[1])
        expect(store.windows[0].tabIDs == listOf(ids[0], ids[3], ids[2], ids[1]))
    }

    @Test fun aPinnedHalfStaysWithThePinnedTabs() {
        val (store, window, t) = splitStore()
        store.setPinned(true, id = t[1])
        store.focusPane(0, window = window)
        expect(store.windows[0].tabIDs == listOf(t[1], t[0], t[2], t[3]), "pinned first; the pair is not forced together")
        expect(store.windows[0].splits.map { it.tabs } == listOf(listOf(t[0], t[1])))
    }

    @Test fun movingASplitMovesBothTabs() {
        val (store, window, t) = splitStore()
        val id = store.windows[0].splits[0].id
        // a b c d: the entry goes after c (index 1 among c, d).
        store.moveSplit(id, window = window, to = 1, among = t)
        expect(store.windows[0].tabIDs == listOf(t[2], t[0], t[1], t[3]))
        store.moveSplit(id, window = window, to = 2, among = store.windows[0].tabIDs)
        expect(store.windows[0].tabIDs == listOf(t[2], t[3], t[0], t[1]))
        store.moveSplit(id, window = window, to = 0, among = store.windows[0].tabIDs)
        expect(store.windows[0].tabIDs == listOf(t[0], t[1], t[2], t[3]))
    }

    // Modes and profiles

    @Test fun aSplitIsOneMode() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a"))
        val p = store.open(url("p"), isPrivate = true)
        store.split(window, showing = null)
        val empty = need(store.windows[0].panes[1])
        store.select(a)
        expect(store.windows[0].panes == listOf(a), "a private and a regular page never share the screen")
        expect(store.windows[0].splits.map { it.tabs } == listOf(listOf(p, empty)), "the private split stays a private entry")
        expect(store.tabs[p] != null)
    }

    @Test fun aPrivateSplitParksWhenARegularTabShows() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a"))
        val p = store.open(url("p"), isPrivate = true); val q = store.open(url("q"), isPrivate = true)
        store.select(p)
        store.split(window, showing = q)
        expect(store.windows[0].splits.map { it.tabs } == listOf(listOf(p, q)))
        store.select(a)
        expect(store.windows[0].panes == listOf(a))
        expect(store.windows[0].splits.map { it.tabs } == listOf(listOf(p, q)))
        expect(store.session.windows[0].splits.isEmpty())
        store.select(q)
        expect(store.windows[0].panes == listOf(p, q))
    }

    @Test fun aSplitPairsTabsOfOneProfileOnly() {
        val store = makeStore()
        val window = store.windows[0].id
        val work = need(store.addProfile(named = "Work"))
        val a = store.open(url("a")); val b = store.open(url("b"), inBackground = true)
        val w = store.open(url("w"), inBackground = true, profile = work)
        expect(!store.canPairWithShown(w, window = window), "D9: Open in Other Pane is not offered")
        expect(store.canPairWithShown(b, window = window))
        store.split(window, showing = w)
        expect(store.windows[0].panes == listOf(a), "D9: no split, and the window keeps its profile (F14)")
        expect(store.windows[0].splits.isEmpty())
        expect(store.windows[0].tabIDs == listOf(a, b, w), "tabs of two profiles are not moved together")
    }

    // Close All, reopen, windows

    @Test fun closeAllEndsSplitsAndReopenBringsThemBack() {
        val (store, window, t) = splitStore()
        val id = store.windows[0].splits[0].id
        store.select(t[2])
        store.split(window, showing = t[3])
        store.closeAllTabs(window)
        expect(store.windows[0].panes == listOf(null))
        expect(store.windows[0].splits.isEmpty())
        expect(setOfAll(store.reopenLastClosed()) == setOfAll(t))
        expect(store.windows[0].panes == listOf(t[2], t[3]), "the split that was on screen shows")
        expect(store.windows[0].focusedPane == 1)
        expect(setOfAll(store.windows[0].splits.map { it.tabs }) == setOf(listOf(t[0], t[1]), listOf(t[2], t[3])))
        expect(store.windows[0].splits.any { it.id == id }, "a parked split comes back too")
    }

    /**
     * A parked split comes back from a closed batch with the half that was its own focus, not
     * the left one (it had no pane focus to record).
     */
    @Test fun aParkedSplitReopensWithItsOwnFocusedHalf() {
        val (store, window, t) = splitStore()
        store.select(t[2])
        expect(store.windows[0].splits[0].focused == 1, "parked with b focused")
        store.closeAllTabs(window)
        store.reopenLastClosed()
        expect(store.windows[0].splits.firstOrNull { it.tabs == listOf(t[0], t[1]) }?.focused == 1)
        expect(store.windows[0].panes == listOf(t[2]), "the tab on screen shows again, the split stays parked")
    }

    /** A parked split closed alone (Close Split on its entry) shows again with its focused half. */
    @Test fun aParkedSplitClosedAloneShowsAgainOnItsFocusedHalf() {
        val (store, window, t) = splitStore()
        store.focusPane(0, window = window)
        store.select(t[2])
        store.close(listOf(t[0], t[1]))
        store.reopenLastClosed()
        expect(store.windows[0].panes == listOf(t[0], t[1]))
        expect(store.windows[0].focusedPane == 0, "a was its focus")
        store.focusPane(1, window = window)
        store.select(t[3])
        store.close(listOf(t[0], t[1]))
        store.reopenLastClosed()
        expect(store.windows[0].panes == listOf(t[0], t[1]))
        expect(store.windows[0].focusedPane == 1, "b was its focus")
    }

    /**
     * Private tabs opened before the saved session was read come back into the loaded store with
     * their splits: the one on screen shows with its focused half, a parked one stays an entry.
     */
    @Test fun privateTabsOpenedBeforeTheSessionLoadsKeepTheirSplits() {
        val early = makeStore()
        val source = early.windows[0].id
        val p = listOf("p", "q", "r", "s").map { early.open(url(it), isPrivate = true) }
        early.select(p[0])
        early.split(source, showing = p[1])
        early.focusPane(0, window = source)
        early.select(p[2])
        early.split(source, showing = p[3])
        expect(early.windows[0].splits.size == 2)

        val loaded = makeStore()
        val window = loaded.windows[0].id
        val a = loaded.open(url("a"))
        loaded.adoptPrivateTabs(of = source, from = early, into = window)
        val restored = loaded.windows[0]
        expect(restored.tabIDs == listOf(a))
        expect(restored.privateTabIDs == early.windows[0].privateTabIDs)
        expect(setOfAll(restored.splits.map { it.tabs }) == setOf(listOf(p[0], p[1]), listOf(p[2], p[3])))
        expect(restored.splits.firstOrNull { it.tabs == listOf(p[0], p[1]) }?.focused == 0, "the parked split keeps its focus")
        expect(restored.panes == listOf(p[2], p[3]), "the split on screen shows again")
        expect(restored.focusedPane == 1)
    }

    @Test fun closeAllKeepsAPinnedHalfOnScreen() {
        val (store, window, t) = splitStore()
        store.setPinned(true, id = t[0])
        store.closeAllTabs(window)
        expect(store.windows[0].panes == listOf(t[0]), "the pinned half stays where the user sees it")
        expect(store.windows[0].splits.isEmpty())
        expect(store.windows[0].tabIDs == listOf(t[0]))
    }

    @Test fun aHalfClosedAloneReopensAsATabOfItsOwn() {
        val (store, _, t) = splitStore()
        store.close(t[1])
        store.select(t[2])
        expect(store.reopenLastClosed() == listOf(t[1]))
        expect(store.windows[0].panes == listOf(t[1]))
        expect(store.windows[0].splits.isEmpty())
    }

    @Test fun reopeningATabNeverPairsItWithTheSplitOnScreen() {
        val store = makeStore()
        val window = store.windows[0].id
        val ids = listOf("a", "b", "c").map { store.open(url(it)) }
        store.close(ids[2])
        store.select(ids[0])
        store.split(window, showing = ids[1])
        expect(store.reopenLastClosed() == listOf(ids[2]))
        expect(store.windows[0].panes == listOf(ids[2]))
        expect(store.windows[0].splits.map { it.tabs } == listOf(listOf(ids[0], ids[1])))
    }

    @Test fun aReopenedTabNeverFillsAStartPagePaneBesideAPage() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a")); val b = store.open(url("b"))
        store.close(b)
        store.select(a)
        store.split(window, showing = null)
        val empty = need(store.windows[0].panes[1])
        expect(store.reopenLastClosed() == listOf(b))
        expect(store.windows[0].panes == listOf(b), "alone, not beside a")
        expect(store.windows[0].splits.map { it.tabs } == listOf(listOf(a, empty)), "a and its empty half stay an entry")
    }

    @Test fun mergingAWindowKeepsItsSplits() {
        val store = makeStore()
        val first = store.windows[0].id
        val a = store.open(url("a"))
        val second = store.addWindow()
        val b = store.open(url("b"), window = second); val c = store.open(url("c"), window = second)
        store.select(b)
        store.split(second, showing = c)
        store.mergeWindow(second, into = first)
        expect(store.windows[0].panes == listOf(a))
        expect(store.windows[0].splits.map { it.tabs } == listOf(listOf(b, c)))
        store.select(c)
        expect(store.windows[0].panes == listOf(b, c))
    }

    @Test fun archivingAHalfEndsAParkedSplit() {
        val (store, _, t) = splitStore()
        store.select(t[2])
        clock.advance(2 * 86_400)
        store.select(t[3])
        val archived = store.archiveIdleTabs(after = ArchiveAfter.OneDay)
        expect(setOfAll(archived) == setOf(t[0], t[1]), "c was on screen until now")
        expect(store.windows[0].splits.isEmpty())
    }

    // Saved sessions

    @Test fun splitsSurviveARoundTripShownOrParked() {
        val (store, window, t) = splitStore()
        store.select(t[2])
        store.split(window, showing = t[3])
        val restored = makeStore(store.session)
        expect(restored.windows[0].panes == listOf(t[2], t[3]))
        expect(restored.windows[0].splits == store.windows[0].splits)
        restored.select(t[0])
        expect(restored.windows[0].panes == listOf(t[0], t[1]))
    }

    @Test fun aParkedSplitComesBackParked() {
        val (store, _, t) = splitStore()
        store.select(t[2])
        val restored = makeStore(store.session)
        expect(restored.windows[0].panes == listOf(t[2]))
        expect(restored.windows[0].splits.map { it.tabs } == listOf(listOf(t[0], t[1])))
    }

    @Test fun damagedSplitsAreDropped() {
        val window = newID()
        val entries = listOf("a", "b", "c", "d").map { TabEntry(url = url(it), createdAt = clock.now) }
        val ids = entries.map { it.id }
        val good = TabSplit(tabs = listOf(ids[2], ids[3]), focused = 9)
        val session = TabSession(
            windows = listOf(WindowSession(id = window, tabIDs = ids, panes = listOf(ids[0]), focusedPane = 0, splits = listOf(
                TabSplit(tabs = listOf(ids[1])),
                TabSplit(tabs = listOf(ids[1], ids[1])),
                TabSplit(tabs = listOf(ids[1], newID())),
                TabSplit(tabs = listOf(ids[1], ids[2], ids[3])),
                good,
                TabSplit(id = good.id, tabs = listOf(ids[0], ids[1])),
                TabSplit(tabs = listOf(ids[3], ids[1])),
            ))),
            tabs = entries
        )
        val store = makeStore(session)
        expect(store.windows[0].splits.map { it.id } == listOf(good.id))
        expect(store.windows[0].splits[0].focused == 1, "a focus out of range is clamped")
        expect(store.windows[0].panes == listOf(ids[0]))
    }

    @Test fun aSavedSplitWithATabOnScreenShowsWhole() {
        val window = newID()
        val entries = listOf("a", "b").map { TabEntry(url = url(it), createdAt = clock.now) }
        val ids = entries.map { it.id }
        val session = TabSession(
            windows = listOf(WindowSession(id = window, tabIDs = ids, panes = listOf(ids[1]), focusedPane = 0, splits = listOf(TabSplit(tabs = ids)))),
            tabs = entries
        )
        val store = makeStore(session)
        expect(store.windows[0].panes == ids)
        expect(store.windows[0].focusedPane == 1)
    }

    @Test fun settlingAgainChangesNothing() {
        val (store, window, t) = splitStore()
        store.select(t[2])
        store.split(window, showing = t[3])
        val before = store.windows[0]
        store.focusPane(1, window = window)
        store.select(t[3])
        expect(store.windows[0] == before)
    }

    // Pair (a tab dragged onto another's row; the undo of Separate Tabs)

    @Test fun pairingShowsTheSplitWithTheTargetWhereItWas() {
        val store = makeStore()
        val window = store.windows[0].id
        val t = listOf("a", "b", "c", "d").map { store.open(url(it)) }
        store.select(t[3])
        // a dragged onto c: c keeps its place on the left, a joins it on the right, focused.
        expect(store.pair(t[2], t[0], focused = 1, window = window, show = true))
        expect(store.windows[0].panes == listOf(t[2], t[0]))
        expect(store.windows[0].focusedPane == 1)
        expect(store.windows[0].shownSplit?.tabs == listOf(t[2], t[0]))
        expect(store.windows[0].tabIDs == listOf(t[1], t[2], t[0], t[3]), "the pair stands where c was")
        expect(store.selectedTabID(window) == t[0])
    }

    @Test fun pairingOffScreenKeepsThePageOnScreen() {
        val store = makeStore()
        val window = store.windows[0].id
        val t = listOf("a", "b", "c").map { store.open(url(it)) }
        store.select(t[2])
        expect(store.pair(t[0], t[1], focused = 0, window = window, show = false))
        expect(store.windows[0].panes == listOf(t[2]))
        expect(store.windows[0].splits.map { it.tabs } == listOf(listOf(t[0], t[1])))
        expect(store.windows[0].shownSplit == null)
    }

    @Test fun pairingRefusesASplitAnotherModeAndAnotherProfile() {
        val (store, window, t) = splitStore()
        val before = store.windows[0]
        expect(!store.pair(t[2], t[0], focused = 1, window = window, show = true), "a is a half of a split already")
        expect(!store.pair(t[1], t[3], focused = 1, window = window, show = true), "so is b")
        expect(!store.pair(t[2], t[2], focused = 1, window = window, show = true), "one tab")
        val p = store.open(url("p"), inBackground = true, isPrivate = true)
        expect(!store.pair(t[2], p, focused = 1, window = window, show = true), "another mode")
        val work = need(store.addProfile(named = "Work"))
        val w = store.open(url("w"), inBackground = true, profile = work)
        expect(!store.pair(t[2], w, focused = 1, window = window, show = true), "D9: another profile")
        expect(store.windows[0].panes == before.panes)
        expect(store.windows[0].splits == before.splits)
    }

    @Test fun separatedTabsPairAgainAsTheyWere() {
        val (store, window, t) = splitStore()
        val split = store.windows[0].splits[0]
        store.separate(split.id, window = window)
        expect(store.windows[0].splits.isEmpty())
        expect(store.pair(t[0], t[1], focused = split.focused, window = window, show = false))
        expect(store.windows[0].splits.map { it.tabs } == listOf(listOf(t[0], t[1])))
        expect(store.windows[0].splits[0].focused == 1)
    }
}
