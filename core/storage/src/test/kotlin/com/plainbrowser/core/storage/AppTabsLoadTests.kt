package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.WindowTable.Task
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * Tabs opened before the stored session is read are written once it is in, with no further change, and leaving waits for that read. After a read
 * that failed nothing is written; the session is read again at the front or on leaving, and what was done meanwhile joins it (iOS:
 * `AppTabsLoadTests`). What it says of the private tabs' file comes with E6, and of the engines' data with E7.
 */
class AppTabsLoadTests {
    private suspend fun AppDatabase.tabIDs() = session().tabs.map { it.id }.toSet()

    /** A start whose read has failed, with one window. */
    private suspend fun CoroutineScope.unread(database: AppDatabase): Pair<AppProcess, WindowID> {
        database.makeUnreadable()
        val process = AppProcess(this, database)
        val window = process.claim(9)
        process.app.load()
        assertFalse(process.app.isLoaded)
        return process to window
    }

    private suspend fun AppProcess.readAgain(database: AppDatabase) {
        database.makeReadable()
        app.load()
        assertTrue(app.isLoaded)
    }

    /** A database whose opening waits for the test. */
    private class Gate(private val database: AppDatabase) {
        var asks = 0
        val arrived = CompletableDeferred<Unit>()
        val opened = CompletableDeferred<Unit>()

        suspend fun database(): AppDatabase {
            asks += 1
            arrived.complete(Unit)
            opened.await()
            return database
        }
    }

    /** Everything that can run on the main thread now has run. */
    private suspend fun settle() = repeat(20) { yield() }

    @Test fun tabsOpenedBeforeTheLoadAreWrittenWhenItEnds() = withTabs { database ->
        val kept = savedTab(database)
        val process = AppProcess(this, database)
        val tab = process.store.open(page("launch"), window = process.claim(9))
        process.app.load()
        // No change came after the load.
        process.app.flush()
        assertEquals(setOf(kept, tab), database.tabIDs())
        assertEquals(setOf(kept, tab), database.session().windows.flatMap { it.tabIDs }.toSet())
    }

    @Test fun leavingBeforeTheLoadStartedReadsAndWrites() = withTabs { database ->
        val kept = savedTab(database)
        val process = AppProcess(this, database)
        val tab = process.store.open(page("launch"), window = process.claim(9))
        process.app.flush()
        assertTrue(process.app.isLoaded)
        assertEquals(setOf(kept, tab), database.tabIDs())
    }

    @Test fun aSaveOnLeavingWaitsForTheLoad() = withTabs { database ->
        val kept = savedTab(database)
        val gate = Gate(database)
        val process = AppProcess(this, gate::database)
        val tab = process.store.open(page("launch"), window = process.claim(9))
        val load = launch { process.app.load() }
        gate.arrived.await()
        val saves = List(2) { launch(start = CoroutineStart.UNDISPATCHED) { process.app.flush() } }
        settle()
        assertTrue(saves.none { it.isCompleted }, "both wait")
        gate.opened.complete(Unit)
        saves.forEach { it.join() }
        load.join()
        assertEquals(setOf(kept, tab), database.tabIDs())
        assertEquals(1, gate.asks, "one read for all three")
    }

    @Test fun aSaveWhoseTimeRanOutStopsWaitingAndTheWriteStillGoes() = withTabs { database ->
        val kept = savedTab(database)
        val gate = Gate(database)
        val process = AppProcess(this, gate::database)
        val tab = process.store.open(page("launch"), window = process.claim(9))
        val save = launch(start = CoroutineStart.UNDISPATCHED) { process.app.flush() }
        gate.arrived.await()
        save.cancel()
        save.join()
        assertFalse(process.app.isLoaded, "it stopped waiting while the read was held")
        val written = CompletableDeferred<Unit>()
        process.app.onLoaded = { written.complete(Unit) }
        gate.opened.complete(Unit)
        written.await()
        settle()
        database.tabs.flush()
        assertEquals(setOf(kept, tab), database.tabIDs())
    }

    /** The time runs out before the save started, or once it waits for its write. */
    @OptIn(DelicateCoroutinesApi::class)
    @ParameterizedTest @ValueSource(booleans = [false, true])
    fun aSaveWhoseTimeRanOutStopsWaitingForASlowWrite(isWaiting: Boolean) = withTabs { database ->
        val process = AppProcess(this, database)
        val window = process.claim(9)
        process.app.load()
        process.app.flush()
        val holds = CompletableDeferred<Unit>()
        val release = Signal()
        val other = launch(Dispatchers.IO) {
            database.writer.write {
                holds.complete(Unit)
                release.await()
            }
        }
        holds.await()
        val tab = process.store.open(page("slow"), window = window)
        val save = launch(start = if (isWaiting) CoroutineStart.UNDISPATCHED else CoroutineStart.ATOMIC) { process.app.flush() }
        if (isWaiting) settle()
        assertFalse(save.isCompleted)
        save.cancel()
        save.join()
        release.fire()
        other.join()
        settle()
        // This waits for a write that has begun, and begins none.
        assertTrue(tab in database.session().tabs.map { it.id })
    }

    @Test fun aFailedReadWritesNothing() = withTabs { database ->
        val kept = savedTab(database)
        val lines = logged {
            val (process, window) = unread(database)
            process.store.open(page("after"), window = window)
            process.app.flush()
            assertFalse(process.app.isLoaded)
        }
        assertEquals(2, lines.size, "each failed read is in the log: $lines")
        assertTrue(lines.all { it.startsWith("read failed at tabs.session") }, "$lines")
        database.tabs.flush()
        database.makeReadable()
        assertEquals(setOf(kept), database.tabIDs(), "the stored session was not replaced")
    }

    @Test fun aFailedReadIsReadAgainInTheForegroundAndTheLaunchsTabsAreWritten() = withTabs { database ->
        val kept = savedTab(database)
        database.makeUnreadable()
        val process = AppProcess(this, database)
        val window = process.claim(9)
        val early = process.store.open(page("launch"), window = window)
        process.app.load()
        val later = process.store.open(page("after"), window = window)
        val closed = process.store.open(page("closed"), window = window)
        process.store.close(closed)
        process.readAgain(database)
        val store = process.store
        process.app.load()
        assertTrue(store === process.store, "once in, it is not read again")
        store.flush()
        val saved = database.session()
        assertEquals(listOf(kept, early, later), saved.windows.single().tabIDs)
        assertEquals(listOf(closed), saved.recentlyClosed.flatMap { batch -> batch.tabs.map { it.entry.id } })
    }

    @Test fun leavingAfterAFailedReadReadsAgainAndWrites() = withTabs { database ->
        val kept = savedTab(database)
        val (process, window) = unread(database)
        val later = process.store.open(page("after"), window = window)
        database.makeReadable()
        process.app.flush()
        assertTrue(process.app.isLoaded)
        assertEquals(setOf(kept, later), database.tabIDs())
    }

    // Before Plain ends itself (docs/plan/02, 2.2): never at the price of a tab.

    @Test fun whatTheDiskRefusesIsNotAllWrittenUntilItTakesIt() = withTabs { database ->
        val process = AppProcess(this, database)
        val window = process.claim(9)
        process.app.load()
        assertTrue(process.app.writeAll())
        database.refuse("INSERT ON tab")
        val tab = process.store.open(page("new"), window = window)
        assertFalse(process.app.writeAll())
        assertEquals(emptySet<TabID>(), database.tabIDs())
        database.accept()
        assertTrue(process.app.writeAll())
        assertEquals(setOf(tab), database.tabIDs())
    }

    @Test fun aSessionThatCannotBeReadIsNotAllWritten() = withTabs { database ->
        val kept = savedTab(database)
        val (process, window) = unread(database)
        val later = process.store.open(page("after"), window = window)
        assertFalse(process.app.writeAll())
        database.makeReadable()
        assertTrue(process.app.writeAll())
        assertEquals(setOf(kept, later), database.tabIDs())
    }

    /** iOS: `aFailedReadStillEndsTheRestore`, `aSessionReadLateReachesTheWindowWhoseRestoreEnded`. */
    @Test fun aLateSessionIsToldOnce() = withTabs { database ->
        val kept = savedTab(database)
        database.makeUnreadable()
        val process = AppProcess(this, database)
        val told = ArrayList<Boolean>()
        process.app.onLoaded = { told += kept in it.tabs && it === process.store }
        process.claim(9)
        process.app.load()
        assertEquals(emptyList<Boolean>(), told, "whoever waited goes on without the stored tabs")
        process.readAgain(database)
        process.app.load()
        assertEquals(listOf(true), told)
    }

    @Test fun aWindowsTabsInAnotherProfileJoinTheSavedWindow() = withTabs { database ->
        val kept = savedTab(database)
        val (process, window) = unread(database)
        val work = checkNotNull(process.store.addProfile("Work"))
        val tab = process.store.open(page("work"), window = window, profile = work)
        process.readAgain(database)
        assertEquals(tab, process.store.selectedTabID(window), "what the window shows stays on screen")
        process.store.flush()
        val saved = database.session()
        assertEquals(listOf(kept, tab), saved.windows.single().tabIDs)
        assertEquals(work, saved.tabs.first { it.id == tab }.profileID)
    }

    @Test fun theStoredTabShowsWhereNoneWasOpened() = withTabs { database ->
        val kept = savedTab(database)
        val process = AppProcess(this, database)
        val window = process.claim(9)
        process.app.load()
        assertEquals(kept, process.store.selectedTabID(window))
    }

    @Test fun tabsClosedWhileUnreadAreWrittenWithNoTabOpen() = withTabs { database ->
        val kept = savedTab(database)
        val savedWindow = database.session().windows.single().id
        val (process, window) = unread(database)
        val closed = process.store.open(page("closed"), window = window)
        process.store.close(closed)
        process.readAgain(database)
        process.store.flush()
        val saved = database.session()
        assertEquals(listOf(kept), saved.tabs.map { it.id })
        assertEquals(listOf(closed to window), saved.recentlyClosed.last().tabs.map { it.entry.id to it.windowID }, "it reopens where it closed")
        assertEquals(listOf(window), saved.windows.map { it.id }, "the Activity's window keeps its id")
        assertNotEquals(savedWindow, window)
    }

    @Test fun aStoredClosedTabReopensInTheWindowThatTookItsOwn() = withTabs { database ->
        val earlier = AppProcess(this, database)
        val old = earlier.claim(1)
        earlier.app.load()
        val closed = earlier.store.open(page("closed"), window = old)
        earlier.store.close(closed)
        earlier.app.flush()
        earlier.end()
        val process = AppProcess(this, database)
        val window = process.claim(9)
        process.app.load()
        assertEquals(listOf(closed), process.store.reopenLastClosed())
        assertEquals(window, process.store.windowID(closed))
        assertEquals(listOf(window), process.store.windows.map { it.id })
    }

    /** The same with another window before it, where a tab of a lost window would go. */
    @Test fun aStoredClosedTabReopensThereBesideAnotherWindow() = withTabs { database ->
        val earlier = AppProcess(this, database)
        val first = earlier.claim(1)
        val old = earlier.claim(2, isNewWindow = true)
        earlier.app.load()
        val closed = earlier.store.open(page("closed"), window = old)
        earlier.store.close(closed)
        earlier.app.flush()
        earlier.end()
        val process = AppProcess(this, database)
        process.claim(1, saved = first)
        val window = process.claim(2)
        process.app.load()
        assertEquals(listOf(first, window), process.store.windows.map { it.id })
        assertEquals(listOf(closed), process.store.reopenLastClosed())
        assertEquals(window, process.store.windowID(closed))
    }

    @Test fun aSavedNameStaysWhereNoneWasGivenWhileUnread() = withTabs { database ->
        val earlier = AppProcess(this, database)
        earlier.claim(1)
        earlier.app.load()
        assertTrue(earlier.store.renameProfile(Profile.defaultID, "Home"))
        earlier.app.flush()
        earlier.end()
        val (process, _) = unread(database)
        process.readAgain(database)
        process.app.flush()
        assertEquals(listOf("Home"), database.session().profiles.map { it.name })
    }

    @Test fun aProfileMadeWhileUnreadWithASavedNameIsNumbered() = withTabs { database ->
        val savedWork = savedProfiles(database, "Work").single()
        val (process, window) = unread(database)
        val work = checkNotNull(process.store.addProfile("Work"))
        val tab = process.store.open(page("work"), window = window, profile = work)
        process.readAgain(database)
        process.store.flush()
        val saved = database.session()
        assertEquals(setOf("Work", "Work 2"), saved.profiles.filter { it.id == savedWork || it.id == work }.map { it.name }.toSet())
        assertEquals(work, saved.tabs.first { it.id == tab }.profileID)
    }

    private suspend fun CoroutineScope.savedProfiles(database: AppDatabase, vararg names: String) = AppProcess(this, database).run {
        claim(1)
        app.load()
        names.map { checkNotNull(store.addProfile(it)) }.also {
            app.flush()
            end()
        }
    }

    /** X would have taken the stored window and was closed by the person before the read worked; Y is a New Window or not. iOS: `aWindowDiscardedWhileUnreadClosesTheSavedWindowItTook`, and there it closes. */
    @ParameterizedTest @ValueSource(booleans = [true, false])
    fun aWindowClosedWhileUnreadClosesTheSavedWindowItTookDiffers(isNewWindow: Boolean) = withTabs { database ->
        val kept = savedTab(database)
        database.makeUnreadable()
        val process = AppProcess(this, database)
        val x = process.claim(8)
        val y = process.claim(9, isNewWindow = isNewWindow)
        process.app.load()
        process.close(8, x)
        process.readAgain(database)
        process.app.flush()
        val saved = database.session()
        assertEquals(listOf(y), saved.windows.map { it.id })
        assertEquals(listOf(kept), saved.windows.single().tabIDs, "nobody saw it, so nobody closed it")
        assertEquals(emptyList<Any>(), saved.recentlyClosed)
    }

    @Test fun aWindowMadeWhileUnreadIsNotTakenByAnotherOnALateRead() = withTabs { database ->
        database.makeUnreadable()
        val process = AppProcess(this, database)
        val x = process.claim(8)
        val y = process.claim(9)
        process.app.load()
        val closing = process.store.open(page("x"), window = x)
        val staying = process.store.open(page("y"), window = y)
        process.close(8, x)
        process.readAgain(database)
        assertEquals(listOf(staying), process.store.tabs(y).map { it.id })
        assertEquals(listOf(closing), process.store.recentlyClosed.flatMap { batch -> batch.tabs.map { it.entry.id } })
    }

    @Test fun privateTabsKeepTheirOpenerAfterALateRead() = withTabs { database ->
        savedTab(database)
        val (process, window) = unread(database)
        val opener = process.store.open(page("a"), window = window, isPrivate = true)
        val child = process.store.open(page("b"), window = window, opener = opener)
        process.store.open(page("c"), window = window, isPrivate = true)
        process.store.select(child)
        process.readAgain(database)
        assertEquals(child, process.store.selectedTabID(window))
        process.store.close(child)
        assertEquals(opener, process.store.selectedTabID(window))
    }

    @Test fun emptyHalvesStayAsTheyWereAfterALateRead() = withTabs { database ->
        savedTab(database)
        val (process, window) = unread(database)
        process.store.open(page("a"), window = window)
        process.store.split(window, showing = null)
        val empty = process.store.open(window = window, inBackground = true)
        val shown = process.store.open(page("b"), window = window, inBackground = true)
        process.store.pair(shown, empty, focused = 1, window = window, show = true)
        val halves = process.store.emptyHalfTabIDs
        assertTrue(halves.size == 1 && empty !in halves)
        process.readAgain(database)
        assertEquals(listOf(shown, empty), process.store.window(window)?.panes)
        assertEquals(halves, process.store.emptyHalfTabIDs, "the person's empty tab is no empty half; Plain's stays one")
    }

    @Test fun aPrivateSplitKeepsItsIdentityOnALateRead() = withTabs { database ->
        savedTab(database)
        val (process, window) = unread(database)
        val (left, right) = List(2) { process.store.open(page("$it"), window = window, isPrivate = true) }
        assertTrue(process.store.pair(left, right, focused = 0, window = window, show = false))
        val split = checkNotNull(process.store.window(window)?.split(left))
        process.readAgain(database)
        assertEquals(split.id, process.store.window(window)?.split(left)?.id, "a menu opened before still names it")
        process.store.separate(split.id, window)
        assertNull(process.store.window(window)?.split(left))
    }

    @Test fun aFallbackTabStaysOneAfterALateRead() = withTabs { database ->
        savedTab(database)
        val (process, window) = unread(database)
        val fallbacks = listOf(false, true).map { process.store.openFallback(window, isPrivate = it) }
        process.readAgain(database)
        assertTrue(fallbacks.all(process.store::isFallback))
    }

    @Test fun aProfileRenamedWhileUnreadKeepsItsNewName() = withTabs { database ->
        savedTab(database)
        val (process, _) = unread(database)
        assertTrue(process.store.renameProfile(Profile.defaultID, "Home"))
        process.readAgain(database)
        process.store.flush()
        assertEquals(listOf("Home"), database.session().profiles.map { it.name })
    }

    @Test fun aSavedProfileNamedWhileUnreadKeepsItsNewName() = withTabs { database ->
        val (work, school) = savedProfiles(database, "Work", "School")
        val (process, _) = unread(database)
        assertTrue(process.store.applyRemoteProfiles(listOf(Profile(work, "Office"), Profile(school, "Class"))))
        assertTrue(process.store.renameProfile(school, "Study"))
        process.readAgain(database)
        process.store.flush()
        assertEquals(mapOf(work to "Office", school to "Study"), database.session().profiles.drop(1).associate { it.id to it.name })
    }

    @Test fun aSavedProfileNamedPersonalAgainWhileUnreadKeepsThatName() = withTabs { database ->
        val earlier = AppProcess(this, database)
        earlier.claim(1)
        earlier.app.load()
        assertTrue(earlier.store.renameProfile(Profile.defaultID, "Home"))
        earlier.app.flush()
        earlier.end()
        val (process, _) = unread(database)
        // The name the store in memory has already.
        val _ = process.store.applyRemoteProfiles(listOf(Profile(Profile.defaultID, "Personal")))
        process.readAgain(database)
        process.store.flush()
        assertEquals(listOf("Personal"), database.session().profiles.map { it.name })
    }

    @Test fun aSavedProfileDeletedWhileUnreadStaysDeleted() = withTabs { database ->
        val earlier = AppProcess(this, database)
        val first = earlier.claim(1)
        earlier.app.load()
        val work = checkNotNull(earlier.store.addProfile("Work"))
        val kept = earlier.store.open(page("personal"), window = first)
        val workTab = earlier.store.open(page("work"), window = first, profile = work)
        earlier.app.flush()
        earlier.end()
        val (process, _) = unread(database)
        val _ = process.store.applyRemoteProfiles(listOf(Profile(work, "Work")))
        process.store.deleteProfile(work)
        val made = checkNotNull(process.store.addProfile("Trip"))
        process.store.deleteProfile(made)
        assertEquals(emptySet<Any>(), process.app.takeOwedDeletions(), "nothing is finished before the deletion can be written")
        process.readAgain(database)
        assertEquals(setOf(work, made), process.app.takeOwedDeletions())
        assertEquals(emptySet<Any>(), process.app.takeOwedDeletions(), "once")
        assertNull(process.store.tabs[workTab])
        assertNotNull(process.store.tabs[kept])
        process.store.flush()
        assertEquals(listOf(Profile.defaultID), database.session().profiles.map { it.id })
        assertEquals(setOf(kept), database.tabIDs())
    }

    @Test fun aProfileDeletedWhileUnreadThenSyncedBackStays() = withTabs { database ->
        val work = savedProfiles(database, "Work").single()
        val (process, _) = unread(database)
        repeat(2) {
            if (it == 1) process.store.deleteProfile(work)
            assertTrue(process.store.applyRemoteProfiles(listOf(Profile(work, "Work"))))
        }
        process.readAgain(database)
        assertNotNull(process.store.profile(work))
    }

    /** A read before any window came: the store's own empty window does not stay beside the stored one. */
    @Test fun aReadWithoutAWindowLeavesTheSessionAsItWas() = withTabs { database ->
        val kept = savedTab(database)
        val before = database.session()
        val process = AppProcess(this, database)
        process.app.flush()
        assertEquals(before, database.session())
        val window = process.claim(9)
        assertEquals(listOf(window), process.store.windows.map { it.id })
        assertEquals(listOf(kept), process.store.tabs(window).map { it.id })
    }

    /** Two windows, both with tabs of before, and one that has no stored tabs. Every tab is there, once. */
    @Test fun severalWindowsJoinALateSession() = withTabs { database ->
        val earlier = AppProcess(this, database)
        val (a, b) = listOf(earlier.claim(1), earlier.claim(2, isNewWindow = true))
        earlier.app.load()
        val stored = listOf(a, b).map { earlier.store.open(page("stored"), window = it) }
        earlier.app.flush()
        earlier.end()
        database.makeUnreadable()
        val process = AppProcess(this, database)
        process.claim(1, saved = a)
        process.claim(2, saved = b)
        val c = process.claim(3, isNewWindow = true)
        process.app.load()
        val early = listOf(a, b, c).map { process.store.open(page("early"), window = it) }
        process.readAgain(database)
        process.app.flush()
        val saved = database.session()
        assertEquals(mapOf(a to listOf(stored[0], early[0]), b to listOf(stored[1], early[1]), c to listOf(early[2])), saved.windows.associate { it.id to it.tabIDs })
        assertEquals(5, saved.tabs.size)
        assertTrue(process.app.withoutTask.isEmpty())
    }

    /** What was kept for a tab ends with the tab, also where that is before there is a database to write to. Open again, it has none. */
    @Test fun whatWasKeptForATabEndsWithItBeforeTheDatabaseOpens() = withTabs { database ->
        val gate = Gate(database)
        val process = AppProcess(this, gate::database)
        val window = process.claim(1)
        val (closed, stays) = List(2) { process.store.open(page("t$it"), window = window) }
        val load = launch { process.app.load() }
        gate.arrived.await()
        for (tab in listOf(closed, stays)) database.tabPosts.note(tab, isPrivate = false, TabPost("{}", showsPost = true))
        process.store.close(closed)
        assertEquals(listOf(closed), process.store.reopenLastClosed())
        gate.opened.complete(Unit)
        load.join()
        process.app.flush()
        assertEquals(mapOf(stays to TabPost("{}", showsPost = true)), database.tabPosts.posts())
    }

    /** `WindowTable` asks for a look by itself while a close waits for its proof, and at the end of a launch. */
    @Test fun theNextLookIsTheTables() = withTabs { database ->
        val process = AppProcess(this, database)
        val (x, _) = listOf(process.claim(1), process.claim(2, isNewWindow = true))
        process.app.load()
        assertNull(process.app.nextLook)
        process.tasks = listOf(Task(2))
        process.app.destroyed(x, isFinishing = true, byApp = false)
        assertEquals(process.time + 1.seconds, process.app.nextLook)
    }
}
