package com.plainbrowser.app

import android.app.Activity
import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.OpenSheet
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.browsercore.VisitKind
import com.plainbrowser.engine.browserimport.ImportContents
import com.plainbrowser.engine.browserimport.ImportFile
import com.plainbrowser.engine.browserimport.ImportReader
import com.plainbrowser.platform.android.importFolder
import com.plainbrowser.ui.shell.HISTORY_SHEET
import java.util.concurrent.CountDownLatch
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A window whose process was ended, with a store that stays. Each test is a process of its own, in this order, and `am force-stop` comes between them:
 * `scripts/first-window-phone.sh` runs them.
 */
@RunWith(AndroidJUnit4::class)
class WindowAfterTheProcessTest {
    private val heron = "https://heron.example/"
    private val egret = "https://egret.example/"
    private val ibis = "https://ibis.example/"

    private val leftCopy get() = importFolder(instrumentation.targetContext).resolve("left/0")

    private fun addresses(window: BrowserActivity) = onMain { windows.store.window(window.id)!!.tabIDs.map { windows.store.tabs.getValue(it).url } }

    /** The other profile's window has Heron in its history, and the ordinary profile Egret. */
    @Test fun aWindowOfAnotherProfileIsLeft() {
        val window = start("TestEntry", flags = 0, listOf(TestIsolation.TEST_STORE, TestIsolation.RESET))
        eventually("the store") { true.takeIf { windows.isLoaded } }
        val services = (instrumentation.targetContext.applicationContext as PlainApplication).services
        onMain {
            fun visits(address: String, title: String, profile: ProfileID?) {
                val tab = windows.store.open(address, window = window.id, profile = profile)
                services.visits.visited(windows.store.tabs[tab]!!, address, title, VisitKind.Typed)
            }
            visits(egret, "Egret", null)
            visits(heron, "Heron", checkNotNull(windows.store.addProfile("Birds")))
        }
        runBlocking { services.visits.flush() }
        assertEquals("Birds", profileName(window))
        onMain { window.moveTaskToBack(true) }
        val store = checkNotNull(TestIsolation.directory)
        assertNotNull("the window is written", waitFor {
            val files = store.walkTopDown().filter { it.isFile }.map { it.readBytes().toString(Charsets.ISO_8859_1) }.toList()
            true.takeIf { listOf(heron, "Birds").all { word -> files.any { word in it } } }
        })
    }

    private fun profileName(window: BrowserActivity) = onMain { windows.store.window(window.id)?.profileID?.let(windows.store::profile)?.name }

    /** History was open in it. The database is late, and until it says whose window this is, there is no history to show. */
    @Test fun itsHistoryComesBackAndNoOther() {
        val isOver = holdUp()
        val app = instrumentation.targetContext.applicationContext as Application
        // An Activity writes down its sheet as it goes. Behind it, as Android would bring it.
        val brings = object : Watch() {
            override fun onActivityDestroyed(activity: Activity) {
                if (activity is BrowserActivity) windows.memory.values(activity.id, isPrivate = false).sheet = OpenSheet(HISTORY_SHEET)
            }
        }
        val window = try {
            val made = start("TestEntry", flags = 0, listOf(TestIsolation.TEST_STORE))
            app.registerActivityLifecycleCallbacks(brings)
            made.madeAnew().also {
                app.unregisterActivityLifecycleCallbacks(brings)
                // Nothing tells of a sheet that stays away.
                Thread.sleep(1_000)
                assertFalse("nothing is read yet", onMain { windows.isLoaded })
                assertFalse("so nothing is shown", onMain { it.screen.isSheetOpen })
            }
        } finally { isOver.countDown() }
        eventually("the sheet") { true.takeIf { window.screen.isSheetOpen } }
        assertEquals("Birds", profileName(window))
        fun words(): List<String> {
            automation.clearCache()
            return automation.rootInActiveWindow?.all()?.flatMap { listOf("${it.text}", "${it.contentDescription}") }?.toList().orEmpty()
        }
        assertNotNull("its own page", waitFor { true.takeIf { words().any { "Heron" in it } } })
        assertEquals("and none of the ordinary profile", emptyList<String>(), words().filter { "Egret" in it })
        onMain { window.finishAndRemoveTask() }
    }

    /** Keeps every thread busy that could open the database, until the latch is counted down. */
    private fun holdUp(): CountDownLatch {
        val threads = maxOf(2, Runtime.getRuntime().availableProcessors())
        val busy = CountDownLatch(threads)
        val isOver = CountDownLatch(1)
        repeat(threads) { val _ = CoroutineScope(Job() + Dispatchers.Default).launch { busy.countDown(); isOver.await() } }
        busy.await()
        return isOver
    }

    @Test fun oneWindowIsLeftWithTwoTabs() {
        val window = start("TestEntry", flags = 0, listOf(TestIsolation.TEST_STORE, TestIsolation.RESET))
        onMain { for (address in listOf(heron, egret)) windows.store.open(address, window = window.id) }
        onMain { window.moveTaskToBack(true) }
        // Nobody here asks for the write. Each file is looked at for itself, the one that SQLite writes first included.
        val store = checkNotNull(TestIsolation.directory)
        assertNotNull("both tabs are written", waitFor {
            val files = store.walkTopDown().filter { it.isFile }.map { it.readBytes().toString(Charsets.ISO_8859_1) }.toList()
            true.takeIf { listOf(heron, egret).all { tab -> files.any { tab in it } } }
        })
        // As an import would leave it whose process is ended.
        assertTrue(leftCopy.parentFile!!.mkdirs())
        leftCopy.writeText("somebody's bookmarks")
    }

    /** Every thread that could open the database is busy until the window has been used. */
    @Test fun aLateDatabaseHoldsNothingUpAndBothTabsComeBack() {
        val isOver = holdUp()
        // An import that begins before the clearing of the start, and is still being copied when that has run.
        val isCleared = CountDownLatch(1)
        lateinit var import: Deferred<ImportContents>
        val window = try {
            start("TestEntry", flags = 0, listOf(TestIsolation.TEST_STORE)).also {
                onMain { it.field.setText("typed early"); windows.store.open(ibis, window = it.id) }
                assertEquals("nothing is read yet", listOf(ibis), addresses(it))
                assertFalse(onMain { windows.isLoaded })
                val begun = CountDownLatch(1)
                val file = ImportFile("a.html") {
                    begun.countDown()
                    isCleared.await()
                    "<DL><A HREF=https://avocet.example/>A</A>".byteInputStream()
                }
                import = CoroutineScope(Job() + Dispatchers.IO).async { ImportReader.read(listOf(file), importFolder(instrumentation.targetContext), Clock.System.now()) }
                begun.await()
            }
        } finally { isOver.countDown() }
        eventually("the stored tabs") { true.takeIf { windows.isLoaded } }
        assertEquals("both tabs and the early one, in one window", setOf(heron, egret, ibis), addresses(window).toSet())
        assertEquals(3, addresses(window).size)
        assertEquals("typed early", onMain { window.typed })
        assertNotNull("the copies of the ended import are gone", waitFor { true.takeIf { !leftCopy.parentFile!!.exists() } })
        isCleared.countDown()
        assertEquals("that of this process goes on", listOf("https://avocet.example/"), runBlocking { import.await() }.favorites.map { it.url })
        onMain { window.finishAndRemoveTask() }
    }
}
