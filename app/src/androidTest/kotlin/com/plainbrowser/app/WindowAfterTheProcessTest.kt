package com.plainbrowser.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.engine.browserimport.ImportContents
import com.plainbrowser.engine.browserimport.ImportFile
import com.plainbrowser.engine.browserimport.ImportReader
import com.plainbrowser.platform.android.importFolder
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
        val threads = maxOf(2, Runtime.getRuntime().availableProcessors())
        val busy = CountDownLatch(threads)
        val isOver = CountDownLatch(1)
        repeat(threads) { val _ = CoroutineScope(Job() + Dispatchers.Default).launch { busy.countDown(); isOver.await() } }
        busy.await()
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
