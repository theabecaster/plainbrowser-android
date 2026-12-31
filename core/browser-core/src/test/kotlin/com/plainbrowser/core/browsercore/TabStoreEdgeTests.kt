package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.milliseconds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Edges of the iPhone's `TabStore` that its own suites leave open, read from its code (commit 3c617c6c9). */
class TabStoreEdgeTests : TabStoreTesting() {
    private val saved get() = need(persistence.lastSession)

    @Test fun nothingPrivateIsEverSaved() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a"))
        val b = store.open(url("b"))
        expect(store.pair(a, b, focused = 1, window = window, show = false))
        val p = store.open(url("p"), isPrivate = true)
        val q = store.open(url("q"), inBackground = true, isPrivate = true)
        val r = store.open(url("r"), inBackground = true, isPrivate = true)
        store.split(window, showing = q)
        assertEquals(listOf(p, q), store.windows[0].panes)
        assertEquals(2, store.windows[0].splits.size)
        store.focusPane(1, window)
        store.updatePage(q, url("secret"), "Secret")
        store.setPinned(true, r)

        val on = saved.windows.single()
        assertEquals(listOf<TabID?>(null, null), on.panes, "a private pane is saved as an empty one")
        assertEquals(1, on.focusedPane)
        assertEquals(listOf(a, b), on.tabIDs)
        assertEquals(listOf(listOf(a, b)), on.splits.map { it.tabs }, "only the split of ordinary tabs")
        store.close(q)
        store.close(p)
        store.closeAllTabs(window, isPrivate = true)

        val secret = setOf(p, q, r)
        for (session in persistence.recorded.filterIsInstance<TabChange.Session>().map { it.session }) {
            expect(session.tabs.none { it.isPrivate || it.id in secret })
            expect(session.windows.none { w -> (w.tabIDs + w.panes + w.splits.flatMap { it.tabs }).any { it in secret } })
            expect(session.recentlyClosed.none { batch -> batch.tabs.any { it.entry.id in secret || it.previousTabID in secret } })
        }
        val again = makeStore(saved)
        assertEquals(setOf(a, b), again.tabs.keys)
    }

    @Test fun aTabIsDueAtItsIntervalAndNotBefore() {
        val store = makeStore()
        val a = store.open(url("a"))
        store.open(url("b"))
        clock.advance(need(ArchiveAfter.OneDay.interval) - 1.milliseconds)
        assertEquals(emptyList<TabID>(), store.archiveIdleTabs(ArchiveAfter.OneDay))
        assertEquals(0, store.archiveRevision)
        clock.advance(1.milliseconds)
        assertEquals(emptyList<TabID>(), store.archiveIdleTabs(ArchiveAfter.Never))
        assertEquals(emptyList<TabID>(), store.archiveIdleTabs(ArchiveAfter.OneWeek))
        assertEquals(emptyList<TabID>(), store.archiveIdleTabs(ArchiveAfter.OneDay, room = 0))
        assertEquals(listOf(a), store.archiveIdleTabs(ArchiveAfter.OneDay))
        assertEquals(1, store.archiveRevision)
    }

    @Test fun theRoomGoesToTheLongestIdleAndABusyTabTakesNone() {
        val store = makeStore()
        val tabs = listOf("a", "b", "c", "d", "e").map { name -> store.open(url(name)).also { clock.advance(60) } }
        clock.advance(need(ArchiveAfter.OneDay.interval))
        val pinned = tabs[1]
        store.setPinned(true, pinned)
        store.isTabInUse = { it == tabs[0] }
        assertEquals(listOf(tabs[2]), store.archiveIdleTabs(ArchiveAfter.OneDay, room = 1), "a is busy, b is pinned: c has the place")
        assertEquals(listOf(tabs[3]), store.archiveIdleTabs(ArchiveAfter.OneDay), "e is on screen")
        store.isTabInUse = { false }
        assertEquals(listOf(tabs[0]), store.archiveIdleTabs(ArchiveAfter.OneDay))
        assertEquals(setOf(pinned, tabs[4]), store.tabs.keys)
        assertEquals(3, store.takeArchiveNotice(Profile.defaultID))
        assertEquals(0, store.takeArchiveNotice(Profile.defaultID))
    }

    @Test fun aPruneTakesRowsBeforeItsCutoffOnly() {
        val store = makeStore()
        store.pruneArchive()
        val cutoff = clock.now - FixedChoices.archivedTabLifetime
        assertEquals(TabChange.PruneArchive(cutoff), persistence.recorded.last())
        fun row() = TabEntry(url = url("old"), createdAt = cutoff)
        assertEquals(null, store.restoreArchived(row(), archivedAt = cutoff - 1.milliseconds))
        val kept = row()
        assertEquals(kept.id, store.restoreArchived(kept, archivedAt = cutoff))
        assertEquals(TabChange.Unarchive(listOf(kept.id)), persistence.recorded[persistence.recorded.size - 2])
        val undated = row()
        assertEquals(undated.id, store.restoreArchived(undated), "a row with no date is not judged by it")
    }

    @Test fun aClearTakesRowsUpToItsMoment() {
        val store = makeStore()
        store.clearArchive()
        assertEquals(TabChange.DeleteArchived(null), persistence.recorded.last())
        fun row() = TabEntry(url = url("old"), createdAt = clock.now)
        assertEquals(null, store.restoreArchived(row(), archivedAt = clock.now))
        val later = row()
        assertEquals(later.id, store.restoreArchived(later, archivedAt = clock.now + 1.milliseconds))
    }

    @Test fun aRowLeavesTheArchiveOnceUntilItIsArchivedAgain() {
        val store = makeStore()
        val first = store.windows[0].id
        store.open(url("a"))
        val second = store.addWindow()
        val row = TabEntry(url = url("old"), openerID = newID(), isPinned = true, createdAt = clock.now)
        assertEquals(row.id, store.restoreArchived(row, window = second, inBackground = true))
        val back = store.tabs.getValue(row.id)
        expect(back.openerID == null && !back.isPinned)
        val before = store.windows
        assertEquals(row.id, store.restoreArchived(row, window = first))
        assertEquals(before, store.windows, "open in the other window: it stays there, untouched")
        assertEquals(row.id, store.restoreArchived(row))
        assertEquals(row.id, store.selectedTabID(second), "any window will do: it shows where it is")
        store.close(row.id)
        assertEquals(null, store.restoreArchived(row), "restored and closed since")

        val other = store.open(url("other"), window = first)
        store.open(url("front"), window = first)
        clock.advance(need(ArchiveAfter.OneDay.interval))
        expect(other in store.archiveIdleTabs(ArchiveAfter.OneDay))
        val entry = TabEntry(id = other, url = url("other"), createdAt = clock.now)
        assertEquals(other, store.restoreArchived(entry, inBackground = true))
        store.setPinned(false, other)
        clock.advance(need(ArchiveAfter.OneDay.interval))
        expect(other in store.archiveIdleTabs(ArchiveAfter.OneDay))
        assertEquals(other, store.restoreArchived(entry), "archived again, it can come back again")
        store.deleteArchived(listOf(row.id))
        assertEquals(null, store.restoreArchived(row))
        assertEquals(null, store.restoreArchived(TabEntry(url = url("x"), profileID = newID(), createdAt = clock.now)), "its profile is gone")
    }

    @Test fun anEmptyTabWithContentTheStoreHasNotHeardOfIsNotEmpty() {
        val store = makeStore()
        val window = store.windows[0].id
        val held = store.openFallback(window, isPrivate = false)
        store.holdsContent = { it == held }
        val page = store.open(url("a"))
        assertEquals(listOf(held, page), store.windows[0].tabIDs, "a page over it leaves it in the list")
        expect(!store.isFallback(held), "as an ordinary empty tab")
        clock.advance(need(ArchiveAfter.OneDay.interval))
        assertEquals(emptyList<TabID>(), store.closeIdleEmptyTabs(ArchiveAfter.OneDay))
        store.holdsContent = { false }
        store.isLoadWaiting = { it == held }
        assertEquals(emptyList<TabID>(), store.closeIdleEmptyTabs(ArchiveAfter.OneDay))
        store.isLoadWaiting = { false }
        assertEquals(listOf(held), store.closeIdleEmptyTabs(ArchiveAfter.OneDay))

        val empty = store.openFallback(window, isPrivate = false)
        val next = store.open(url("b"))
        assertEquals(listOf(page, next), store.windows[0].tabIDs, "with nothing in it, it goes with no trace")
        expect(empty !in store.tabs && store.recentlyClosed.isEmpty())
    }
}
