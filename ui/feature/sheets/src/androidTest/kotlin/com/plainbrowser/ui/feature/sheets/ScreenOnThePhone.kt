package com.plainbrowser.ui.feature.sheets

import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.designsystem.PlainSheet
import com.plainbrowser.ui.designsystem.SheetContent
import com.plainbrowser.ui.designsystem.SheetStop
import com.plainbrowser.ui.designsystem.withPrivateLook
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/**
 * A screen in its sheet, by what TalkBack finds and by a finger. It touches no setting of the phone.
 *
 * @param folder the screen's name, and that of the app's folder for its pictures
 * @param rows the id of its rows
 */
abstract class ScreenOnThePhone(private val folder: String, private val rows: String) {
    protected val instrumentation: Instrumentation get() = InstrumentationRegistry.getInstrumentation()
    protected val scope = CoroutineScope(Dispatchers.Main.immediate + Job())
    @After fun end() = scope.cancel()

    /** The width of the window in dp, if not the phone's own. */
    protected var windowWidth: Int? = null

    protected val asked = ArrayList<String>()
    protected val actions = object : PageListActions {
        override fun open(url: String) { asked += "open $url" }
        override fun copy(url: String) { asked += "copy $url" }
        override fun done() { asked += "done" }
    }

    protected fun <T> onMain(work: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(work) }
        return result!!.getOrThrow()
    }

    protected fun <T : Any> waitFor(what: String, value: () -> T?): T {
        val end = System.nanoTime() + 10_000_000_000
        while (System.nanoTime() < end) {
            value()?.let { return it }
            // Another process is asked, and it tells nobody when it has changed.
            Thread.sleep(16)
        }
        error("$what did not come: ${said()}")
    }
    protected fun until(what: String, holds: () -> Boolean) { val _ = waitFor(what) { true.takeIf { holds() } } }

    /**
     * @param isDark null: as the app is, also when that changes
     * @param content the screen's content, in a window that looks as asked
     */
    protected fun inSheet(isDark: Boolean?, isPrivate: Boolean, language: String, fontScale: Float, content: (Context, PlainMenu) -> SheetContent, test: (ComponentActivity) -> Unit) {
        // An intent of its own each time: for the same one Android brings the window that is there to the front and opens none over it.
        val intent = Intent(instrumentation.targetContext, ComponentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).setIdentifier("${UUID.randomUUID()}")
        val activity = instrumentation.startActivitySync(intent) as ComponentActivity
        try {
            val sheet = onMain {
                activity.window.setDecorFitsSystemWindows(false)
                val place = (if (isDark == null) activity else activity.looking(isDark, language, fontScale)).withPrivateLook(isPrivate)
                val menu = PlainMenu(place)
                val sheet = PlainSheet(place, content(place, menu), listOf(SheetStop.Large), folder)
                activity.setContentView(FrameLayout(place).apply {
                    addView(View(place).apply { setBackgroundColor(if (isDark == true || isPrivate) 0xFF303030.toInt() else 0xFFFFFFFF.toInt()) })
                    addView(sheet)
                    addView(menu, FrameLayout.LayoutParams(-1, -1))
                }, FrameLayout.LayoutParams(windowWidth?.let { (it * activity.resources.displayMetrics.density).toInt() } ?: -1, -1))
                sheet
            }
            until("the window") { onMain { activity.hasWindowFocus() && (sheet.parent as View).height > 0 } }
            onMain { sheet.open() }
            // A question that it opens with stands in a window of its own, and hides the screen from TalkBack.
            until("the screen") { byId(folder).isNotEmpty() || onMain { !activity.hasWindowFocus() } }
            rests(sheet)
            test(activity)
        } finally { onMain { activity.finish() } }
    }

    protected fun rests(sheet: PlainSheet) {
        var last = Float.NaN
        var same = 0
        until("its rest") {
            val at = onMain { sheet.getChildAt(1).translationY }
            same = if (at == last) same + 1 else 0
            last = at
            same > 12
        }
    }

    /** Over the activity itself: a question's window needs its token. */
    protected fun Context.looking(isDark: Boolean, language: String, scale: Float): Context = ContextThemeWrapper(this, android.R.style.Theme_DeviceDefault_NoActionBar).apply {
        applyOverrideConfiguration(Configuration().apply {
            uiMode = if (isDark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            setLocale(Locale.forLanguageTag(language))
            fontScale = scale
        })
    }

    // --- What TalkBack finds ---

    protected fun AccessibilityNodeInfo.all(): Sequence<AccessibilityNodeInfo> = sequence {
        yield(this@all)
        for (at in 0 until childCount) getChild(at)?.let { yieldAll(it.all()) }
    }
    protected fun nodes(): List<AccessibilityNodeInfo> {
        instrumentation.uiAutomation.clearCache()
        return instrumentation.uiAutomation.rootInActiveWindow?.all()?.toList().orEmpty()
    }
    protected fun words(text: String) = nodes().filter { "${it.text}" == text || "${it.contentDescription}" == text }
    protected fun said() = nodes().mapNotNull { (it.text ?: it.contentDescription)?.toString() }
    protected fun byId(id: String) = nodes().filter { it.viewIdResourceName == id }
    protected fun AccessibilityNodeInfo.presses(): AccessibilityNodeInfo = generateSequence(this) { it.parent }.first { it.isClickable }
    /** A heading may say the same word as a row of a menu: what takes a press is meant. */
    protected fun press(text: String) = check(waitFor(text) { words(text).firstOrNull { word -> generateSequence(word) { it.parent }.any { it.isClickable } } }.presses().performAction(AccessibilityNodeInfo.ACTION_CLICK)) { text }
    protected fun row(title: String) = waitFor(title) { byId(rows).firstOrNull { row -> row.all().any { "${it.text}" == title } } }
    protected fun has(text: String) = until(text) { words(text).isNotEmpty() }
    protected fun hasNot(text: String) = until("$text gone") { words(text).isEmpty() }

    /** Where the row lies once it lies still: one that was marked goes to another part of its list. */
    private fun rests(title: String): Rect {
        var last = Rect()
        var same = 0
        return waitFor("$title at rest") {
            val now = Rect().also(row(title)::getBoundsInScreen)
            same = if (now == last) same + 1 else 0
            last = now
            now.takeIf { same > 12 }
        }
    }

    /** Holds the row: its menu says [items] from above down, and stands beside the row, which stays to be seen. */
    protected fun holds(title: String, vararg items: String) {
        val held = rests(title)
        assertTrue(row(title).performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))
        for (item in items) has(item)
        frames()
        val places = items.map { item -> Rect().also(words(item).first { it.isVisibleToUser }::getBoundsInScreen) }
        assertEquals(items.toList(), items.indices.sortedBy { places[it].top }.map { items[it] })
        for ((item, place) in items.zip(places)) assertFalse("$item beside the row: $place, $held", Rect.intersects(held, place))
    }

    /** A finger on the row's middle that goes [by] of its width. */
    protected fun drags(row: AccessibilityNodeInfo, by: Float, ends: Int = MotionEvent.ACTION_UP) {
        val place = Rect().also(row::getBoundsInScreen)
        val from = if (by < 0) place.right - place.width() * 0.15f else place.left + place.width() * 0.15f
        goes(from, place.exactCenterY(), from + place.width() * by, place.exactCenterY(), ends)
    }

    /** From just beside Back's zone at the right edge to the left edge of the screen, over nearly all of the row at [place]. */
    protected fun pullsAcross(place: Rect, density: Float, ends: Int = MotionEvent.ACTION_UP, lift: Float = 1f, isTold: Boolean = false, holds: () -> Unit = {}) =
        goes(place.right - 20 * density, place.exactCenterY(), 2 * density, place.exactCenterY(), ends, lift = lift, isTold = isTold, holds = holds)

    /**
     * @param ends [MotionEvent.ACTION_CANCEL]: Android takes the gesture away, and no finger lifts
     * @param second where a second finger comes down beside the first once that rests, and how far it goes down before it lifts again
     * @param lift the part of the way where it lifts, back from the end
     * @param isTold moves lead back there; else only the lift itself says so
     * @param holds runs before that
     */
    protected fun goes(fromX: Float, fromY: Float, toX: Float, toY: Float, ends: Int = MotionEvent.ACTION_UP, second: Pair<Float, Float>? = null, lift: Float = 1f, isTold: Boolean = false, holds: () -> Unit = {}) {
        val down = SystemClock.uptimeMillis()
        fun touch(action: Int, part: Float) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, fromX + (toX - fromX) * part, fromY + (toY - fromY) * part, 0).run {
            source = InputDevice.SOURCE_TOUCHSCREEN
            assertTrue(instrumentation.uiAutomation.injectInputEvent(this, true))
            recycle()
        }
        // The speed of a finger, and none at its lift.
        fun paces() = Thread.sleep(16)
        lifts({ touch(MotionEvent.ACTION_CANCEL, 1f) }) {
            touch(MotionEvent.ACTION_DOWN, 0f)
            for (step in 1..20) {
                touch(MotionEvent.ACTION_MOVE, step / 20f)
                paces()
            }
            repeat(8) { touch(MotionEvent.ACTION_MOVE, 1f); paces() }
            second?.let { (y, by) ->
                fun both(action: Int, at: Float) {
                    val fingers = Array(2) { id -> MotionEvent.PointerProperties().also { it.id = id; it.toolType = MotionEvent.TOOL_TYPE_FINGER } }
                    val places = listOf(toY, at).map { place -> MotionEvent.PointerCoords().also { it.x = toX; it.y = place; it.pressure = 1f; it.size = 1f } }.toTypedArray()
                    MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 2, fingers, places, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0).run {
                        assertTrue(instrumentation.uiAutomation.injectInputEvent(this, true))
                        recycle()
                    }
                    paces()
                }
                val other = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
                both(MotionEvent.ACTION_POINTER_DOWN or other, y)
                for (step in 1..20) both(MotionEvent.ACTION_MOVE, y + by * step / 20)
                both(MotionEvent.ACTION_POINTER_UP or other, y + by)
            }
            holds()
            if (isTold) for (step in 1..10) { touch(MotionEvent.ACTION_MOVE, 1 + (lift - 1) * step / 10); paces() }
        }
        touch(ends, lift)
    }

    /** A finger that a red case leaves on the screen makes Android refuse every touch of the cases behind it. */
    private fun lifts(cancel: () -> Unit, gesture: () -> Unit) = try { gesture() } catch (red: Throwable) {
        val _ = runCatching(cancel)
        throw red
    }

    /** A finger on the row's middle that goes quickly through the places [by], parts of its width, then stands still without a word for [still] and lifts. */
    protected fun dragsAndRests(row: AccessibilityNodeInfo, vararg by: Float, still: Long) {
        val place = Rect().also(row::getBoundsInScreen)
        val from = if (by.first() < 0) place.right - place.width() * 0.15f else place.left + place.width() * 0.15f
        val down = SystemClock.uptimeMillis()
        // Each move says 8 ms, however long the device takes to hear it: else a slow one has no speed to forget.
        var time = down
        fun touch(action: Int, part: Float) = MotionEvent.obtain(down, time, action, from + place.width() * part, place.exactCenterY(), 0).run {
            source = InputDevice.SOURCE_TOUCHSCREEN
            assertTrue(instrumentation.uiAutomation.injectInputEvent(this, true))
            recycle()
        }
        var at = 0f
        lifts({ touch(MotionEvent.ACTION_CANCEL, at) }) {
            touch(MotionEvent.ACTION_DOWN, 0f)
            for (next in by) {
                for (step in 1..6) { Thread.sleep(8); time += 8; touch(MotionEvent.ACTION_MOVE, at + (next - at) * step / 6) }
                at = next
            }
        }
        Thread.sleep(still)
        time += 8 + still
        touch(MotionEvent.ACTION_UP, at)
    }

    protected fun tapOn(x: Int, y: Int) {
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x.toFloat(), y.toFloat(), 0).run {
            source = InputDevice.SOURCE_TOUCHSCREEN
            assertTrue(instrumentation.uiAutomation.injectInputEvent(this, true))
            recycle()
        }
    }

    /** Time for a motion, whose end nothing tells to a test outside of it. */
    protected fun frames() = repeat(40) { val _ = onMain { }; Thread.sleep(16) }

    /** The pixels of [place] on the screen. */
    protected fun shot(place: Rect): IntArray {
        val all = instrumentation.uiAutomation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)
        return IntArray(place.width() * place.height()).also { all.getPixels(it, 0, place.width(), place.left, place.top, place.width(), place.height()) }
    }

    /** From the first to the last pixel of [color] in the line at [y] of the screen, in pixels from the left side of [place]. */
    protected fun span(place: Rect, y: Int, color: Int): IntRange {
        val line = shot(Rect(place.left, y, place.right, y + 1)).map { it and 0xFFFFFF }
        return line.indexOf(color)..line.lastIndexOf(color)
    }

    /** From the first to the last column of [place] in which something is ink. */
    protected fun inkWidth(place: Rect, isInk: (red: Int, green: Int, blue: Int) -> Boolean): Int {
        val columns = shot(place).withIndex().filter { (_, color) -> isInk(color shr 16 and 255, color shr 8 and 255, color and 255) }.map { it.index % place.width() }
        assertTrue("no ink", columns.isNotEmpty())
        return columns.max() - columns.min() + 1
    }

    /** How many pixels of [place] are within one step of each of [colors], given as 0xRRGGBB. */
    protected fun pixels(place: Rect, vararg colors: Int): List<Int> {
        val all = shot(place)
        return colors.map { color -> all.count { pixel -> listOf(16, 8, 0).all { at -> Math.abs((pixel shr at and 0xFF) - (color shr at and 0xFF)) <= 1 } } }
    }

    /** The screen once two pictures in a row are the same: nothing on it moves or fades any more. */
    private fun atRest(): Bitmap {
        var last = instrumentation.uiAutomation.takeScreenshot()
        repeat(10) {
            frames()
            val next = instrumentation.uiAutomation.takeScreenshot()
            if (next.sameAs(last)) return next
            last = next
        }
        throw AssertionError("the screen does not come to rest")
    }

    /**
     * Of the whole screen: a question stands in a window of its own.
     *
     * @param turns something on it never rests, as a sign that turns
     */
    protected fun picture(activity: ComponentActivity, name: String, turns: Boolean = false) {
        assertFalse(activity.isFinishing)
        val pictures = File(instrumentation.targetContext.getExternalFilesDir(null), folder).apply { mkdirs() }
        File(pictures, "$name.png").outputStream().use { (if (turns) instrumentation.uiAutomation.takeScreenshot() else atRest()).compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
