package com.plainbrowser.app

import com.plainbrowser.core.browsercore.ChromeState
import com.plainbrowser.core.browsercore.LaunchHint
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.storage.LaunchMemory
import com.plainbrowser.core.storage.LaunchRecord
import java.io.IOException
import java.util.UUID
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LaunchRecordsTests {
    @get:Rule val folder = TemporaryFolder()
    private val memory by lazy { LaunchMemory(folder.root) }
    private val store = TabStore()
    private val window = store.windows[0].id
    private val now = Instant.fromEpochMilliseconds(1_798_000_000_123)
    private val bar = ChromeState(canGoBack = true, canGoForward = true, others = 3)
    private val heron = "https://heron.example/"

    /** The work that waits for the other thread. */
    private val waiting = ArrayDeque<() -> Unit>()
    private val records = LaunchRecords({ memory }, waiting::addLast)
    private fun work() { while (waiting.isNotEmpty()) waiting.removeFirst()() }

    private fun record(isLoaded: Boolean = true, isPrivate: Boolean = false) = store.launchRecord(window, isLoaded, isPrivate, bar, isNotSecure = true, now)

    @Test fun aPageIsKeptWithItsBar() {
        val tab = store.open(heron, window = window)
        val hint = LaunchHint(tab, window, url = heron, leftAt = now, canGoBack = true, canGoForward = true, others = 3, notSecure = true)
        assertEquals(LaunchRecord.LastTab(hint), record())
        assertEquals("before the stored tabs are read, too", LaunchRecord.LastTab(hint), record(isLoaded = false))
    }

    @Test fun anEmptyTabLeavesTheSearch() {
        store.open(window = window)
        assertEquals(LaunchRecord.Search, record())
    }

    /** They come back otherwise than one page looks. What was written before goes with it. */
    @Test fun aSplitAndTheReaderLeaveTheSearch() {
        store.open(heron, window = window)
        assertEquals(LaunchRecord.Search, store.launchRecord(window, isLoaded = true, isPrivate = false, bar.copy(isReaderOpen = true), isNotSecure = false, now))
        store.split(window, showing = null)
        store.select(store.tabs.values.single { it.url == heron }.id)
        assertEquals(LaunchRecord.Search, record())
    }

    @Test fun beforeTheStoredTabsAreReadWhatWasWrittenHolds() {
        assertNull(record(isLoaded = false))
        assertEquals(LaunchRecord.Search, record())
    }

    @Test fun ofAPrivateWindowOnlyTheWord() {
        store.open("https://bittern.example/", window = window, isPrivate = true)
        assertEquals(LaunchRecord.Private, record())
        store.open(heron, window = window)
        assertEquals("its screen still shows the private one", LaunchRecord.Private, record(isPrivate = true))
    }

    @Test fun oneWriteAfterTheOther() {
        store.open(heron, window = window)
        records.left(window, record()!!)
        records.left(window, LaunchRecord.Search)
        assertEquals("nothing on this thread", emptyList<String>(), folder.root.list().orEmpty().toList())
        work()
        assertEquals(LaunchRecord.Search, memory.read(window))
    }

    @Test fun aTabThatIsClosedTakesItsRecordAlong() {
        records.follow(store)
        val tab = store.open(heron, window = window)
        val other = store.open("https://egret.example/", window = window)
        store.select(tab)
        records.left(window, record()!!)
        store.close(other)
        work()
        assertEquals(tab, (memory.read(window) as? LaunchRecord.LastTab)?.hint?.tabID)
        store.close(tab)
        work()
        assertEquals(LaunchRecord.Search, memory.read(window))
    }

    /** Plain may end before the window is left again. */
    @Test fun aPrivateTabTakesThePageAwayAtOnce() {
        records.follow(store)
        store.open(heron, window = window)
        records.left(window, record()!!)
        store.open("https://bittern.example/", window = window, isPrivate = true)
        work()
        assertEquals(LaunchRecord.Private to LaunchRecord.Private, memory.read(window) to memory.read(null))
    }

    @Test fun clearingWaitsForWhatIsStillWritten() = runBlocking {
        store.open(heron, window = window)
        records.left(window, record()!!)
        val clearing = async(start = CoroutineStart.UNDISPATCHED) { records.clear() }
        assertFalse(clearing.isCompleted)
        work()
        clearing.await()
        assertEquals(emptyList<String>(), folder.root.list().orEmpty().toList())
    }

    @Test fun aClearThatLeavesSomethingThrows() = runBlocking {
        folder.newFile("held").apply { delete(); mkdir() }.resolve("inside").writeText("x")
        val clearing = async(start = CoroutineStart.UNDISPATCHED) { runCatching { records.clear() } }
        work()
        assertTrue(clearing.await().exceptionOrNull() is IOException)
    }

    /** Plain ended after the page was closed and before its record was. What was written since the tabs came is newer. */
    @Test fun aPageThatTheStoredTabsDoNotHaveTakesItsRecordAlong() {
        fun hint(window: WindowID, tab: TabID) = LaunchRecord.LastTab(LaunchHint(tab, window, url = heron, leftAt = now))
        val stored = TabStore()
        val there = stored.open(heron, window = stored.windows[0].id)
        val (gone, left) = List(2) { UUID.randomUUID() }
        for ((id, tab) in listOf(window to there, gone to UUID.randomUUID(), left to UUID.randomUUID())) records.left(id, hint(id, tab))
        work()
        records.follow(store)
        work()
        assertTrue("the store of the first moment has none, and says nothing", memory.read(gone) is LaunchRecord.LastTab)
        records.follow(stored)
        val since = stored.open(heron, window = stored.windows[0].id)
        records.left(left, hint(left, since))
        work()
        assertEquals(listOf(hint(window, there), LaunchRecord.Search, hint(left, since)), listOf(window, gone, left).map(memory::read))
    }

    /** The stored tabs come in another store. */
    @Test fun onlyTheStoreThatCountsIsHeard() {
        val stored = TabStore()
        records.follow(store)
        records.follow(stored)
        val old = store.open(heron, window = window)
        records.left(window, record()!!)
        store.close(old)
        work()
        assertEquals(old, (memory.read(window) as? LaunchRecord.LastTab)?.hint?.tabID)
        val tab = stored.open(heron, window = stored.windows[0].id)
        records.left(window, LaunchRecord.LastTab(LaunchHint(tab, window, url = heron, leftAt = now)))
        stored.close(tab)
        work()
        assertEquals(LaunchRecord.Search, memory.read(window))
    }
}
