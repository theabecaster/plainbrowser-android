package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FieldText
import com.plainbrowser.core.browsercore.LaunchHint
import com.plainbrowser.core.browsercore.SavedWindow
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabWindow
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.storage.AppDatabase
import com.plainbrowser.core.storage.Databases
import com.plainbrowser.core.storage.LaunchMemory
import com.plainbrowser.core.storage.LaunchRecord
import com.plainbrowser.core.storage.RestoreGate
import java.io.IOException
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What the registry does with the stored tabs, on a real database. What `AppTabs` makes of them has its own tests in `:core:storage`. */
class StoredWindowsTests {
    @get:Rule val folder = TemporaryFolder()

    private val databases by lazy { Databases(RestoreGate.NothingToRestore) { folder.root.resolve("Plain") } }

    private fun test(body: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(30.seconds) { body() } }

    /** Until its end the process is this one. */
    private suspend fun CoroutineScope.process(database: suspend () -> AppDatabase = databases::main, body: suspend AppProcess.() -> Unit) {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try { AppProcess(scope, database).body() } finally { scope.cancel() }
    }

    private fun AppProcess.window(task: Int): WindowID {
        tasks = tasks + task
        return registry.created(Window(task), null).id
    }

    private suspend fun AppProcess.comes(what: String, window: WindowID, fits: (TabWindow?) -> Boolean) {
        val hasCome = withTimeoutOrNull(10.seconds) { registry.flows.window(window).first(fits); true } == true
        assertTrue("$what: not within ten seconds", hasCome)
    }

    private fun AppProcess.addresses(window: WindowID) = registry.store.window(window)!!.tabIDs.map { registry.store.tabs.getValue(it).url }

    /** Two tabs of an earlier process. It read nothing until its window left, and that alone writes them. */
    private suspend fun CoroutineScope.leaveTwoTabs() = process {
        val window = window(1)
        for (name in listOf("heron", "egret")) registry.store.open("https://$name.example/", window = window)
        registry.left()
        underWay().joinAll()
        assertEquals(2, databases.main().tabs.load("start 7").tabs.size)
    }

    @Test fun theDatabaseWaitsUntilAWindowIsInFront() = test {
        leaveTwoTabs()
        process {
            val window = window(2)
            assertEquals("a claim opens nothing", emptyList<Job>(), underWay())
            val shown = registry.flows.window(window)
            registry.cameToFront()
            registry.load()
            assertEquals(1, openings)
            assertEquals(listOf("https://heron.example/", "https://egret.example/"), addresses(window))
            assertEquals("whoever shows the window hears of it", addresses(window).size, shown.value!!.tabIDs.size)
        }
    }

    @Test fun aFreshStartEndsNothingWhileSomethingIsNotWritten() = test {
        process {
            window(1)
            registry.load()
            var ends = 0
            for (isWritten in listOf(false, true)) {
                registry.freshStart({ isWritten }) { ends++ }.run {
                    begin()
                    left()
                }
                underWay().joinAll()
                assertEquals(if (isWritten) 1 else 0, ends)
            }
        }
    }

    /** The memory goes on with the next store too: what belongs to a private tab goes with the last one. */
    @Test fun theMemoryFollowsTheStoredTabs() = test {
        process {
            val window = window(1)
            registry.load()
            val tab: TabID = registry.store.open(window = window, isPrivate = true)
            registry.memory.values(window, true).address = FieldText("bittern")
            registry.store.close(tab)
            assertNull(registry.memory.values(window, true).address)
        }
    }

    /** The second task comes back when the first window is there and all is read, and Android has kept nothing of it. */
    @Test fun aTaskThatComesBackLateGetsItsWindow() = test {
        lateinit var first: WindowID
        process {
            first = window(1)
            tasks = tasks + 2
            val second = registry.created(Window(2), null, isNewWindow = true).id
            registry.store.open("https://heron.example/", window = first)
            registry.store.open("https://egret.example/", window = second)
            registry.left()
            underWay().joinAll()
        }
        process {
            tasks = listOf(1, 2)
            registry.created(Window(1), SavedWindow(first, isPrivate = false))
            registry.load()
            val second = registry.created(Window(2), null).id
            assertEquals(listOf("https://egret.example/"), addresses(second))
            assertEquals(listOf("https://heron.example/"), addresses(first))
        }
    }

    @Test fun aLateDatabaseHoldsNothingUp() = test {
        leaveTwoTabs()
        val late = CompletableDeferred<Unit>()
        process({ late.await(); databases.main() }) {
            val window = window(2)
            registry.cameToFront()
            registry.store.open("https://ibis.example/", window = window)
            yield()
            assertEquals(listOf("https://ibis.example/"), addresses(window))
            late.complete(Unit)
            registry.load()
            assertEquals(setOf("https://heron.example/", "https://egret.example/", "https://ibis.example/"), addresses(window).toSet())
        }
    }

    @Test fun aReadThatFailedIsTriedAtTheNextReturn() = test {
        leaveTwoTabs()
        var isBroken = true
        process({ if (isBroken) throw IOException("broken") else databases.main() }) {
            val window = window(2)
            registry.cameToFront()
            registry.load()
            assertEquals(emptyList<String>(), addresses(window))
            isBroken = false
            registry.cameToFront()
            comes("the stored tabs", window) { it?.tabIDs?.size == 2 }
        }
    }

    /** The store stays the empty one until a read works, and an empty one of that kind says nothing of any page. */
    @Test fun aReadThatFailedLeavesTheLaunchRecords() = test {
        leaveTwoTabs()
        val memory = LaunchMemory(folder.newFolder("launch"))
        val kept = databases.main().tabs.load("start 7").tabs.single { it.url == "https://heron.example/" }.id
        val windows = listOf(kept, UUID.randomUUID()).associateWith { UUID.randomUUID() }
        for ((tab, window) in windows) memory.write(window, LaunchRecord.LastTab(LaunchHint(tab, window, url = "https://heron.example/", leftAt = Instant.fromEpochSeconds(1_798_000_000))))
        fun there() = windows.filterValues { memory.read(it) is LaunchRecord.LastTab }.keys
        var isBroken = true
        process({ if (isBroken) throw IOException("broken") else databases.main() }) {
            registry.follow(LaunchRecords({ memory }, { it() })::follow)
            val window = window(2)
            registry.cameToFront()
            registry.load()
            assertEquals("nobody knows which are closed", windows.keys, there())
            isBroken = false
            registry.cameToFront()
            comes("the stored tabs", window) { it?.tabIDs?.size == 2 }
            assertEquals(setOf(kept), there())
        }
    }

    /** Nobody calls when a task has gone: the registry looks again by itself. */
    @Test fun aWindowThatThePersonClosedGoes() = test {
        process {
            val stays = window(1)
            tasks = tasks + 2
            val second = Window(2)
            val goes = registry.created(second, null, isNewWindow = true).id
            registry.load()
            registry.store.open(window = goes)
            registry.destroyed(second, goes, isFinishing = true, byApp = false)
            assertNotNull(registry.store.window(goes))
            // Android named the task for a moment longer. Nobody calls from here on.
            tasks = tasks - 2
            comes("the end of the window", goes) { it == null }
            assertNotNull(registry.store.window(stays))
        }
    }

    /** Android does not say that a task went, and nothing is due for a window that only left. */
    @Test fun aWindowInFrontSeesWhichTasksWent() = test {
        process {
            window(1)
            tasks = tasks + 2
            val other = Window(2)
            val left = registry.created(other, null, isNewWindow = true).id
            registry.load()
            registry.store.open("https://egret.example/", window = left)
            registry.destroyed(other, left, isFinishing = false, byApp = false)
            tasks = tasks - 2
            assertTrue("nobody has looked", left !in tabs.withoutTask)
            registry.cameToFront()
            assertTrue("it can be opened from the list", left in tabs.withoutTask)
        }
    }
}
