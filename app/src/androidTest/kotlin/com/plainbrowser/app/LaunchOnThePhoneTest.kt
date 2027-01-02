package com.plainbrowser.app

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.inputmethod.EditorInfo
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.DefaultBrowserAsks
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.LaunchHint
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.openerOf
import com.plainbrowser.core.storage.LaunchMemory
import com.plainbrowser.core.storage.LaunchRecord
import com.plainbrowser.core.storage.StoredBrowserAsks
import com.plainbrowser.core.storage.addFavorite
import com.plainbrowser.platform.android.launchFolder
import com.plainbrowser.platform.android.reminderFile
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.ui.designsystem.isPrivateLook
import com.plainbrowser.ui.shell.R as Shell
import java.io.File
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What stands on the first frame of a process (docs/plan/01, A1.4). Each test is a process of its own, in this order, and finds what the one before it left:
 * `scripts/first-window-phone.sh` runs them.
 */
@RunWith(AndroidJUnit4::class)
class LaunchOnThePhoneTest {
    /** What the window was as its first frame was drawn, and which threads were there that were not before. */
    private class Seen(val hasPicture: Boolean, val isPrivate: Boolean, val isInField: Boolean, val isLoaded: Boolean, val site: String, val threads: Set<String>)

    /** One thing in the list under the field: the strip of favorites or a row. */
    private data class Listed(val name: String, val top: Int, val height: Int)

    private var seen: Seen? = null

    /** Every frame that showed an ordinary page with nothing over it. */
    private var framesOfAPage = 0

    /** Every frame with a picture in the place of a page. */
    private var framesWithAPicture = 0

    /** What was listed under the field, from the first frame on: one entry for each time a frame showed it otherwise. */
    private val listed = ArrayList<List<Listed>>()

    private fun begin(vararg arguments: String): BrowserActivity {
        val app = instrumentation.targetContext.applicationContext as Application
        val before = Thread.getAllStackTraces().keys.toSet()
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPostCreated(activity: Activity, state: Bundle?) {
                val window = activity as? BrowserActivity ?: return
                window.window.decorView.viewTreeObserver.addOnDrawListener(ViewTreeObserver.OnDrawListener {
                    if (!window.area.context.isPrivateLook && !window.isInField) framesOfAPage += 1
                    if (window.area.foreground != null) framesWithAPicture += 1
                    if (seen == null) seen = Seen(
                        window.area.foreground != null, window.area.context.isPrivateLook, window.isInField, windows.isLoaded, "${window.findViewById<View>(Shell.id.browserAddress)?.stateDescription}",
                        (Thread.getAllStackTraces().keys - before).map { it.name }.toSet(),
                    )
                    window.listed().let { if (it != listed.lastOrNull()) listed += it }
                })
            }

            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        return start("TestEntry", flags = 0, listOf(TestIsolation.TEST_STORE, *arguments))
    }

    private fun BrowserActivity.listed(): List<Listed> {
        val list = (findViewById<ViewGroup>(com.plainbrowser.ui.shell.R.id.searchRows) ?: return emptyList()).getChildAt(0) as ViewGroup
        return list.children.filter { it.isVisible }.map { Listed(it.createAccessibilityNodeInfo().viewIdResourceName ?: it.javaClass.simpleName, it.top, it.height) }.toList()
    }

    /** A busy Mac's emulator may read later than Plain waits. Then the frame says nothing, and the script tries again. On a phone it is a fault, and so is a frame that went without though nothing was late. */
    private fun skipIfLate(window: BrowserActivity, isAsItMust: Boolean, leave: () -> Unit) {
        if (isAsItMust || !PhoneSettings.isEmulator || waitFor { true.takeIf { window.launch?.isLate == true } } == null) return
        onMain(leave)
        assumeTrue("read too late for the first frame", false)
    }

    private fun folder() = launchFolder(instrumentation.targetContext)

    private val memory by lazy { LaunchMemory(folder()) }

    private val services get() = (instrumentation.targetContext.applicationContext as PlainApplication).services

    /** Home, and what the window left by itself is on the disk. */
    private fun leave(window: BrowserActivity, isPrivate: Boolean = false): LaunchRecord {
        val before = Clock.System.now().toEpochMilliseconds()
        onMain { window.moveTaskToBack(true) }
        // What was left last is written last.
        return checkNotNull(waitFor {
            memory.read(null).takeIf { if (isPrivate) it is LaunchRecord.Private else it is LaunchRecord.LastTab && it.hint.leftAt.toEpochMilliseconds() >= before }
        }) { "nothing was written" }
    }

    /** By the store: the launch's own folder has the address too. */
    private fun isStored(text: String) = assertNotNull("$text is stored", waitFor {
        true.takeIf { checkNotNull(TestIsolation.directory).walkTopDown().onEnter { it != folder() }.filter(File::isFile).any { text in it.readBytes().toString(Charsets.ISO_8859_1) } }
    })

    /** Nothing was left: the field has the keys as the frame is drawn, and nothing else has begun. */
    @Test fun firstItOpensToSearch() {
        val window = begin(TestIsolation.RESET)
        val seen = seen!!
        assertTrue("the field has the keys", seen.isInField)
        assertNull("Android's line under the field", window.field.background)
        assertEquals("AutoFill is asked in the first layout", View.AUTOFILL_TYPE_NONE, window.field.autofillType)
        assertTrue("room for a finger", window.field.height >= 48 * window.resources.displayMetrics.density - 1)
        assertFalse("a picture, private or read stored tabs", seen.hasPicture || seen.isPrivate || seen.isLoaded)
        note("threads that came before the first frame: ${seen.threads.sorted()}")
        val tab = onMain { windows.store.open(HERON, window = window.id) }
        val hint = (leave(window) as LaunchRecord.LastTab).hint
        assertEquals(Triple(tab, HERON, ""), Triple(hint.tabID, hint.url, hint.picture))
        isStored(HERON)
    }

    /** What the window left by itself. No picture yet: paper lies under the bar until the page is drawn. */
    @Test fun thenThePageIsInTheBarFromTheFirstFrame() {
        val window = begin()
        val seen = seen!!
        skipIfLate(window, !seen.isInField) { window.moveTaskToBack(true) }
        assertTrue("the bar has its site: ${seen.site}", "heron.example" in seen.site)
        assertFalse("the field, a picture, private or read stored tabs", seen.isInField || seen.hasPicture || seen.isPrivate || seen.isLoaded)
        eventually("its page") { true.takeIf { windows.isLoaded && windows.store.selectedTabID(window.id) == window.launch!!.hint!!.tabID } }
        instrumentation.waitForIdleSync()
        assertFalse("the search stays closed", onMain { window.isInField })
        val hint = (leave(window) as LaunchRecord.LastTab).hint.copy(picture = "${window.id}-1.webp")
        memory.write(window.id, LaunchRecord.LastTab(hint))
        writePicture(hint)
    }

    private fun writePicture(hint: LaunchHint) {
        val picture = Bitmap.createBitmap(90, 160, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        memory.picture(hint)!!.outputStream().use { assertTrue(picture.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 100, it)) }
    }

    /** The picture is there with the frame, and gives way once its page has been drawn or cannot be. */
    @Test fun thenItsPictureIsOnTheFirstFrame() {
        val window = begin()
        val seen = seen!!
        skipIfLate(window, seen.hasPicture) { window.moveTaskToBack(true) }
        assertTrue("the picture", seen.hasPicture)
        assertFalse("the field, private or read stored tabs", seen.isInField || seen.isPrivate || seen.isLoaded)
        eventually("the picture gives way") { true.takeIf { windows.isLoaded && window.area.foreground == null } }
        val hint = (leave(window) as LaunchRecord.LastTab).hint
        memory.write(window.id, LaunchRecord.LastTab(hint.copy(leftAt = hint.leftAt - FixedChoices.freshSearchAfter)))
    }

    /** The tab on the screen. */
    private fun shown(window: BrowserActivity) = windows.store.selectedTabID(window.id)?.let { windows.store.tabs[it] }

    /** The window ends for good, and the next process finds this record with the stored tabs. */
    private fun endWith(window: BrowserActivity, record: LaunchRecord) {
        runBlocking { withContext(Dispatchers.Main) { windows.store.flush() } }
        memory.write(window.id, record)
    }

    private fun enter(window: BrowserActivity, address: String) = onMain {
        window.field.setText(address)
        window.field.onEditorAction(EditorInfo.IME_ACTION_GO)
    }

    /** The database is late, and the person is not. */
    @Test fun thenWhatIsEnteredBeforeTheTabsAreReadLeadsBackToThePage() {
        val isOver = holdUp()
        val (window, egret) = try {
            val window = begin()
            skipIfLate(window, seen!!.isInField) { window.moveTaskToBack(true) }
            enter(window, "about:blank#egret")
            val egret = eventually("its tab") { windows.store.selectedTabID(window.id) }
            assertFalse("nothing is read yet", onMain { windows.isLoaded })
            window to egret
        } finally { isOver.countDown() }
        eventually("the stored tabs") { true.takeIf { windows.isLoaded } }
        val heron = onMain { windows.store.tabs.values.single { it.url == HERON }.id }
        assertEquals(heron to egret, onMain { windows.store.openerOf(windows.store.tabs.getValue(egret)) to windows.store.selectedTabID(window.id) })
        onMain { windows.store.close(egret) }
        assertEquals(heron, onMain { windows.store.selectedTabID(window.id) })
        val hint = (leave(window) as LaunchRecord.LastTab).hint
        endWith(window, LaunchRecord.LastTab(hint.copy(leftAt = hint.leftAt - FixedChoices.freshSearchAfter)))
    }

    /** The field is empty. What is entered gets a tab of its own, from which Back leads to the page, and an Activity made anew in between changes nothing of that. */
    @Test fun thenAfterFourHoursTheSearchLiesOverThePage() {
        val first = begin()
        val seen = seen!!
        skipIfLate(first, seen.isInField) { first.moveTaskToBack(true) }
        assertTrue("the field has the keys", seen.isInField)
        eventually("the page under it") { true.takeIf { windows.isLoaded && shown(first)?.url == HERON } }
        assertEquals("", onMain { first.typed })
        val window = first.madeAnew()
        eventually("the field of the next Activity") { true.takeIf { window.isInField } }
        assertEquals("", onMain { window.typed })
        val heron = onMain { shown(window)!!.id }
        enter(window, "about:blank#egret")
        val egret = eventually("a tab of its own") { windows.store.selectedTabID(window.id)?.takeIf { it != heron } }
        assertEquals("the page is where it was", HERON, onMain { windows.store.tabs[heron]?.url })
        assertEquals(heron, onMain { windows.store.openerOf(windows.store.tabs.getValue(egret)) })
        // The next address goes into the tab it is typed in.
        enter(window, "about:blank#avocet")
        instrumentation.waitForIdleSync()
        assertEquals(egret, onMain { windows.store.selectedTabID(window.id) })
        onMain { windows.store.close(egret) }
        onMain { windows.store.open("https://bittern.example/", window = window.id, isPrivate = true) }
        eventually("Coal") { true.takeIf { window.area.context.isPrivateLook } }
        assertEquals(LaunchRecord.Private, leave(window, isPrivate = true))
        val kept = folder().walk().filter(File::isFile).associate { it.name to it.readBytes().toString(Charsets.ISO_8859_1) }
        assertEquals("the private page's address", emptyList<String>(), kept.filterValues { "bittern" in it }.keys.toList())
        assertFalse("the one before it", "heron" in kept.getValue("${window.id}"))
    }

    /** Coal, and then the search at once over the ordinary tab seen last. */
    private fun comesBackFromPrivate(): BrowserActivity {
        val window = begin()
        val seen = seen!!
        assumeTrue("the case before left no word", memory.read(null) == LaunchRecord.Private)
        skipIfLate(window, seen.isPrivate) { window.finishAndRemoveTask() }
        assertTrue("Coal", seen.isPrivate)
        assertFalse("a picture, the field or read stored tabs", seen.hasPicture || seen.isInField || seen.isLoaded)
        eventually("the ordinary window") { true.takeIf { windows.isLoaded && !window.area.context.isPrivateLook && window.isInField } }
        assertEquals("the tab seen last is under the search", HERON, onMain { shown(window)?.url })
        assertEquals("", onMain { window.typed })
        assertEquals("frames in which an ordinary page lay open", 0, onMain { framesOfAPage })
        assertNull(window.area.foreground)
        assertEquals("nothing but the word", LaunchRecord.Private, memory.read(null))
        return window
    }

    /** Only the word is known. Coal stands until the stored tabs say that no private tab is left. */
    @Test fun thenOneThatWasPrivateIsBareCoal() {
        val window = comesBackFromPrivate()
        assertTrue(leave(window) is LaunchRecord.LastTab)
        // As when Plain ends after the word was written and before the tabs are.
        endWith(window, LaunchRecord.Private)
    }

    /** The stored tabs are older than the word, and still show the ordinary page. */
    @Test fun thenThePrivateWordCountsOverOlderTabs() {
        val window = comesBackFromPrivate()
        val hint = (leave(window) as LaunchRecord.LastTab).hint
        onMain {
            windows.store.open("https://egret.example/", window = window.id)
            windows.store.close(hint.tabID)
        }
        assertNotNull("a closed tab takes its record along", waitFor { true.takeIf { memory.read(window.id) == LaunchRecord.Search } })
        endWith(window, LaunchRecord.LastTab(hint))
    }

    /** As after a loss of power: the record is older than the stored tabs. Another tab is there, so nobody is asked for an address. */
    @Test fun thenWithoutItsTabTheOneSeenLastIsThere() {
        val window = begin()
        val seen = seen!!
        skipIfLate(window, !seen.isInField) { window.moveTaskToBack(true) }
        assertFalse("the field, before anybody knows", seen.isInField || seen.isLoaded)
        eventually("the other tab") { true.takeIf { windows.isLoaded && shown(window)?.url == "https://egret.example/" } }
        itsRecordIsGone(window)
        instrumentation.waitForIdleSync()
        assertFalse("the search stays closed", onMain { window.isInField })
        val hint = (leave(window) as LaunchRecord.LastTab).hint
        onMain { windows.store.close(hint.tabID) }
        assertNotNull("a closed tab takes its record along", waitFor { true.takeIf { memory.read(window.id) == LaunchRecord.Search } })
        endWith(window, LaunchRecord.LastTab(hint))
    }

    @Test fun thenWithoutAnyTabItOpensToSearch() {
        val window = begin()
        val seen = seen!!
        skipIfLate(window, !seen.isInField) { window.finishAndRemoveTask() }
        assertFalse("the field, before anybody knows", seen.isInField || seen.isLoaded)
        eventually("the search") { true.takeIf { windows.isLoaded && window.isInField } }
        itsRecordIsGone(window)
        StoredBrowserAsks(reminderFile(instrumentation.targetContext)).save(DefaultBrowserAsks(metAt = Clock.System.now() - 3.days))
        // As Clear History and Data does: the reminder's dates stay.
        memory.clear()
        onMain { window.finishAndRemoveTask() }
    }

    /** The pages of the field are read after the first frame, and the reminder waits for them: favorites stand over it, and would push it away from under a finger. */
    private fun theReminderComesWithThePages(): List<Listed> {
        val reminder = services.browserReminder
        val window = begin()
        val seen = seen!!
        assertTrue("the field has the keys", seen.isInField)
        assertFalse("read stored tabs", seen.isLoaded)
        if (waitFor { true.takeIf { onMain { REMINDER in listed.last().map { it.name } } } } == null && PhoneSettings.isEmulator && onMain { reminder.isLate }) {
            onMain { window.finishAndRemoveTask() }
            assumeTrue("its dates were read too late for this opening", false)
        }
        eventually("it counts as seen") { true.takeIf { reminder.asks?.daysSeen == 1 && reminder.isWritten } }
        instrumentation.waitForIdleSync()
        val turns = onMain { listed.toList() }
        assertEquals("nothing, then all at once, and nothing moves afterwards: $turns", 2, turns.size)
        assertEquals("the first frame", emptyList<Listed>(), turns.first())
        assertTrue("all is laid out: $turns", turns.last().all { it.height > 0 })
        onMain { window.finishAndRemoveTask() }
        return turns.last()
    }

    @Test fun thenTheReminderComesWithThePagesInOneStep() {
        val rows = theReminderComesWithThePages()
        assertEquals("the reminder is the first: $rows", REMINDER to 0, rows.first().run { name to top })
        assertTrue("the closed tabs came with it: $rows", rows.size > 1)
        val _ = runBlocking { services.core().main.addFavorite(HERON, "Heron") }
        StoredBrowserAsks(reminderFile(instrumentation.targetContext)).save(DefaultBrowserAsks(metAt = Clock.System.now() - 3.days))
        memory.clear()
    }

    @Test fun thenItStandsUnderTheFavoritesFromTheStart() {
        val rows = theReminderComesWithThePages()
        assertEquals("the strip is the first: $rows", 0, rows.first().top)
        assertEquals("the reminder is right under it: $rows", REMINDER to rows.first().height, rows[1].run { name to top })
    }

    /** Plain may end now, before the window is left: the next start would name the closed page again. */
    private fun itsRecordIsGone(window: BrowserActivity) = assertNotNull("the record of the closed page", waitFor { true.takeIf { memory.read(window.id) == LaunchRecord.Search } })

    /** With the first window's words: a process has one store. */
    private fun another() = start("TestEntry", Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK, listOf(TestIsolation.TEST_STORE))

    private fun record(window: WindowID, tab: TabID): LaunchHint {
        val hint = LaunchHint(tab, window, "$window-1.webp", HERON, Clock.System.now())
        memory.write(window, LaunchRecord.LastTab(hint))
        writePicture(hint)
        return hint
    }

    /** With the stored tabs there, a window knows before its first frame that its record is of another page than the one it shows. */
    @Test fun aPictureOfAnotherPageIsInNoFrame() {
        val first = begin()
        eventually("the stored tabs") { true.takeIf { windows.isLoaded } }
        for (isClosed in listOf(true, false)) {
            val id = UUID.randomUUID()
            val tab = onMain { windows.store.addWindow(id); windows.store.open(HERON, window = id) }
            val _ = record(id, tab)
            if (isClosed) {
                onMain { windows.store.close(tab) }
                assertNotNull("a closed tab takes its record along", waitFor { true.takeIf { memory.read(id) == LaunchRecord.Search } })
                val _ = record(id, tab)
            } else onMain { windows.store.open("https://egret.example/", window = id) }
            val window = another().madeAnewAs(id)
            skipIfLate(window, window.launch?.hint?.tabID == tab) { window.finishAndRemoveTask(); first.finishAndRemoveTask() }
            assertEquals("it is that window, with its record", id to tab, window.id to window.launch?.hint?.tabID)
            instrumentation.waitForIdleSync()
            assertEquals("closed $isClosed: frames with the picture", 0 to null, onMain { framesWithAPicture to window.area.foreground })
            onMain { window.finishAndRemoveTask() }
        }
        onMain { first.finishAndRemoveTask() }
    }

    /** One id in two tasks: the second is a window of its own. The stored tabs are not read, so nothing else could say what it is. */
    @Test fun aTaskThatNamesAnOpenWindowShowsNothingOfIt() {
        val isOver = holdUp()
        try {
            val first = begin()
            val shown = List(2) { at ->
                if (at == 0) { val _ = record(first.id, UUID.randomUUID()) } else memory.write(first.id, LaunchRecord.Private)
                val window = another().madeAnewAs(first.id)
                assertNotEquals(first.id, window.id)
                onMain { listOf(window.launch?.hint?.url, window.launch?.isCoal == true, window.area.context.isPrivateLook, window.area.foreground != null).also { window.finishAndRemoveTask() } }
            }
            assertFalse(onMain { windows.isLoaded })
            assertEquals("the page, and the private word", List(2) { listOf(null, false, false, false) }, shown)
            onMain { first.finishAndRemoveTask() }
        } finally { isOver.countDown() }
    }

    private companion object {
        const val HERON = "https://heron.example/"
        const val REMINDER = "focus.defaultBrowser"
    }
}
