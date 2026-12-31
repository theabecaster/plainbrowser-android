package com.plainbrowser.uitests

import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.uitests.IsolatedApp.Companion.ID
import com.plainbrowser.uitests.IsolatedApp.Companion.device
import com.plainbrowser.uitests.IsolatedApp.Companion.shell
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The browser's own window through what Android does to it (`plans/suites.tsv`). */
@RunWith(AndroidJUnit4::class)
class LifecycleTests {
    private val automation = InstrumentationRegistry.getInstrumentation().uiAutomation

    @After fun end() { shell("am force-stop $ID") }

    private fun launched(vararg arguments: String, store: String = TestIsolation.IN_MEMORY) = IsolatedApp("-PlainFieldSheet", *arguments, store = store).apply {
        launch()
        waitForStoreReady()
    }

    /** A run on the store that stays, which is empty. The arguments of its windows do not say so, or a second one could not come to it. */
    private fun launchedAnew(): IsolatedApp {
        val _ = launched(TestIsolation.RESET, store = TestIsolation.TEST_STORE)
        for (window in TestDoor.windows().live) assertEquals("the store is empty", "", TestDoor.window(window).tabs)
        return launched(store = TestIsolation.TEST_STORE)
    }

    // --- What the window shows ---

    private fun AccessibilityNodeInfo.all(): Sequence<AccessibilityNodeInfo> = sequence {
        yield(this@all)
        for (index in 0 until childCount) getChild(index)?.let { yieldAll(it.all()) }
    }

    /** Of the window that has the keys, if that is Plain's. */
    private fun nodes(): List<AccessibilityNodeInfo> {
        // Compose need not tell this reader of every change.
        automation.clearCache()
        return automation.rootInActiveWindow?.takeIf { it.packageName == ID }?.all()?.toList().orEmpty()
    }

    private fun List<AccessibilityNodeInfo>.address() = firstOrNull { it.viewIdResourceName == "$ID:id/browserField" }
    private fun List<AccessibilityNodeInfo>.sheetField() = firstOrNull { it.isEditable && it.viewIdResourceName != "$ID:id/browserField" }
    private fun List<AccessibilityNodeInfo>.bar() = firstOrNull { it.viewIdResourceName == "$ID:id/browserAddress" }
    private fun List<AccessibilityNodeInfo>.offers(action: AccessibilityAction) = any { action in it.actionList }

    /**
     * The field with the part that is chosen, or the bar in its place, and the sheet with its stop: a sheet at its small stop can grow, one at its large stop can
     * shrink. While the field is open the bar with its buttons is away, so nobody lays a sheet over what they type; that both come back together is
     * `WindowOnThePhoneTest`'s to show.
     */
    private fun shown(): String? = nodes().run {
        val address = address()?.let { if (it.isShowingHintText || it.text.isNullOrEmpty()) "nothing" else "${it.text} ${it.textSelectionStart} ${it.textSelectionEnd}" } ?: if (bar() != null) "no field" else return null
        val sheet = if (sheetField() == null) "no sheet" else if (offers(AccessibilityAction.ACTION_COLLAPSE)) "large sheet" else "medium sheet"
        "$address, $sheet"
    }

    private fun shows(expected: String, why: String) = assertEquals(why, expected, IsolatedApp.waitFor { shown()?.takeIf { it == expected } } ?: shown())

    private fun act(what: String, node: () -> AccessibilityNodeInfo?, action: AccessibilityAction, arguments: Bundle? = null) {
        checkNotNull(IsolatedApp.waitFor { true.takeIf { node()?.performAction(action.id, arguments) == true } }) { "$what: ${shown()}" }
    }

    /** The cursor behind the text, or the part that is named. A part, and not a cursor, does not outlive the opening of a sheet: Android lets go of it. */
    private fun type(text: String, from: Int = text.length, to: Int = from) {
        checkNotNull(IsolatedApp.waitFor { nodes().run { address() ?: bar() } }) { "neither the bar nor its field" }
        if (nodes().address() == null) act("open the field", { nodes().bar() }, AccessibilityAction.ACTION_CLICK)
        act("type", { nodes().address() }, AccessibilityAction.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) })
        // Android refuses to choose what is chosen.
        if (from == text.length) return
        act("choose", { nodes().address() }, AccessibilityAction.ACTION_SET_SELECTION, Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, from)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, to)
        })
    }

    /** The sheet is behind the bar's button, which is there when no field is. */
    private fun openSheet(app: IsolatedApp) {
        app.closeField()
        act("open the sheet", { nodes().firstOrNull { it.viewIdResourceName == "$ID:id/browserMore" } }, AccessibilityAction.ACTION_CLICK)
    }

    /** A sheet whose field has the keyboard grows by itself, so its stop is looked at before this. */
    private fun typeInSheet(text: String) {
        act("type in the sheet", { nodes().sheetField() }, AccessibilityAction.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) })
    }

    private fun growSheet() = act("grow the sheet", { nodes().firstOrNull { AccessibilityAction.ACTION_EXPAND in it.actionList } }, AccessibilityAction.ACTION_EXPAND)

    private fun pid() = shell("pidof $ID").trim()

    // --- Made anew in a process that lives ---

    /**
     * Android ends the window as soon as it is left, and makes it anew when it comes back. A window whose saved id is not read passes too: Plain finds it again by
     * the number of its task (seen 2026-12-29). Only one that comes back as another window fails.
     */
    @Test fun recreateKeepsAWindow() {
        val app = launched()
        Deeds.act("drop") { PhoneSettings.keepActivities(false) }
        try {
            app.typeAddress("heron")
            val before = pid()
            val window = TestDoor.windows().live.single()
            val made = TestDoor.windows().made
            Deeds.act("home") { device.pressHome() }
            assertTrue(device.wait(Until.gone(IsolatedApp.BAR_OR_FIELD), IsolatedApp.waitMs))
            IsolatedApp.openFromRecents()
            assertEquals("heron", device.wait(Until.findObject(IsolatedApp.FIELD), IsolatedApp.LAUNCH_MS)?.text)
            assertEquals(before, pid())
            assertEquals("Android made it anew", made + 1, TestDoor.windows().made)
            assertEquals("the same window", window, TestDoor.windows().live.single())
        } finally {
            PhoneSettings.putBack { keepActivities(true) }
        }
    }

    /** As for a change of the phone's settings that Plain does not take in its stride: the next Activity takes the place of this one at once. */
    @Test fun recreateInPlace() {
        val app = launched()
        val before = pid()
        type("heron", 2)
        shows("heron 2 2, no sheet", "before, with the field")
        madeAnewInPlace()
        shows("heron 2 2, no sheet", "after, with the field")
        openSheet(app)
        shows("no field, medium sheet", "it opens at its small stop")
        growSheet()
        typeInSheet("egret")
        shows("no field, large sheet", "before, with the sheet")
        madeAnewInPlace()
        shows("no field, large sheet", "after, with the sheet")
        // What stands in the sheet Plain alone remembers, as long as its process lives.
        assertEquals("egret", IsolatedApp.waitFor { nodes().sheetField()?.text?.toString()?.takeIf { it == "egret" } } ?: "${nodes().sheetField()?.text}")
        assertEquals(before, pid())
    }

    private fun madeAnewInPlace() {
        val made = TestDoor.windows().made
        Deeds.act("recreate") { TestDoor.recreate(TestDoor.windows().live.single()) }
        assertTrue("another Activity", IsolatedApp.waitFor { true.takeIf { TestDoor.windows().made == made + 1 } } != null)
    }

    // --- The process has ended ---

    /**
     * Two windows, one with a sheet and one with a text. The person comes back to one through its card in Recents, whichever stands first there. The other one
     * is brought by the tests' door: both cards bear the same name, and nothing tells a test for sure which is which.
     */
    @Test fun processDeathKeepsWindows() {
        val app = launchedAnew()
        openSheet(app)
        shows("no field, medium sheet", "it opens at its small stop")
        growSheet()
        shows("no field, large sheet", "the first window")
        val first = TestDoor.windows().live.single()
        app.openBeside()
        val second = TestDoor.windows().live.single { it != first }
        shows("no field, no sheet", "the second window begins empty")
        type("ibis", 0, 2)
        shows("ibis 0 2, no sheet", "the second window")
        val wanted = mapOf(TestDoor.window(first).task to (first to "no field, large sheet"), TestDoor.window(second).task to (second to "ibis 0 2, no sheet"))
        assertEquals("a task for each", 2, wanted.size)
        val before = pid()
        IsolatedApp.killInTheBackground()
        IsolatedApp.openFromRecents()
        app.waitForStoreReady()
        assertNotEquals(before, pid())
        val came = TestDoor.window()
        assertEquals("the window of its task", wanted.getValue(came.task).first, came.id)
        shows(wanted.getValue(came.task).second, "through Recents")
        val other = wanted.keys.single { it != came.task }
        assertTrue("Android still has the other task: ${TestDoor.windows().tasks}", other in TestDoor.windows().tasks)
        TestDoor.bringForward(other)
        shows(wanted.getValue(other).second, "the other window")
        assertEquals("each is itself", wanted.values.map { it.first }.toSet(), TestDoor.windows().live.toSet())
        assertEquals(wanted.getValue(other).first, TestDoor.windows().live.single { TestDoor.window(it).task == other })
    }

    /** Links from another app are the tabs, so nothing here writes them but Plain itself. */
    @Test fun processDeathKeepsTabs() {
        val app = launchedAnew()
        for ((at, name) in listOf("heron", "egret", "ibis").withIndex()) {
            openAsALink("https://$name.example/")
            app.waitForNote("command open", after = at)
        }
        val window = TestDoor.windows().live.single()
        assertEquals("https://heron.example/ https://egret.example/ https://ibis.example/*", TestDoor.window(window).tabs)
        // Neither the first nor the last: a store that forgot the choice would show one of those.
        TestDoor.chooseTab(window, at = 1)
        val before = pid()
        IsolatedApp.killInTheBackground()
        IsolatedApp.openFromRecents()
        app.waitForStoreReady()
        assertNotEquals(before, pid())
        assertEquals("the same window", window, TestDoor.windows().live.single())
        assertEquals("once each, in order, with the chosen one", "https://heron.example/ https://egret.example/* https://ibis.example/", TestDoor.window(window).tabs)
        assertEquals("nothing opened them again", 0, app.noted("command open"))
    }

    private fun holds(bytes: ByteArray, word: String) = listOf(Charsets.UTF_8, Charsets.UTF_16LE).any { set ->
        String(word.toByteArray(set), Charsets.ISO_8859_1) in String(bytes, Charsets.ISO_8859_1)
    }

    /** Which words are in what Android took from the window when it was left. */
    private fun found(window: String): List<String> {
        val taken = checkNotNull(IsolatedApp.waitFor { TestDoor.taken(window) }) { "Android took nothing" }
        assertTrue("it names its window", holds(taken, window))
        return WORDS.filter { holds(taken, it) }
    }

    private fun leave() {
        device.pressHome()
        assertTrue(device.wait(Until.gone(IsolatedApp.BAR_OR_FIELD), IsolatedApp.waitMs))
    }

    /**
     * What a person types in a private window is not in the bytes that Android took of it (the ones it keeps through a restart of the phone:
     * `WindowOnThePhoneTest`), and after the end of the process the window comes back empty.
     */
    @Test fun processDeathLeavesNothingPrivate() {
        val app = launchedAnew()
        val window = TestDoor.windows().live.single()
        // The control: the same words in an ordinary window, and the same look finds them.
        type(WORDS.joinToString(" "))
        leave()
        assertEquals("the look finds what is there", WORDS, found(window))
        IsolatedApp.openFromRecents()
        assertTrue(device.wait(Until.hasObject(IsolatedApp.BAR_OR_FIELD), IsolatedApp.LAUNCH_MS))
        assertFalse(TestDoor.window(window).isPrivate)
        TestDoor.openPrivateTab(window)
        assertTrue("it is private", IsolatedApp.waitFor { true.takeIf { TestDoor.window(window).isPrivate } } != null)
        // A word in the field, and one in the sheet: each is on the screen as the window is left.
        shows("no field, no sheet", "the private screen begins empty")
        type(WORDS[0])
        assertEquals(WORDS[0], IsolatedApp.waitFor { nodes().address()?.text?.toString()?.takeIf { it == WORDS[0] } })
        leave()
        assertEquals("nothing private leaves the field", emptyList<String>(), found(window))
        IsolatedApp.openFromRecents()
        assertTrue(device.wait(Until.hasObject(IsolatedApp.BAR_OR_FIELD), IsolatedApp.LAUNCH_MS))
        openSheet(app)
        typeInSheet(WORDS[1])
        assertEquals(WORDS[1], IsolatedApp.waitFor { nodes().sheetField()?.text?.toString()?.takeIf { it == WORDS[1] } })
        leave()
        assertEquals("nor the sheet", emptyList<String>(), found(window))
        val before = pid()
        IsolatedApp.killInTheBackground()
        IsolatedApp.openFromRecents()
        app.waitForStoreReady()
        assertNotEquals(before, pid())
        assertEquals("the same window", window, TestDoor.windows().live.single())
        val empty = setOf("nothing, no sheet", "no field, no sheet")
        assertTrue("after the end of the process: ${shown()}", IsolatedApp.waitFor { shown()?.takeIf { it in empty } } != null)
        assertFalse("a word of before is on the screen", nodes().any { node -> WORDS.any { it in "${node.text} ${node.contentDescription}" } })
    }

    /** A start is never private: not in the window that begins the process, nor in one that comes later. A link that arrives there is an ordinary tab. */
    @Test fun processDeathMakesEveryWindowOrdinary() {
        val app = launchedAnew()
        val first = TestDoor.windows().live.single()
        // Each while it is in front: Android takes its state as it leaves the screen.
        goPrivate(first)
        app.openBeside()
        val second = TestDoor.windows().live.single { it != first }
        goPrivate(second)
        val windows = listOf(first, second).associateBy { TestDoor.window(it).task }
        val before = pid()
        IsolatedApp.killInTheBackground()
        IsolatedApp.openFromRecents()
        app.waitForStoreReady()
        assertNotEquals(before, pid())
        val came = TestDoor.window()
        isOrdinary(came.id, "the first of the process")
        val other = windows.keys.single { it != came.task }
        TestDoor.bringForward(other)
        checkNotNull(IsolatedApp.waitFor { true.takeIf { TestDoor.windows().live.size == 2 } }) { "the other window did not come" }
        isOrdinary(windows.getValue(other), "the one after it")
        openAsALink("https://heron.example/")
        app.waitForNote("command open")
        val now = TestDoor.window(windows.getValue(other))
        assertEquals("https://heron.example/*", now.tabs)
        assertFalse("the link is an ordinary tab", now.isPrivate)
    }

    private fun goPrivate(window: String) {
        TestDoor.openPrivateTab(window)
        checkNotNull(IsolatedApp.waitFor { true.takeIf { TestDoor.window(window).isPrivate } }) { "it does not become private" }
    }

    private fun isOrdinary(window: String, which: String) =
        checkNotNull(IsolatedApp.waitFor { true.takeIf { !TestDoor.window(window).isPrivate } }) { "$which stays private" }

    // --- An engine that cannot be used (docs/plan/02, 2.2) ---

    /** In the place of the page, which nobody reaches while the field lies over it. */
    private fun says(app: IsolatedApp, message: String) {
        app.closeField()
        assertTrue(message, device.wait(Until.hasObject(By.res(ID, "pageStateMessage").text(message)), IsolatedApp.LAUNCH_MS))
    }

    /** The button is there, and does what it says once. */
    private fun tryAgain(app: IsolatedApp) {
        says(app, "Android System WebView didn't start")
        val before = pid()
        act("Try Again", { nodes().firstOrNull { it.viewIdResourceName == "$ID:id/pageStateButton" && "${it.text}" == "Try Again" } }, AccessibilityAction.ACTION_CLICK)
        // The first one that is not the old one, kept from here on: another in its place would be a second start.
        val now = checkNotNull(IsolatedApp.waitFor(IsolatedApp.LAUNCH_MS) { pid().takeIf { it.isNotEmpty() && it != before } }) { "no new process: $before, ${shown()}" }
        app.waitForStoreReady()
        // The cause is still there, so the sentence is, and nobody begins anew without a tap.
        assertEquals("one new start for one tap", now, pid())
        says(app, "Android System WebView didn't start")
        assertEquals("one new start for one tap", now, pid())
        assertEquals("Android made the window once", 1, TestDoor.windows().made)
    }

    @Test fun aFreshStartKeepsTheWindow() {
        val _ = launchedAnew()
        val app = launched("-PlainEngine", "broken", store = TestIsolation.TEST_STORE)
        openAsALink("https://curlew.example/")
        app.waitForNote("command open")
        val window = TestDoor.windows().live.single()
        repeat(2) { tryAgain(app) }
        assertEquals("the same window", window, TestDoor.windows().live.single())
        assertEquals("https://curlew.example/*", TestDoor.window(window).tabs)
        shows("no field, no sheet", "after")
    }

    /** As [processDeathLeavesNothingPrivate], and by the way of the button. */
    @Test fun aFreshStartLeavesNothingPrivate() {
        val _ = launchedAnew()
        val app = launched("-PlainEngine", "broken", store = TestIsolation.TEST_STORE)
        val window = TestDoor.windows().live.single()
        TestDoor.openPrivateTab(window)
        assertTrue("it is private", IsolatedApp.waitFor { true.takeIf { TestDoor.window(window).isPrivate } } != null)
        assertEquals("one private tab, and nothing else", "" to 1, TestDoor.window(window).run { tabs to privateTabs })
        shows("no field, no sheet", "the private screen begins empty")
        type(WORDS[0])
        tryAgain(app)
        assertEquals("the same window", window, TestDoor.windows().live.single())
        shows("no field, no sheet", "after")
        assertFalse("a word of before is on the screen", nodes().any { node -> WORDS[0] in "${node.text} ${node.contentDescription}" })
        assertEquals("the private tab is gone", "" to 0, TestDoor.window(window).run { tabs to privateTabs })
    }

    @Test fun anEngineThatIsTooOldNamesWhatHelps() {
        val app = launched("-PlainEngine", "old")
        says(app, "Plain needs a newer Android System WebView")
        val hasStore = "No activity" !in shell("cmd package resolve-activity --brief -a android.intent.action.VIEW -c android.intent.category.DEFAULT -d market://details?id=a")
        IsolatedApp.note("a store is here: $hasStore")
        assertEquals("a button only where it helps", hasStore, device.hasObject(By.res(ID, "pageStateButton").text("Update")))
    }

    /** The words come when the engine is silent for too long, and go by themselves when it answers after all: nobody taps anything. */
    @Test fun anEngineThatAnswersLateTakesTheWordsAway() {
        val app = launched("-PlainEngine", "late")
        says(app, "Android System WebView didn't start")
        val before = pid()
        assertTrue("the words go", device.wait(Until.gone(By.res(ID, "pageStateMessage")), IsolatedApp.LAUNCH_MS))
        assertEquals("in the same process", before, pid())
    }

    /** The door gives test data to tests: another app is refused, though the run is isolated. */
    @Test fun theDoorOfTheTestsIsShutForOtherApps() {
        val _ = launched()
        assertEquals(1, TestDoor.windows().live.size)
        val _ = assertThrows(SecurityException::class.java) { InstrumentationRegistry.getInstrumentation().context.contentResolver.call(TestDoor.address, "windows", null, null) }
    }

    private companion object { val WORDS = listOf("bittern", "spoonbill") }
}
