package com.plainbrowser.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.LaunchArguments
import com.plainbrowser.core.browsercore.SavedWindow
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.testing.phone.PhoneShell
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.designsystem.PlainSheet
import com.plainbrowser.ui.shell.BrowserScreen
import com.plainbrowser.ui.shell.PageArea
import com.plainbrowser.ui.shell.R as Shell
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.junit.Assume.assumeTrue

// What the tests of a window on a phone share. They run inside the app, in an isolated run of it.

internal val instrumentation: Instrumentation get() = InstrumentationRegistry.getInstrumentation()
internal val automation: UiAutomation get() = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
internal val windows: WindowRegistry get() = (instrumentation.targetContext.applicationContext as PlainApplication).services.windows

/** What a screen reader sees of every window, those of Android and of other apps too. Without the flag it sees none. */
internal fun roots(): List<AccessibilityNodeInfo> {
    val all = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
    val info = automation.serviceInfo
    if (info.flags and all == 0) automation.serviceInfo = info.apply { flags = flags or all }
    return automation.windows.mapNotNull { it.root }
}

internal fun <T> onMain(work: () -> T): T {
    var result: Result<T>? = null
    instrumentation.runOnMainSync { result = runCatching(work) }
    return result!!.getOrThrow()
}

/** Looks until [value] is not null, for ten seconds. Not on the main thread. */
internal fun <T : Any> waitFor(value: () -> T?): T? {
    val end = System.nanoTime() + 10_000_000_000
    while (System.nanoTime() < end) {
        value()?.let { return it }
        // The interval of a bounded wait: neither the collector nor a screen reader's tree says when it is done.
        Thread.sleep(20)
    }
    return null
}

/** The same, looking on the main thread, for what must come. */
internal fun <T : Any> eventually(what: String, seen: () -> Any = { "" }, value: () -> T?): T = checkNotNull(waitFor { onMain(value) }) { "$what: not within ten seconds ${onMain(seen)}" }

/** A line of the run, for what is worth knowing and is no fault. */
internal fun note(text: String) = instrumentation.sendStatus(2, Bundle().apply { putString("plainNote", text) })

internal fun shell(command: String): String = PhoneShell.ask(automation, command)

/**
 * Directly before every key, and every finger that is sent through [automation], for they would reach any app: the window that has the keys now, by the system's own word, is ours. The
 * app's word would be too old when its main thread is held. A `sendPointerSync` needs none of this, for Android gives that finger to our own windows alone.
 * Some milliseconds remain between this look and the key, in which another app could come to the front. Android has no public call that sends a key to our own windows only.
 */
internal fun checkOursInFront() {
    val focus = shell("dumpsys window displays").lines().map { it.trim() }.filter { it.startsWith("mCurrentFocus=") }
    val ours = instrumentation.targetContext.packageName + "/"
    check(focus.isNotEmpty() && focus.all { ours in it || it == "mCurrentFocus=null" } && focus.any { ours in it }) { "no key is sent, for another app may be in front: $focus" }
}

/** A window in a task of its own. The first one comes through the tests' entry, and makes the process an isolated run. */
internal fun launch(entry: String = "TestEntry", hasFieldSheet: Boolean = true): BrowserActivity =
    start(entry, Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK, listOfNotNull(TestIsolation.IN_MEMORY, "-PlainFieldSheet".takeIf { hasFieldSheet }))

/** Without [flags] as the launcher starts Plain: the task that is there comes to the front. */
internal fun start(entry: String, flags: Int, arguments: List<String>): BrowserActivity {
    val intent = Intent().setComponent(ComponentName(instrumentation.targetContext, "com.plainbrowser.app.$entry"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or flags)
        .putExtra("plain.args", LaunchArguments.write(arguments))
    val activity = instrumentation.startActivitySync(intent) as BrowserActivity
    eventually("the first frame") { true.takeIf { activity.firstFrame.isDrawn } }
    return activity
}

internal fun BrowserActivity.end() = onMain { finishAndRemoveTask() }

internal val BrowserActivity.screen: BrowserScreen get() = findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as BrowserScreen

/** The address field, which opens for it if it has not. */
internal val BrowserActivity.field: EditText get() {
    if (!mainLooper.isCurrentThread) return onMain { field }
    screen.focusField()
    return findViewById(Shell.id.browserField)
}

/** What the open field says; null while there is none. Opens nothing. */
internal val BrowserActivity.typed: String? get() = findViewById<View>(Shell.id.browserFieldRow)?.takeIf { it.visibility == View.VISIBLE }?.let { "${findViewById<EditText>(Shell.id.browserField).text}" }
/** The keyboard is on the screen. */
internal val BrowserActivity.hasKeyboard get() = window.decorView.rootWindowInsets.isVisible(WindowInsets.Type.ime())
internal val BrowserActivity.isInField get() = screen.isFieldFocused

/** A new window opens with its field, and a finger beside that only closes it. In the product whatever brings another tab clears the screen first. */
internal fun BrowserActivity.clearForPage() {
    // A sheet keeps the finger until it has gone.
    var isClear = false
    onMain { screen.clear { isClear = true } }
    eventually("the bar") { true.takeIf { isClear && !isInField && !hasKeyboard } }
}

private fun areas(view: View): List<PageArea> =
    if (view is PageArea) listOf(view) else (view as? ViewGroup)?.let { group -> List(group.childCount, group::getChildAt).flatMap(::areas) }.orEmpty()

private fun inTheAreas(window: BrowserActivity) = areas(window.window.decorView).flatMap { area -> List(area.childCount, area::getChildAt) }

internal val BrowserActivity.area: PageArea get() = areas(window.decorView).single()

/** The views of all pages that stand in the window, seen or not. A cover is a bare `View`. */
internal fun pages(window: BrowserActivity): List<View> = inTheAreas(window).filter { it is ViewGroup }

internal fun covers(window: BrowserActivity): Int = inTheAreas(window).count { it !is ViewGroup }

internal fun BrowserActivity.sheet(): PlainSheet? = generateSequence(listOf<View>(window.decorView)) { level -> level.flatMap { v -> (v as? ViewGroup)?.let { g -> List(g.childCount, g::getChildAt) }.orEmpty() }.ifEmpty { null } }
    .flatten().firstOrNull { it is PlainSheet } as PlainSheet?

internal fun BrowserActivity.menu(): PlainMenu? = screen.let { screen -> List(screen.childCount, screen::getChildAt) }.firstNotNullOfOrNull { it as? PlainMenu }

/** What the next window has as its first frame is drawn. */
internal class FirstFrameLook : Application.ActivityLifecycleCallbacks {
    var hadBar: Boolean? = null
        private set
    var typed: String? = null
        private set

    fun <T> during(work: () -> T): T {
        val app = instrumentation.targetContext.applicationContext as Application
        app.registerActivityLifecycleCallbacks(this)
        return try { work() } finally { app.unregisterActivityLifecycleCallbacks(this) }
    }

    override fun onActivityPostCreated(activity: Activity, savedInstanceState: Bundle?) {
        val window = activity as? BrowserActivity ?: return
        window.window.decorView.viewTreeObserver.addOnDrawListener {
            if (hadBar != null) return@addOnDrawListener
            hadBar = window.findViewById<View>(Shell.id.browserAddress).run { isShown && width > 0 && height > 0 }
            typed = window.typed
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}

/** An app that starts with nothing opens to search, and a test's page comes past the field, straight into the store. While the field is open the bar is not there, and hears of nothing. */
internal fun BrowserActivity.leaveField() {
    fun isOpen() = findViewById<View>(Shell.id.browserField)?.isShown == true
    onMain { if (isOpen()) onBackPressedDispatcher.onBackPressed() }
    eventually("the field has gone") { true.takeIf { !isOpen() } }
}

internal fun BrowserActivity.openSheet() {
    onMain { findViewById<View>(Shell.id.browserMore).performClick() }
    eventually("the sheet is open", ::whatLiesOver) { true.takeIf { sheet()?.isOpen == true } }
}

/** For a red: More opens nothing under what lies over the bar. Main thread. */
private fun BrowserActivity.whatLiesOver(): String {
    val state = windows.store.selectedTabID(id)?.let { (application as PlainApplication).services.browser().pages.tab(it)?.state?.value }
    return "the field ${findViewById<View>(Shell.id.browserField)?.isShown}, the menu ${menu()?.isOpen}, keys ${hasWindowFocus()}, private $showsPrivate, loading ${state?.isLoading}, ${state?.failure}, says ${findViewById<TextView>(Shell.id.pageStateMessage)?.takeIf(View::isShown)?.text}"
}

/** This node and all below it. Compose answers no search by text, only node by node. */
internal fun AccessibilityNodeInfo.all(): Sequence<AccessibilityNodeInfo> = sequence {
    yield(this@all)
    for (index in 0 until childCount) getChild(index)?.let { yieldAll(it.all()) }
}

/** Presses what has this id in the sheet, once it is there and awake. */
internal fun pressInSheet(id: String) {
    val found = waitFor {
        // What was read before may be old: Compose need not tell this reader of every change.
        automation.clearCache()
        automation.rootInActiveWindow?.all()?.firstOrNull { it.viewIdResourceName == id && it.isEnabled }
    }
    check(checkNotNull(found) { "no $id among ${automation.rootInActiveWindow?.all()?.mapNotNull { it.viewIdResourceName }?.toList()}" }.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { id }
}

/** The field in Compose, as a screen reader finds it. Compose puts the name of a field on a node of its own below it. */
internal fun BrowserActivity.sheetField(): AccessibilityNodeInfo = checkNotNull(waitFor {
    // What was read before may be old: Compose need not tell this reader of every change.
    automation.clearCache()
    val name = getString(Words.string.s_address_56ef8f20)
    automation.rootInActiveWindow?.takeIf { it.packageName == packageName }?.all()?.firstOrNull { node ->
        node.isEditable && node.viewIdResourceName?.endsWith("browserField") != true && node.all().any { "${it.contentDescription}" == name }
    }
}) { "no field in the sheet" }

/** A row of the open menu. Null: it has none with this [id]. Main thread. */
internal fun BrowserActivity.menuRow(id: String): View? {
    fun find(view: View): View? = if (view.createAccessibilityNodeInfo().viewIdResourceName == id) view else (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) } }
    return menu()?.takeIf { it.isOpen }?.let(::find)
}

internal fun BrowserActivity.typeInSheet(text: String) {
    check(sheetField().performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }))
    checkNotNull(waitFor { true.takeIf { "${sheetField().text}" == text } }) { "the sheet's field says \"${sheetField().text}\", not \"$text\"" }
}

internal fun comeToFront(window: BrowserActivity) {
    window.getSystemService(ActivityManager::class.java).appTasks.first { it.taskInfo?.taskId == window.taskId }.moveToFront()
    eventually("the window is back") { true.takeIf { window.hasWindowFocus() } }
}

/** The window goes over to a private tab, as when the person opens one. */
internal fun BrowserActivity.goPrivate() = goOver(isPrivate = true)

/** To a new tab of the other kind, and so to another screen. */
internal fun BrowserActivity.goOver(isPrivate: Boolean) {
    val before = onMain { screen }
    onMain { windows.store.open(window = id, isPrivate = isPrivate) }
    eventually("the other screen, private: $isPrivate", { "private: $showsPrivate, ${lifecycle.currentState}" }) { true.takeIf { screen !== before } }
}

/** Keeps every thread busy that could open the database, until the latch is counted down. */
internal fun holdUp(): CountDownLatch {
    val threads = maxOf(2, Runtime.getRuntime().availableProcessors())
    val busy = CountDownLatch(threads)
    val isOver = CountDownLatch(1)
    repeat(threads) { val _ = CoroutineScope(Job() + Dispatchers.Default).launch { busy.countDown(); isOver.await() } }
    busy.await()
    return isOver
}

/** The Activity that Android has made in the place of this one. */
internal fun BrowserActivity.madeAnew(): BrowserActivity {
    onMain { recreate() }
    val next = eventually("the next Activity") { (windows.live(id) as BrowserActivity?)?.takeIf { it !== this } }
    eventually("its first frame") { true.takeIf { next.firstFrame.isDrawn } }
    return next
}

/** The same, and what Android kept of it names [window]. */
internal fun BrowserActivity.madeAnewAs(window: WindowID): BrowserActivity {
    val app = instrumentation.targetContext.applicationContext as Application
    var next: BrowserActivity? = null
    val names = object : Watch() {
        override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
            if (activity is BrowserActivity && savedInstanceState != null) WindowState.writeIdentity(SavedWindow(window, isPrivate = false), savedInstanceState)
        }

        override fun onActivityCreated(activity: Activity, state: Bundle?) { next = activity as? BrowserActivity }
    }
    app.registerActivityLifecycleCallbacks(names)
    try {
        onMain { recreate() }
        return eventually("its first frame") { next?.takeIf { it.firstFrame.isDrawn } }
    } finally { app.unregisterActivityLifecycleCallbacks(names) }
}

/** The floor of scripts/lib/web_floor.py: Plain opens no page below it. */
private const val WEB_FLOOR = 147

/** For a test that needs a page: a phone with an older WebView skips it, and says why. */
internal fun assumePagesOpen() {
    val said = shell("dumpsys webviewupdate").lineSequence().firstOrNull { "Current WebView package" in it }.orEmpty().trim()
    val version = checkNotNull(Regex(", (\\d+)\\.").find(said)) { "the device does not say which WebView it has: '$said'" }.groupValues[1].toInt()
    assumeTrue("Plain opens a page from WebView $WEB_FLOOR on, and this is $said", version >= WEB_FLOOR)
}

internal open class Watch : Application.ActivityLifecycleCallbacks {
    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}

internal fun words(view: View): List<String> =
    listOfNotNull((view as? TextView)?.text?.toString()) + (view as? ViewGroup)?.let { group -> List(group.childCount, group::getChildAt).flatMap(::words) }.orEmpty()
