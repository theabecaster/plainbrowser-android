package com.plainbrowser.app

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.ActivityManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Parcel
import android.os.PersistableBundle
import android.os.Process
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
import android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.FieldText
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.OpenSheet
import com.plainbrowser.core.browsercore.SavedWindow
import com.plainbrowser.core.browsercore.freshStartWait
import com.plainbrowser.ui.designsystem.SheetStop
import com.plainbrowser.ui.shell.BrowserScreen
import com.plainbrowser.ui.shell.R as Shell
import java.io.File
import java.lang.ref.WeakReference
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** What only a real Android shows of a window: what it saves, how it comes back, and who gets its keys (docs/plan/01, 2.3). */
@RunWith(AndroidJUnit4::class)
class WindowOnThePhoneTest {
    private lateinit var first: BrowserActivity

    @Before fun begin() {
        first = launch()
        assertEquals("a window without a tab", emptyList<Any>(), onMain { windows.store.window(first.id)!!.run { tabIDs + privateTabIDs } })
    }

    /** The tabs go first: the only window that opens next would take them. */
    @After fun end() = onMain {
        for (window in windows.store.windows) {
            for (isPrivate in listOf(true, false)) windows.store.closeAllTabs(window.id, isPrivate)
            (windows.live(window.id) as BrowserActivity?)?.finishAndRemoveTask()
        }
    }

    // --- What leaves Plain ---

    private fun bytes(bundle: Bundle?, persistent: PersistableBundle? = null): ByteArray {
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(bundle)
            parcel.writePersistableBundle(persistent)
            return parcel.marshall()
        } finally { parcel.recycle() }
    }

    private fun holds(bytes: ByteArray, word: String) = listOf(Charsets.UTF_8, Charsets.UTF_16LE).any { set ->
        val text = String(bytes, Charsets.ISO_8859_1)
        String(word.toByteArray(set), Charsets.ISO_8859_1) in text
    }

    /** Both bundles, as Android asks for them: for a window that lasts through a restart, and for one that does not. */
    private fun saved(activity: Activity): Pair<List<ByteArray>, ByteArray> = onMain {
        val state = Bundle()
        val persistent = PersistableBundle()
        instrumentation.callActivityOnSaveInstanceState(activity, state, persistent)
        val alone = Bundle().also { instrumentation.callActivityOnSaveInstanceState(activity, it) }
        listOf(bytes(state), bytes(alone)) to bytes(null, persistent)
    }

    @Test fun anOrdinaryWindowSavesItsFieldAndSheet() {
        onMain { first.field.setText("heron") }
        first.openSheet()
        first.typeInSheet("egret")
        val (states, persistent) = saved(first)
        for (state in states) {
            assertTrue("its field", holds(state, "heron"))
            assertTrue("its sheet", holds(state, BrowserScreen.SHEET))
            assertFalse("what Compose remembers stays with Plain", holds(state, "egret"))
        }
        assertTrue(holds(persistent, first.id.toString()))
        for (word in listOf("heron", "egret")) assertFalse(word, holds(persistent, word))
    }

    /** The person goes Home, and the window stops. Gives what Android itself took from it then, once the window had written all. */
    private fun goHome(window: BrowserActivity): ByteArray {
        var taken: ByteArray? = null
        val watch = object : Watch() {
            override fun onActivityPostSaveInstanceState(activity: Activity, state: Bundle) { if (activity === window) taken = bytes(state) }
        }
        window.application.registerActivityLifecycleCallbacks(watch)
        try {
            check(automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
            eventually("the window has stopped") { true.takeIf { !window.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && taken != null } }
        } finally { window.application.unregisterActivityLifecycleCallbacks(watch) }
        return taken!!
    }

    /** What of [SECRET] is in each of the four bundles of a window that has stopped: Android's own, and the three we ask for. */
    private fun foundAfterHome(window: BrowserActivity): List<List<String>> {
        val own = goHome(window)
        val (states, persistent) = saved(window)
        val all = listOf(own) + states + persistent
        for (bundle in all) assertTrue("it names its window", holds(bundle, window.id.toString()))
        return all.map { bundle -> SECRET.filter { holds(bundle, it) } }
    }

    /** The whole of the bundles is searched, the log of the process and every file of the app. */
    @Test fun aPrivateWindowLeavesNothing() {
        // The control: an ordinary window with the same words, and the same search finds them.
        val ordinary = launch()
        onMain { ordinary.field.setText("bittern spoonbill") }
        ordinary.openSheet()
        assertEquals("the search finds what is there", listOf(SECRET, SECRET, SECRET, emptyList()), foundAfterHome(ordinary))
        val private = launch()
        private.goPrivate()
        onMain { private.field.setText("bittern") }
        private.openSheet()
        private.typeInSheet("spoonbill")
        assertEquals("as it stops", NOTHING, foundAfterHome(private))
        comeToFront(private)
        val next = private.madeAnew()
        // Plain itself has kept both words, so there is something that could leave.
        eventually("the sheet is open again") { true.takeIf { next.sheet()?.isOpen == true } }
        assertEquals("spoonbill", next.sheetField().text.toString())
        assertEquals("bittern", onMain { next.typed })
        assertEquals("made anew, as it stops", NOTHING, foundAfterHome(next))
        for (all in saved(next).let { (states, persistent) -> states + persistent }) assertTrue("it says private", holds(all, "private"))
        val log = shell("logcat -d --pid=${Process.myPid()}")
        assertTrue("the log is there", log.length > 100)
        val root = instrumentation.targetContext.dataDir
        val control = File(instrumentation.targetContext.cacheDir, "control").apply { writeText("a spoonbill") }
        fun files(word: String) = root.walkTopDown().filter { it.isFile && holds(it.readBytes(), word) }.toList()
        try { assertEquals("the search finds what is there", listOf(control), files("spoonbill")) } finally { control.delete() }
        for (word in listOf("bittern", "spoonbill")) {
            assertFalse(word, word in log)
            assertEquals(word, emptyList<File>(), files(word))
        }
    }

    /** The person types in a private window without an ordinary tab, and closes its tab. The next private one opens at once or later. Over a page the field goes first: under it nobody can press More. */
    private fun closeTheLastPrivateTab(window: BrowserActivity, isNextAtOnce: Boolean, hasPage: Boolean = false): WeakReference<View> {
        val before = onMain { window.field.apply { setText("bittern") } }
        val screen = onMain { window.screen }
        if (hasPage) window.leaveField()
        window.openSheet()
        window.typeInSheet("spoonbill")
        onMain {
            windows.store.close(windows.store.selectedTabID(window.id)!!)
            if (isNextAtOnce) windows.store.open(window = window.id, isPrivate = true)
        }
        eventually("another screen") { true.takeIf { window.screen !== screen } }
        return WeakReference(before)
    }

    @Test fun theLastPrivateTabTakesItsTextsAlong() {
        first.goPrivate()
        for (isNextAtOnce in listOf(true, false)) {
            val old = closeTheLastPrivateTab(first, isNextAtOnce)
            if (!isNextAtOnce) onMain { windows.store.open(window = first.id, isPrivate = true) }
            assertNull("the field has gone", onMain { first.typed })
            assertNull("the sheet has gone too", onMain { first.sheet()?.takeIf { it.isOpen } })
            first.openSheet()
            assertEquals("", first.sheetField().text?.toString().orEmpty())
            assertFalse(onMain { words(first.window.decorView) }.any { "bittern" in it || "spoonbill" in it })
            assertTrue("nothing holds the old field", isCollected(old))
            onMain { first.onBackPressedDispatcher.onBackPressed() }
            eventually("the sheet is gone") { true.takeIf { first.sheet()!!.visibility == View.GONE } }
            // The next round begins with this private tab.
        }
    }

    private fun openAPageThatFails(isPrivate: Boolean) {
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        onMain {
            val before = windows.store.selectedTabID(first.id)
            windows.store.open("http://127.0.0.1:$port/", window = first.id, isPrivate = isPrivate)
            if (isPrivate) windows.store.close(before!!)
        }
        eventually("why there is no page") { true.takeIf { first.findViewById<TextView>(Shell.id.pageStateMessage)?.isShown == true } }
    }

    /** With its last private tab the window becomes an ordinary one. */
    @Test fun theScreenOfAFailedPrivatePageIsCollected() {
        first.goPrivate()
        openAPageThatFails(isPrivate = true)
        assertTrue("nothing holds the old field", isCollected(closeTheLastPrivateTab(first, isNextAtOnce = false, hasPage = true)))
    }

    /** Plain's sentence stands in the place of a page and covers what is under it. That cover goes with its screen, here as the window becomes private. */
    @Test fun theScreenOfAFailedPageIsCollected() {
        openAPageThatFails(isPrivate = false)
        assertTrue("nothing holds the old field", isCollected(leftForPrivate()))
    }

    /** In a call of its own: nothing here may hold the field. */
    private fun leftForPrivate(): WeakReference<View> {
        val field = onMain { first.field.apply { setText("heron") } }
        first.goPrivate()
        return WeakReference(field)
    }

    /** Something may hold an old field that nobody has thought of. A private one has no words then, nor has its Undo; the window itself loses none over a turn. */
    @Test fun aPrivateFieldThatIsHeldIsEmpty() {
        fun says(field: EditText) = onMain { field.onTextContextMenuItem(android.R.id.undo); "${field.text}" }
        val ordinary = first.field.also { onMain { it.setText("heron") } }
        val turned = first.madeAnew()
        eventually("its words have come along") { true.takeIf { turned.typed == "heron" } }
        assertEquals("the control: an ordinary one that is held keeps them", "heron", onMain { "${ordinary.text}" })
        turned.goPrivate()
        val before = turned.field.also { onMain { it.setText("bittern"); it.append("s") } }
        val next = turned.madeAnew()
        eventually("the private words have come along") { true.takeIf { next.typed == "bitterns" } }
        eventually("the held one is empty") { true.takeIf { before.text.isEmpty() } }
        assertEquals("nor does Undo bring them", "", says(before))
        val last = next.field
        val _ = closeTheLastPrivateTab(next, isNextAtOnce = false)
        eventually("empty with its last tab") { true.takeIf { last.text.isEmpty() } }
        assertEquals("", says(last))
    }

    /** What the keyboard is told about the field in Compose, by the view that Compose gives to Android. */
    private fun told(activity: BrowserActivity): EditorInfo {
        check(activity.sheetField().performAction(AccessibilityNodeInfo.ACTION_CLICK))
        return eventually("a field that takes text") { EditorInfo().takeIf { info -> activity.currentFocus?.onCreateInputConnection(info) != null } }
    }

    @Test fun nothingLearnsOrFillsAPrivateField() {
        val learnsNothing = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        fun seen() = first.sheet()!!.let { it.parent as View }.importantForAutofill
        // The address field first: under a sheet none opens.
        assertEquals("ordinary", 0, onMain { first.field.imeOptions } and learnsNothing)
        first.openSheet()
        assertEquals("ordinary", 0, told(first).imeOptions and learnsNothing)
        assertNotEquals("ordinary", View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, onMain(::seen))
        first.goPrivate()
        assertEquals(learnsNothing, onMain { first.field.imeOptions } and learnsNothing)
        assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO, onMain { first.field.importantForAutofill })
        first.openSheet()
        assertEquals(learnsNothing, told(first).imeOptions and learnsNothing)
        assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, onMain(::seen))
        assertFalse("content capture is told nothing by a view", onMain { first.field.isImportantForContentCapture })
    }

    @Test fun whatIsWrittenIsRead() {
        fun back(window: SavedWindow): SavedWindow? {
            val parcel = Parcel.obtain()
            try {
                parcel.writeBundle(Bundle().also { WindowState.write(window, it) })
                parcel.setDataPosition(0)
                return WindowState.read(parcel.readBundle(javaClass.classLoader))
            } finally { parcel.recycle() }
        }
        val id = UUID.randomUUID()
        for (window in listOf(SavedWindow(id, false), SavedWindow(id, true), SavedWindow(id, false, FieldText("heron", 1, 3), OpenSheet("more", "Large")))) assertEquals(window, back(window))
        assertEquals(SavedWindow(id, true), PersistableBundle().also { WindowState.writeIdentity(SavedWindow(id, true), it) }.let(WindowState::read))
        val named = SavedWindow(id, false, sheet = OpenSheet("history"))
        assertEquals(named, back(named))
        assertEquals("a feature's sheet is a name and nothing else", setOf("plain.window", "plain.sheet"), Bundle().also { WindowState.write(named, it) }.keySet())
        // Somebody's else, or damaged.
        for (text in listOf(null, "", "heron")) assertNull(WindowState.read(Bundle().apply { putString("plain.window", text) }))
        val wrong = Bundle().also { WindowState.write(SavedWindow(id, false, FieldText("ab")), it); it.putInt("plain.address.from", 9); it.putInt("plain.address.to", -1) }
        assertEquals(FieldText("ab", 2, 0), WindowState.read(wrong)?.address)
    }

    // --- Coming back ---

    @Test fun recreationLosesNothing() {
        onMain { first.field.run { setText("heron"); setSelection(1, 3) } }
        first.openSheet()
        first.typeInSheet("egret")
        onMain { first.sheet()!!.moveTo(SheetStop.Large) }
        val next = first.madeAnew()
        assertEquals(first.id, next.id)
        eventually("the sheet is open again") { true.takeIf { next.sheet()?.isOpen == true } }
        assertEquals(SheetStop.Large, onMain { next.sheet()!!.stop })
        assertEquals("egret", next.sheetField().text.toString())
        assertEquals("under the sheet", "heron", onMain { next.typed })
        assertEquals(Triple("heron", 1, 3), onMain { next.field.run { Triple("$text", selectionStart, selectionEnd) } })
        // A sheet that was closed begins empty.
        onMain { next.onBackPressedDispatcher.onBackPressed() }
        eventually("the sheet is gone") { true.takeIf { next.sheet()!!.visibility == View.GONE } }
        next.openSheet()
        assertEquals("", next.sheetField().text?.toString().orEmpty())
    }

    /** Recreation is not the end of the process: a private window loses nothing by it either. */
    @Test fun aPrivateWindowComesBackPrivate() {
        onMain { first.field.setText("heron") }
        first.goPrivate()
        assertNull(onMain { first.typed })
        onMain { first.field.setText("bittern") }
        val next = first.madeAnew()
        assertEquals("bittern", eventually("the field is open again") { next.typed })
        assertNotEquals(0, onMain { next.field.imeOptions } and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
        val private = onMain { next.screen }
        onMain { windows.store.open(window = next.id) }
        eventually("the ordinary screen") { true.takeIf { next.screen !== private } }
        assertEquals("heron", eventually("its field") { next.typed })
    }

    /** @param limit how often the collector is asked */
    private fun isCollected(gone: WeakReference<out Any>, limit: Int = Int.MAX_VALUE): Boolean {
        var asked = 0
        return waitFor {
            Runtime.getRuntime().gc()
            System.runFinalization()
            asked += 1
            if (gone.get() == null) true else false.takeIf { asked >= limit }
        } == true
    }

    /** In a call of its own: nothing here may hold the old one. */
    private fun recreated(hold: (BrowserActivity) -> Unit): WeakReference<BrowserActivity> {
        val old = launch()
        old.openSheet()
        old.typeInSheet("egret")
        hold(old)
        old.madeAnew()
        return WeakReference(old)
    }

    @Test fun theOldActivityIsCollected() {
        val held = mutableListOf<BrowserActivity>()
        assertFalse("the control: one that is held is seen", isCollected(recreated(held::add), limit = 100))
        assertEquals(1, held.size)
        assertTrue("nothing holds the old Activity", isCollected(recreated { }))
    }

    // --- Windows and their tasks ---

    @Test fun twoWindowsAreApart() {
        val second = launch()
        assertNotEquals(first.id, second.id)
        assertNotEquals(first.taskId, second.taskId)
        onMain { first.field.setText("heron"); second.field.setText("ibis") }
        second.goPrivate()
        assertEquals("heron", onMain { first.typed })
        assertEquals(listOf(first, second), onMain { listOf(windows.live(first.id), windows.live(second.id)) })
        second.end()
        eventually("the second is gone") { true.takeIf { windows.live(second.id) == null } }
        assertEquals(first, onMain { windows.live(first.id) })
    }

    /** How many of our two `onSaveInstanceState` Android's own call went through when the window was left: one, or first the one with the lasting bundle. */
    private fun callsAtStop(entry: String): Int {
        val app = first.application
        val calls = mutableMapOf<Activity, Int>()
        val watch = object : Watch() {
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {
                calls[activity] = Throwable().stackTrace.count { it.className == BrowserActivity::class.java.name && it.methodName == "onSaveInstanceState" }
            }
        }
        app.registerActivityLifecycleCallbacks(watch)
        try {
            val activity = launch(entry)
            onMain { activity.moveTaskToBack(true) }
            return eventually("$entry is left") { calls[activity] }
        } finally { app.unregisterActivityLifecycleCallbacks(watch) }
    }

    /**
     * The launcher's windows are all started through an alias. Up to Android 16 it does not inherit `persistableMode`, so Android keeps nothing of them
     * through a restart of the phone (docs/plan/03, 2.3 item 6; read in source). On Android 17 a switch of the system decides, so both are right there, and
     * the run says which one it saw.
     *
     * On the emulator with API 35 the windows that Plain opens itself have none either (seen 2026-12-29): the package says `persistAcrossReboots`, and the running
     * Activity says 0. Why is not known. If Android 15 begins to keep it, this fails and says so.
     */
    @Test fun aWindowThatPlainOpensLastsAndTheLaunchersMay() {
        assertEquals(if (Build.VERSION.SDK_INT == 35) 1 else 2, callsAtStop("BrowserActivity"))
        val calls = callsAtStop("IconDawn")
        note("a window of the launcher has ${if (calls == 2) "a" else "no"} lasting bundle on API ${Build.VERSION.SDK_INT}")
        assertTrue("$calls", calls in if (Build.VERSION.SDK_INT >= 37) 1..2 else 1..1)
    }

    // --- The keys ---

    /** A key that comes right after Back, before the main thread's next turn, no longer reaches the sheet on its way out. */
    @Test fun keysLeaveTheSheetWithBack() {
        first.openSheet()
        first.typeInSheet("egret")
        check(first.sheetField().performAction(AccessibilityNodeInfo.ACTION_CLICK))
        eventually("the sheet has the keys") { true.takeIf { first.currentFocus?.let { focus -> generateSequence(focus) { it.parent as? View }.any { it === first.sheet() } } == true } }
        onMain {
            first.onBackPressedDispatcher.onBackPressed()
            // The first stop of every key, before the keyboard on the screen.
            first.window.decorView.dispatchKeyEventPreIme(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_Z))
            assertTrue("the browser has the keys: ${first.currentFocus}", first.currentFocus is BrowserScreen)
        }
        checkOursInFront()
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_Z)
        eventually("the sheet is gone") { true.takeIf { first.sheet()!!.visibility == View.GONE } }
        assertTrue(onMain { first.currentFocus is BrowserScreen })
        assertNull(onMain { first.typed })
    }

    private fun inTheTask() = first.getSystemService(ActivityManager::class.java).appTasks.first { it.taskInfo?.taskId == first.taskId }.taskInfo!!.numActivities

    /** The cover of a fresh start whose process does not end goes, and the window is there again by itself. */
    @Test fun aCoverGoesAlsoWhenNothingEnds() {
        onMain { first.cover() }
        eventually("the window is covered") { true.takeIf { !first.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) } }
        assertEquals("the window and one cover", 2, inTheTask())
        eventually("the window is there again") { true.takeIf { first.lifecycle.currentState == Lifecycle.State.RESUMED && inTheTask() == 1 } }
    }

    /** What cannot be written ends nothing: the window is there again at once, before the cover's own time is over. */
    @Test fun aCoverIsTakenAway() {
        onMain { first.cover() }
        eventually("the window is covered") { true.takeIf { !first.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) } }
        val asked = TimeSource.Monotonic.markNow()
        onMain { first.uncover() }
        eventually("the window is there again") { true.takeIf { first.lifecycle.currentState == Lifecycle.State.RESUMED && inTheTask() == 1 } }
        assertTrue("it did not go by itself", asked.elapsedNow() < FixedChoices.freshStartWait - 1.seconds)
    }

    /** What Android itself says of the bars over a cover that is on the screen: "LIGHT_STATUS_BARS LIGHT_NAVIGATION_BARS", or nothing for a dark one. */
    private fun barsOfTheCover(): String? = shell("dumpsys window windows").split("\n  Window #")
        .firstOrNull { "/com.plainbrowser.app.CoverActivity}" in it.lineSequence().first() && "isVisible=true" in it }
        ?.let { window -> Regex("""\bapr=([A-Z_ |]+)""").find(window)?.groupValues?.get(1)?.trim().orEmpty() }

    /** The ground of the status bar as it is on the screen, and how far the clock and the signs stand out from it. Both of 255. */
    private fun statusBar(): Pair<Float, Float> {
        val high = onMain { first.window.decorView.rootWindowInsets.getInsets(WindowInsets.Type.statusBars()).top }
        val picture = automation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)
        val light = IntArray(picture.width * high).also { picture.getPixels(it, 0, picture.width, 0, 0, picture.width, high) }.map { Color.luminance(it) }.sorted()
        val ground = light[light.size / 2]
        return ground * 255 to maxOf(abs(light.first() - ground), abs(light.last() - ground)) * 255
    }

    /** The theme alone would give both the bars of the phone's day or night. */
    @Test fun aCoverHasTheBarsOfItsWindow() {
        val all = APPEARANCE_LIGHT_STATUS_BARS or APPEARANCE_LIGHT_NAVIGATION_BARS
        for (isPrivate in listOf(false, true)) {
            if (isPrivate) first.goPrivate()
            val isLight = onMain { first.window.insetsController!!.systemBarsAppearance and all } == all
            if (isPrivate) assertFalse("a private window is dark", isLight)
            onMain { first.cover() }
            val bars = checkNotNull(waitFor(::barsOfTheCover)) { "no cover on the screen" }
            // Android gives the signs their new colour little by little: at once they still have the one of the window before.
            val since = TimeSource.Monotonic.markNow()
            val (ground, contrast) = checkNotNull(waitFor { statusBar().takeIf { since.elapsedNow() > 1.5.seconds } })
            note("the cover of ${if (isPrivate) "a private" else "an ordinary"} window, light $isLight: \"$bars\", ground $ground, contrast $contrast")
            for (bar in listOf("LIGHT_STATUS_BARS", "LIGHT_NAVIGATION_BARS")) assertEquals("$bar, private $isPrivate", isLight, bar in bars)
            assertEquals("the cover is light", isLight, ground > 128)
            assertTrue("the signs of the status bar cannot be seen, private $isPrivate: $contrast", contrast > 60)
            assertEquals("the cover was there all the time", bars, barsOfTheCover())
            onMain { first.uncover() }
            eventually("the window is there again") { true.takeIf { first.lifecycle.currentState == Lifecycle.State.RESUMED && inTheTask() == 1 } }
            // Its window stays on the screen for a moment on its way out, and would be taken for the next one.
            checkNotNull(waitFor { true.takeIf { barsOfTheCover() == null } }) { "the cover stays" }
        }
    }

    private companion object {
        /** Two words that are typed, and the keys that only an ordinary window writes. */
        val SECRET = listOf("bittern", "spoonbill", "plain.address", "plain.sheet")
        val NOTHING = List(4) { emptyList<String>() }
    }
}
