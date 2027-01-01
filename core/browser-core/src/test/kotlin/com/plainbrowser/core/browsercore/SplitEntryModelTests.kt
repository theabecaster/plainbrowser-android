package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/**
 * Splits as list entries (docs/research/tab-model-2026-11-30.md, section 4, lane 7): a list reads
 * as entries, a split's empty pane is an empty tab, a split pairs one profile (D9), and sessions
 * saved before come back with their split whole.
 */
class SplitEntryModelTests : TabStoreTesting() {
    // Entries

    @Test fun aListReadsAsEntriesWithEachSplitOnceAtItsLeftHalf() {
        val store = makeStore()
        val window = store.windows[0].id
        val t = listOf("a", "b", "c", "d", "e").map { store.open(url(it)) }
        store.select(t[1])
        store.split(window, showing = t[3])
        val split = store.windows[0].splits[0]
        expect(split.tabs == listOf(t[1], t[3]))
        val entries = store.entries(window)
        expect(entries.map { it.id } == listOf(t[0], split.id, t[2], t[4]), "halves sit together, the split at its left half")
        expect(entries[1] == WindowEntry.Split(split))
        expect(entries[1].focusedTabID == t[3])
        expect(entries[1].tabIDs == listOf(t[1], t[3]))
        // Parked, it is the same entry.
        store.select(t[4])
        expect(store.entries(window).map { it.id } == listOf(t[0], split.id, t[2], t[4]))
        expect(store.entry(of = t[3]) == WindowEntry.Split(store.windows[0].splits[0]))
        expect(store.entry(of = t[4]) == WindowEntry.Tab(t[4]))
    }

    @Test fun aPrivateSplitIsAnEntryOfThePrivateListOnly() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a"))
        val p = store.open(url("p"), isPrivate = true)
        val q = store.open(url("q"), inBackground = true, isPrivate = true)
        store.split(window, showing = q)
        val split = store.windows[0].splits[0]
        expect(store.entries(window = window, isPrivate = true) == listOf(WindowEntry.Split(split)))
        expect(store.entries(window) == listOf(WindowEntry.Tab(a)))
        expect(split.tabs.contains(p))
    }

    @Test fun entriesOfAnotherProfileListNeverShowThisProfilesSplit() {
        val store = makeStore()
        val window = store.windows[0].id
        val work = need(store.addProfile(named = "Work"))
        val a = store.open(url("a")); val b = store.open(url("b"))
        store.select(a)
        store.split(window, showing = b)
        val w = store.open(url("w"), profile = work)
        expect(store.entries(window = window, profile = work) == listOf(WindowEntry.Tab(w)))
        expect(store.entries(window = window, profile = Profile.defaultID).map { it.isSplit } == listOf(true))
    }

    /**
     * W6 (bug audit): a link opened in the background from a split's left page goes after the
     * whole split, so the split stays one entry (one switcher card with its close and menu).
     */
    @Test fun aChildOfASplitsLeftHalfGoesAfterTheSplit() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a")); val b = store.open(url("b")); val z = store.open(url("z"))
        store.select(a)
        store.split(window, showing = b)
        val split = store.windows[0].splits[0]
        expect(split.tabs == listOf(a, b))
        val c = store.open(url("c"), opener = a, inBackground = true)
        val d = store.open(url("d"), opener = a, inBackground = true)
        val e = store.open(url("e"), opener = b, inBackground = true)
        // The right half's child goes right after it, as any child; the left half's after the pair.
        expect(store.windows[0].tabIDs == listOf(a, b, e, c, d, z))
        expect(store.entries(window).map { it.id } == listOf(split.id, e, c, d, z))
    }

    // Empty halves

    @Test fun openInOtherPaneOfTheOnlyTabLeavesAnEmptyHalfNotANilPane() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a"))
        store.split(window, showing = a)
        val empty = need(store.windows[0].panes[0])
        expect(store.windows[0].panes == listOf(empty, a))
        expect(store.tabs[empty]?.url == null)
        expect(store.emptyHalfTabIDs == setOf(empty))
        expect(store.entries(window).size == 1, "page and empty half are one entry")
        expect(store.windows[0].tabIDs == listOf(empty, a))
    }

    @Test fun splittingFromAPrivatePageGivesAPrivateEmptyHalf() {
        val store = makeStore()
        val window = store.windows[0].id
        val p = store.open(url("p"), isPrivate = true)
        store.split(window, showing = null)
        val empty = need(store.windows[0].panes[1])
        expect(store.tabs[empty]?.isPrivate == true, "an empty pane beside a private page is private")
        expect(store.windows[0].privateTabIDs == listOf(p, empty))
        expect(store.session.tabs.isEmpty(), "nothing private is written")
    }

    @Test fun aTabChosenIntoTheEmptyHalfTakesItsPlace() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a")); val b = store.open(url("b"))
        store.select(a)
        store.split(window, showing = null)
        val empty = need(store.windows[0].panes[1])
        store.select(b)
        expect(store.windows[0].panes == listOf(a, b))
        expect(store.windows[0].focusedPane == 1)
        expect(store.tabs[empty] == null, "the untouched empty half goes with no trace")
        expect(store.recentlyClosed.isEmpty())
        expect(store.windows[0].splits.map { it.tabs } == listOf(listOf(a, b)))
    }

    @Test fun anEmptyHalfWithAPageIsTheUsersTab() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a")); val b = store.open(url("b"))
        store.select(a)
        store.split(window, showing = null)
        val half = need(store.windows[0].panes[1])
        store.updatePage(half, url = url("typed"), title = "Typed")
        expect(store.emptyHalfTabIDs.isEmpty())
        store.select(b)
        expect(store.windows[0].panes == listOf(b), "a page in the half is never replaced")
        expect(store.windows[0].splits.map { it.tabs } == listOf(listOf(a, half)))
    }

    /**
     * F17: an empty pane never closes its partner. A tab of the other mode shows alone, and the
     * split stays an entry of its own mode, both halves open.
     */
    @Test fun aTabOfTheOtherModeNeverClosesTheEmptyHalfsPartner() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a"))
        store.split(window, showing = null)
        val empty = need(store.windows[0].panes[1])
        val p = store.open(isPrivate = true)
        expect(store.windows[0].panes == listOf(p))
        expect(store.tabs[a] != null && store.tabs[empty] != null)
        val split = need(store.windows[0].splits.firstOrNull())
        expect(split.tabs == listOf(a, empty))
        expect(split.focused == 1, "it comes back on the half the user was on")
        // Coming back to it brings the split whole.
        store.select(a)
        expect(store.windows[0].panes == listOf(a, empty))
    }

    // D9

    @Test fun aTabOfAnotherProfileNeverTakesTheEmptyHalf() {
        val store = makeStore()
        val window = store.windows[0].id
        val work = need(store.addProfile(named = "Work"))
        val a = store.open(url("a"))
        val w = store.open(url("w"), inBackground = true, profile = work)
        store.split(window, showing = null)
        val empty = need(store.windows[0].panes[1])
        store.select(w)
        expect(store.windows[0].panes == listOf(a, empty), "not picked: the window keeps its profile (F14)")
        store.select(w, pickingProfile = true)
        expect(store.windows[0].panes == listOf(w), "picked in the switcher: shows alone")
        expect(store.windows[0].splits.map { it.tabs } == listOf(listOf(a, empty)))
    }

    // Migration and persistence

    /**
     * A session saved before (an empty pane was null) comes back with the split whole: the empty
     * pane is an empty tab, so the split the owner had open survives the update.
     */
    @Test fun aSavedSplitWithAnEmptyPaneComesBackWhole() {
        val window = newID()
        val entries = listOf("a", "b").map { TabEntry(url = url(it), createdAt = clock.now) }
        val ids = entries.map { it.id }
        val session = TabSession(
            windows = listOf(WindowSession(id = window, tabIDs = ids, panes = listOf(ids[0], null), focusedPane = 1)),
            tabs = entries
        )
        val store = makeStore(session)
        val empty = need(store.windows[0].panes[1])
        expect(store.windows[0].panes == listOf(ids[0], empty))
        expect(store.windows[0].focusedPane == 1)
        expect(store.windows[0].tabIDs == listOf(ids[0], empty, ids[1]))
        expect(store.entries(window).map { it.tabIDs } == listOf(listOf(ids[0], empty), listOf(ids[1])))
        expect(store.emptyHalfTabIDs == setOf(empty), "it fills like the empty pane it replaced")
        // Written back, it is an ordinary split now.
        val again = makeStore(store.session)
        expect(again.windows[0].panes == listOf(ids[0], empty))
        expect(again.windows[0].splits == store.windows[0].splits)
        expect(again.emptyHalfTabIDs == setOf(empty))
        val made = store.madeTabIDs
        store.open(url = "https://c.example/", window = window)
        expect(made == setOf(empty), "no file is looked for, and what was handed out stays as it was")
    }

    @Test fun aSavedSplitKeepsItsIDAndFocusAsAnEntry() {
        val window = newID()
        val entries = listOf("a", "b", "c").map { TabEntry(url = url(it), createdAt = clock.now) }
        val ids = entries.map { it.id }
        val split = TabSplit(tabs = listOf(ids[1], ids[2]), focused = 1)
        val session = TabSession(
            windows = listOf(WindowSession(id = window, tabIDs = ids, panes = listOf(ids[0]), focusedPane = 0, splits = listOf(split))),
            tabs = entries
        )
        val store = makeStore(session)
        expect(store.entries(window) == listOf(WindowEntry.Tab(ids[0]), WindowEntry.Split(split)))
        store.select(ids[1])
        expect(store.windows[0].panes == listOf(ids[1], ids[2]))
        expect(store.windows[0].focusedPane == 0, "the tapped half")
    }

    /** D9: a split of two profiles saved before separates on load; the focused tab stays on screen. */
    @Test fun aSavedSplitOfTwoProfilesSeparates() {
        val window = newID()
        val work = Profile(name = "Work")
        val a = TabEntry(url = url("a"), createdAt = clock.now)
        val w = TabEntry(url = url("w"), profileID = work.id, createdAt = clock.now)
        val session = TabSession(
            windows = listOf(WindowSession(
                id = window, tabIDs = listOf(a.id, w.id), panes = listOf(a.id, w.id), focusedPane = 1, profileID = work.id,
                splits = listOf(TabSplit(tabs = listOf(a.id, w.id), focused = 1))
            )),
            tabs = listOf(a, w), profiles = listOf(Profile.personal, work)
        )
        val store = makeStore(session)
        expect(store.windows[0].splits.isEmpty())
        expect(store.windows[0].panes == listOf(w.id))
        expect(store.tabs[a.id] != null, "both tabs stay open")
    }
}
