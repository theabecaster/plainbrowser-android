package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

class TabStoreTests : TabStoreTesting() {
    // Open and select

    @Test fun openAppendsAndSelectsUnlessInBackground() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a"))
        val b = store.open(url("b"))
        val c = store.open(url("c"), inBackground = true)
        expect(store.windows[0].tabIDs == listOf(a, b, c))
        expect(store.selectedTabID(window) == b)
        store.select(c)
        expect(store.selectedTabID(window) == c)
        expect(persistence.lastSession?.windows?.get(0)?.panes == listOf(c))
    }

    @Test fun aTabTheEngineMadeKeepsItsID() {
        val store = makeStore()
        val opener = store.open(url("a"))
        val popup = newID()
        expect(store.open(url("b"), opener = opener, id = popup) == popup)
        expect(store.tabs[popup]?.openerID == opener)
        expect(store.windows[0].tabIDs == listOf(opener, popup))
    }

    @Test fun selectingStampsBothTabsAsSeen() {
        val store = makeStore()
        val a = store.open(url("a"))
        clock.advance(100)
        val b = store.open(url("b"))
        expect(store.tabs[a]?.lastActiveAt == clock.now, "the tab leaving the screen was seen until now")
        clock.advance(100)
        store.select(a)
        expect(store.tabs[a]?.lastActiveAt == clock.now)
        expect(store.tabs[b]?.lastActiveAt == clock.now)
    }

    @Test fun childTabsOpenAfterOpenerAndItsEarlierChildren() {
        val store = makeStore()
        val a = store.open(url("a"))
        val z = store.open(url("z"), inBackground = true)
        val child1 = store.open(url("c1"), opener = a, inBackground = true)
        val child2 = store.open(url("c2"), opener = a, inBackground = true)
        expect(store.windows[0].tabIDs == listOf(a, child1, child2, z))
        expect(store.tabs[child2]?.openerID == a)
    }

    @Test fun privateOpenerMakesAPrivateChild() {
        val store = makeStore()
        val p = store.open(url("p"), isPrivate = true)
        val child = store.open(url("c"), opener = p)
        expect(store.tabs[child]?.isPrivate == true)
        expect(store.windows[0].privateTabIDs == listOf(p, child))
        expect(store.windows[0].tabIDs.isEmpty())
    }

    // Close

    @Test fun closingAChildReturnsToItsOpener() {
        val store = makeStore()
        val a = store.open(url("a"))
        store.open(url("b"), inBackground = true)
        val child = store.open(url("c"), opener = a)
        store.close(child)
        expect(store.selectedTabID(window = store.windows[0].id) == a)
    }

    @Test fun closingSelectsNextThenPreviousThenStartPage() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a")); val b = store.open(url("b")); val c = store.open(url("c"))
        store.select(b)
        store.close(b)
        expect(store.selectedTabID(window) == c)
        store.close(c)
        expect(store.selectedTabID(window) == a)
        store.close(a)
        expect(store.selectedTabID(window) == null)
        expect(store.tabs.isEmpty())
    }

    @Test fun closedChildrenLoseTheirOpener() {
        val store = makeStore()
        val a = store.open(url("a"))
        val child = store.open(url("c"), opener = a, inBackground = true)
        store.close(a)
        expect(store.tabs[child]?.openerID == null)
    }

    // Recently closed

    @Test fun discardLeavesNothingToReopen() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a"))
        val empty = store.open()
        store.select(a)
        store.discard(empty)
        expect(store.windows[0].tabIDs == listOf(a))
        expect(store.recentlyClosed.isEmpty())
        expect(store.selectedTabID(window) == a)
        expect(persistence.lastSession?.tabs?.map { it.id } == listOf(a))
        // Left on the start page: nothing takes the pane.
        val other = store.open()
        store.discard(other, refillingPane = false)
        expect(store.selectedTabID(window) == null)
        expect(store.windows[0].tabIDs == listOf(a))
    }

    /**
     * An empty tab is a tab (docs/state-rules.md, principle 7): it closes like any, but has
     * nothing to reopen, so a close of empty tabs alone makes no batch, and one with pages
     * brings back the pages only.
     */
    @Test fun closingAnEmptyTabMakesNoBatch() {
        val store = makeStore()
        val a = store.open(url("a"))
        val empty = store.open()
        store.close(empty)
        expect(store.tabs[empty] == null)
        expect(store.recentlyClosed.isEmpty(), "nothing to reopen")
        val second = store.open()
        store.close(listOf(a, second))
        expect(store.recentlyClosed.size == 1)
        expect(store.recentlyClosed.lastOrNull()?.tabs?.map { it.entry.id } == listOf(a))
    }

    @Test fun closeAllOfEmptyTabsAloneMakesNoBatch() {
        val store = makeStore()
        val window = store.windows[0].id
        store.open()
        store.open()
        store.closeAllTabs(window)
        expect(store.windows[0].tabIDs.isEmpty())
        expect(store.recentlyClosed.isEmpty())
    }

    /**
     * A split of a page and an empty tab closed whole brings back the page alone, as a tab of its
     * own: the empty half has nothing to reopen.
     */
    @Test fun aClosedSplitWithAnEmptyHalfReopensThePageAlone() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a"))
        val empty = store.open(inBackground = true)
        store.open(url("c"))
        store.select(a)
        store.split(window, showing = empty)
        expect(store.windows[0].splits.size == 1, "a page and an empty tab are a split entry")
        store.close(listOf(a, empty))
        expect(store.reopenLastClosed() == listOf(a))
        expect(store.windows[0].splits.isEmpty())
        expect(store.windows[0].panes == listOf(a))
    }

    /** Empty tabs persist like any regular tab (relaunch brings them back); private ones never. */
    @Test fun emptyTabsAreSavedAndRestored() {
        val store = makeStore()
        val a = store.open(url("a"))
        val empty = store.open()
        val privateEmpty = store.open(isPrivate = true)
        val saved = persistence.lastSession
        expect(setOfAll(saved?.tabs?.map { it.id } ?: listOf()) == setOf(a, empty))
        expect(saved?.tabs?.any { it.id == privateEmpty } == false)
        val restored = makeStore(saved!!)
        expect(restored.windows[0].tabIDs == listOf(a, empty))
        expect(restored.tabs[empty]?.url == null)
    }

    @Test fun reopenClosedBringsBackExactlyThatBatch() {
        val store = makeStore()
        val a = store.open(url("a")); val b = store.open(url("b")); val c = store.open(url("c"))
        store.close(a)
        val first = store.recentlyClosed.last().id
        store.close(b)
        expect(store.reopenClosed(first) == listOf(a))
        expect(store.recentlyClosed.size == 1)
        expect(store.reopenClosed(first).isEmpty(), "a batch comes back once")
        expect(store.windows[0].tabIDs == listOf(a, c))
    }

    @Test fun reopenRestoresPositionAndSelection() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a")); val b = store.open(url("b")); val c = store.open(url("c"))
        store.select(b)
        store.close(b)
        expect(store.windows[0].tabIDs == listOf(a, c))
        expect(store.reopenLastClosed() == listOf(b))
        expect(store.windows[0].tabIDs == listOf(a, b, c))
        expect(store.selectedTabID(window) == b)
        expect(store.recentlyClosed.isEmpty())
    }

    @Test fun reopenFallsBackToTheOldIndexWhenThePreviousTabIsGone() {
        val store = makeStore()
        val a = store.open(url("a")); val b = store.open(url("b")); val c = store.open(url("c")); val d = store.open(url("d"))
        clock.advance(2 * 86_400)
        store.select(a)
        store.close(c)
        expect(store.archiveIdleTabs(after = ArchiveAfter.OneDay) == listOf(b), "c's predecessor leaves")
        expect(store.reopenLastClosed() == listOf(c))
        expect(store.windows[0].tabIDs == listOf(a, d, c))
    }

    @Test fun reopeningAClosedSplitBringsBothPanesBack() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a")); val b = store.open(url("b"))
        store.open(url("c"))
        store.select(a)
        store.split(window, showing = b)
        store.focusPane(0, window = window)
        store.close(listOf(a, b))
        expect(setOfAll(store.reopenLastClosed()) == setOf(a, b))
        expect(store.windows[0].panes == listOf(a, b))
        expect(store.windows[0].focusedPane == 0)
    }

    @Test fun aReopenedBatchKeepsOpenersInsideIt() {
        val store = makeStore()
        val a = store.open(url("a"))
        val child = store.open(url("c"), opener = a, inBackground = true)
        store.move(child, to = 0)
        store.close(listOf(child, a))
        store.reopenLastClosed()
        expect(store.windows[0].tabIDs == listOf(child, a))
        expect(store.tabs[child]?.openerID == a)
    }

    @Test fun recentlyClosedIsCapped() {
        val store = makeStore()
        for (index in 0 until FixedChoices.recentlyClosedLimit + 5) {
            store.close(store.open(url("t${index}")))
        }
        expect(store.recentlyClosed.size == FixedChoices.recentlyClosedLimit)
        expect(store.recentlyClosed.lastOrNull()?.tabs?.firstOrNull()?.entry?.url == url("t${FixedChoices.recentlyClosedLimit + 4}"))
    }

    @Test fun privateTabsNeverEnterRecentlyClosed() {
        val store = makeStore()
        store.close(store.open(url("p"), isPrivate = true))
        expect(store.recentlyClosed.isEmpty())
    }

    // Close All Tabs

    @Test fun closeAllKeepsPinnedTabsAndReopensAsOneBatch() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a")); val b = store.open(url("b")); val c = store.open(url("c"))
        store.setPinned(true, id = c)
        expect(store.windows[0].tabIDs == listOf(c, a, b))
        store.select(b)
        store.closeAllTabs(window)
        expect(store.windows[0].tabIDs == listOf(c))
        expect(store.selectedTabID(window) == null, "Close All shows the start page")
        expect(store.recentlyClosed.size == 1)
        expect(setOfAll(store.reopenLastClosed()) == setOf(a, b))
        expect(store.windows[0].tabIDs == listOf(c, a, b))
        expect(store.selectedTabID(window) == b)
    }

    @Test fun closeAllPrivateLeavesRegularTabs() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a"))
        store.open(url("p1"), isPrivate = true)
        store.open(url("p2"), isPrivate = true)
        store.closeAllTabs(window = window, isPrivate = true)
        expect(store.windows[0].privateTabIDs.isEmpty())
        expect(store.windows[0].tabIDs == listOf(a))
        expect(store.recentlyClosed.isEmpty())
    }

    // Order and pins

    @Test fun moveKeepsPinnedTabsFirst() {
        val store = makeStore()
        val a = store.open(url("a")); val b = store.open(url("b")); val c = store.open(url("c"))
        store.setPinned(true, id = a)
        store.move(c, to = 0)
        expect(store.windows[0].tabIDs == listOf(a, c, b), "an unpinned tab can't pass a pinned one")
        store.move(a, to = 2)
        expect(store.windows[0].tabIDs == listOf(a, c, b), "a pinned tab can't leave the pinned group")
        store.move(b, to = 1)
        expect(store.windows[0].tabIDs == listOf(a, b, c))
        store.setPinned(false, id = a)
        expect(store.windows[0].tabIDs == listOf(a, b, c))
        store.setPinned(true, id = c)
        expect(store.windows[0].tabIDs == listOf(c, a, b))
    }

    /**
     * The strip, sidebar and gallery leave empty tabs out: a place there is a place among the
     * tabs shown (TestFlight 2611280102: the strip then showed an order the store didn't keep).
     */
    @Test fun moveAmongShownTabsSkipsTheHiddenOnes() {
        val store = makeStore()
        val a = store.open(url("a")); val hidden = store.open(); val b = store.open(url("b")); val c = store.open(url("c"))
        // What the strip shows: the store's order without the hidden tab.
        fun order(): List<TabID> = store.windows[0].tabIDs.filter { it != hidden }
        store.move(a, to = 2, among = order())
        expect(order() == listOf(b, c, a), "last of the shown tabs")
        store.move(a, to = 0, among = order())
        expect(order() == listOf(a, b, c))
        store.move(c, to = 1, among = order())
        expect(order() == listOf(a, c, b))
        store.move(a, to = 9, among = order())
        expect(order() == listOf(c, b, a), "past the end is the end")
        expect(store.windows[0].tabIDs.size == 4, "the hidden tab stays")
    }

    @Test fun moveAmongShownTabsKeepsPinnedFirstAndPrivateApart() {
        val store = makeStore()
        val a = store.open(url("a")); val b = store.open(url("b"))
        store.setPinned(true, id = a)
        store.move(b, to = 0, among = listOf(a, b))
        expect(store.windows[0].tabIDs == listOf(a, b), "an unpinned tab can't pass a pinned one")
        val p = store.open(url("p"), isPrivate = true); val hidden = store.open(isPrivate = true)
        val q = store.open(url("q"), isPrivate = true)
        store.move(p, to = 1, among = listOf(p, q))
        expect(store.windows[0].privateTabIDs.filter { it != hidden } == listOf(q, p))
        expect(store.windows[0].tabIDs == listOf(a, b), "the regular list is untouched")
    }

    // Panes

    @Test fun splitMovesAShownTabAndRefillsTheFirstPane() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a")); val b = store.open(url("b"))
        store.split(window, showing = b)
        expect(store.windows[0].panes == listOf(a, b))
        expect(store.windows[0].focusedPane == 1)
        store.split(window, showing = a)
        expect(store.windows[0].panes.size == 2, "at most two panes")
    }

    @Test fun splittingAShownPrivateTabRefillsFromPrivateTabs() {
        val store = makeStore()
        val window = store.windows[0].id
        store.open(url("regular"), inBackground = true)
        val p1 = store.open(url("p1"), isPrivate = true)
        val p2 = store.open(url("p2"), isPrivate = true)
        store.split(window, showing = p2)
        expect(store.windows[0].panes == listOf(p1, p2))
    }

    @Test fun selectingATabInTheOtherPaneSwapsPanes() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a")); val b = store.open(url("b"))
        store.split(window, showing = b)
        store.focusPane(0, window = window)
        expect(store.selectedTabID(window) == a)
        store.select(b, pane = 0)
        expect(store.windows[0].panes == listOf(b, a))
        store.select(b)
        expect(store.windows[0].focusedPane == 0)
        store.swapPanes(window)
        expect(store.windows[0].panes == listOf(a, b))
        expect(store.windows[0].focusedPane == 1)
        store.closePane(0, window = window)
        expect(store.windows[0].panes == listOf(b))
        expect(store.tabs[a] != null, "closing a pane keeps its tab")
    }

    @Test fun persistedPanesNeverNamePrivateTabs() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a"))
        val p = store.open(url("p"), isPrivate = true)
        val q = store.open(url("q"), inBackground = true, isPrivate = true)
        store.split(window, showing = q)
        expect(store.windows[0].panes == listOf(p, q))
        val session = store.session
        expect(session.windows[0].panes == listOf(null, null))
        expect(session.windows[0].splits.isEmpty(), "a private split is never written")
        expect(session.tabs.map { it.id } == listOf(a))
    }

    // Archive

    @Test fun archiveMovesOnlyIdleTabsThatAreFreeToGo() {
        val store = makeStore()
        val window = store.windows[0].id
        val idle = store.open(url("idle"), inBackground = true)
        val pinned = store.open(url("pinned"), inBackground = true)
        store.setPinned(true, id = pinned)
        val busy = store.open(url("media"), inBackground = true)
        val privateTab = store.open(url("private"), inBackground = true, isPrivate = true)
        val shown = store.open(url("shown"))
        clock.advance(ArchiveAfter.OneDay.interval!! + 1.seconds)
        val fresh = store.open(url("fresh"), inBackground = true)
        store.isTabInUse = { it == busy }

        expect(store.archiveIdleTabs(after = ArchiveAfter.Never).isEmpty())
        val archived = store.archiveIdleTabs(after = ArchiveAfter.OneDay)
        expect(archived == listOf(idle))
        expect(store.tabs[idle] == null)
        expect(setOfAll(store.windows[0].tabIDs) == setOf(pinned, busy, shown, fresh))
        expect(store.windows[0].privateTabIDs == listOf(privateTab))
        expect(store.selectedTabID(window) == shown)
        val (entries, date) = need(persistence.recorded.filterIsInstance<TabChange.Archive>().firstOrNull())
        expect(entries.map { it.id } == listOf(idle))
        expect(date == clock.now)
    }

    /** An idle empty tab stays open: archived, it would bring nothing back. */
    @Test fun archiveLeavesEmptyTabsOpen() {
        val store = makeStore()
        val empty = store.open(inBackground = true)
        val idle = store.open(url("idle"), inBackground = true)
        store.open(url("shown"))
        clock.advance(ArchiveAfter.OneDay.interval!! + 1.seconds)
        expect(store.archiveIdleTabs(after = ArchiveAfter.OneDay) == listOf(idle))
        expect(store.tabs[empty] != null)
    }

    /**
     * The switcher's "N tabs archived" (D5): each pass adds its tabs to their profile's count,
     * and taking the count clears it, so the notice shows once per pass.
     */
    @Test fun archivePassesCountTabsForTheSwitchersNoticeOnce() {
        val store = makeStore()
        val work = store.addProfile(named = "Work")!!
        val a = store.open(url("a"), inBackground = true)
        val b = store.open(url("b"), inBackground = true)
        val w = store.open(url("w"), inBackground = true, profile = work)
        store.open(url("shown"))
        clock.advance(ArchiveAfter.OneDay.interval!! + 1.seconds)
        val later = store.open(url("later"), inBackground = true)
        expect(setOfAll(store.archiveIdleTabs(after = ArchiveAfter.OneDay)) == setOf(a, b, w))
        expect(store.unannouncedArchived == mapOf(Profile.defaultID to 2, work to 1))
        // A second pass before the switcher opens adds to the count.
        clock.advance(ArchiveAfter.OneDay.interval!! + 1.seconds)
        expect(store.archiveIdleTabs(after = ArchiveAfter.OneDay) == listOf(later))
        expect(store.takeArchiveNotice(Profile.defaultID) == 3)
        expect(store.takeArchiveNotice(Profile.defaultID) == 0, "said once")
        expect(store.unannouncedArchived == mapOf(work to 1), "another profile's count waits for its list")
        // A pass that moves nothing says nothing.
        expect(store.archiveIdleTabs(after = ArchiveAfter.OneDay).isEmpty())
        expect(store.takeArchiveNotice(Profile.defaultID) == 0)
    }

    /**
     * A big pass: many tabs at once, all counted for the
     * switcher's "N tabs archived · Show" notice, which says so once.
     */
    @Test fun aBigFirstPassIsCountedForTheNotice() {
        val store = makeStore()
        for (n in 0 until 40) { store.open(url("old${n}"), inBackground = true) }
        store.open(url("shown"))
        clock.advance(3 * 86_400)
        expect(store.archiveIdleTabs(after = ArchiveAfter.OneDay).size == 40)
        expect(store.takeArchiveNotice(Profile.defaultID) == 40)
        expect(store.takeArchiveNotice(Profile.defaultID) == 0)
    }

    /**
     * The archive keeps 1,000 tabs and drops its oldest past that: a pass with room for only
     * some archives the longest idle first and leaves the rest open for a later pass.
     */
    @Test fun aPassMovesOnlyWhatFitsTheArchiveOldestFirst() {
        val store = makeStore()
        val oldest = store.open(url("oldest"), inBackground = true)
        clock.advance(3600)
        val middle = store.open(url("middle"), inBackground = true)
        clock.advance(3600)
        val newest = store.open(url("newest"), inBackground = true)
        store.open(url("shown"))
        clock.advance(3 * 86_400)
        expect(store.archiveIdleTabs(after = ArchiveAfter.OneDay, room = 0).isEmpty())
        expect(store.archiveIdleTabs(after = ArchiveAfter.OneDay, room = 2) == listOf(oldest, middle))
        expect(store.tabs[newest] != null, "left open for the next pass")
        expect(store.takeArchiveNotice(Profile.defaultID) == 2)
        expect(store.archiveIdleTabs(after = ArchiveAfter.OneDay, room = 5) == listOf(newest))
    }

    /** A tab that plays media does not use a slot: the next idle one moves instead. */
    @Test fun aBusyTabDoesNotUseUpTheRoom() {
        val store = makeStore()
        val busy = store.open(url("busy"), inBackground = true)
        clock.advance(3600)
        val idle = store.open(url("idle"), inBackground = true)
        store.open(url("shown"))
        clock.advance(3 * 86_400)
        store.isTabInUse = { it == busy }
        expect(store.archiveIdleTabs(after = ArchiveAfter.OneDay, room = 1) == listOf(idle))
    }

    @Test fun archiveIntervalsFollowTheSetting() {
        val store = makeStore()
        val tab = store.open(url("a"), inBackground = true)
        clock.advance(13 * 3600)
        expect(store.archiveIdleTabs(after = ArchiveAfter.OneDay).isEmpty())
        expect(store.archiveIdleTabs(after = ArchiveAfter.OneWeek).isEmpty())
        expect(store.archiveIdleTabs(after = ArchiveAfter.TwelveHours) == listOf(tab))
    }

    @Test fun restoringAnArchivedTabOpensAndShowsIt() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a"))
        val entry = TabEntry(url = url("old"), title = "Old", createdAt = clock.now - 9_999.seconds)
        clock.advance(60)
        val restored = store.restoreArchived(entry)
        expect(restored == entry.id)
        expect(store.windows[0].tabIDs == listOf(a, entry.id))
        expect(store.selectedTabID(window) == entry.id)
        expect(store.tabs[entry.id]?.lastActiveAt == clock.now, "restoring counts as opening")
        expect(store.tabs[entry.id]?.title == "Old")
    }

    /**
     * W14d of the bug audit: two windows' archive lists read before either restored the tab.
     * The second restore makes nothing: the tab stays in the first window, whose selection the
     * second never moves, and one unarchive is written.
     */
    @Test fun aTabRestoredTwiceComesBackOnce() {
        val store = makeStore()
        val first = store.windows[0].id
        val a = store.open(url("a"), window = first)
        val second = store.addWindow()
        val b = store.open(url("b"), window = second)
        val entry = TabEntry(url = url("old"), title = "Old", createdAt = clock.now)
        val restored = need(store.restoreArchived(entry, window = first))
        store.select(a)
        val revision = store.archiveRevision

        expect(store.restoreArchived(entry, window = second) == restored)
        expect(store.windows[0].tabIDs == listOf(a, restored))
        expect(store.windows[1].tabIDs == listOf(b))
        expect(store.selectedTabID(window = first) == a, "another window's screen is its own to change")
        expect(store.selectedTabID(window = second) == b)
        expect(persistence.recorded.filter { it == TabChange.Unarchive(listOf(entry.id)) }.size == 1)
        expect(store.archiveRevision == revision)

        // Asked again from its own window, it shows there.
        expect(store.restoreArchived(entry, window = first) == restored)
        expect(store.selectedTabID(window = first) == restored)
    }

    /**
     * A row read before its tab left the archive (deleted, or restored and closed since)
     * brings nothing back; archived again, the tab restores as before.
     */
    @Test fun aTabThatLeftTheArchiveIsNotRestoredFromAStaleRow() {
        val store = makeStore()
        val deleted = TabEntry(url = url("gone"), createdAt = clock.now)
        store.deleteArchived(listOf(deleted.id))
        expect(store.restoreArchived(deleted) == null)
        expect(store.tabs[deleted.id] == null)

        val closed = TabEntry(url = url("closed"), createdAt = clock.now)
        val id = need(store.restoreArchived(closed))
        store.close(id)
        expect(store.restoreArchived(closed) == null)
        expect(store.tabs[closed.id] == null)
        expect(persistence.recorded.filter { it == TabChange.Unarchive(listOf(closed.id)) }.size == 1)
    }

    /**
     * Rows a prune or a clear took (by when they were archived) bring nothing back; rows
     * younger than the cutoff, or archived after the clear, still do.
     */
    @Test fun rowsAPruneOrAClearTookAreNotRestored() {
        val store = makeStore()
        val old = TabEntry(url = url("old"), createdAt = clock.now)
        val oldAt = clock.now
        clock.advance(FixedChoices.archivedTabLifetime + 60.seconds)
        store.pruneArchive()
        expect(store.restoreArchived(old, archivedAt = oldAt) == null)
        expect(store.tabs[old.id] == null)
        val fresh = TabEntry(url = url("fresh"), createdAt = clock.now)
        expect(store.restoreArchived(fresh, archivedAt = clock.now) == fresh.id, "younger than the cutoff")

        val cleared = TabEntry(url = url("cleared"), createdAt = clock.now)
        val clearedAt = clock.now
        clock.advance(1)
        store.clearArchive()
        expect(store.restoreArchived(cleared, archivedAt = clearedAt) == null)
        clock.advance(1)
        val later = TabEntry(url = url("later"), createdAt = clock.now)
        expect(store.restoreArchived(later, archivedAt = clock.now) == later.id, "archived after the clear")
    }

    /**
     * A deleted profile's archive went with it: a stale row of it brings nothing back, in no
     * other profile, and the archive's change reaches every window.
     */
    @Test fun aDeletedProfilesArchivedTabIsNotRestored() {
        val store = makeStore()
        val work = need(store.addProfile(named = "Work"))
        val entry = TabEntry(url = url("w"), profileID = work, createdAt = clock.now)
        val revision = store.archiveRevision
        store.deleteProfile(work)
        expect(store.archiveRevision > revision)
        expect(store.restoreArchived(entry) == null)
        expect(store.tabs[entry.id] == null)
    }

    @Test fun aRestoredTabArchivedAgainRestoresAgain() {
        val store = makeStore()
        val a = store.open(url("a"))
        val entry = TabEntry(url = url("old"), createdAt = clock.now)
        val id = need(store.restoreArchived(entry, inBackground = true))
        clock.advance(13 * 3600)
        expect(store.archiveIdleTabs(after = ArchiveAfter.TwelveHours) == listOf(id))
        expect(store.tabs[id] == null)
        expect(store.selectedTabID(window = store.windows[0].id) == a)
        expect(store.restoreArchived(entry) == id)
        expect(store.tabs[id] != null)
    }

    @Test fun deletingArchivedTabsGoesToPersistence() {
        val store = makeStore()
        val id = newID()
        store.deleteArchived(listOf(id))
        store.clearArchive()
        expect(persistence.recorded == listOf(TabChange.DeleteArchived(listOf(id)), TabChange.DeleteArchived(null)))
    }

    @Test fun pruningAsksForTabsArchivedOver30DaysAgo() {
        val store = makeStore()
        store.pruneArchive()
        expect(persistence.recorded == listOf(TabChange.PruneArchive(archivedBefore = clock.now - 30.days)))
    }

    // Pages, thumbnails, persistence

    @Test fun pageAndThumbnailUpdatesArePersistedOnlyWhenChanged() {
        val store = makeStore()
        val a = store.open(url("a"))
        val before = persistence.recorded.size
        store.updatePage(a, url = url("a"), title = null)
        expect(persistence.recorded.size == before)
        store.updatePage(a, url = url("a2"), title = "A2")
        store.setThumbnail(TabThumbnail(fileName = "${a.iosText}.jpg", revision = 1), id = a)
        expect(persistence.recorded.size == before + 2)
        expect(persistence.lastSession?.tabs?.firstOrNull()?.title == "A2")
        expect(persistence.lastSession?.tabs?.firstOrNull()?.thumbnail?.revision == 1)
    }

    @Test fun privateTabChangesNeverReachPersistence() {
        val store = makeStore()
        val p = store.open(url("p"), inBackground = true, isPrivate = true)
        store.updatePage(p, url = url("secret"), title = "Secret")
        store.move(p, to = 0)
        expect(persistence.recorded.all { it !is TabChange.Session || it.session.tabs.isEmpty() })
        expect(persistence.recorded.isEmpty())
    }

    // Restoring a session

    @Test fun initNormalizesAStoredSession() {
        val window = newID()
        val a = TabEntry(createdAt = clock.now); val b = TabEntry(isPinned = true, createdAt = clock.now)
        val stray = TabEntry(createdAt = clock.now)
        val session = TabSession(
            windows = listOf(WindowSession(id = window, tabIDs = listOf(a.id, b.id, newID()), panes = listOf(a.id, a.id, b.id), focusedPane = 7)),
            tabs = listOf(a, b, stray)
        )
        val store = makeStore(session)
        expect(store.windows.size == 1)
        expect(store.windows[0].tabIDs == listOf(b.id, a.id, stray.id), "pinned first; unknown ids dropped; strays join")
        expect(store.windows[0].panes == listOf(a.id, null), "two panes at most, never one tab twice")
        expect(store.windows[0].focusedPane == 1)
        expect(persistence.recorded.isEmpty(), "loading writes nothing")
    }

    // Windows

    @Test fun closingAWindowIsOneBatchAndReopensIntoAnotherWindow() {
        val store = makeStore()
        val first = store.windows[0].id
        val second = store.addWindow()
        val a = store.open(url("a"), window = second)
        val b = store.open(url("b"), window = second)
        store.open(url("p"), window = second, isPrivate = true)
        store.closeWindow(second)
        expect(store.windows.map { it.id } == listOf(first))
        expect(store.tabs.isEmpty())
        expect(store.reopenLastClosed() == listOf(a, b))
        expect(store.windows[0].tabIDs == listOf(a, b))
        expect(store.windowID(of = a) == first)
    }

    @Test fun reopenPrefersTheWindowsOwnCloseAndUsesItForAGoneWindow() {
        val store = makeStore()
        val first = store.windows[0].id
        val second = store.addWindow()
        val a = store.open(url("a"), window = first)
        val b = store.open(url("b"), window = second)
        store.close(a)
        store.close(b)
        // The first window's own close, though b's is newer.
        expect(store.reopenLastClosed(window = first) == listOf(a))
        expect(store.windowID(of = a) == first)
        val third = store.addWindow()
        val c = store.open(url("c"), window = third)
        store.closeWindow(third)
        // c's window is gone: it comes back in the window that asked.
        expect(store.reopenLastClosed(window = first) == listOf(c), "the first window closed nothing left: the newest batch")
        expect(store.windowID(of = c) == first)
    }

    @Test fun addWindowKeepsAnExistingIDAndMergeMovesEveryTab() {
        val store = makeStore()
        val first = store.windows[0].id
        val second = newID()
        expect(store.addWindow(id = second) == second)
        expect(store.addWindow(id = second) == second)
        expect(store.windows.size == 2)
        val a = store.open(url("a"), window = first)
        val b = store.open(url("b"), window = second)
        val p = store.open(url("p"), window = second, isPrivate = true)
        store.setPinned(true, id = b)
        store.mergeWindow(second, into = first)
        expect(store.windows.map { it.id } == listOf(first))
        expect(store.windows[0].tabIDs == listOf(b, a), "a pinned tab stays first")
        expect(store.windows[0].privateTabIDs == listOf(p))
        expect(store.windowID(of = b) == first)
        expect(store.windows[0].panes == listOf(a), "the target's panes stay")
        store.mergeWindow(first, into = first)
        expect(store.windows.size == 1)
    }

    @Test fun aClosedSplitWindowReopensSplit() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a")); val b = store.open(url("b"))
        store.split(window, showing = b)
        store.closeWindow(window)
        expect(store.windows[0].panes == listOf(null))
        store.reopenLastClosed()
        expect(store.windows[0].panes == listOf(a, b))
        expect(store.windows[0].focusedPane == 1)
    }

    @Test fun restoringFromTheArchiveTellsPersistence() {
        val store = makeStore()
        val entry = TabEntry(createdAt = clock.now)
        store.restoreArchived(entry, inBackground = true)
        expect(persistence.recorded.contains(TabChange.Unarchive(listOf(entry.id))))
    }

    @Test fun theLastWindowIsEmptiedNotRemoved() {
        val store = makeStore()
        val window = store.windows[0].id
        store.open(url("a"))
        store.closeWindow(window)
        expect(store.windows.map { it.id } == listOf(window))
        expect(store.windows[0].tabIDs.isEmpty())
    }

    // Batch close equivalence

    private fun makeSeededPair(
        windows: List<WindowSession>, tabs: List<TabEntry> = listOf(), profiles: List<Profile> = listOf()
    ): Pair<TabStore, TabStore> {
        val session = TabSession(windows = windows, tabs = tabs, profiles = profiles)
        return makeStore(session) to makeStore(session)
    }

    /**
     * Closing a batch through `close(ids)` matches sequential single-tab closes across opener
     * chains, parked splits promoted mid-batch (including right-side focus and unseated splits),
     * two-pane collapse, start-page pane orientations, interleaved profiles, private and empty
     * tabs, duplicate IDs, fallback/empty-half sets, and multiple windows.
     */
    @Test fun batchCloseMatchesSequentialCloseAcrossComplexTopologies() {
        // 1. Opener chain inside the batch: C -> B -> E; closing [C, B] lands on E, not D.
        run {
            val w = newID()
            val (batchStore, seqStore) = makeSeededPair(windows = listOf(
                WindowSession(id = w, tabIDs = listOf(), panes = listOf(null), focusedPane = 0),
            ))
            val ids = (0 until 5).map { newID() }
            for (store in listOf(batchStore, seqStore)) {
                store.open(url("a"), window = w, inBackground = true, id = ids[0])
                store.open(url("e"), window = w, inBackground = true, id = ids[4])
                store.open(url("b"), window = w, opener = ids[4], inBackground = true, id = ids[1])
                store.open(url("c"), window = w, opener = ids[1], inBackground = false, id = ids[2])
                store.open(url("d"), window = w, inBackground = true, id = ids[3])
            }
            batchStore.close(listOf(ids[2], ids[1], ids[2]))
            seqStore.close(ids[2])
            seqStore.close(ids[1])
            expect(batchStore.windows == seqStore.windows)
            expect(batchStore.selectedTabID(window = w) == ids[4])
            expect(batchStore.tabs == seqStore.tabs)
            expect(batchStore.recentlyClosed.lastOrNull()?.tabs?.size == 2)
        }

        // 2. Active split closed whole + parked split promoted mid-batch with surviving right-side focus.
        run {
            val w = newID()
            val ids = (0 until 7).map { newID() }
            val split1ID = newID()
            val split2ID = newID()
            val entries = ids.mapIndexed { idx, id ->
                TabEntry(id = id, url = url("t${idx}"), title = "T${idx}", createdAt = clock.now)
            }
            // [t0, t1 (split1 active), t2, t3, t4 (split2 parked), t5, t6]
            val (batchStore, seqStore) = makeSeededPair(
                windows = listOf(
                    WindowSession(
                        id = w,
                        tabIDs = ids,
                        panes = listOf(ids[0], ids[1]),
                        focusedPane = 1,
                        splits = listOf(
                            TabSplit(id = split1ID, tabs = listOf(ids[0], ids[1]), focused = 1),
                            TabSplit(id = split2ID, tabs = listOf(ids[3], ids[4]), focused = 0),
                        )
                    ),
                ),
                tabs = entries
            )
            // Close active split (t0, t1), then t2, then t5, landing on split2 (t3, t4) via t3;
            // also check a second store where landing hits right half t4 directly via opener.
            batchStore.close(listOf(ids[0], ids[1], ids[2], ids[5]))
            for (id in listOf(ids[0], ids[1], ids[2], ids[5])) { seqStore.close(id) }
            expect(batchStore.windows == seqStore.windows)
            expect(batchStore.tabs == seqStore.tabs)
            expect(batchStore.windows[0].panes == listOf(ids[3], ids[4]))
            expect(batchStore.windows[0].splits.firstOrNull()?.id == split2ID)
            expect(batchStore.windows[0].splits.firstOrNull()?.focused == 0)

            val closed = need(batchStore.recentlyClosed.lastOrNull()?.tabs)
            expect(closed.map { it.entry.id } == listOf(ids[0], ids[1], ids[2], ids[5]))
            expect(closed[0].previousTabID == null)
            expect(closed[1].previousTabID == ids[0])
            expect(closed[2].previousTabID == ids[1])
            expect(closed[3].previousTabID == ids[4])
            expect(closed[0].splitID == split1ID && closed[1].splitID == split1ID)
            expect(closed[0].splitSide == 0 && closed[1].splitSide == 1)
            expect(closed[0].splitFocused == false && closed[1].splitFocused == true)
            expect(closed[0].pane == 0 && closed[1].pane == 1)
            expect(closed[0].wasFocused == false && closed[1].wasFocused == true)
            expect(closed[2].splitID == null && closed[3].splitID == null)

            // Reopening the batch brings back split1 intact.
            batchStore.reopenLastClosed()
            expect(batchStore.windows[0].splits.any { it.tabs == listOf(ids[0], ids[1]) })
        }

        // 3. Surviving promoted split landed on its right half keeps split ID and focused == 1.
        run {
            val w = newID()
            val ids = (0 until 4).map { newID() }
            val splitID = newID()
            val entries = listOf(
                TabEntry(id = ids[0], url = url("l"), createdAt = clock.now),
                TabEntry(id = ids[1], url = url("r"), createdAt = clock.now),
                TabEntry(id = ids[2], url = url("child"), openerID = ids[1], createdAt = clock.now),
                TabEntry(id = ids[3], url = url("other"), createdAt = clock.now),
            )
            val (batchStore, seqStore) = makeSeededPair(
                windows = listOf(
                    WindowSession(
                        id = w, tabIDs = ids, panes = listOf(ids[2]), focusedPane = 0,
                        splits = listOf(TabSplit(id = splitID, tabs = listOf(ids[0], ids[1]), focused = 0))
                    ),
                ),
                tabs = entries
            )
            batchStore.close(listOf(ids[2], ids[3]))
            seqStore.close(ids[2])
            seqStore.close(ids[3])
            expect(batchStore.windows == seqStore.windows)
            expect(batchStore.windows[0].panes == listOf(ids[0], ids[1]))
            expect(batchStore.windows[0].focusedPane == 1)
            expect(batchStore.windows[0].splits.firstOrNull()?.id == splitID)
            expect(batchStore.windows[0].splits.firstOrNull()?.focused == 1)
        }

        // 4. Unseated parked split [A, C, B] (from background child open): close a prior tab first
        // so `flushBatchWindow` performs a real mid-batch flush before promoting (A, B) -> [A, B, C, D],
        // and interleave a second window to verify fallback stays isolated per window.
        run {
            val w1 = newID(); val w2 = newID()
            val ids = (0 until 6).map { newID() } // x, a, c, b, d, e
            val w2IDs = (0 until 3).map { newID() }
            val splitID = newID()
            val entries = ids.mapIndexed { idx, id ->
                TabEntry(id = id, url = url("u${idx}"), createdAt = clock.now)
            } + w2IDs.mapIndexed { idx, id ->
                TabEntry(id = id, url = url("other${idx}"), createdAt = clock.now)
            }
            val (batchStore, seqStore) = makeSeededPair(
                windows = listOf(
                    WindowSession(
                        id = w1, tabIDs = ids, panes = listOf(ids[0]), focusedPane = 0,
                        splits = listOf(TabSplit(id = splitID, tabs = listOf(ids[1], ids[3]), focused = 0))
                    ),
                    WindowSession(id = w2, tabIDs = w2IDs, panes = listOf(w2IDs[0]), focusedPane = 0),
                ),
                tabs = entries
            )
            // Closing e first puts e in `state.closed`; then closing x promotes unseated (a, b)
            // (flushing e first and reseating to [a, b, c, d]); closing a collapses to [b]; closing b
            // must pick c (NOT d!), while w2 stays on the batch path and lands on w2IDs[2].
            val order = listOf(ids[5], w2IDs[0], ids[0], w2IDs[1], ids[1], ids[3])
            batchStore.close(order)
            for (id in order) { seqStore.close(id) }
            expect(batchStore.windows == seqStore.windows)
            expect(batchStore.selectedTabID(window = w1) == ids[2])
            expect(batchStore.selectedTabID(window = w2) == w2IDs[2])
            expect(batchStore.tabs == seqStore.tabs)
        }

        // 5. Interleaved profiles, active private tab with regular opener, cross-window opener,
        // fallbackTabIDs removal, and multiple windows.
        run {
            val first = newID()
            val second = newID()
            val work = newID()
            val (batchStore, seqStore) = makeSeededPair(
                windows = listOf(
                    WindowSession(id = first, tabIDs = listOf(), panes = listOf(null), focusedPane = 0),
                    WindowSession(id = second, tabIDs = listOf(), panes = listOf(null), focusedPane = 0),
                ),
                profiles = listOf(Profile.personal, Profile(id = work, name = "Work"))
            )
            val pIDs = (0 until 4).map { newID() }
            val wIDs = (0 until 3).map { newID() }
            val privIDs = (0 until 3).map { newID() }
            val w2IDs = (0 until 3).map { newID() }
            val emptyID = newID()
            for (store in listOf(batchStore, seqStore)) {
                store.open(url("p0"), window = first, id = pIDs[0])
                store.open(url("w0"), window = first, inBackground = true, profile = work, id = wIDs[0])
                store.open(url("p1"), window = first, inBackground = true, id = pIDs[1])
                store.open(url("w1"), window = first, inBackground = true, profile = work, id = wIDs[1])
                store.open(url("p2"), window = first, inBackground = true, id = pIDs[2])
                store.open(url("w2"), window = first, inBackground = true, profile = work, id = wIDs[2])
                store.open(url("p3"), window = first, inBackground = true, id = pIDs[3])
                store.open(null, window = first, inBackground = true, id = emptyID)
                store.open(url("priv0"), window = first, inBackground = true, isPrivate = true, id = privIDs[0])
                store.open(url("priv1"), window = first, opener = pIDs[3], inBackground = true, isPrivate = true, id = privIDs[1])
                store.open(url("priv2"), window = first, inBackground = true, isPrivate = true, id = privIDs[2])
                store.open(url("win2a"), window = second, id = w2IDs[0])
                store.open(url("win2b"), window = second, opener = pIDs[3], inBackground = true, id = w2IDs[1])
                store.open(url("win2c"), window = second, inBackground = true, id = w2IDs[2])
                store.select(pIDs[0])
                // Mark fallback after `select` so it stays set right up to `close`.
                store.markFallback(emptyID)
            }
            expect(batchStore.fallbackTabIDs.contains(emptyID))
            val toClose = listOf(pIDs[0], w2IDs[0], privIDs[1], wIDs[1], emptyID, pIDs[1], w2IDs[1], pIDs[0])
            batchStore.close(toClose)
            for (id in listOf(pIDs[0], w2IDs[0], privIDs[1], wIDs[1], emptyID, pIDs[1], w2IDs[1])) {
                seqStore.close(id)
            }
            expect(batchStore.windows == seqStore.windows)
            expect(batchStore.tabs == seqStore.tabs)
            expect(batchStore.fallbackTabIDs == seqStore.fallbackTabIDs)
            expect(!batchStore.fallbackTabIDs.contains(emptyID))
            expect(batchStore.selectedTabID(window = first) == pIDs[2])
            expect(batchStore.selectedTabID(window = second) == w2IDs[2])
            // Regular non-empty closed tabs appear in (window, index) order.
            val recorded = batchStore.recentlyClosed.lastOrNull()?.tabs?.map { it.entry.id } ?: listOf()
            expect(recorded == listOf(pIDs[0], pIDs[1], wIDs[1], w2IDs[0], w2IDs[1]))

            // Also exercise closing an active private tab whose opener is a regular tab.
            val pw = newID()
            val reg = newID(); val pr0 = newID(); val pr1 = newID(); val pr2 = newID()
            val (pBatch, pSeq) = makeSeededPair(windows = listOf(
                WindowSession(id = pw, tabIDs = listOf(), panes = listOf(null), focusedPane = 0),
            ))
            for (store in listOf(pBatch, pSeq)) {
                store.open(url("reg"), window = pw, id = reg)
                store.open(url("pr0"), window = pw, inBackground = true, isPrivate = true, id = pr0)
                store.open(url("pr1"), window = pw, opener = reg, inBackground = false, isPrivate = true, id = pr1)
                store.open(url("pr2"), window = pw, inBackground = true, isPrivate = true, id = pr2)
            }
            pBatch.close(listOf(pr1, pr0))
            pSeq.close(pr1)
            pSeq.close(pr0)
            expect(pBatch.windows == pSeq.windows)
            expect(pBatch.selectedTabID(window = pw) == pr2)
        }

        // 6. Both empty-half split orientations [empty, X] and [X, empty] clear `emptyHalfTabIDs`
        // and collapse to `[null]` when every tab in the window closes.
        for (emptyFirst in listOf(true, false)) {
            val w = newID()
            val empty = newID(); val x = newID(); val y = newID()
            val splitID = newID()
            val panes = if (emptyFirst) listOf(empty, x) else listOf(x, empty)
            val splitTabs = if (emptyFirst) listOf(empty, x) else listOf(x, empty)
            val entries = listOf(
                TabEntry(id = empty, url = null, createdAt = clock.now),
                TabEntry(id = x, url = url("x"), createdAt = clock.now),
                TabEntry(id = y, url = url("y"), createdAt = clock.now),
            )
            val (batchStore, seqStore) = makeSeededPair(
                windows = listOf(
                    WindowSession(
                        id = w, tabIDs = splitTabs + listOf(y), panes = panes, focusedPane = 0,
                        splits = listOf(TabSplit(id = splitID, tabs = splitTabs, focused = 0))
                    ),
                ),
                tabs = entries
            )
            expect(batchStore.emptyHalfTabIDs.contains(empty))
            batchStore.close(listOf(x, empty, y))
            seqStore.close(x)
            seqStore.close(empty)
            seqStore.close(y)
            expect(batchStore.windows == seqStore.windows)
            expect(batchStore.emptyHalfTabIDs == seqStore.emptyHalfTabIDs)
            expect(batchStore.emptyHalfTabIDs.isEmpty())
            expect(batchStore.windows[0].panes == listOf(null))
            expect(batchStore.windows[0].focusedPane == 0)
        }

        // 7. Malformed duplicate IDs (within one window and across two windows) fall back cleanly
        // to sequential replacement semantics.
        run {
            val a = newID(); val b = newID(); val c = newID(); val d = newID()
            val entries = listOf(
                TabEntry(id = a, url = url("a"), createdAt = clock.now),
                TabEntry(id = b, url = url("b"), createdAt = clock.now),
                TabEntry(id = a, url = url("a"), createdAt = clock.now),
                TabEntry(id = c, url = url("c"), createdAt = clock.now),
                TabEntry(id = d, url = url("d"), createdAt = clock.now),
            )
            val (batchStore, seqStore) = makeSeededPair(windows = listOf(), tabs = entries)
            val batchWin = batchStore.windows[0].id
            val seqWin = seqStore.windows[0].id
            batchStore.select(b)
            seqStore.select(b)
            batchStore.close(listOf(b, d))
            seqStore.close(b)
            seqStore.close(d)
            expect(batchStore.selectedTabID(window = batchWin) == seqStore.selectedTabID(window = seqWin))
            expect(batchStore.windows[0].tabIDs == seqStore.windows[0].tabIDs)

            // The iPhone's test goes on with an id opened again in a second window. Here `open` refuses it (`TabStoreBorderTests`).
        }
    }
}
