package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.WindowTable.Changes
import com.plainbrowser.core.browsercore.WindowTable.Stored
import com.plainbrowser.core.browsercore.WindowTable.Take
import com.plainbrowser.core.browsercore.WindowTable.Task
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What the store and the table do for the windows that storage keeps, and New Tab beside the empty tab that Plain made. */
class StoredWindowRulesTests : TabStoreTesting() {
    // MARK: Tasks

    @Test fun theTableKnowsTheLastTaskOfEveryWindow() {
        val table = WindowTable()
        val (a, b, c) = List(3) { newID() }
        table.readDone(listOf(Stored(a, 1), Stored(b, 2), Stored(c)))
        assertEquals(mapOf(a to 1, b to 2), table.tasks)
        table.claim(saved = a, isNewWindow = false, task = 5, fresh = newID())
        assertEquals(mapOf(a to 5, b to 2), table.tasks)
        // A task has one window: the one it claimed last.
        table.claim(saved = c, isNewWindow = false, task = 2, fresh = newID())
        assertEquals(mapOf(a to 5, c to 2), table.tasks)
        table.claim(saved = b, isNewWindow = false, task = 5, fresh = newID())
        assertEquals(mapOf(b to 5, c to 2), table.tasks)
    }

    /** The record names the window for the task's own Activity. One that came after it, in the same task, has no claim to it. */
    @Test fun aRecordCountsForTheWindowItsTaskClaimedLast() {
        val table = WindowTable()
        val (free, stored, first, second) = List(4) { newID() }
        table.claim(saved = null, isNewWindow = false, task = 1, fresh = first)
        table.claim(saved = second, isNewWindow = false, task = 1, fresh = newID())
        table.claim(saved = null, isNewWindow = false, task = 3, fresh = newID())
        table.readDone(listOf(Stored(newID(), 3), Stored(free), Stored(stored, 1)))
        assertEquals(Take(first, free), table.look(listOf(Task(1), Task(3)), 0.seconds).takes.first(), "as if there were no id")
    }

    @Test fun tasksAndMarksAreStoredWithTheWindows() {
        val store = makeStore()
        val a = store.windows[0].id
        val b = store.addWindow()
        store.noteTasks(mapOf(a to 1, newID() to 7), setOf(b))
        assertEquals(listOf(1 to false, null to true), persistence.lastSession?.windows?.map { it.task to it.isWithoutTask })
        val writes = persistence.recorded.size
        store.noteTasks(mapOf(a to 1), setOf(b))
        assertEquals(writes, persistence.recorded.size, "nothing new is not written")
        assertEquals(persistence.lastSession, makeStore(need(persistence.lastSession)).session)
        store.closeWindow(b)
        store.closeWindow(a)
        assertEquals(1, store.windows.single().task, "the last window is emptied, and its task is still there")
    }

    // MARK: Windows

    @Test fun aRenamedWindowKeepsItsPlaceItsTabsAndItsClosedOnes() {
        val store = makeStore()
        val other = store.windows[0].id
        val (a, last) = List(2) { store.addWindow() }
        val to = newID()
        val tab = store.open(url("a"), window = a)
        val private = store.open(url("p"), window = a, isPrivate = true)
        val closed = store.open(url("closed"), window = a)
        store.close(closed)
        val before = need(store.window(a))
        store.renameWindow(a, to)
        assertEquals(listOf(store.window(other), before.copy(id = to), store.window(last)), store.windows)
        assertEquals(listOf(to, to), listOf(tab, private).map(store::windowID))
        assertEquals(listOf(other, to, last), persistence.lastSession?.windows?.map { it.id })
        store.reopenLastClosed()
        assertEquals(to, store.windowID(closed), "not the first window, where a tab of a lost one goes")
        store.renameWindow(to, other)
        assertEquals(listOf(other, to, last), store.windows.map { it.id }, "never two under one id")
    }

    /** Both kinds in one step. */
    @Test fun aWindowsPrivateTabsJoinWithTheOthers() {
        val store = makeStore()
        val into = store.windows[0].id
        val of = store.addWindow()
        val there = store.open(url("there"), window = into, isPrivate = true)
        val regular = store.open(url("r"), window = of)
        val (left, right) = List(2) { store.open(url("$it"), window = of, isPrivate = true) }
        store.pair(left, right, focused = 0, window = of, show = true)
        val split = need(store.window(of)?.split(left)).id
        store.mergeWindow(of, into)
        assertEquals(listOf(regular), store.window(into)?.tabIDs)
        assertEquals(listOf(there, left, right), store.window(into)?.privateTabIDs)
        assertEquals(split, store.window(into)?.split(right)?.id)
        assertEquals(listOf(into, into), listOf(left, right).map(store::windowID))
        assertEquals(null, store.window(of))
    }

    @Test fun privateTabsOfAClosedWindowAreGoneAndLeaveNoTrace() {
        val store = makeStore()
        val of = store.addWindow()
        val regular = store.open(url("r"), window = of)
        val private = store.open(url("p"), window = of, isPrivate = true)
        store.setPinned(true, private)
        store.closeWindow(of)
        assertEquals(emptySet<TabID>(), store.tabs.keys)
        assertEquals(listOf(listOf(regular)), store.recentlyClosed.map { batch -> batch.tabs.map { it.entry.id } })
    }

    /** One window took what another had taken before it: a window that closed before the read, and the next one. */
    @Test fun takesAreFollowedInTheirOrder() {
        val (stored, first, second) = List(3) { newID() }
        val tab = TabEntry(url = url("a"), createdAt = clock.now)
        val saved = TabSession(listOf(WindowSession(stored, listOf(tab.id), listOf(tab.id), 0)), listOf(tab), profiles = listOf(Profile.personal))
        val early = makeStore()
        early.addWindow(first)
        early.addWindow(second)
        val late = early.open(url("b"), window = first)
        val joined = early.joining(saved, listOf(Take(first, stored), Take(second, first)), make = ::makeStore)
        assertEquals(listOf(tab.id, late), joined.window(second)?.tabIDs)
        assertEquals(null, joined.window(first))
        assertEquals(setOf(late), joined.madeTabIDs, "the stored one is from before")
        assertEquals(Changes(), WindowTable().look(emptyList(), 0.seconds))
    }

    /** A link came twice, its tab stored in between: one tab, with the page it shows now and what the stored one was. */
    @Test fun aTabOfBothSessionsIsOne() {
        val window = newID()
        val (tab, other) = List(2) { TabEntry(url = url("$it"), title = "stored", isPinned = it == 0, createdAt = clock.now) }
        val saved = TabSession(listOf(WindowSession(window, listOf(tab.id, other.id), listOf(other.id), 0)), listOf(tab, other), profiles = listOf(Profile.personal))
        fun early(isPrivate: Boolean = false) = makeStore().also {
            it.addWindow(window)
            it.open(url("now"), window = window, isPrivate = isPrivate, id = tab.id)
        }
        val joined = early().joining(saved, emptyList(), make = ::makeStore)
        assertEquals(listOf(tab.id, other.id), joined.window(window)?.tabIDs)
        assertEquals(tab.copy(url = url("now")), joined.tabs[tab.id])
        assertEquals(tab.id, joined.selectedTabID(window), "it stays on the screen")
        assertEquals(emptySet<TabID>(), joined.madeTabIDs, "both are from before")
        // Closed before the session was read.
        val closed = early().also { it.close(tab.id) }.joining(saved, emptyList(), make = ::makeStore)
        assertEquals(listOf(other.id), closed.window(window)?.tabIDs)
        // A private one now: what it shows does not get into the ordinary one, which goes.
        val private = early(isPrivate = true).joining(saved, emptyList(), make = ::makeStore)
        assertEquals(listOf(other.id) to listOf(tab.id), private.window(window)?.let { it.tabIDs to it.privateTabIDs })
        assertEquals(listOf(other), private.session.tabs)
    }

    /** The link came into another window than the one that has its tab, whichever comes first. All ends as with the session in, where the tab is
     * selected in its own window (`WindowRegistry.perform`), and the other one shows what it showed. */
    @Test fun aLinkInAnotherWindowEndsAsWithTheSessionIn() {
        val (free, home, late) = List(3) { newID() }
        val (tab, beside, other) = List(3) { TabEntry(url = url("$it"), createdAt = clock.now) }
        val windows = listOf(
            WindowSession(free, listOf(other.id), listOf(other.id), 0), WindowSession(home, listOf(tab.id, beside.id), listOf(beside.id), 0),
        )
        for (stored in listOf(windows, windows.reversed())) for (takes in listOf(listOf(Take(late, free)), emptyList())) for (opens in listOf("nothing", "before", "after", "at home before", "at home after")) {
            val saved = TabSession(stored, listOf(tab, beside, other), profiles = listOf(Profile.personal))
            val own = newID()
            fun TabStore.act(isIn: Boolean) {
                fun open(window: WindowID) { clock.advance(1.seconds); open(url("own"), window = window, id = own) }
                if (opens == "before") open(late)
                if (opens == "at home before") open(home)
                clock.advance(1.seconds)
                if (isIn) select(tab.id) else open(tab.url, window = late, id = tab.id)
                if (opens == "after") open(late)
                if (opens == "at home after") open(home)
            }
            val early = makeStore().also { it.addWindow(late); if ("home" in opens) it.addWindow(home) }
            early.act(isIn = false)
            val joined = early.joining(saved, takes, make = ::makeStore)
            val loaded = makeStore().also { it.addWindow(late) }.joining(saved, takes, make = ::makeStore).also { it.act(isIn = true) }
            fun TabStore.seen() = this.windows.filter { it.tabIDs.isNotEmpty() || it.id == late }.associate { it.id to listOf(it.tabIDs, it.panes, it.selectedTabID, it.splits) }
            assertEquals(loaded.seen(), joined.seen(), "$opens, $takes, ${stored[0].id == free}")
            for (window in joined.windows) assertTrue(window.tabIDs.containsAll(window.panes.filterNotNull()))
            assertEquals(joined.windows.flatMap { it.tabIDs }.toSet().size, joined.windows.sumOf { it.tabIDs.size })
        }
    }

    // MARK: One step

    /** What the archive gets or loses goes to persistence together with the session, so no tab is ever in neither, and with the tabs that ended. */
    @Test fun anArchivesChangeAndItsSessionAreOneStep() {
        val store = makeStore()
        val work = need(store.addProfile("Work"))
        val (old, shown) = List(2) { store.open(url("t$it")) }
        clock.advance(2.days)
        val theirs = store.open(url("work"), profile = work, inBackground = true)
        val private = store.open(url("private"), isPrivate = true, inBackground = true)
        assertEquals(shown, store.selectedTabID(store.windows[0].id))
        persistence.steps.clear()
        fun last(): Pair<List<TabChange>, Set<TabID>> = need(persistence.steps.lastOrNull()).also { (changes, _) ->
            assertEquals(1, persistence.steps.size)
            assertEquals(TabChange.Session(store.session), changes.last())
            persistence.steps.clear()
        }
        val entry = need(store.tabs[old])
        assertEquals(listOf(old), store.archiveIdleTabs(ArchiveAfter.OneDay))
        assertEquals(TabChange.Archive(listOf(entry), clock.now) to setOf(old), last().let { it.first.first() to it.second })
        assertEquals(old, store.restoreArchived(entry))
        assertEquals(TabChange.Unarchive(listOf(old)) to emptySet<TabID>(), last().let { it.first.first() to it.second })
        store.deleteProfile(work)
        assertEquals(TabChange.DeleteProfile(work) to setOf(theirs), last().let { it.first.first() to it.second })
        store.close(private)
        expect(persistence.steps.all { it.second.isEmpty() }, "of a private tab nobody hears")
        persistence.steps.clear()
        store.close(old)
        assertEquals(setOf(old), last().second)
        store.open(url("next"))
        expect(persistence.steps.all { it.second.isEmpty() }, "an end is told once")
    }

    // MARK: Archive search

    @Test fun anArchiveSearchIsAlwaysAPhraseOfWords() {
        assertEquals("\"tom\"* \"so\"*", ArchiveSearch.pattern("  tom\n so "))
        assertEquals("\"recipes.ex\"*", ArchiveSearch.pattern("recipes.ex"))
        assertEquals("\"caf\"\"\"* \"OR\"*", ArchiveSearch.pattern("caf\" OR"))
        assertEquals("\"ab\"*", ArchiveSearch.pattern("a\u0000b"))
        assertEquals(null, ArchiveSearch.pattern("- \" *"))
        assertEquals(null, ArchiveSearch.pattern(""))
    }

    // MARK: New Tab

    /** New Tab over the empty tab that Plain made, in its own list: the new one takes its place. */
    @Test fun aNewTabTakesThePlaceOfAFallbackOfItsMode() {
        for (isPrivate in listOf(false, true)) {
            val store = makeStore()
            val window = store.windows[0].id
            val fallback = store.openFallback(window, isPrivate)
            val new = store.open(window = window, isPrivate = isPrivate)
            assertEquals(listOf(new), store.tabs(window, isPrivate).map { it.id })
            expect(fallback !in store.tabs && !store.isFallback(new) && store.recentlyClosed.isEmpty())
            assertEquals(1, store.userTabCount(window, isPrivate))
        }
    }

    @Test fun aNewTabOfTheOtherModeLeavesTheFallback() {
        for (isPrivate in listOf(false, true)) {
            val store = makeStore()
            val window = store.windows[0].id
            val fallback = store.openFallback(window, isPrivate)
            val new = store.open(window = window, isPrivate = !isPrivate)
            assertEquals(fallback, store.loneFallback(window, isPrivate))
            assertEquals(new, store.selectedTabID(window))
        }
    }

    @Test fun aNewTabFromThePersonsEmptyTabIsOneMore() {
        val store = makeStore()
        val window = store.windows[0].id
        val empty = store.open(window = window)
        val new = store.open(window = window)
        assertEquals(listOf(empty, new), store.windows[0].tabIDs)
    }
}
