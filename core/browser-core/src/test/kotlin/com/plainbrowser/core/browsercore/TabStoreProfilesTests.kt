package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/**
 * Profiles in `TabStore`: each profile's own tab list inside a window, the window's profile
 * following the tab on screen, and deletion (docs/decisions.md, "Profiles, no tab groups").
 */
class TabStoreProfilesTests : TabStoreTesting() {
    @Test fun personalAlwaysComesFirst() {
        expect(makeStore().profiles == listOf(Profile.personal))
        val work = Profile(name = "Work")
        val renamed = Profile(id = Profile.defaultID, name = "Home")
        val store = makeStore(TabSession(profiles = listOf(work, renamed, work)))
        expect(store.profiles == listOf(renamed, work))
    }

    @Test fun profilesFromAnotherDeviceJoinAndClashingNamesSeparateTheSameEverywhere() {
        val store = makeStore()
        val mine = store.addProfile(named = "Work")!!
        val theirs = Profile(id = newID(), name = "Work")
        expect(store.applyRemoteProfiles(listOf(theirs)))
        expect(store.profiles.size == 3)
        // The larger id gets the number, so every device names the two the same way.
        val numbered = if (mine.iosText > theirs.id.iosText) mine else theirs.id
        expect(store.profiles.firstOrNull { it.id == numbered }?.name == "Work 2")
        // A rename from there lands; the same list again changes nothing.
        expect(store.applyRemoteProfiles(listOf(Profile(id = theirs.id, name = "Job"))))
        expect(store.profiles.firstOrNull { it.id == theirs.id }?.name == "Job")
        expect(!store.applyRemoteProfiles(listOf(Profile(id = theirs.id, name = "Job"))))
    }

    @Test fun namesAreCleanedAndUnique() {
        val store = makeStore()
        expect(store.addProfile(named = "   ") == null)
        val work = need(store.addProfile(named = "  Side   project  "))
        expect(store.profile(work)?.name == "Side project")
        expect(store.addProfile(named = "side PROJECT") == null, "case-insensitive duplicate")
        expect(store.addProfile(named = "personal") == null)
        expect(!store.renameProfile(work, to = "Personal"))
        expect(store.renameProfile(work, to = "Work"))
        expect(store.renameProfile(Profile.defaultID, to = "Home"))
        expect(store.profiles.map { it.name } == listOf("Home", "Work"))
        val long = "x".repeat(40)
        val third = need(store.addProfile(named = long))
        expect(store.profile(third)?.name?.length == FixedChoices.profileNameLimit)
    }

    @Test fun profilesStopAtTheLimit() {
        val store = makeStore()
        for (number in 1 until FixedChoices.maxProfiles) { expect(store.addProfile(named = "P${number}") != null) }
        expect(!store.canAddProfile)
        expect(store.addProfile(named = "One more") == null)
    }

    @Test fun eachProfileListsItsOwnTabsAndTheWindowFollowsTheTabOnScreen() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a"))
        val work = need(store.addProfile(named = "Work"))
        expect(store.profileID(of = window) == Profile.defaultID, "adding switches nothing")
        val b = store.open(url("b"), profile = work)
        expect(store.tabs[b]?.profileID == work)
        expect(store.profileID(of = window) == work, "showing a Work tab makes the window Work")
        val c = store.open(url("c"))
        expect(store.tabs[c]?.profileID == work, "new tabs open in the window's profile")
        expect(store.tabs(window).map { it.id } == listOf(b, c))
        expect(store.tabs(window = window, profile = Profile.defaultID).map { it.id } == listOf(a))
        val child = store.open(url("d"), opener = a, inBackground = true)
        expect(store.tabs[child]?.profileID == Profile.defaultID, "a link keeps its opener's profile")
        store.select(a, pickingProfile = true)
        expect(store.profileID(of = window) == Profile.defaultID)
        val secret = store.open(url("p"), isPrivate = true)
        expect(store.profileID(of = window) == Profile.defaultID, "a private tab changes no profile")
        expect(store.tabs(window = window, isPrivate = true).map { it.id } == listOf(secret))
    }

    /**
     * A split pairs one profile's tabs (D9): another profile's tab never opens a split, and never
     * moves the window to its profile (F14).
     */
    @Test fun aTabOfAnotherProfileNeverOpensASplit() {
        val store = makeStore()
        val window = store.windows[0].id
        val work = need(store.addProfile(named = "Work"))
        val a = store.open(url("a"))
        val w = store.open(url("w"), inBackground = true, profile = work)
        store.split(window, showing = w)
        expect(store.windows[0].panes == listOf(a))
        expect(store.profileID(of = window) == Profile.defaultID)
        store.select(w, pickingProfile = true)
        expect(store.windows[0].panes == listOf(w), "picked in the switcher: shows alone")
        expect(store.profileID(of = window) == work)
    }

    /** F14 of the tab model: the window's profile changes only by an explicit pick. */
    @Test fun theWindowsProfileChangesOnlyByAnExplicitPick() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a"))
        val work = need(store.addProfile(named = "Work"))
        val w = store.open(url("w"), inBackground = true, profile = work)
        store.select(w)
        expect(store.windows[0].panes == listOf(a), "a plain select of another profile's tab is refused")
        expect(store.profileID(of = window) == Profile.defaultID)
        store.select(w, pane = 0)
        expect(store.windows[0].panes == listOf(a))
        // A late popup of the Work page opens in the background, in Work.
        val popup = store.open(url("popup"), opener = w)
        expect(store.tabs[popup]?.profileID == work)
        expect(store.windows[0].panes == listOf(a) && store.profileID(of = window) == Profile.defaultID)
        // New Tab in Work's list (the switcher names the profile): the pick.
        val n = store.open(profile = work)
        expect(store.windows[0].panes == listOf(n) && store.profileID(of = window) == work)
    }

    /**
     * An undo brings back only a close of the profile asked for; another profile's stays on the
     * stack, and a batch's tabs show only in a window of their profile.
     */
    @Test fun reopenNeverMovesAWindowToAnotherProfile() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a"))
        val work = need(store.addProfile(named = "Work"))
        val w = store.open(url("w"), inBackground = true, profile = work)
        store.close(w)
        val batch = need(store.recentlyClosed.lastOrNull()?.id)
        expect(store.closedBatch(batch, holds = work) && !store.closedBatch(batch, holds = Profile.defaultID))
        expect(store.reopenClosed(batch, fallbackWindow = window, profile = Profile.defaultID).isEmpty())
        expect(store.recentlyClosed.lastOrNull()?.id == batch, "it stays for Work's Reopen Closed Tab")
        // From Work's list in the switcher: the card is back in that list, unseen; the window keeps
        // Personal until the card is opened (owner, 2026-12-01).
        expect(store.reopenClosed(batch, fallbackWindow = window, profile = work, inBackground = true) == listOf(w))
        expect(store.windows[0].panes == listOf(a) && store.profileID(of = window) == Profile.defaultID)
        expect(store.tabs(window = window, profile = work).map { it.id } == listOf(w))
        // A Work close reopened from another window comes back to its own window, which is
        // Personal: it is back in Work's list there, not shown.
        store.close(w)
        val again = need(store.recentlyClosed.lastOrNull()?.id)
        val other = store.addWindow()
        expect(store.reopenClosed(again, fallbackWindow = other, profile = work) == listOf(w))
        expect(store.windows[0].panes == listOf(a) && store.profileID(of = window) == Profile.defaultID)
        expect(store.tabs(window = window, profile = work).map { it.id }.contains(w))
    }

    /**
     * A closed window's batch holds both profiles' tabs: Reopen from a Personal window brings it
     * back and shows a Personal tab, never the Work one that was focused.
     */
    @Test fun aMixedBatchShowsATabOfTheWindowsProfile() {
        val store = makeStore()
        val first = store.windows[0].id
        store.open(url("keep"))
        val work = need(store.addProfile(named = "Work"))
        val second = store.addWindow()
        val p = store.open(url("p"), window = second)
        val w = store.open(url("w"), window = second, profile = work)
        expect(store.profileID(of = second) == work)
        store.closeWindow(second)
        val batch = need(store.recentlyClosed.lastOrNull()?.id)
        val back = store.reopenClosed(batch, fallbackWindow = first, profile = Profile.defaultID)
        expect(setOfAll(back) == setOf(p, w))
        expect(store.windows[0].panes == listOf(p) && store.profileID(of = first) == Profile.defaultID)
        // The reverse: asked from Work's list, Work's tab still never takes a Personal window; the
        // batch's Personal tab shows (it was focused).
        val third = store.addWindow()
        store.select(p, pickingProfile = true)
        store.mergeWindow(first, into = third)
        store.open(url("q"), window = third)
        val fourth = store.addWindow()
        val w2 = store.open(url("w2"), window = fourth, profile = work)
        val p2 = store.open(url("p2"), window = fourth, profile = Profile.defaultID)
        store.select(p2, pickingProfile = true)
        store.closeWindow(fourth)
        val mixed = need(store.recentlyClosed.lastOrNull()?.id)
        expect(setOfAll(store.reopenClosed(mixed, fallbackWindow = third, profile = work)) == setOf(w2, p2))
        expect(store.window(third)?.selectedTabID == p2 && store.profileID(of = third) == Profile.defaultID)
    }

    /**
     * W14a (bug audit): a closed window's batch counts for every profile it holds, not only its
     * first tab's: Reopen Closed Tab in a Work list finds it and shows Work's tab.
     */
    @Test fun aClosedWindowsBatchReopensForEachOfItsProfiles() {
        val store = makeStore()
        val first = store.windows[0].id
        store.open(url("keep"))
        val work = need(store.addProfile(named = "Work"))
        val workWindow = store.addWindow()
        val mine = store.open(url("mine"), window = workWindow, profile = work)
        expect(store.profileID(of = workWindow) == work)
        val second = store.addWindow()
        val p = store.open(url("p"), window = second)
        val w = store.open(url("w"), window = second, inBackground = true, profile = work)
        store.closeWindow(second)
        expect(store.recentlyClosed.lastOrNull()?.tabs?.firstOrNull()?.entry?.id == p, "the batch's first tab is Personal's")
        expect(store.lastClosedBatch(work)?.tabs?.any { it.entry.id == w } == true)
        val back = store.reopenLastClosed(work, window = workWindow)
        expect(setOfAll(back) == setOf(p, w))
        expect(store.window(workWindow)?.selectedTabID == w, "Work's tab shows in the Work window")
        expect(store.tabs[mine] != null && store.profileID(of = first) == Profile.defaultID)
    }

    /**
     * A window whose page is another profile's than the saved one (a link's tab made before the
     * saved tabs were read) takes the page's profile: New Tab never disagrees with the page.
     */
    @Test fun aLoadedWindowTakesItsPagesProfile() {
        val work = Profile(name = "Work")
        val page = TabEntry(url = url("a"), profileID = Profile.defaultID, createdAt = clock.now)
        val session = TabSession(
            windows = listOf(WindowSession(id = newID(), tabIDs = listOf(page.id), panes = listOf(page.id), focusedPane = 0, profileID = work.id)),
            tabs = listOf(page), profiles = listOf(Profile.personal, work)
        )
        val store = makeStore(session)
        expect(store.profileID(of = store.windows[0].id) == Profile.defaultID)
    }

    @Test fun closingATabShowsOneOfTheSameProfile() {
        val store = makeStore()
        val window = store.windows[0].id
        val work = need(store.addProfile(named = "Work"))
        val a = store.open(url("a"))
        val b = store.open(url("b"), profile = work)
        store.open(url("c"))
        store.select(b)
        store.close(b)
        // `c` is Work's; `a` is Personal's and sits before b.
        expect(store.tabs[store.selectedTabID(window)!!]?.profileID == work)
        store.close(store.selectedTabID(window)!!)
        expect(store.selectedTabID(window) == null, "never another profile's page")
        expect(store.tabs[a] != null)
    }

    @Test fun moveReordersOnlyInsideTheProfile() {
        val store = makeStore()
        val window = store.windows[0].id
        val work = need(store.addProfile(named = "Work"))
        val a = store.open(url("a"))
        val w1 = store.open(url("w1"), profile = work)
        val b = store.open(url("b"), profile = Profile.defaultID)
        val w2 = store.open(url("w2"), profile = work)
        store.move(w2, to = 0)
        expect(store.tabs(window = window, profile = work).map { it.id } == listOf(w2, w1))
        expect(store.tabs(window = window, profile = Profile.defaultID).map { it.id } == listOf(a, b))
        expect(store.windows[0].tabIDs == listOf(a, w2, b, w1))
    }

    /**
     * A place among the shown tabs (an empty one left out) with another profile's tabs between
     * them, and a pinned tab dragged to the end: it stays in its profile and its pinned group.
     */
    @Test fun moveAmongShownTabsKeepsProfilesAndPins() {
        val store = makeStore()
        val work = need(store.addProfile(named = "Work"))
        val a = store.open(url("a"))
        val w1 = store.open(url("w1"), profile = work)
        val b = store.open(url("b"), profile = Profile.defaultID)
        val hidden = store.open(profile = Profile.defaultID)
        val w2 = store.open(url("w2"), profile = work)
        val c = store.open(url("c"), profile = Profile.defaultID)
        fun personal(): List<TabID> = store.windows[0].tabIDs.filter { store.tabs[it]?.profileID == Profile.defaultID && it != hidden }
        store.move(a, to = 2, among = personal())
        expect(personal() == listOf(b, c, a))
        expect(store.windows[0].tabIDs.filter { store.tabs[it]?.profileID == work } == listOf(w1, w2), "Work's tabs keep their order")
        store.setPinned(true, id = c)
        expect(personal() == listOf(c, b, a))
        store.move(c, to = 2, among = personal())
        expect(personal() == listOf(c, b, a), "a pinned tab can't leave the pinned group")
    }

    @Test fun closeAllClosesOneProfile() {
        val store = makeStore()
        val window = store.windows[0].id
        val work = need(store.addProfile(named = "Work"))
        val a = store.open(url("a"))
        store.open(url("w1"), profile = work)
        store.open(url("w2"), profile = work)
        store.closeAllTabs(window = window, profile = work)
        expect(store.tabs(window = window, profile = work).isEmpty())
        expect(store.tabs(window = window, profile = Profile.defaultID).map { it.id } == listOf(a))
        expect(store.lastClosedBatch(work)?.tabs?.size == 2)
        expect(store.lastClosedBatch(Profile.defaultID) == null)
    }

    @Test fun reopenStaysInTheProfile() {
        val store = makeStore()
        val work = need(store.addProfile(named = "Work"))
        val a = store.open(url("a"))
        val w = store.open(url("w"), profile = work)
        store.close(a)
        store.close(w)
        // Reopen in Personal brings back Personal's close, not the newer Work one.
        expect(store.reopenLastClosed(Profile.defaultID) == listOf(a))
        expect(store.reopenLastClosed(Profile.defaultID).isEmpty())
        expect(store.reopenLastClosed(work) == listOf(w))
    }

    @Test fun deletingAProfileTakesItsTabsAndMovesTheWindowToPersonal() {
        val store = makeStore()
        val window = store.windows[0].id
        val work = need(store.addProfile(named = "Work"))
        val a = store.open(url("a"))
        val w1 = store.open(url("w1"), profile = work)
        val w2 = store.open(url("w2"), profile = work)
        store.close(w2)
        val secret = store.open(url("p"), isPrivate = true)
        store.select(w1)
        val removed = store.deleteProfile(work)
        expect(removed == listOf(w1))
        expect(store.profiles == listOf(Profile.personal))
        expect(store.tabs[w1] == null)
        expect(store.tabs[secret] != null, "private tabs are no profile's data")
        expect(store.profileID(of = window) == Profile.defaultID)
        expect(store.selectedTabID(window) == a, "the pane shows Personal's latest tab")
        expect(store.lastClosedBatch(work) == null)
        expect(store.recentlyClosed.isEmpty())
        expect(persistence.recorded.contains(TabChange.DeleteProfile(work)))
        expect(persistence.lastSession?.profiles == listOf(Profile.personal))
        expect(store.deleteProfile(Profile.defaultID).isEmpty(), "Personal stays")
    }

    @Test fun aSessionKeepsProfilesAndDropsTabsOfMissingOnes() {
        val store = makeStore()
        val work = need(store.addProfile(named = "Work"))
        store.open(url("a"))
        val w = store.open(url("w"), profile = work)
        val saved = need(persistence.lastSession)
        expect(saved.windows[0].profileID == work)
        val restored = makeStore(saved)
        expect(restored.profiles.map { it.name } == listOf("Personal", "Work"))
        expect(restored.profileID(of = restored.windows[0].id) == work)
        expect(restored.tabs[w]?.profileID == work)
        val orphaned = makeStore(saved.copy(profiles = listOf()))
        expect(orphaned.tabs[w] == null, "a gone profile's tab never shows up in Personal")
        expect(orphaned.profileID(of = orphaned.windows[0].id) == Profile.defaultID)
    }

    @Test fun archiveRestoreKeepsTheProfile() {
        val store = makeStore()
        val work = need(store.addProfile(named = "Work"))
        val entry = TabEntry(url = url("old"), profileID = work, createdAt = clock.now)
        val id = need(store.restoreArchived(entry))
        expect(store.tabs[id]?.profileID == work)
        expect(store.profileID(of = store.windows[0].id) == work)
    }

    @Test fun galleryRulesForProfiles() {
        var state = GalleryState(listCount = 1)
        expect(!GalleryRules(state).more, "no profiles in this data source")
        state = state.copy(profileCount = 1)
        expect(GalleryRules(state).newProfile)
        expect(GalleryRules(state).more)
        expect(!GalleryRules(state).profileSwitcher)
        state = state.copy(profileCount = 2)
        expect(!GalleryRules(state).newProfile, "it moves to the switcher's menu")
        expect(GalleryRules(state).profileSwitcher)
        state = state.copy(isPrivateList = true)
        expect(!GalleryRules(state).profileSwitcher)
        expect(!GalleryRules(state).newProfile)
    }

    /**
     * Two profiles, one card, nothing closed or archived: More's only item is On Other Devices, and More shows for it (docs/state-rules.md:
     * "Shown when its menu has at least one item").
     */
    @Test fun galleryMoreShowsForOnOtherDevicesAlone() {
        var state = GalleryState(listCount = 1, closableCount = 1, profileCount = 2, canSearch = true)
        expect(!GalleryRules(state).more, "nothing in the menu")
        state = state.copy(hasOtherDevices = true)
        expect(GalleryRules(state).otherDevices)
        expect(GalleryRules(state).more, "On Other Devices is an item")
        state = state.copy(isPrivateList = true)
        expect(!GalleryRules(state).otherDevices, "never over private tabs")
        expect(GalleryRules(state).more, "Close All Private Tabs")
        state = state.copy(closableCount = 0)
        expect(!GalleryRules(state).more)
    }
}
