package com.plainbrowser.ui.designsystem.compose

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Rect
import android.os.SystemClock
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.testing.phone.MovingFrames
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.ui.designsystem.Haptics
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.designsystem.PlainSheet
import com.plainbrowser.ui.designsystem.SheetContent
import com.plainbrowser.ui.designsystem.SheetForm
import com.plainbrowser.ui.designsystem.SheetStop
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The sheet with a real display, real insets, the phone's own keyboard and touches. */
@RunWith(AndroidJUnit4::class)
class SheetOnThePhoneTest {
    @get:Rule val byDay = PhoneByDay()
    @get:Rule val motion = PhoneInMotion()

    /** A field and [count] rows that scroll. It counts its layouts, and remembers the foot it was given. */
    private class Content(context: Context, count: Int) : SheetContent {
        private val density = context.resources.displayMetrics.density
        var layouts = 0
        val feet = mutableListOf<Int>()
        val field = EditText(context).apply { hint = "Field" }
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(field, LinearLayout.LayoutParams(-1, (56 * density).toInt()))
            repeat(count) { at -> addView(TextView(context).apply { text = "Row $at" }, LinearLayout.LayoutParams(-1, (56 * density).toInt())) }
        }
        val list = object : ScrollView(context) {
            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { layouts++; super.onLayout(changed, l, t, r, b) }
        }.apply { isNestedScrollingEnabled = true; clipToPadding = false; addView(rows) }
        override val view: View = list
        override fun setFoot(pixels: Int) { feet += pixels; list.setPadding(0, 0, 0, pixels) }
    }

    private class Page(val activity: Activity, val frame: FrameLayout, val behind: View, val sheet: PlainSheet, val content: Content, val seen: MutableList<String>) {
        /** Lifts the finger that is down, if one is. */
        var lift: (() -> Unit)? = null
        var taps = 0
        var closed = 0
        val felt = mutableListOf<HapticKind>()
        val panel: View get() = sheet.getChildAt(1)
        val density = activity.resources.displayMetrics.density
    }

    private fun withSheet(stops: List<SheetStop>, rows: Int = 40, isMirrored: Boolean = false, isOpen: Boolean = true, form: SheetForm = SheetForm.Edge, test: (Page) -> Unit) = inWindow { activity ->
        val page = onMain {
            activity.window.setDecorFitsSystemWindows(false)
            val seen = mutableListOf<String>()
            val frame = object : FrameLayout(activity) {
                override fun dispatchTouchEvent(event: MotionEvent): Boolean { seen += "${event.actionMasked}:${event.y.toInt()}"; return super.dispatchTouchEvent(event) }
            }.apply { setBackgroundColor(Color.WHITE); layoutDirection = if (isMirrored) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR }
            val behind = View(activity).apply { contentDescription = "The page" }
            val content = Content(activity, rows)
            val sheet = PlainSheet(activity, content, stops, "Settings", form)
            frame.addView(behind)
            frame.addView(sheet)
            activity.setContentView(frame)
            Page(activity, frame, behind, sheet, content, seen).also { page ->
                behind.setOnClickListener { page.taps++ }
                sheet.closed = { page.closed++ }
                sheet.feel = { page.felt += it }
            }
        }
        eventually("laid out", true) { page.behind.height > 0 && page.frame.windowVisibility == View.VISIBLE && page.frame.hasWindowFocus() }
        if (isOpen) { onMain { page.sheet.open() }; page.rests("open") }
        // One that a failed test left on the glass would make the phone refuse every finger after it.
        try { test(page) } finally { runCatching { page.lift?.invoke() } }
    }

    private fun Page.top() = onMain { panel.translationY }
    private fun Page.rests(what: String) {
        var before = Float.NaN
        var same = 0
        eventually("$what: it rests", true) { same = if (panel.translationY == before && panel.width > 0) same + 1 else 0; before = panel.translationY; same > 12 }
    }

    /** The ways a touch can come: from a test without a source, as a touchscreen's, and through the phone's own input. */
    private enum class Way { Bare, Screen, Phone }

    /** The pace of a finger, no wait for something to happen. Never ahead of its own time: the phone would keep it back. */
    private fun waitsFor(at: Long) = SystemClock.sleep(maxOf(0, at - SystemClock.uptimeMillis()))

    private fun Page.touch(action: Int, y: Float, from: Long, x: Float = frame.width / 4f, at: Long = SystemClock.uptimeMillis(), way: Way = Way.Screen) {
        waitsFor(at)
        val event = MotionEvent.obtain(from, at, action, x, y, 0)
        if (way != Way.Bare) event.source = InputDevice.SOURCE_TOUCHSCREEN
        if (way == Way.Phone) {
            val place = onMain { IntArray(2).also(frame::getLocationOnScreen) }
            event.offsetLocation(place[0].toFloat(), place[1].toFloat())
            assertTrue("the phone takes the touch", instrumentation.uiAutomation.injectInputEvent(event, true))
        } else onMain { frame.dispatchTouchEvent(event) }
        event.recycle()
        lift = if (action == MotionEvent.ACTION_UP) null else { { touch(MotionEvent.ACTION_UP, y, from, x, way = way) } }
    }

    /** Until the list stands: a scroll that goes on by itself would undo a new place. */
    private fun Page.listStands() {
        var before = -1
        var same = 0
        eventually("the list stands", true) { same = if (content.list.scrollY == before) same + 1 else 0; before = content.list.scrollY; same > 12 }
    }

    /** A finger from [from] to [to] in so many frames; [hold]: it stands still before it lifts. @return when it came down */
    private fun Page.swipe(from: Float, to: Float, frames: Int, hold: Boolean = true, lifts: Boolean = true, way: Way = Way.Screen, x: Float = frame.width / 4f): Long {
        val start = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, from, start, x, way = way)
        for (at in 1..frames) { touch(MotionEvent.ACTION_MOVE, from + (to - from) * at / frames, start, x, way = way); frames(1) }
        if (hold) repeat(12) { touch(MotionEvent.ACTION_MOVE, to, start, x, way = way); frames(1) }
        if (lifts) touch(MotionEvent.ACTION_UP, to, start, x, way = way)
        return start
    }

    /**
     * A quick finger, [by] in 40 ms, whose events are 8 ms apart by their own times, as a screen's are. Times taken as the test runs jump by a frame or two, and
     * the speed that Android finds in five such events goes from far over the limit of a flick to far under it.
     */
    private fun Page.flick(from: Float, by: Float, way: Way) {
        val start = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, from, start, at = start, way = way)
        for (at in 1..5) touch(MotionEvent.ACTION_MOVE, from + by * at / 5, start, at = start + 8 * at, way = way)
        touch(MotionEvent.ACTION_UP, from + by, start, at = start + 44, way = way)
    }

    private fun Page.tap(y: Float) { val from = SystemClock.uptimeMillis(); touch(MotionEvent.ACTION_DOWN, y, from); touch(MotionEvent.ACTION_UP, y, from); frames(2) }
    private fun Page.head() = top() + 20 * density
    private val both = listOf(SheetStop.Medium, SheetStop.Large)

    @Test fun itStandsAtItsStopsAndAFingerTakesItBetweenThem() = withSheet(both) { page ->
        val height = page.frame.height
        assertEquals("half", height / 2f, page.top(), 1f)
        val scrolled = onMain { page.content.list.scrollY }
        page.swipe(page.head(), 200f, frames = 12)
        page.rests("large")
        assertEquals(SheetStop.Large, onMain { page.sheet.stop })
        assertTrue("${page.top()}", page.top() < height / 5f)
        page.swipe(page.head(), height * 0.55f, frames = 12)
        page.rests("medium")
        assertEquals(SheetStop.Medium, onMain { page.sheet.stop })
        assertEquals(scrolled, onMain { page.content.list.scrollY })
        page.swipe(page.head(), height * 0.95f, frames = 12)
        eventually("gone", View.GONE) { page.sheet.visibility }
        assertEquals(listOf(1, 0), onMain { listOf(page.closed, page.taps) })
    }

    /** The pin's SheetDragTests: the finger drags one picture, and nothing in it is laid out. */
    @Test fun underAFingerNothingIsLaidOut() = withSheet(both) { page ->
        val before = onMain { page.content.layouts }
        page.swipe(page.head(), page.head() - 300, frames = 30, lifts = false)
        assertEquals(before, onMain { page.content.layouts })
        assertEquals("the edge is with the finger", page.frame.height / 2f - 300, page.top(), 20 * page.density)
    }

    @Test fun aFlickClosesIt() {
        for (way in Way.entries) withSheet(listOf(SheetStop.Fitted), rows = 4) { page ->
            // Less than half of its height, so only the speed can close it.
            page.flick(page.head(), 90 * page.density, way)
            assertFalse("$way: on its way out", onMain { page.sheet.isOpen })
            eventually("$way: gone", View.GONE) { page.sheet.visibility }
            assertEquals(1, page.closed)
        }
    }

    @Test fun aFittedOneIsAsHighAsItsContent() = withSheet(listOf(SheetStop.Fitted), rows = 4) { page ->
        val bar = onMain { page.frame.rootWindowInsets.getInsets(WindowInsets.Type.systemBars()).bottom }
        assertEquals(page.frame.height - 5 * (56 * page.density).toInt() - bar.toFloat(), page.top(), 2f)
        assertFalse("nothing to scroll", onMain { page.content.list.canScrollVertically(1) })
    }

    /** Measured on the iPhone's Settings: how far in from both sides the sheet begins, so many dp under its top. What scrolls there is cut as the paper is. */
    @Test fun anEdgeSheetsUpperCornersBendAsTheIPhones() = withSheet(listOf(SheetStop.Large)) { page ->
        onMain { page.content.list.setBackgroundColor(Color.RED) }
        instrumentation.waitForIdleSync()
        val (x, top) = onMain { IntArray(2).also(page.frame::getLocationOnScreen).let { it[0] to it[1] + page.panel.translationY.roundToInt() } }
        val wide = onMain { page.frame.width }
        val corners = mapOf(1 to 31.0f, 2 to 26.3f, 4 to 21.0f, 7 to 15.7f, 10 to 12.0f, 15 to 7.7f, 20 to 4.3f, 25 to 2.7f, 30 to 1.3f, 35 to 0.7f)
        fun Bitmap.wrong(): List<String> {
            val ground = getPixel(x + wide / 2, top - 8)
            fun isPage(pixel: Int) = listOf(0, 8, 16).sumOf { abs((pixel shr it and 255) - (ground shr it and 255)) } < 30
            return corners.flatMap { (under, inwards) ->
                val y = top + (under * page.density).roundToInt()
                val left = (0 until wide / 2).first { !isPage(getPixel(x + it, y)) } / page.density
                val right = (0 until wide / 2).first { !isPage(getPixel(x + wide - 1 - it, y)) } / page.density
                listOf("left" to left, "right" to right).filter { abs(it.second - inwards) > if (under < 4) 2.5f else 1.3f }.map { "$under under the top, ${it.first}: ${it.second} for $inwards" }
            }
        }
        eventually("as the iPhone's", emptyList<String>()) { instrumentation.uiAutomation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false).wrong() }
    }

    private fun floating(rows: Int = 6, isOpen: Boolean = true, test: (Page) -> Unit) = withSheet(listOf(SheetStop.Fitted), rows, isOpen = isOpen, form = SheetForm.Floating, test = test)

    /** What the paper is cut to, in the sheet's own pixels, and how round. */
    private fun Page.card() = onMain {
        val outline = Outline().also { panel.outlineProvider.getOutline(panel, it) }
        val card = Rect().also { assertTrue("one round shape", outline.getRect(it)) }
        card.offset(panel.left, panel.translationY.roundToInt())
        card to outline.radius / density
    }

    /** 8 free at both sides and under it, and round all about. Its content has what is left, and ends over what the system takes at the foot. */
    @Test fun aFloatingOneKeepsThePageInSightAllAround() = floating { page ->
        val gap = (8 * page.density).roundToInt()
        val (card, corner) = page.card()
        assertEquals(listOf(gap, page.frame.width - gap, page.frame.height - gap), listOf(card.left, card.right, card.bottom))
        assertEquals(20f, corner, 0.01f)
        val bar = onMain { page.frame.rootWindowInsets.getInsets(WindowInsets.Type.systemBars()).bottom }
        assertEquals("as high as its content", 7 * (56 * page.density).toInt() + bar, card.height())
        val last = page.content.rows.getChildAt(page.content.rows.childCount - 1)
        assertEquals("the last row", card.bottom - bar, onMain { IntArray(2).also(last::getLocationInWindow)[1] + last.height })
    }

    /** As on the iPhone: 150 of the finger are 51, its foot stays, and nothing in it is laid out. */
    @Test fun aFloatingOneGrowsAsItIsPulledUp() = floating { page ->
        val (card, _) = page.card()
        val before = onMain { page.content.layouts }
        val slop = onMain { android.view.ViewConfiguration.get(page.activity).scaledTouchSlop }
        page.swipe(page.head(), page.head() - 150 * page.density - slop, frames = 20, lifts = false)
        val (pulled, _) = page.card()
        assertEquals(51f, (card.top - pulled.top) / page.density, 1f)
        assertEquals("its foot", card.bottom, pulled.bottom)
        assertEquals(before, onMain { page.content.layouts })
        page.lift?.invoke()
        page.rests("back")
        assertEquals(card, page.card().first)
    }

    /** As on the iPhone: about 1.3 at each side and its head, 2 at its foot, and its line goes along. Nothing in it is laid out. */
    @Test fun aFloatingOneSwellsUnderAFingerAndShrinksAsItIsDragged() = floating { page ->
        val line = onMain { page.sheet.getChildAt(2) }
        val (rest, _) = page.card()
        fun grown(): List<Float> {
            val at = android.graphics.RectF(0f, 0f, rest.width().toFloat(), rest.height().toFloat()).also(page.panel.matrix::mapRect)
            return listOf(-at.left, at.right - rest.width(), rest.top - at.top, at.bottom - rest.bottom).map { (it / page.density * 10).roundToInt() / 10f }
        }
        val whole = listOf(1.3f, 1.3f, 1.3f, 2f)
        val layouts = onMain { page.content.layouts }
        assertEquals(listOf(0f, 0f, 0f, 0f), onMain { grown() })
        // On a row: the field at the head would bring the keyboard.
        val row = page.top() + 4.5f * 56 * page.density
        page.swipe(row, row, frames = 1, lifts = false)
        eventually("under a finger", whole) { grown() }
        assertEquals("its line too", onMain { page.panel.scaleX to page.panel.scaleY }, onMain { line.scaleX to line.scaleY })
        page.lift?.invoke()
        eventually("let go", 1f to 1f) { page.panel.scaleX to page.panel.scaleY }
        page.swipe(page.head(), page.head() + 60 * page.density, frames = 40, lifts = false)
        eventually("dragged, with the finger still on it", 1f to 1f) { page.panel.scaleX to page.panel.scaleY }
        assertEquals(layouts, onMain { page.content.layouts })
    }

    /** A finger whose end is never told: another window takes it, or the sheet goes under it. */
    @Test fun aFingerThatNeverLiftsLeavesNothingSwollen() = floating { page ->
        val line = onMain { page.sheet.getChildAt(2) }
        val none = listOf(1f, 1f, 1f, 1f)
        fun scales() = listOf(page.panel.scaleX, page.panel.scaleY, line.scaleX, line.scaleY)
        fun swells() {
            val row = page.top() + 4.5f * 56 * page.density
            page.swipe(row, row, frames = 1, lifts = false)
            eventually("the control: swollen", true) { scales().all { it > 1.003f } }
        }
        swells()
        onMain { page.sheet.dispatchWindowFocusChanged(false) }
        eventually("another window has it", none) { scales() }
        swells()
        // In one moment: with the next frame a hidden card would come to its rest by itself.
        assertEquals("the next opening", none, onMain { page.sheet.end(); page.sheet.open(); scales() })
        page.rests("again")
        assertEquals("at its rest", none, onMain { scales() })
        swells()
        onMain { page.sheet.close() }
        eventually("gone by itself", View.GONE) { page.sheet.visibility }
        assertEquals(none, onMain { scales() })
    }

    @Test fun withoutMotionAFloatingOneDoesNotSwell() = floating { page ->
        setMotion("0")
        eventually("motion is off", true) { MotionPolicy.reduces }
        page.swipe(page.head(), page.head(), frames = 1, lifts = false)
        frames(20)
        assertEquals(1f to 1f, onMain { page.panel.scaleX to page.panel.scaleY })
    }

    /** One on the window's edges never does. */
    @Test fun anEdgeSheetDoesNotSwell() = withSheet(listOf(SheetStop.Large)) { page ->
        page.swipe(page.head(), page.head(), frames = 1, lifts = false)
        frames(20)
        assertEquals(1f to 1f, onMain { page.panel.scaleX to page.panel.scaleY })
    }

    /** Down it goes as it is, its foot under the window's edge. */
    @Test fun aFloatingOneGoesDownWhole() = floating { page ->
        val (card, _) = page.card()
        page.swipe(page.head(), page.head() + 100 * page.density, frames = 20, lifts = false)
        val (pulled, _) = page.card()
        assertTrue("${pulled.top} under ${card.top}", pulled.top > card.top + 80 * page.density)
        assertEquals(listOf(card.left, card.right, card.height()), listOf(pulled.left, pulled.right, pulled.height()))
    }

    /** The strip under it is the page that it dims: a tap there closes it, and the page hears nothing. */
    @Test fun aTapUnderAFloatingOneClosesIt() = floating { page ->
        page.tap(page.frame.height - 3 * page.density)
        eventually("gone", View.GONE) { page.sheet.visibility }
        assertEquals(listOf(1, 0), onMain { listOf(page.closed, page.taps) })
    }

    /** A phone on its side: it floats there too, and takes four fifths of what the bar at the top and its gap leave. */
    @Test fun aFloatingOneFloatsInALowWindowToo() = floating(rows = 40, isOpen = false) { page ->
        onMain { page.sheet.open() }
        page.windowOf(640, 360)
        page.rests("open")
        val (card, _) = page.card()
        val gap = (8 * page.density).roundToInt()
        val (height, width) = onMain { page.sheet.height to page.sheet.width }
        val insets = onMain { page.frame.rootWindowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()) }
        assertEquals(listOf(gap, width - gap, height - gap), listOf(card.left, card.right, card.bottom))
        assertEquals((height - insets.top - gap - insets.bottom) * 0.8f + insets.bottom, card.height().toFloat(), 2f)
    }

    /** Over the keyboard its content ends where the keys begin, which cover the gap too. */
    @Test fun theKeyboardCoversTheGapOfAFloatingOne() = floating { page ->
        val keys = (300 * page.density).toInt()
        onMain { page.sheet.dispatchApplyWindowInsets(WindowInsets.Builder().setInsets(WindowInsets.Type.ime(), android.graphics.Insets.of(0, 0, 0, keys)).build()) }
        page.rests("over the keys")
        val (card, _) = page.card()
        assertEquals("its foot is where it was", page.frame.height - (8 * page.density).roundToInt(), card.bottom)
        val last = page.content.rows.getChildAt(page.content.rows.childCount - 1)
        assertEquals("the last row", (page.frame.height - keys).toFloat(), onMain { IntArray(2).also(last::getLocationInWindow)[1] + last.height }.toFloat(), 1f)
    }

    /** Nothing but its paper is over the foot, also with the head far over the window. */
    @Test fun howeverFarItIsPulledItsPaperGoesDownToItsFoot() = pulledFar(SheetForm.Floating)
    @Test fun howeverFarItIsPulledItsPaperGoesDownToTheWindowsEdge() = pulledFar(SheetForm.Edge)

    private fun pulledFar(form: SheetForm) = withSheet(listOf(SheetStop.Fitted), form = form) { page ->
        page.swipe(page.head(), -2000 * page.density, frames = 20, lifts = false)
        assertTrue("the control: the head is over the window by more than the gap: ${page.top()}", page.top() < -(form.gap + 1) * page.density)
        val foot = page.frame.height - form.gap * page.density
        assertTrue("paper to ${page.top() + page.panel.height} of $foot", page.top() + page.panel.height >= foot - 1)
    }

    /** Another window under a finger that holds the sheet past its end: the sheet stays where it is, and goes on from there. */
    @Test fun aWindowThatChangesUnderAFingerMakesNoJump() = floating { page ->
        val y = page.head() - 250 * page.density
        val start = page.swipe(page.head(), y, frames = 20, lifts = false)
        val before = page.top()
        page.windowOf((page.frame.width / page.density).roundToInt(), (page.frame.height / page.density).roundToInt() - 100)
        frames(2)
        assertEquals("the control: it stays", before, page.top(), 1f)
        page.touch(MotionEvent.ACTION_MOVE, y, start)
        assertEquals(before, page.top(), 1f)
        page.touch(MotionEvent.ACTION_UP, y, start)
    }

    /** The strip under it is the page also while the card comes back to its height. */
    @Test fun aTapUnderAFloatingOneThatMovesClosesIt() = floating { page ->
        val rest = page.top()
        page.swipe(page.head(), page.head() - 400 * page.density, frames = 12)
        val from = SystemClock.uptimeMillis()
        page.touch(MotionEvent.ACTION_DOWN, page.frame.height - 3 * page.density, from)
        assertTrue("it is still on its way: ${page.top()} over $rest", page.top() < rest - 2)
        page.touch(MotionEvent.ACTION_UP, page.frame.height - 3 * page.density, from)
        eventually("gone", View.GONE) { page.sheet.visibility }
        assertEquals(listOf(1, 0), onMain { listOf(page.closed, page.taps) })
    }

    /** A keyboard that covers no more than the gap takes nothing from the foot. */
    @Test fun aLowKeyboardLeavesTheLastRowOverTheSystemsBar() = floating(rows = 40) { page ->
        val bar = onMain { page.frame.rootWindowInsets.getInsets(WindowInsets.Type.systemBars()).bottom }
        onMain { page.sheet.dispatchApplyWindowInsets(WindowInsets.Builder().setInsets(WindowInsets.Type.ime(), android.graphics.Insets.of(0, 0, 0, (4 * page.density).toInt())).build()) }
        page.rests("over the keys")
        val last = page.content.rows.getChildAt(page.content.rows.childCount - 1)
        onMain { page.content.list.scrollTo(0, 1_000_000) }
        assertEquals(page.card().first.bottom - bar, onMain { IntArray(2).also(last::getLocationInWindow)[1] + last.height })
    }

    /** From a card in a wide window to a half of it that is clear, with its head at the same height: it is cut anew all the same. */
    @Test fun aCardThatBeginsToFloatInItsPlaceIsCutAnew() = withSheet(listOf(SheetStop.Fitted), rows = 0, isOpen = false, form = SheetForm.Floating) { page ->
        val gap = (8 * page.density).roundToInt()
        val height = (780 * page.density).toInt()
        // So high that the lower end of the one and the middle of the other give one place.
        val free = onMain { page.frame.rootWindowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()) }.let { height - it.top - it.bottom }
        val content = free - gap - ((free - 620 * page.density) / 2).roundToInt()
        // Wide before it opens: one that has floated before would still have the right end from then.
        page.windowOf(900, 780, isUp = false)
        onMain { page.content.field.layoutParams = page.content.field.layoutParams.also { it.height = content }; page.sheet.open() }
        page.rests("a card")
        assertEquals("a card", 540f, page.panel.width / page.density, 1f)
        val before = page.top()
        onMain { page.sheet.clearPart = Rect(0, 0, (400 * page.density).toInt(), page.sheet.height) }
        eventually("it floats", 384) { (page.panel.width / page.density).roundToInt() }
        frames(3)
        assertEquals("the control: at the same height", before, page.top(), 0f)
        assertEquals(height - gap, page.card().first.bottom)
    }

    @Test fun aTapBesideItClosesItAndNeverReachesThePage() = withSheet(both) { page ->
        page.tap(page.frame.height / 4f)
        eventually("gone", View.GONE) { page.sheet.visibility }
        assertEquals(listOf(1, 0), onMain { listOf(page.closed, page.taps) })
        page.tap(page.frame.height / 4f)
        assertEquals(1, onMain { page.taps })
    }

    /**
     * A tap in each frame of its way out. Thrown down close to the foot it is past the window's end long before its spring rests, and from then on the page has
     * the finger. Closed without a throw its edge is there to the end, and so is the sheet.
     */
    @Test fun thePageHasTheFingerOnceNothingOfTheSheetIsSeen() {
        for (isThrown in listOf(true, false)) withSheet(listOf(SheetStop.Fitted), rows = 4) { page ->
            var inSight = 0
            var outOfSight = 0
            val tapsEachFrame = object : Choreographer.FrameCallback {
                override fun doFrame(time: Long) {
                    if (page.sheet.visibility != View.VISIBLE) return
                    if (!page.sheet.isOpen) {
                        if (page.panel.translationY < page.frame.height) inSight++ else outOfSight++
                        val now = SystemClock.uptimeMillis()
                        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) MotionEvent.obtain(now, now, action, page.frame.width / 4f, page.frame.height / 4f, 0).run {
                            source = InputDevice.SOURCE_TOUCHSCREEN
                            page.frame.dispatchTouchEvent(this)
                            recycle()
                        }
                    }
                    Choreographer.getInstance().postFrameCallback(this)
                }
            }
            onMain { Choreographer.getInstance().postFrameCallback(tapsEachFrame) }
            if (isThrown) page.flick(page.head(), 200 * page.density, Way.Screen) else onMain { page.sheet.close() }
            eventually("gone", View.GONE) { page.sheet.visibility }
            // A click is told with a message of its own.
            frames(2)
            val (seen, unseen, taps) = onMain { listOf(inSight, outOfSight, page.taps) }
            note("the way out, thrown $isThrown: $seen taps while it was seen, $unseen after that, $taps at the page")
            assertTrue("thrown $isThrown: taps while it is seen", seen > 0)
            assertEquals("thrown $isThrown: some frames have nothing of it", isThrown, unseen > 0)
            assertEquals("thrown $isThrown: the page has those and no other", unseen, taps)
            assertEquals(1, onMain { page.closed })
        }
    }

    /** A report is on its way: no finger, tap or key takes the sheet, and the phone says that nothing happened. */
    @Test fun oneThatMayNotCloseStays() = withSheet(listOf(SheetStop.Fitted), rows = 4) { page ->
        onMain { page.sheet.canClose = false }
        val at = page.top()
        page.tap(100f)
        page.swipe(page.head(), page.frame.height - 10f, frames = 12)
        page.rests("back")
        onMain { page.sheet.backHeld(0.8f); assertFalse(page.sheet.askToClose()) }
        page.rests("still")
        assertEquals(at, page.top(), 0.5f)
        assertEquals(List(3) { HapticKind.NothingThere }, onMain { page.felt.toList() })
        assertEquals(0, page.closed)
    }

    /** A key has given its own answer to the hand. */
    @Test fun escapeIsNeverFelt() = withSheet(listOf(SheetStop.Fitted), rows = 4) { page ->
        onMain {
            Haptics.install(page.activity) { false }
            page.sheet.feel = { if (!Haptics.isSuppressed) page.felt += it }
            page.sheet.canClose = false
            page.escape()
            assertEquals(emptyList<HapticKind>(), page.felt.toList())
            assertFalse(page.sheet.askToClose())
            assertEquals("a finger's way out is", listOf(HapticKind.NothingThere), page.felt.toList())
        }
    }

    private fun Page.escape() { for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) sheet.dispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_ESCAPE)) }

    /**
     * One finger, down and up again over the list's end: first the list goes back to its top, then the sheet comes with the finger, and on the way up the
     * sheet is back before the list goes on. As far as the finger, and not a pixel further.
     */
    @Test fun aListAtItsTopHandsTheFingerOn() {
        for (way in Way.entries) withSheet(both) { page ->
            onMain { page.sheet.moveTo(SheetStop.Large); page.content.list.scrollTo(0, 300) }
            page.rests("$way: large")
            page.listStands()
            crossesTheEnd(page, way, scrolled = 300f) { page.content.list.scrollY.toFloat() }
            page.rests("$way: large again")
            assertEquals("$way", listOf(true, SheetStop.Large), onMain { listOf(page.sheet.isOpen, page.sheet.stop) })
        }
    }

    private fun crossesTheEnd(page: Page, way: Way, scrolled: Float, list: () -> Float) {
        val large = page.top()
        val from = page.frame.height * 0.35f
        val start = SystemClock.uptimeMillis()
        var y = from
        val places = mutableListOf<Pair<Int, Float>>()
        fun goes(to: Float) { val by = (to - y) / 16; repeat(16) { y += by; page.touch(MotionEvent.ACTION_MOVE, y, start, way = way); frames(1); places += onMain(list).toInt() to page.top() - large } }
        page.touch(MotionEvent.ACTION_DOWN, from, start, way = way)
        goes(from + 200)
        assertEquals("$way: the list first", large, page.top(), 1f)
        assertTrue("$way: ${onMain(list)}", onMain(list) in 100f - 24 * page.density..100f + 24 * page.density)
        goes(from + 700)
        val sheet = page.top() - large
        note("over the end, $way: the finger went 700, the list $scrolled, the sheet $sheet")
        assertEquals("$way: at its top", 0f, onMain(list), 1f)
        assertTrue("$way: the sheet $sheet", sheet in 400 - 24 * page.density..402f)
        places.clear()
        goes(from + 700 - sheet / 2)
        note("up again, $way: the list and the sheet after each move $places")
        assertEquals("$way: up, the sheet first", sheet / 2, page.top() - large, 8f)
        assertEquals("$way: the list waits for the sheet, $places", 0f, onMain(list), 0f)
        goes(from)
        assertEquals("$way: it is back", large, page.top(), 1f)
        assertTrue("$way: and the list goes on, ${onMain(list)}", onMain(list) > 100)
        page.touch(MotionEvent.ACTION_UP, y, start, way = way)
    }

    /** The same with a list in Compose, whose nested scroll comes to the sheet through Compose's bridge. */
    @Test fun aComposeListHandsTheFingerOn() = inWindow { activity ->
        val state = LazyListState()
        var begun = 0
        var ended = 0
        val page = onMain {
            activity.window.setDecorFitsSystemWindows(false)
            val frame = FrameLayout(activity)
            val content = ComposeSheetContent(activity, "sheet") { foot ->
                DisposableEffect(Unit) { begun++; onDispose { ended++ } }
                LazyColumn(Modifier.fillMaxSize(), state, PaddingValues(bottom = foot)) { items(60) { BasicText("Row $it", Modifier.height(56.dp)) } }
            }
            val sheet = PlainSheet(activity, content, listOf(SheetStop.Large), "Settings")
            frame.addView(sheet)
            activity.setContentView(frame)
            Page(activity, frame, frame, sheet, Content(activity, 0), mutableListOf())
        }
        try {
            eventually("laid out", true) { page.frame.height > 0 && page.frame.hasWindowFocus() }
            onMain { page.sheet.open() }
            page.rests("open")
            fun scrolled() = state.firstVisibleItemIndex * 56 * page.density + state.firstVisibleItemScrollOffset
            onMain { state.dispatchRawDelta(300f) }
            eventually("scrolled", true) { scrolled() > 298 }
            crossesTheEnd(page, Way.Phone, scrolled = 300f, ::scrolled)
            page.rests("large again")
            // What runs in the content ends with the sheet, before anybody hears that it is gone, and comes anew with the next opening.
            var endedBefore = -1
            onMain { page.sheet.closed = { endedBefore = ended }; page.sheet.close() }
            eventually("gone", View.GONE) { page.sheet.visibility }
            assertEquals(1, endedBefore)
            onMain { page.sheet.open() }
            page.rests("again")
            assertEquals(listOf(2, 1), onMain { listOf(begun, ended) })
        } finally { runCatching { page.lift?.invoke() } }
    }

    /** From the lower stop the sheet rises first; then the list goes, and a finger thrown down on a list in its middle leaves the sheet where it is. */
    @Test fun aListInItsMiddleKeepsTheFlick() = withSheet(both) { page ->
        page.swipe(page.frame.height * 0.8f, page.frame.height * 0.1f, frames = 20)
        page.rests("large")
        assertEquals(SheetStop.Large, onMain { page.sheet.stop })
        page.listStands()
        onMain { page.content.list.scrollTo(0, 800) }
        page.flick(page.frame.height * 0.4f, 90 * page.density, Way.Phone)
        // No finger alone brings it further than this. Where it is at the lift can be read only afterwards, and on a busy machine the flight is over by then.
        val byHand = 800 - 90 * page.density
        page.listStands()
        val stands = onMain { page.content.list.scrollY }
        assertTrue("the list flies on by itself: $byHand by hand, then $stands", stands < byHand - 30 * page.density)
        page.rests("still large")
        assertEquals(listOf(true, SheetStop.Large), onMain { listOf(page.sheet.isOpen, page.sheet.stop) })
    }

    /** The first of two fingers lifts: the other stands elsewhere, and the sheet stays where it is. From then on that one has it, its speed at the lift too. */
    @Test fun aSecondFingerMakesNoJump() = withSheet(both) { page ->
        val start = SystemClock.uptimeMillis()
        val speeds = VelocityTracker.obtain()
        fun send(action: Int, at: Long, vararg fingers: Pair<Int, Float>) {
            waitsFor(at)
            val ids = Array(fingers.size) { n -> MotionEvent.PointerProperties().apply { id = fingers[n].first; toolType = MotionEvent.TOOL_TYPE_FINGER } }
            val places = Array(fingers.size) { n -> MotionEvent.PointerCoords().apply { x = page.frame.width / 4f; y = fingers[n].second; pressure = 1f; size = 1f } }
            onMain { MotionEvent.obtain(start, at, action, fingers.size, ids, places, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0).run { speeds.addMovement(this); page.frame.dispatchTouchEvent(this); recycle() } }
        }
        val from = page.head()
        val low = page.frame.height * 0.7f
        send(MotionEvent.ACTION_DOWN, start, 0 to from)
        for (at in 1..5) send(MotionEvent.ACTION_MOVE, start + 8 * at, 0 to from - 20 * at)
        send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), start + 48, 0 to from - 100, 1 to low)
        val at = page.top()
        send(MotionEvent.ACTION_POINTER_UP, start + 56, 0 to from - 100, 1 to low)
        send(MotionEvent.ACTION_MOVE, start + 64, 1 to low)
        assertEquals(at, page.top(), 1f)
        val by = 100 * page.density
        for (step in 1..5) send(MotionEvent.ACTION_MOVE, start + 64 + 8 * step, 1 to low + by * step / 5)
        assertEquals("with the second finger", at + by, page.top(), 1f)
        // It stands nearer to its middle stop than to its end, so only the finger's speed can close it.
        send(MotionEvent.ACTION_UP, start + 108, 1 to low + by)
        speeds.computeCurrentVelocity(1000)
        note("second finger, dp/s at its lift: ${speeds.getYVelocity(1) / page.density}, and without its number ${speeds.yVelocity / page.density}")
        speeds.recycle()
        assertFalse("thrown by the second finger", onMain { page.sheet.isOpen })
        page.isGone(1)
    }

    @Test fun backTakesItDownALittleAndACancelBringsItBack() = withSheet(listOf(SheetStop.Fitted), rows = 6) { page ->
        val at = page.top()
        onMain { page.sheet.backHeld(1f) }
        assertEquals(at + (page.frame.height - at) / 4, page.top(), 1f)
        onMain { page.sheet.backCancelled() }
        page.rests("back")
        assertEquals(at, page.top(), 0.5f)
        onMain { page.sheet.backHeld(0.5f); page.sheet.askToClose() }
        eventually("gone", View.GONE) { page.sheet.visibility }
        assertEquals(1, page.closed)
    }

    /** The keyboard of the phone: the sheet rises to its large stop, the field stays over the keys, and the content is laid out for the move, not for each of its frames. */
    @Test fun itGoesWithTheKeyboard() = withSheet(both) { page ->
        fun keys() = onMain { page.frame.rootWindowInsets.getInsets(WindowInsets.Type.ime()).bottom }
        val before = onMain { page.content.layouts }
        onMain { page.content.field.requestFocus(); page.frame.windowInsetsController!!.show(WindowInsets.Type.ime()) }
        eventually("the keyboard", true) { page.frame.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
        page.rests("up")
        assertEquals(SheetStop.Large, onMain { page.sheet.stop })
        val laidOut = onMain { page.content.layouts } - before
        note("keyboard: $laidOut layouts of the content")
        assertTrue("$laidOut layouts", laidOut in 1..4)
        val field = onMain { IntArray(2).also(page.content.field::getLocationInWindow)[1] + page.content.field.height }
        assertTrue("$field over the keys", field <= page.frame.height - keys())
        val listEnd = onMain { IntArray(2).also(page.content.list::getLocationInWindow)[1] + page.content.list.height }
        assertEquals("the list ends at the keys", (page.frame.height - keys()).toFloat(), listEnd.toFloat(), 2f)
        assertEquals("the keys lie over what the system's bar took", 0, page.foot())
        // A finger drags sheet and all: the content keeps its height, and the keys stay.
        val high = onMain { page.content.list.height }
        val dragged = onMain { page.content.layouts }
        page.swipe(page.head(), page.head() + 60 * page.density, frames = 20, lifts = false)
        assertEquals(listOf(high, dragged), onMain { listOf(page.content.list.height, page.content.layouts) })
        onMain { page.sheet.close() }
        eventually("gone, and the keyboard with it", true) { page.sheet.visibility == View.GONE && !page.frame.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
    }

    /** Real touches, through the phone's own way of input: from the finger to its rest no frame shows the sheet where the last one had it. */
    @Test fun noFrameHoldsItStill() = withSheet(both) { page -> MovingFrames.check(PhoneSettings.isEmulator, note = { note("sheet: $it") }) { page.pulls() } }

    /** Three times up and down. The sheet stands at its lower stop before and after. */
    private fun Page.pulls(): MovingFrames {
        val seen = MovingFrames()
        var isWatching = true
        var frameTime = 0L
        val watch = object : Choreographer.FrameCallback {
            override fun doFrame(time: Long) {
                frameTime = time
                frame.invalidate()
                if (isWatching) Choreographer.getInstance().postFrameCallback(this)
            }
        }
        // As the frame is drawn, and not after it: the phone may hand over a touch between the two, and that one is seen in the next frame.
        val drawn = ViewTreeObserver.OnPreDrawListener {
            if (frameTime != 0L && frameTime != seen.lastTime) seen.add(frameTime, panel.translationY, this.seen.lastOrNull().orEmpty())
            true
        }
        val screen = onMain { IntArray(2).also(frame::getLocationOnScreen) }
        fun finger(from: Float, to: Float) {
            // It lands on whatever is in front: on a person's phone that may be another app by now.
            check(onMain { frame.hasWindowFocus() }) { "another window is in front, no finger comes down" }
            val start = SystemClock.uptimeMillis()
            fun send(action: Int, y: Float) = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, screen[0] + frame.width / 4f, screen[1] + y, 0)
                .run { source = InputDevice.SOURCE_TOUCHSCREEN; instrumentation.uiAutomation.injectInputEvent(this, false); recycle() }
            send(MotionEvent.ACTION_DOWN, from)
            while (SystemClock.uptimeMillis() - start < 300) { send(MotionEvent.ACTION_MOVE, from + (to - from) * (SystemClock.uptimeMillis() - start) / 300f); SystemClock.sleep(4) }
            // A screen lifts a finger where it saw it last.
            send(MotionEvent.ACTION_MOVE, to)
            send(MotionEvent.ACTION_UP, to)
        }
        onMain {
            frame.viewTreeObserver.addOnPreDrawListener(drawn)
            Choreographer.getInstance().postFrameCallback(watch)
        }
        repeat(3) {
            finger(head(), frame.height * 0.1f)
            rests("large")
            finger(head(), frame.height * 0.52f)
            rests("medium")
        }
        onMain { isWatching = false }
        frames(2)
        onMain { frame.viewTreeObserver.removeOnPreDrawListener(drawn) }
        return seen
    }

    /** Which stop a half sheet's last row can be scrolled to: at both, all of it can be seen. */
    @Test fun theLastRowCanBeSeenAtTheLowerStop() = withSheet(both) { page ->
        onMain { page.content.list.scrollTo(0, 1_000_000) }
        val last = onMain { page.content.rows.getChildAt(page.content.rows.childCount - 1) }
        val end = onMain { IntArray(2).also(last::getLocationInWindow)[1] + last.height }
        assertTrue("$end", end <= page.frame.height)
        assertTrue("under it there is room for the bar only: $end", end > page.frame.height - 120 * page.density)
    }

    /** All of the way beyond the slop is the sheet's, also when it comes in one event; the slop itself is not, or the edge would jump to the finger. */
    @Test fun aShortQuickPullMovesIt() {
        for (way in Way.entries) withSheet(both) { page ->
            val slop = android.view.ViewConfiguration.get(page.activity).scaledTouchSlop
            val at = page.top()
            val start = SystemClock.uptimeMillis()
            page.touch(MotionEvent.ACTION_DOWN, page.head(), start, way = way)
            val from = at + 20 * page.density
            page.touch(MotionEvent.ACTION_MOVE, from - slop - 60, start, way = way)
            frames(2)
            assertEquals("$way", at - 60, page.top(), 1.5f)
            page.touch(MotionEvent.ACTION_MOVE, from - slop - 90, start, way = way)
            frames(2)
            assertEquals("$way: with the finger from there", at - 90, page.top(), 1.5f)
            page.touch(MotionEvent.ACTION_UP, from - slop - 90, start, way = way)
        }
    }

    /** Over its highest stop it follows less and less; caught there on its way back it stays under the finger. */
    @Test fun caughtPastItsEndItDoesNotJump() = withSheet(both) { page ->
        onMain { page.sheet.moveTo(SheetStop.Large) }
        page.rests("large")
        val large = page.top()
        page.swipe(page.head(), page.head() - 500, frames = 12)
        val y = 60 * page.density
        val start = SystemClock.uptimeMillis()
        val caught = onMain {
            for (action in listOf(MotionEvent.ACTION_DOWN)) MotionEvent.obtain(start, start, action, page.frame.width / 4f, y, 0).run { page.frame.dispatchTouchEvent(this); recycle() }
            page.panel.translationY
        }
        assertTrue("it is still over its stop: $caught over $large", caught < large - 5)
        page.touch(MotionEvent.ACTION_MOVE, y, start)
        assertEquals(caught, page.top(), 1f)
        page.touch(MotionEvent.ACTION_UP, y, start)
        page.rests("back")
        assertEquals(large, page.top(), 1f)
    }

    // --- One opening leaves nothing to the next ---

    private fun Page.bar() = onMain { frame.rootWindowInsets.getInsets(WindowInsets.Type.systemBars()).bottom }
    private fun Page.foot() = onMain { content.feet.last() }
    private fun Page.isGone(times: Int) { eventually("gone", View.GONE) { sheet.visibility }; assertEquals(times, onMain { closed }) }

    /** Closed under the finger, as a page that ends closes it: the finger has nothing any more, and the next opening is like the first. */
    @Test fun closedUnderAFingerItOpensAsNew() = withSheet(both) { page ->
        val votes = onMain { page.panel.requestedFrameRate }
        val start = page.swipe(page.head(), page.head() - 200, frames = 10, lifts = false)
        onMain { page.sheet.close() }
        page.isGone(1)
        assertEquals("the display may go slower again", votes, onMain { page.panel.requestedFrameRate }, 0f)
        onMain { page.sheet.open() }
        page.rests("again")
        // The finger from before is still on the glass.
        page.touch(MotionEvent.ACTION_MOVE, page.frame.height * 0.9f, start)
        page.touch(MotionEvent.ACTION_UP, page.frame.height * 0.9f, start)
        page.rests("under the old finger")
        assertEquals(page.frame.height / 2f, page.top(), 1f)
        page.swipe(page.head(), 200f, frames = 12)
        page.rests("large")
        assertEquals("a new finger has it", SheetStop.Large, onMain { page.sheet.stop })
    }

    /** What a finger holds in the sheet lets go at once, with no further event: the finger may rest until the long press would come. */
    @Test fun closedUnderAFingerItsContentLetsGo() = withSheet(both) { page ->
        var longs = 0
        val row = onMain { page.content.rows.getChildAt(2).apply { isClickable = true; setOnLongClickListener { longs++; true } } }
        val y = onMain { IntArray(2).also(row::getLocationInWindow)[1] + row.height / 2f - IntArray(2).also(page.frame::getLocationInWindow)[1] }
        page.touch(MotionEvent.ACTION_DOWN, y, SystemClock.uptimeMillis())
        eventually("pressed", true) { row.isPressed }
        onMain { page.sheet.close(); assertFalse(row.isPressed) }
        page.isGone(1)
        frames(60)
        assertEquals(0, onMain { longs })
    }

    /** What is touched may close the sheet itself, in the middle of its own touch. */
    @Test fun closedByItsOwnTouchItLetsGoAfterIt() = withSheet(both) { page ->
        val seen = mutableListOf<Int>()
        val row = onMain { page.content.rows.getChildAt(2).apply { setOnTouchListener { _, event -> seen += event.actionMasked; if (event.actionMasked == MotionEvent.ACTION_DOWN) page.sheet.close(); true } } }
        val y = onMain { IntArray(2).also(row::getLocationInWindow)[1] + row.height / 2f - IntArray(2).also(page.frame::getLocationInWindow)[1] }
        page.touch(MotionEvent.ACTION_DOWN, y, SystemClock.uptimeMillis())
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL), onMain { seen.toList() })
        page.isGone(1)
    }

    /** The focus comes back to a field that opens the sheet again: the end of the first is over by then, and the second stands. */
    @Test fun theFocusThatComesBackMayOpenItAgain() = withSheet(both, isOpen = false) { page ->
        val field = onMain { EditText(page.activity).also { page.frame.addView(it, 0, FrameLayout.LayoutParams(-1, (56 * page.density).toInt())); it.requestFocus() } }
        eventually("laid out", true) { field.isFocused && field.width > 0 }
        val said = mutableListOf<String>()
        onMain {
            page.sheet.open()
            page.sheet.closed = { said += "closed"; page.closed++ }
            field.setOnFocusChangeListener { _, has -> if (has && said.isEmpty()) { said += "focus"; assertEquals(View.GONE, page.sheet.visibility); page.sheet.open(); said += "open" } }
        }
        page.rests("open")
        onMain { page.sheet.close() }
        eventually("again", listOf("focus", "open", "closed")) { said.toList() }
        page.rests("the second")
        assertEquals(listOf(true, View.VISIBLE, View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS), onMain { listOf(page.sheet.isOpen, page.sheet.visibility, page.behind.importantForAccessibility) })
        assertEquals(page.frame.height / 2f, page.top(), 1f)
    }

    /** A view that the host gets under an open sheet is covered from the start, and one it loses is as it was at once. */
    @Test fun whatComesUnderAnOpenSheetIsCoveredToo() = withSheet(both) { page ->
        onMain {
            val late = View(page.activity).apply { isFocusable = true }
            page.frame.addView(late, 0)
            assertEquals(listOf(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, false), listOf(late.importantForAccessibility, late.isFocusable))
            page.frame.removeView(late)
            assertEquals(listOf(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, true), listOf(late.importantForAccessibility, late.isFocusable))
            val over = View(page.activity).also(page.frame::addView)
            assertEquals("not what lies over it", View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, over.importantForAccessibility)
        }
    }

    @Test fun openedAndClosedInOneTurnItIsGone() = withSheet(both, isOpen = false) { page ->
        onMain { page.sheet.open(); page.sheet.close() }
        frames(3)
        page.isGone(1)
        page.tap(page.frame.height / 4f)
        assertEquals("the page has its touches", 1, onMain { page.taps })
        onMain { page.sheet.open() }
        page.rests("open")
        assertEquals(page.frame.height / 2f, page.top(), 1f)
        // One that has stood before, with less movement: there the layout of the opening came after the fade had begun, and took its end away.
        setMotion("0")
        eventually("motion is off", true) { MotionPolicy.reduces }
        onMain { page.sheet.close() }
        page.isGone(2)
        onMain { page.sheet.open(); page.sheet.close() }
        page.isGone(3)
        page.tap(page.frame.height / 4f)
        assertEquals("and again", 2, onMain { page.taps })
    }

    /** The one that leaves ends first, and is told of; the new one comes from below to its first stop. */
    @Test fun openedAgainOnItsWayOut() = withSheet(both) { page ->
        onMain { page.sheet.moveTo(SheetStop.Large) }
        page.rests("large")
        onMain { page.sheet.close() }
        frames(4)
        onMain { page.sheet.open(); assertEquals(1, page.closed) }
        page.rests("again")
        assertEquals(listOf(true, View.VISIBLE, SheetStop.Medium), onMain { listOf(page.sheet.isOpen, page.sheet.visibility, page.sheet.stop) })
        assertEquals(page.frame.height / 2f, page.top(), 1f)
        onMain { page.sheet.close() }
        page.isGone(2)
    }

    /** What the content keeps free at its end is right the first time, and again in a window of another height. */
    @Test fun itsFootIsRightFromTheFirstLayout() = withSheet(both) { page ->
        fun under() = page.top() - (10 * page.density + onMain { page.frame.rootWindowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).top })
        assertEquals("told once", 1, onMain { page.content.feet.distinct().size })
        assertEquals(under() + page.bar(), page.foot().toFloat(), 2f)
        onMain { page.frame.layoutParams = page.frame.layoutParams.apply { height = page.frame.height * 3 / 4 } }
        eventually("laid out", page.frame.height * 3 / 4) { page.sheet.height }
        page.rests("lower")
        assertEquals("in the lower window", under() + page.bar(), page.foot().toFloat(), 2f)
    }

    /** The keyboard goes with the sheet, and the next opening has its whole height at its first stop. */
    @Test fun afterTheKeyboardItOpensAsNew() = withSheet(both) { page ->
        val (high, foot) = onMain { page.content.list.height to page.content.feet.last() }
        onMain { page.content.field.requestFocus(); page.frame.windowInsetsController!!.show(WindowInsets.Type.ime()) }
        eventually("the keyboard", true) { page.frame.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
        page.rests("up")
        assertTrue(onMain { page.content.list.height } < high)
        onMain { page.sheet.close() }
        page.isGone(1)
        eventually("the keyboard goes", false) { page.frame.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
        onMain { page.sheet.open() }
        page.rests("again")
        assertEquals(listOf(SheetStop.Medium, high, foot), onMain { listOf(page.sheet.stop, page.content.list.height, page.content.feet.last()) })
        assertEquals(page.frame.height / 2f, page.top(), 1f)
    }

    /** A field of the page had the focus. It has it again once the sheet is gone, not before, and no keyboard comes up by itself. */
    @Test fun theFocusGoesBackAndNoKeyboardComes() = withSheet(both, isOpen = false) { page ->
        val field = onMain { EditText(page.activity).also { page.frame.addView(it, 0, FrameLayout.LayoutParams(-1, (56 * page.density).toInt())); it.requestFocus() } }
        eventually("laid out", true) { field.isFocused && field.width > 0 }
        onMain { page.sheet.open() }
        page.rests("open")
        assertFalse("keys go to the sheet", onMain { field.isFocused })
        assertTrue(onMain { page.sheet.hasFocus() })
        onMain { page.content.field.requestFocus(); page.frame.windowInsetsController!!.show(WindowInsets.Type.ime()) }
        eventually("the keyboard", true) { page.frame.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
        page.rests("up")
        onMain {
            page.sheet.close()
            assertEquals("the page is still covered", View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, page.behind.importantForAccessibility)
        }
        page.isGone(1)
        assertTrue("the page's field again", onMain { field.isFocused })
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_YES, onMain { page.behind.importantForAccessibility })
        eventually("the keyboard goes", false) { page.frame.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
        frames(30)
        assertFalse("and stays away", onMain { page.frame.rootWindowInsets.isVisible(WindowInsets.Type.ime()) })
    }

    @Test fun talkBackHasTheSheetAlone() = withSheet(both) { page ->
        onMain {
            assertEquals("Settings", page.panel.accessibilityPaneTitle)
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, page.behind.importantForAccessibility)
            val ids = page.panel.createAccessibilityNodeInfo().actionList.map { it.id }
            assertTrue("$ids", ids.containsAll(listOf(AccessibilityNodeInfo.ACTION_DISMISS, AccessibilityNodeInfo.ACTION_EXPAND)))
            assertTrue(page.panel.performAccessibilityAction(AccessibilityNodeInfo.ACTION_EXPAND, null))
        }
        page.rests("large")
        assertEquals(SheetStop.Large, onMain { page.sheet.stop })
        onMain { page.escape() }
        eventually("gone", View.GONE) { page.sheet.visibility }
        // A view with a description of its own is important by itself.
        assertEquals("as it was", View.IMPORTANT_FOR_ACCESSIBILITY_YES, onMain { page.behind.importantForAccessibility })
    }

    /** From the right to the left it is the same sheet, and in a wide window a card in the middle. */
    @Test fun aWideWindowHasACard() {
        for (mirrored in listOf(false, true)) withSheet(both, isMirrored = mirrored, isOpen = false) { page ->
            onMain {
                val width = (900 * page.density).toInt()
                page.frame.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((800 * page.density).toInt(), View.MeasureSpec.EXACTLY))
                page.sheet.open()
                page.frame.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((800 * page.density).toInt(), View.MeasureSpec.EXACTLY))
                page.frame.layout(0, 0, page.frame.measuredWidth, page.frame.measuredHeight)
                assertEquals(540f, page.panel.width / page.density, 1f)
                assertEquals(620f, page.panel.height / page.density, 1f)
                assertTrue(abs(page.panel.left - (width - page.panel.right)) <= 1)
                val offers = page.panel.createAccessibilityNodeInfo().actionList.map { it.id }
                assertFalse("it has one place: $offers", AccessibilityNodeInfo.ACTION_EXPAND in offers || AccessibilityNodeInfo.ACTION_COLLAPSE in offers)
            }
        }
    }

    /** The window gets this size, in dp, larger than the phone's own if need be. */
    private fun Page.windowOf(width: Int, height: Int, isUp: Boolean = true) {
        onMain { sheet.layoutParams = FrameLayout.LayoutParams((width * density).toInt(), (height * density).toInt()) }
        if (isUp) eventually("$width by $height", (height * density).toInt()) { sheet.height }
    }

    /** A window turned on its side and back: a card, paper from below, a card. What stands in it stays, and so does the place of the list. */
    @Test fun aLowWindowHasNoCard() = withSheet(listOf(SheetStop.Fitted), isOpen = false) { page ->
        onMain { page.sheet.open() }
        page.windowOf(900, 480)
        page.rests("open")
        assertEquals("a card", 540f, page.panel.width / page.density, 1f)
        val place = (300 * page.density).toInt()
        onMain { page.content.field.setText("typed"); page.content.list.scrollTo(0, place) }
        fun stands(wide: Float) = onMain {
            assertEquals(wide, page.panel.width / page.density, 1f)
            assertEquals(listOf("typed", place, true, 0), listOf(page.content.field.text.toString(), page.content.list.scrollY, page.sheet.isOpen, page.closed))
        }
        page.windowOf(900, 479)
        page.rests("low")
        stands(900f)
        val top = onMain { page.frame.rootWindowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).top }
        assertEquals("a part of the page stays in sight", 0.8f, (page.sheet.height - page.top()) / (page.sheet.height - top), 0.01f)
        page.windowOf(900, 480)
        page.rests("high")
        stands(540f)
    }

    private fun Page.hangsFrom(left: Int, top: Int) = onMain {
        val here = IntArray(2)
        sheet.anchor = { place ->
            sheet.getLocationInWindow(here)
            place.set(left * density, top * density, (left + 44) * density, (top + 44) * density)
            place.offset(here[0].toFloat(), here[1].toFloat())
            true
        }
    }

    /** What each frame shows of the paper's size, from now on. */
    private fun Page.sizes(each: (Float) -> Unit = {}): List<Float> = java.util.Collections.synchronizedList(mutableListOf<Float>()).also { seen ->
        onMain {
            panel.viewTreeObserver.addOnPreDrawListener {
                // One that is gone is at its full size again, and in no frame.
                if (sheet.visibility == View.VISIBLE) { seen += panel.scaleX; each(panel.scaleX) }
                true
            }
        }
    }

    /** Over a button at the window's foot, and as high as what is in it. A finger scrolls the list and does not move the paper. */
    @Test fun aWideWindowHangsItFromItsButton() = withSheet(listOf(SheetStop.Fitted), rows = 4, isOpen = false) { page ->
        page.hangsFrom(800, 640)
        onMain { page.sheet.open() }
        page.windowOf(900, 700)
        eventually("grown", true) { page.panel.scaleX == 1f && page.panel.alpha == 1f }
        onMain {
            assertEquals(360f, page.panel.width / page.density, 1f)
            assertEquals("five rows and the arrow", 5 * 56f + 13, page.panel.height / page.density, 2f)
            assertEquals("its tip is at the button", 638f, (page.panel.translationY + page.panel.height) / page.density, 1.5f)
            assertEquals("and grows out of it", 822f, (page.panel.left + page.panel.pivotX) / page.density, 1.5f)
            assertEquals("the page keeps its light", 0f, page.sheet.getChildAt(0).alpha)
        }
        val top = page.top()
        page.swipe(top + 30 * page.density, top + 200 * page.density, frames = 8, x = 700 * page.density)
        page.rests("after the finger")
        assertEquals(top, page.top(), 0f)
        val sizes = page.sizes()
        onMain { page.sheet.close() }
        eventually("gone", View.GONE) { page.sheet.visibility }
        assertTrue("it shrinks back: $sizes", sizes.any { it < 0.95f })
        assertEquals(1, page.closed)
    }

    /** A tap in the middle of its growth sends it back from there, and the next opening begins anew. */
    @Test fun aPopoverTurnsInTheMiddleOfItsGrowth() = withSheet(listOf(SheetStop.Fitted), rows = 4, isOpen = false) { page ->
        page.hangsFrom(400, 60)
        var turned = 0f
        // Early, where it grows fastest: speed that is kept shows at once.
        val sizes = page.sizes { if (turned == 0f && it in 0.81f..0.99f) { turned = it; page.sheet.close() } }
        // The size first: opened in the phone's own window it would come as a sheet, and turn into the popover at rest.
        page.windowOf(900, 700, isUp = false)
        onMain { page.sheet.open() }
        eventually("gone", listOf(1, View.GONE)) { listOf(page.closed, page.sheet.visibility) }
        assertTrue("no jump from $turned: $sizes", sizes.dropWhile { it != turned }.all { it <= turned + 0.001f })
        onMain { page.sheet.open() }
        eventually("whole", listOf(1f, 1f, 1f)) { listOf(page.panel.scaleX, page.panel.alpha, (page.panel as android.view.ViewGroup).getChildAt(0).alpha) }
        assertEquals("under its button", 106f, page.top() / page.density, 1.5f)
    }

    /** A fold with it open: paper from below, and the popover again. What stands in it stays. */
    @Test fun aFoldTurnsAPopoverIntoASheetAndBack() = withSheet(listOf(SheetStop.Fitted), rows = 4, isOpen = false) { page ->
        page.hangsFrom(300, 640)
        onMain { page.sheet.open(); page.content.field.setText("typed") }
        page.windowOf(900, 700)
        eventually("grown", 1f) { page.panel.scaleX }
        page.windowOf(400, 700)
        page.rests("folded")
        assertEquals("as wide as the window", 400f, page.panel.width / page.density, 1f)
        assertTrue("the page is dimmed", onMain { page.sheet.getChildAt(0).alpha } > 0.9f)
        page.windowOf(900, 700)
        page.rests("open again")
        assertEquals(360f, page.panel.width / page.density, 1f)
        assertEquals(listOf("typed", true, 0), onMain { listOf(page.content.field.text.toString(), page.sheet.isOpen, page.closed) })
    }

    /** Whatever happens on its way out, it goes: the window becomes wide, narrow or lower, the person asks for less movement, or its host takes it away. Nobody sees it in its new shape. */
    @Test fun nothingHoldsUpOneThatLeaves() {
        class Way(val name: String, val from: Pair<Int, Int>, val to: Pair<Int, Int>? = null, val meanwhile: (Page) -> Unit = {})
        for (way in listOf(
            Way("a sheet becomes a popover", 400 to 700, 900 to 700), Way("a popover becomes a sheet", 900 to 700, 400 to 700), Way("lower", 400 to 700, 400 to 560), Way("a popover in a lower window", 900 to 700, 900 to 600),
            Way("less movement", 400 to 700) { setMotion("0") }, Way("its host", 400 to 700) { page -> onMain { page.frame.removeView(page.sheet) } },
        )) try {
            withSheet(listOf(SheetStop.Fitted), rows = 4, isOpen = false) { page ->
                page.hangsFrom(300, 60)
                page.windowOf(way.from.first, way.from.second, isUp = false)
                onMain { page.sheet.open() }
                page.rests(way.name)
                eventually("whole", 1f) { page.panel.scaleX }
                val before = page.sheet.width to page.sheet.height
                val seen = mutableListOf<Float>()
                onMain {
                    page.frame.viewTreeObserver.addOnPreDrawListener {
                        if (page.sheet.visibility == View.VISIBLE && page.sheet.width to page.sheet.height != before) seen += page.sheet.alpha
                        true
                    }
                    page.sheet.close()
                }
                frames(2)
                assertEquals("${way.name}: it still leaves", View.VISIBLE, onMain { page.sheet.visibility })
                way.to?.let { page.windowOf(it.first, it.second, isUp = false) }
                way.meanwhile(page)
                eventually("${way.name}: gone, and told once", listOf(1, View.GONE)) { listOf(page.closed, page.sheet.visibility) }
                assertTrue("${way.name}: $seen", onMain { seen.all { it == 0f } })
                frames(3)
                page.tap(page.frame.height - 100f)
                assertEquals("${way.name}: the page has its touches", 1, onMain { page.taps })
            }
        } finally {
            setMotion("1.0")
            eventually("motion is on", false) { MotionPolicy.reduces }
        }
    }

    /** The keyboard takes most of a tablet on its side, and the window is as high as before. */
    @Test fun underTheKeyboardACardStaysACard() = withSheet(listOf(SheetStop.Fitted), isOpen = false) { page ->
        onMain { page.sheet.open() }
        page.windowOf(900, 600)
        page.rests("open")
        val before = page.panel.height
        val keys = android.graphics.Insets.of(0, 0, 0, (350 * page.density).toInt())
        onMain { page.sheet.dispatchApplyWindowInsets(WindowInsets.Builder().setInsets(WindowInsets.Type.ime(), keys).build()) }
        eventually("over the keyboard", true) { page.panel.height < before }
        assertEquals("a card", 540f, page.panel.width / page.density, 1f)
        page.rests("over the keyboard")
        val end = page.top() + page.panel.height
        assertTrue("it ends at $end, the keys begin at ${page.sheet.height - keys.bottom}", end <= page.sheet.height - keys.bottom)
        val last = page.content.rows.getChildAt(page.content.rows.childCount - 1)
        onMain { page.content.list.scrollTo(0, 1_000_000) }
        assertEquals("the last row", end, onMain { IntArray(2).also(last::getLocationInWindow)[1] + last.height }.toFloat(), 1f)
    }

    /** The smallest phone on its side, whose text is as large as it gets: the last row can be reached, and a finger at the head takes the sheet away. */
    @Test fun inALowWindowTheLastRowCanBeReached() = withSheet(listOf(SheetStop.Fitted), isOpen = false) { page ->
        onMain { for (at in 1 until page.content.rows.childCount) (page.content.rows.getChildAt(at) as TextView).setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 40f) }
        onMain { page.sheet.open() }
        page.windowOf(640, 360)
        page.rests("open")
        onMain {
            page.content.list.scrollTo(0, 1_000_000)
            val last = page.content.rows.getChildAt(page.content.rows.childCount - 1)
            val end = IntArray(2).also(last::getLocationInWindow)[1] + last.height
            assertTrue("the last row ends at $end of ${page.sheet.height}", end <= page.sheet.height && end > page.sheet.height - 120 * page.density)
            page.content.list.scrollTo(0, 0)
        }
        page.swipe(page.head(), page.top() + 280 * page.density, frames = 12)
        eventually("gone", View.GONE) { page.sheet.visibility }
    }

    /** Beside a fold: on the half that its host names, as wide as that and no card. */
    @Test fun itStandsOnTheClearPart() = withSheet(both, isOpen = false) { page ->
        val half = page.frame.width / 2
        onMain { page.sheet.clearPart = Rect(half + 20, 0, page.frame.width, page.frame.height); page.sheet.open() }
        page.rests("open")
        assertEquals(listOf(half + 20, page.frame.width), onMain { listOf(page.panel.left, page.panel.right) })
        onMain { page.sheet.clearPart = null }
        eventually("all of it again", 0) { page.panel.left }
    }

    @Test fun withLessMovementItComesWithoutARide() = withSheet(both, isOpen = false) { page ->
        setMotion("0")
        eventually("motion is off", true) { MotionPolicy.reduces }
        val told = mutableListOf<Float>()
        onMain { page.sheet.dimmed = { told += page.sheet.dimming }; page.sheet.open() }
        eventually("laid out", true) { page.panel.width > 0 }
        assertEquals(page.frame.height / 2f, page.top(), 1f)
        eventually("seen", 1f) { page.sheet.alpha }
        onMain { assertEquals("its dimming only grows", told.sorted(), told) }
        onMain { page.sheet.close() }
        eventually("gone", View.GONE) { page.sheet.visibility }
    }
}
