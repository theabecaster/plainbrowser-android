package com.plainbrowser.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.storage.LaunchMemory
import com.plainbrowser.core.storage.LaunchRecord
import com.plainbrowser.platform.android.launchFolder
import com.plainbrowser.platform.android.phoneNotesFolder
import java.io.File
import kotlin.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Clear History and Data across the end of the process. Each test is a process of its own, in this order: `scripts/pages-phone.sh` runs them. */
@RunWith(AndroidJUnit4::class)
class ClearAfterTheProcessTest {
    private val services get() = (instrumentation.targetContext.applicationContext as PlainApplication).services
    private val memory by lazy { LaunchMemory(launchFolder(instrumentation.targetContext)) }
    private val notes get() = phoneNotesFolder(instrumentation.targetContext)
    private val mark get() = notes.resolve("clear-in-progress")
    private fun nothingIsOwed() = assertFalse("a mark", mark.exists() || notes.resolve("clear-failed").exists())

    private fun says(window: BrowserActivity, title: String) {
        fun state() = windows.store.selectedTabID(window.id)?.let { services.browser().pages.tab(it)?.state?.value }
        val _ = eventually(title, { "${state()}" }) { true.takeIf { state()?.run { this.title == title && !isLoading && failure == null } == true } }
    }

    /** With its record, which names the page, and the tab on the disk. */
    private fun leave(window: BrowserActivity) {
        onMain { window.moveTaskToBack(true) }
        // It is read from the disk.
        assertNotNull("no record", waitFor { true.takeIf { (memory.read(window.id) as? LaunchRecord.LastTab)?.hint?.url == ADDRESS } })
        runBlocking { withContext(Dispatchers.Main) { windows.store.flush() } }
    }

    /** As one leaves it that ends right after the mark: nothing is cleared yet. */
    @Test fun aClearIsCutShort() = HapticsOnThePhoneTest.Site(ClearInAWindowTest.COUNTING + MARKED, PORT).use {
        assumePagesOpen()
        val window = start("TestEntry", flags = 0, listOf(TestIsolation.TEST_STORE, TestIsolation.RESET))
        eventually("the store is read") { true.takeIf { windows.isLoaded } }
        onMain { windows.store.open(ADDRESS, window = window.id) }
        says(window, "heron 1 1")
        leave(window)
        assertNotNull("the engine wrote nothing", waitFor { true.takeIf { engineFilesWithTheWord().isNotEmpty() } })
        mark.writeText(listOf("1", "${Clock.System.now().toEpochMilliseconds()}", "launch", "website ${Profile.defaultID.iosText}", "tabs", "end").joinToString("\n"))
    }

    @Test fun theNextStartFinishesItBeforeAPageComes() = HapticsOnThePhoneTest.Site(ClearInAWindowTest.COUNTING.replace("heron", "ibis"), PORT).use { site ->
        assumePagesOpen()
        val window = start("TestEntry", flags = 0, listOf(TestIsolation.TEST_STORE))
        // Another name than the tab was stored with, so this is the page that comes now.
        says(window, "ibis 1 1")
        assertEquals("the page came once, and to a clear profile", 1, site.asked.get())
        nothingIsOwed()
        leave(window)
        onMain { services.clearing.start(this) }
        eventually("it is done") { true.takeIf { services.clearing.state.value.run { count == 1 && !isClearing } } }
        assertFalse("it failed", services.clearing.state.value.hasFailed)
        assertEquals("the record", LaunchRecord.Search, memory.read(window.id))
        nothingIsOwed()
        runBlocking { withContext(Dispatchers.Main) { windows.store.flush() } }
    }

    @Test fun thenTheFirstFrameNamesNoPage() {
        assumePagesOpen()
        val window = start("TestEntry", flags = 0, listOf(TestIsolation.TEST_STORE))
        assertTrue("named: ${window.launch?.hint?.url}", window.launch?.hint == null)
        // What the engine held of the page before the clear, as its storage, its cookies and its cache. An old profile goes at a start, and its folder with it.
        assertNotNull("still on the disk", waitFor { true.takeIf { engineFilesWithTheWord().isEmpty() } } ?: null.also { note(engineFilesWithTheWord()) })
        // The tab itself stays.
        val _ = eventually("the stored tab is read") { true.takeIf { windows.isLoaded && windows.store.tabs.values.any { it.url == ADDRESS } } }
        window.end()
    }

    private fun engineFilesWithTheWord(): String {
        val app = checkNotNull(instrumentation.targetContext.filesDir.parentFile)
        val folders = (app.listFiles().orEmpty().toList() + app.resolve("cache").listFiles().orEmpty()).filter { "webview" in it.name.lowercase() }
        check(folders.isNotEmpty()) { "the engine has no folder among ${app.list()?.toList()}" }
        return folders.flatMap { it.walkTopDown().filter(File::isFile) }.filter { file -> runCatching { WORD in file.readBytes().toString(Charsets.ISO_8859_1) }.getOrDefault(false) }.joinToString { it.path }
    }

    private companion object {
        private const val WORD = "plover"
        const val MARKED = "<script>localStorage.$WORD = '$WORD'; document.cookie = '$WORD=1;max-age=9999'</script>"

        /** The same site in each process. */
        const val PORT = 47_113
        const val ADDRESS = "http://127.0.0.1:$PORT/"
    }
}
