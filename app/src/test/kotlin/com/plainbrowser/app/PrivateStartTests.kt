package com.plainbrowser.app

import com.plainbrowser.core.browsercore.SavedWindow
import com.plainbrowser.core.browsercore.TabEntry
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.showsPrivate
import com.plainbrowser.core.storage.AppDatabase
import com.plainbrowser.core.storage.Databases
import com.plainbrowser.core.storage.RestoreGate
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A new process never begins in private, in no window (docs/plan/01, 2.3, "First frame"; iOS: `restorePrivateTabs`, "a launch is never private"). A window that showed
 * private tabs is bare Coal until the stored tabs are read, and then an ordinary one. Its private tabs are on the private side, behind the lock.
 */
class PrivateStartTests {
    @get:Rule val folder = TemporaryFolder()

    /** Those of the phone. */
    private lateinit var databases: Databases

    private fun newPhone() {
        val home = folder.newFolder()
        databases = Databases(RestoreGate.NothingToRestore) { home.resolve("Plain") }
    }

    private fun test(body: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(30.seconds) { body() } }

    private suspend fun CoroutineScope.process(database: suspend () -> AppDatabase = { databases.main() }, body: suspend AppProcess.() -> Unit) = runProcess(database, body)

    private fun private(window: WindowID) = SavedWindow(window, isPrivate = true)

    /** What `BrowserActivity` asks at each change of its window, for a screen that shows [isPrivate]: the mode of the next one, or null to stay. */
    private fun AppProcess.next(window: WindowID, isPrivate: Boolean) =
        registry.nextScreen(registry.store.window(window), isPrivate, registry.memory.values(window, isPrivate))

    /** One window with an ordinary tab, or with none, whose private tab was in front when the process ended. */
    private suspend fun CoroutineScope.leavePrivate(windows: Int, hasOrdinary: Boolean): List<WindowID> {
        newPhone()
        val ids = ArrayList<WindowID>()
        process {
            for (task in 1..windows) {
                val window = comes(Screen(task), isNewWindow = task > 1)
                ids += window
                registry.load()
                if (hasOrdinary) registry.store.open("https://heron$task.example/", window = window)
                registry.store.open("https://bittern$task.example/", window = window, isPrivate = true)
                assertEquals(true, registry.store.window(window)!!.showsPrivate)
            }
            registry.left()
            settled()
        }
        return ids
    }

    /** Both windows of two, for only one of them is the launch's. */
    @Test fun everyWindowIsCoalAndThenOrdinary() = test {
        for (hasOrdinary in listOf(true, false)) {
            val windows = leavePrivate(windows = 2, hasOrdinary)
            val late = CompletableDeferred<Unit>()
            process({ late.await(); databases.main() }) {
                tasks = listOf(1, 2)
                for ((at, window) in windows.withIndex()) {
                    val screen = Screen(at + 1, isPrivate = true)
                    assertEquals("Coal at first", ClaimedWindow(window, isPrivate = true, Kept.Own), registry.created(screen, private(window)))
                    registry.used(window)
                    registry.cameToFront()
                    assertNull("Coal stays until the tabs are read", next(window, isPrivate = true))
                }
                late.complete(Unit)
                registry.load()
                for ((at, window) in windows.withIndex()) assertEquals("window ${at + 1}, with an ordinary tab: $hasOrdinary", false, next(window, isPrivate = true))
            }
        }
    }

    /** As `AppTabs` brings them back: off the screen. */
    @Test fun thePrivateTabsAreThereAndNotInFront() = test {
        val window = leavePrivate(windows = 1, hasOrdinary = false).single()
        process {
            comes(Screen(1, isPrivate = true), saved = private(window))
            registry.load()
            val tab = TabEntry(url = "https://bittern1.example/", isPrivate = true, createdAt = Instant.fromEpochSeconds(0))
            registry.store.restorePrivateTabs(listOf(tab), window)
            assertEquals(listOf(tab.id), registry.store.window(window)!!.privateTabIDs)
            assertEquals("an ordinary window", false, next(window, isPrivate = true))
            assertEquals("and Android keeps it as one", SavedWindow(window, isPrivate = false), registry.saved(window, isPrivate = false))
            registry.store.select(tab.id)
            assertEquals("the person goes there", true, next(window, isPrivate = false))
        }
    }

    /** The link came while the window was still Coal, or after it. */
    @Test fun aLinkInTheWindowThatCameBackIsAnOrdinaryTab() = test {
        for (isEarly in listOf(true, false)) {
            val window = leavePrivate(windows = 1, hasOrdinary = false).single()
            process {
                val screen = Screen(1, isPrivate = true)
                assertEquals(window, comes(screen, saved = private(window)))
                if (!isEarly) {
                    registry.load()
                    settled()
                }
                registry.commands.add(Delivery(link("egret")))
                settled()
                val now = registry.store.window(window)!!
                assertEquals("early: $isEarly", emptyList<String?>(), now.privateTabIDs.map { registry.store.tabs.getValue(it).url })
                assertEquals("early: $isEarly", "https://egret.example/", registry.store.tabs.getValue(now.tabIDs.last()).url)
            }
        }
    }

    /** After a restart of the phone the launcher's window brings nothing along, and only the small record says that private tabs were in front. */
    @Test fun aWindowThatOnlyTheRecordCallsPrivateIsOrdinaryToo() = test {
        newPhone()
        process {
            val screen = Screen(1, isPrivate = true)
            val claimed = registry.created(screen, null)
            registry.beganCoal(claimed.id)
            assertNull("Coal stays until the tabs are read", next(claimed.id, isPrivate = true))
            registry.load()
            assertEquals(false, next(claimed.id, isPrivate = true))
        }
    }

    /** Nobody would ever end the Coal otherwise. */
    @Test fun tabsThatCannotBeReadEndTheCoalToo() = test {
        val window = leavePrivate(windows = 1, hasOrdinary = false).single()
        process({ error("no database") }) {
            comes(Screen(1, isPrivate = true), saved = private(window))
            registry.load()
            assertEquals(false, next(window, isPrivate = true))
        }
    }

    /** Whoever goes to a private tab and closes it is in private, as in any window: that was no start. */
    @Test fun aPrivateTabOpenedSinceMakesItAPrivateWindowAgain() = test {
        val window = leavePrivate(windows = 1, hasOrdinary = false).single()
        process {
            comes(Screen(1, isPrivate = true), saved = private(window))
            registry.load()
            assertEquals(false, next(window, isPrivate = true))
            val tab = registry.store.open("https://bittern.example/", window = window, isPrivate = true)
            assertEquals(true, next(window, isPrivate = false))
            registry.store.close(tab)
            assertEquals(null, registry.store.window(window)!!.showsPrivate)
            assertEquals("not back to ordinary by itself", true, registry.nextScreen(registry.store.window(window), isPrivate = true, registry.memory.values(window, isPrivate = false)))
        }
    }

    /** Android makes the Activity anew while Plain lives: a turn of the phone is no start. */
    @Test fun aWindowRemadeInALivingProcessStaysPrivate() = test {
        newPhone()
        process {
            val window = comes(Screen(1))
            registry.load()
            val tab = registry.store.open("https://bittern.example/", window = window, isPrivate = true)
            for (hasTab in listOf(true, false)) {
                if (!hasTab) registry.store.close(tab)
                registry.destroyed(registry.live(window)!!, window, isFinishing = false, byApp = false, isChanging = true)
                assertEquals("with its tab: $hasTab", ClaimedWindow(window, isPrivate = true, Kept.Own), registry.created(Screen(1, isPrivate = true), registry.saved(window, isPrivate = true)))
                assertNull("with its tab: $hasTab", next(window, isPrivate = true))
            }
        }
    }

    /** New Private Tab asks for it, so the window that comes for it may be private at once. */
    @Test fun aNewPrivateTabIsTheOneException() = test {
        val window = leavePrivate(windows = 1, hasOrdinary = true).single()
        process {
            comes(Screen(1, isPrivate = true), saved = private(window))
            registry.load()
            registry.store.open(window = window, isPrivate = true)
            assertNull("its private screen stays", next(window, isPrivate = true))
            assertEquals("an ordinary one goes", true, next(window, isPrivate = false))
        }
    }
}
