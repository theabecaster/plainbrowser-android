package com.plainbrowser.ui.designsystem.compose

import android.app.Activity
import android.app.UiAutomation
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderNode
import android.os.Bundle
import android.os.Debug
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.ui.designsystem.ChromeScrim
import com.plainbrowser.ui.designsystem.GlassBackdrop
import com.plainbrowser.ui.designsystem.GlassForTests
import com.plainbrowser.ui.designsystem.GlassTier
import com.plainbrowser.ui.designsystem.GlassView
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PaperToastView
import com.plainbrowser.ui.designsystem.PlaceMark
import com.plainbrowser.ui.designsystem.ProgressBarView
import com.plainbrowser.ui.designsystem.Toast
import com.plainbrowser.ui.designsystem.ToggleCircleButton
import com.plainbrowser.ui.designsystem.withPrivateLook
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The parts of the chrome with a real display, real fingers and real text. */
@RunWith(AndroidJUnit4::class)
class ChromePartsOnThePhoneTest {
    @get:Rule val byDay = PhoneByDay()
    @get:Rule val motion = PhoneInMotion()

    @Before fun glassIsClear() {
        // An emulator may have no blurs across windows, and a phone in use may save its battery.
        onMain { GlassForTests.set(isOpaque = false) }
    }

    @After fun asItWas() {
        onMain { GlassForTests.set(isOpaque = null) }
    }

    /** A page that counts its taps, with [part] over it. */
    private class Page(val frame: FrameLayout) {
        var clicks = 0; var draws = 0; var layouts = 0
        /** Android posts a view's click as the finger lifts, so it is counted after what the finger did: never in the middle of it. */
        fun taps() = onMain { clicks }
    }

    private fun <V : View> over(make: (Context) -> V, params: FrameLayout.LayoutParams = FrameLayout.LayoutParams(-1, -1), context: (Context) -> Context = { it }, test: (Page, V) -> Unit) = inWindow { activity ->
        val (page, part) = onMain {
            val frame = FrameLayout(activity).apply { setBackgroundColor(Color.WHITE) }
            val page = Page(frame)
            frame.addView(View(activity).apply { setOnClickListener { page.clicks++ } }, FrameLayout.LayoutParams(-1, -1))
            val part = make(context(activity))
            frame.addView(part, params)
            activity.setContentView(frame)
            page to part
        }
        eventually("laid out", true) { page.frame.isShown && page.frame.width > 0 && page.frame.windowVisibility == View.VISIBLE }
        onMain {
            page.frame.viewTreeObserver.addOnDrawListener { page.draws++ }
            page.frame.viewTreeObserver.addOnGlobalLayoutListener { page.layouts++ }
        }
        test(page, part)
    }

    private fun large(context: Context): Context = context.createConfigurationContext(Configuration(context.resources.configuration).apply { fontScale = 2f })
        .let { android.view.ContextThemeWrapper(it, android.R.style.Theme_DeviceDefault_NoActionBar) }

    private fun View.touch(action: Int, x: Float, y: Float, from: Long): Boolean =
        MotionEvent.obtain(from, SystemClock.uptimeMillis(), action, x, y, 0).run { dispatchTouchEvent(this).also { recycle() } }

    private fun FrameLayout.tap(x: Float, y: Float) = onMain {
        val from = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, x, y, from)
        touch(MotionEvent.ACTION_UP, x, y, from)
    }

    private fun View.all(): List<View> = listOf(this) + ((this as? ViewGroup)?.let { group -> (0 until group.childCount).flatMap { group.getChildAt(it).all() } } ?: emptyList())
    private fun View.words(text: String) = all().filterIsInstance<TextView>().single { it.isShown && it.text.toString() == text }
    /** Where a part of [page] is in it. */
    private fun View.placeIn(page: View): RectF {
        val own = IntArray(2).also(::getLocationInWindow)
        val its = IntArray(2).also(page::getLocationInWindow)
        return RectF((own[0] - its[0]).toFloat(), (own[1] - its[1]).toFloat(), (own[0] - its[0] + width).toFloat(), (own[1] - its[1] + height).toFloat())
    }

    @Test fun theLightAtTheEdgeChangesCalmly() = edgeFades { it }
    @Test fun theLightAtTheEdgeChangesCalmlyByNight() = edgeFades { it.createConfigurationContext(Configuration().apply { uiMode = Configuration.UI_MODE_NIGHT_YES }) }

    private fun edgeFades(look: (Context) -> Context) = over({ GlassView(it) }, FrameLayout.LayoutParams(400, 120, Gravity.CENTER), look) { page, glass ->
        assertEquals(GlassTier.Frost, onMain { glass.tier })
        fun drawn() = Bitmap.createBitmap(glass.width, glass.height, Bitmap.Config.ARGB_8888).also { glass.draw(Canvas(it)) }.pixels()
        fun picture() = onMain(::drawn)
        frames(20)
        val bright = picture()
        onMain { glass.isOverDark = true }
        val between = List(30) { frames(1); picture() }
        val dark = between.last()
        assertFalse("the two looks differ", bright.contentEquals(dark))
        assertTrue("there is something between them", between.any { !it.contentEquals(bright) && !it.contentEquals(dark) })
        // Two looks that only fade over each other would let more of the page through in the middle.
        for ((at, seen) in between.withIndex()) for (pixel in seen.indices) for (shift in listOf(24, 16, 8, 0)) {
            // Under little ink a colour is known only roughly.
            if (shift != 24 && minOf(bright[pixel] ushr 24, dark[pixel] ushr 24) < 128) continue
            val ends = listOf(bright[pixel] ushr shift and 0xFF, dark[pixel] ushr shift and 0xFF)
            val now = seen[pixel] ushr shift and 0xFF
            assertTrue("frame $at, pixel $pixel: $now between $ends", now in ends.min() - 4..ends.max() + 4)
        }
        val before = onMain { page.draws }
        onMain { glass.isOverDark = true }
        frames(20)
        assertEquals("dark stays dark: nothing is drawn", before, onMain { page.draws })
        // Back again in the middle: from where it is.
        onMain { glass.isOverDark = false }
        frames(3)
        onMain { glass.isOverDark = true }
        eventually("dark again", true) { drawn().contentEquals(dark) }
        rests(page)
    }

    private fun Bitmap.pixels() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }

    /** Nothing asks for a frame, and none is drawn. */
    private fun rests(page: Page) {
        frames(20)
        val before = onMain { page.draws }
        val drawn = mutableListOf<Int>()
        repeat(60) { at ->
            val earlier = onMain { page.draws }
            frames(1)
            if (onMain { page.draws } != earlier) drawn += at
        }
        assertEquals("frames at rest, drawn in $drawn of 60", before, onMain { page.draws })
    }

    private fun toastStands(toast: PaperToastView, text: String) = eventually("$text stands", true) {
        toast.message == text && toast.all().any { it is TextView && it.text.toString() == text && it.alpha == 1f && (it.parent as View).run { alpha == 1f && translationY == 0f } && it.requestedFrameRate.isNaN() }
    }

    // --- The toast ---

    @Test fun aToastTakesOnlyItsOwnTouches() = over(::PaperToastView) { page, toast ->
        var reopened = 0
        onMain {
            toast.setRoom(0, page.frame.width, page.frame.height - 100)
            toast.show(Toast("Tab closed", button = Toast.Button("Reopen")) { reopened++ })
        }
        toastStands(toast, "Tab closed")
        val words = onMain { toast.words("Tab closed").placeIn(page.frame) }
        val density = page.frame.resources.displayMetrics.density
        assertTrue("8 dp over its line: ${words.bottom}", words.bottom < page.frame.height - 100 - 8 * density)
        page.frame.tap(words.centerX(), words.top - 60 * density)
        assertEquals("over it is the page", 1, page.taps())
        page.frame.tap(words.centerX(), words.centerY())
        assertEquals("on it is not", 1, page.taps())
        assertTrue(onMain { toast.isShowing })
        val button = onMain { toast.words("Reopen").run { assertTrue("48 dp for a finger: $height", height >= 48 * density - 1); placeIn(page.frame) } }
        page.frame.tap(button.centerX(), button.centerY())
        page.frame.tap(button.centerX(), button.centerY())
        assertEquals("once", 1, reopened)
        eventually("gone", false) { toast.isOnScreen }
        page.frame.tap(words.centerX(), words.centerY())
        assertEquals("the page is under the finger again", 2, page.taps())
        rests(page)
    }

    @Test fun aSwipeDownSendsItAway() = over(::PaperToastView) { page, toast ->
        var swiped = 0
        onMain { toast.show(Toast("Tab closed", stay = Toast.Stay.WhileWorking, swiped = { swiped++ })) }
        toastStands(toast, "Tab closed")
        onMain {
            val place = toast.words("Tab closed").placeIn(page.frame)
            val from = SystemClock.uptimeMillis()
            page.frame.touch(MotionEvent.ACTION_DOWN, place.centerX(), place.top, from)
            for (step in 1..4) page.frame.touch(MotionEvent.ACTION_MOVE, place.centerX(), place.top + step * 30f, from)
            page.frame.touch(MotionEvent.ACTION_UP, place.centerX(), place.top + 120f, from)
        }
        assertEquals(1, swiped)
        assertFalse(onMain { toast.isShowing })
        assertEquals(0, page.taps())
    }

    /** Words, button and paper at the largest text, on a narrow phone, from the left and from the right: nothing is cut and nothing lies on the other. */
    @Test fun nothingIsCutAtTheLargestText() {
        for (direction in listOf(View.LAYOUT_DIRECTION_LTR, View.LAYOUT_DIRECTION_RTL)) over(::PaperToastView, context = ::large) { page, toast ->
            val density = page.frame.resources.displayMetrics.density
            val text = "Couldn't save the page to your reading list"
            onMain {
                page.frame.layoutDirection = direction
                toast.setRoom(0, (320 * density).toInt(), page.frame.height)
                toast.show(Toast(text, button = Toast.Button("Try Again", Glyph.Retry), stay = Toast.Stay.WhileWorking))
            }
            toastStands(toast, text)
            onMain {
                val words = toast.words(text)
                val button = toast.words("Try Again")
                for (view in listOf(words, button)) {
                    val lines = view.layout
                    val room = view.width - view.compoundPaddingLeft - view.compoundPaddingRight
                    assertTrue("$direction ${view.text} is ${lines.height} high in ${view.height}", lines.height <= view.height)
                    for (line in 0 until lines.lineCount) assertTrue("$direction ${view.text}, line $line: ${lines.getLineMax(line)} in $room", lines.getLineMax(line) <= room && lines.getEllipsisCount(line) == 0)
                    assertEquals("$direction ${view.text}: ink beside its room", 0, view.inkOutside(room))
                }
                assertTrue("the button stands under the words", button.placeIn(toast).top >= words.placeIn(toast).bottom - 8 * density)
                assertTrue("inside its room", words.placeIn(toast).left >= 16 * density && words.placeIn(toast).right <= 304 * density)
            }
        }
    }

    /** A long action, in Spanish, and a glyph alone: the lines fit in what their padding and glyph leave them, in both directions. */
    @Test fun aLongActionAndAGlyphAloneAreWholeAtTheLargestText() {
        val long = Toast.Button("Volver a abrir todas las pestañas que se cerraron", Glyph.Retry)
        val close = Toast.Button("", Glyph.Close, spoken = "Cerrar")
        for (direction in listOf(View.LAYOUT_DIRECTION_LTR, View.LAYOUT_DIRECTION_RTL)) for (shown in listOf(long, close)) for (text in listOf("Se cerraron 12 pestañas", "")) {
            over(::PaperToastView, context = ::large) { page, toast ->
                val density = page.frame.resources.displayMetrics.density
                onMain {
                    page.frame.layoutDirection = direction
                    toast.setRoom(0, (320 * density).toInt(), page.frame.height)
                    toast.show(Toast(text, button = shown, stay = Toast.Stay.WhileWorking), animated = false)
                }
                eventually("laid out", true) { toast.button().width > 0 }
                onMain {
                    val button = toast.button()
                    val lines = button.layout
                    val what = "$direction '${shown.title}' beside '$text'"
                    assertTrue("$what is ${lines.height} high in ${button.height}", lines.height <= button.height - button.compoundPaddingTop - button.compoundPaddingBottom)
                    val room = button.width - button.compoundPaddingLeft - button.compoundPaddingRight
                    for (line in 0 until lines.lineCount) {
                        // `getLineWidth` counts the blank that the line is broken at, which nobody sees: the ink below says that nothing else is out there.
                        assertTrue("$what, line $line: ${lines.getLineMax(line)} in $room", lines.getLineMax(line) <= room && lines.getEllipsisCount(line) == 0)
                    }
                    if (shown === long) {
                        assertEquals("$what: every letter is on a line", shown.title.length, lines.getLineEnd(lines.lineCount - 1))
                        assertEquals("$what: ink beside its room", 0, button.inkOutside(room))
                        assertTrue("the test sees ink that is out", button.inkOutside(room / 2) > 0)
                        val widest = (0 until lines.lineCount).maxOf(lines::getLineMax)
                        assertTrue("$what: the glyph is beside the words: $widest in $room", room - widest <= 3)
                        val (before, after) = button.inkSides()
                        assertTrue("$what: as far from both edges: $before and $after", abs(before - after) <= 2 * density)
                        assertTrue("$what: both in the middle: ${button.paddingLeft} and ${button.paddingRight}", abs(button.paddingLeft - button.paddingRight) <= 1)
                    } else assertEquals("$what: the glyph is in the middle", button.width / 2f, button.glyphMiddle(), 1f)
                    assertTrue("$what: ${button.width} by ${button.height}", button.width >= 48 * density - 1 && button.height >= 48 * density - 1)
                    val place = button.placeIn(toast)
                    if (shown === long) assertTrue("$what stays in its room: $place", place.left >= 16 * density - 1 && place.right <= 304 * density + 1)
                }
            }
        }
    }

    /** Pixels of this text's lines that lie left or right of [room] pixels in the middle, drawn with nothing that would cut them. */
    private fun TextView.inkOutside(room: Int): Int {
        val picture = Bitmap.createBitmap(layout.width * 3, layout.height, Bitmap.Config.ARGB_8888)
        Canvas(picture).apply { translate(layout.width.toFloat(), 0f); layout.draw(this) }
        val from = layout.width + (layout.width - room) / 2
        return (0 until picture.height).sumOf { y -> (0 until picture.width).count { x -> (x < from || x >= from + room) && Color.alpha(picture.getPixel(x, y)) > 0 } }
    }

    /** What is free left and right of all that a button draws. */
    private fun View.inkSides(): Pair<Int, Int> {
        val picture = picture()
        val inked = (0 until width).filter { x -> (0 until height).any { y -> Color.alpha(picture.getPixel(x, y)) > 0 } }
        return inked.first() to width - 1 - inked.last()
    }

    /** The middle of the ink of a button that is a glyph alone. */
    private fun TextView.glyphMiddle() = inkSides().let { (before, after) -> (before + width - after) / 2f }

    /** At the usual text size too a button that leaves its words no room stands under them: they had a letter a line, in paper higher than the screen. */
    @Test fun aLongActionLeavesItsWordsRoomAtTheUsualText() = over(::PaperToastView) { page, toast ->
        val density = page.frame.resources.displayMetrics.density
        onMain { toast.show(Toast("Se cerraron 12 pestañas", button = Toast.Button("Volver a abrir todas las pestañas que se cerraron", Glyph.Retry), stay = Toast.Stay.WhileWorking), animated = false) }
        toastStands(toast, "Se cerraron 12 pestañas")
        onMain {
            val words = toast.words("Se cerraron 12 pestañas")
            assertEquals("the words on one line", 1, words.lineCount)
            assertTrue("over the button", toast.button().placeIn(toast).top >= words.placeIn(toast).bottom - 8 * density)
            assertTrue("no higher than its lines: ${toast.button().height}", toast.button().height < 100 * density)
        }
    }

    /** Its shadow fades out where the host leaves it room. In one that ends at the toast's line and clips, it ends in a straight line: that is the host's fault. */
    @Test fun itsShadowFadesOutWhereItsHostGoesOn() {
        for (isCut in listOf(false, true)) over(::PaperToastView) { page, toast ->
            val density = page.frame.resources.displayMetrics.density
            val line = page.frame.height / 2
            onMain {
                if (isCut) toast.layoutParams = FrameLayout.LayoutParams(-1, line) else toast.setRoom(0, page.frame.width, line)
                toast.show(Toast("Tab closed", stay = Toast.Stay.WhileWorking), animated = false)
            }
            if (isCut) eventually("it ends at the line", line) { toast.height }
            toastStands(toast, "Tab closed")
            val rows = onMain {
                val picture = page.frame.picture()
                // The capsule ends 8 dp over the line. Its shadow is 30 dp soft and lies 3 dp lower.
                val foot = line - (8 * density).toInt()
                (foot + 2..foot + (40 * density).toInt()).map { Color.green(picture.getPixel(page.frame.width / 2, it)) }
            }
            val step = rows.zipWithNext { upper, lower -> abs(lower - upper) }.max()
            assertTrue("there is a shadow: $rows", rows.first() < 250)
            assertEquals("and it ends: $rows", 255, rows.last())
            if (isCut) assertTrue("the test sees a cut: $step", step >= 5) else assertTrue("no edge in it: $step, $rows", step <= 3)
        }
    }

    private fun PaperToastView.button() = all().filterIsInstance<TextView>().single { it.isShown && it.isClickable }

    /** 48 dp both ways for a finger and for TalkBack, though the capsule is no wider than its glyph. */
    @Test fun aGlyphAloneHasRoomForAFinger() = over(::PaperToastView) { page, toast ->
        var closed = 0
        onMain { toast.show(Toast("Scroll to read", button = Toast.Button("", Glyph.Close, spoken = "Close"), stay = Toast.Stay.WhileWorking, takesOnlyItsButton = true) { closed++ }) }
        toastStands(toast, "Scroll to read")
        val least = 48 * page.frame.resources.displayMetrics.density - 1
        val place = onMain { toast.button().placeIn(page.frame) }
        assertTrue("$place", place.width() >= least && place.height() >= least)
        val seen = android.graphics.Rect().also(instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).rootInActiveWindow.named("toastButton")::getBoundsInScreen)
        assertTrue("TalkBack's: $seen", seen.width() >= least && seen.height() >= least)
        page.frame.tap(place.left + 1, place.centerY())
        assertEquals(1, closed)
        assertEquals(0, page.taps())
    }

    // --- A press belongs to its toast ---

    /** The finger is down on one toast; it goes, and another stands there when the finger lifts, or its long press would open a menu. */
    @Test fun aPressNeverReachesTheNextToast() = over(::PaperToastView) { page, toast ->
        var runs = 0
        var opened = 0
        val menu = listOf(Toast.Choice("Reopen all") { runs++ })
        onMain {
            toast.openMenu = { _, _, _ -> opened++ }
            toast.show(Toast("One", button = Toast.Button("Reopen"), stay = Toast.Stay.WhileWorking, id = "one", menu = menu) { runs++ })
        }
        toastStands(toast, "One")
        val from = SystemClock.uptimeMillis()
        val place = onMain {
            toast.button().placeIn(page.frame).also {
                page.frame.touch(MotionEvent.ACTION_DOWN, it.centerX(), it.centerY(), from)
                toast.remove("one")
            }
        }
        frames(2)
        onMain { toast.show(Toast("Two", button = Toast.Button("Reopen"), stay = Toast.Stay.UntilTouched, menu = menu) { runs++ }) }
        toastStands(toast, "Two")
        // Past the time of a long press.
        frames(90)
        onMain { page.frame.touch(MotionEvent.ACTION_UP, place.centerX(), place.centerY(), from) }
        assertEquals(listOf(0, 0), onMain { listOf(runs, opened) })
        assertEquals("Two", onMain { toast.message })
        page.frame.tap(place.centerX(), place.centerY())
        assertEquals("a press of its own", 1, runs)
    }

    /** A key and TalkBack, while the words of one toast give way to those of the next. */
    @Test fun aKeyAndTalkBackDoNotPressWhatIsNotThereYet() = over(::PaperToastView) { _, toast ->
        var runs = 0
        fun next(text: String) = Toast(text, button = Toast.Button("Reopen"), stay = Toast.Stay.WhileWorking, menu = listOf(Toast.Choice("Reopen all") { runs++ })) { runs++ }
        onMain { toast.show(next("One")) }
        toastStands(toast, "One")
        onMain {
            val button = toast.button()
            fun key(action: Int) = button.dispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_ENTER))
            key(KeyEvent.ACTION_DOWN)
            toast.show(next("Two"))
            key(KeyEvent.ACTION_UP)
            button.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)
            button.performAccessibilityAction(AccessibilityNodeInfo.ACTION_DISMISS, null)
            val choice = button.createAccessibilityNodeInfo().actionList.single { it.label == "Reopen all" }
            button.performAccessibilityAction(choice.id, null)
            assertEquals(0, runs)
            assertEquals("Two", toast.message)
        }
        toastStands(toast, "Two")
        onMain {
            toast.button().dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            toast.button().dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        }
        assertEquals(1, runs)
    }

    // --- Its time, and its end ---

    /** Another window lies over it: its time stands still, and begins again when it is seen. */
    @Test fun inTheBackgroundItsTimeStandsStill() = over(::PaperToastView) { page, toast ->
        val stay = 3000L
        val from = SystemClock.uptimeMillis()
        fun passed() = SystemClock.uptimeMillis() - from
        onMain { toast.show(Toast("Tab closed", stay = Toast.Stay.Timed(stay.milliseconds))) }
        inWindowOver(page.frame.context as Activity) {
            eventually("out of sight", false) { page.frame.windowVisibility == View.VISIBLE }
            val hidden = passed()
            note("a toast's window was out of sight after $hidden ms")
            assertTrue("out of sight in time for this test: $hidden ms", hidden < stay * 2 / 3)
            // Longer than its whole time, however fast the display is.
            while (passed() < stay + 1000) frames(10)
            assertTrue("it waits, ${passed()} ms after it came", onMain { toast.isShowing })
        }
        eventually("seen again", true) { page.frame.windowVisibility == View.VISIBLE }
        eventually("and gone", false) { toast.isOnScreen }
    }

    /** What an act holds goes with its toast, and a bar that left its window in the middle of a load is held by no clock. */
    @Test fun nothingIsHeldOnceItHasGone() = over(::PaperToastView) { page, toast ->
        fun hold(): WeakReference<ByteArray> {
            val held = ByteArray(1_000_000)
            onMain { toast.show(Toast("Tab closed", button = Toast.Button("Reopen"), menu = listOf(Toast.Choice("All") { held[0] = 1 }), ended = { held[1] = 1 }) { held[2] = 1 }) }
            return WeakReference(held)
        }
        val held = hold()
        toastStands(toast, "Tab closed")
        onMain { toast.escape() }
        eventually("gone", false) { toast.isOnScreen }
        fun bar(): WeakReference<View> = onMain {
            val bar = ProgressBarView.pageLoad(page.frame.context)
            page.frame.addView(bar, FrameLayout.LayoutParams(400, 10))
            bar.begin()
            bar.setProgress(0.1)
            WeakReference(bar)
        }
        val bar = bar()
        frames(30)
        onMain { bar.get()?.let(page.frame::removeView) }
        frames(10)
        eventually("let go", listOf(true, true)) {
            Runtime.getRuntime().gc()
            listOf(held.get() == null, bar.get() == null)
        }
    }

    @Test fun besideItsWordsTheButtonIsOnTheSideWhereTheyEnd() {
        for ((direction, isAfter) in listOf(View.LAYOUT_DIRECTION_LTR to true, View.LAYOUT_DIRECTION_RTL to false)) over(::PaperToastView) { page, toast ->
            onMain {
                page.frame.layoutDirection = direction
                toast.show(Toast("Tab closed", button = Toast.Button("Reopen"), stay = Toast.Stay.WhileWorking))
            }
            toastStands(toast, "Tab closed")
            onMain { assertEquals(isAfter, toast.words("Reopen").placeIn(toast).left > toast.words("Tab closed").placeIn(toast).left) }
        }
    }

    /** What TalkBack hears: one change in a live region, with the sentence and not its lines; and what it can do. */
    @Test fun aToastIsAnnouncedOnceAndCanBeDismissedByName() = over(::PaperToastView) { page, toast ->
        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val spoken = mutableListOf<String>()
        automation.setOnAccessibilityEventListener { event ->
            if (event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) return@setOnAccessibilityEventListener
            val node = event.source ?: return@setOnAccessibilityEventListener
            if (node.liveRegion == View.ACCESSIBILITY_LIVE_REGION_POLITE) synchronized(spoken) {
                spoken += if (event.contentChangeTypes == AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION) node.contentDescription.toString() else "a change of another kind: ${event.contentChangeTypes}"
            }
        }
        try {
            val long = "a-very-long-file-name-that-has-no-room-on-a-line-of-its-own-report.pdf"
            var opened = 0
            onMain {
                toast.show(Toast(
                    "$long downloaded", name = long, button = Toast.Button("Open"), stay = Toast.Stay.WhileWorking,
                    menu = listOf(Toast.Choice("Show in Downloads") { opened++ }),
                ))
            }
            eventually("announced", true) { synchronized(spoken) { spoken.isNotEmpty() } }
            frames(40)
            assertEquals("once, whole", listOf("$long downloaded"), synchronized(spoken) { spoken.toList() })
            val root = automation.rootInActiveWindow
            val button = root.named("toastButton")
            assertEquals("android.widget.Button", button.className)
            val words = root.named("toast")
            assertTrue(words.actionList.any { it.id == AccessibilityNodeInfo.ACTION_DISMISS })
            button.performAction(button.actionList.single { it.label == "Show in Downloads" }.id)
            eventually("chosen", 1) { opened }
            eventually("gone", false) { toast.isOnScreen }
            onMain { toast.show(Toast("Saved", stay = Toast.Stay.WhileWorking)) }
            toastStands(toast, "Saved")
            // The same words again are a new toast, and heard.
            onMain { toast.show(Toast("Saved", stay = Toast.Stay.WhileWorking)) }
            eventually("both", listOf("$long downloaded", "Saved", "Saved")) { synchronized(spoken) { spoken.toList() } }
            toastStands(toast, "Saved")
            automation.rootInActiveWindow.named("toast").performAction(AccessibilityNodeInfo.ACTION_DISMISS)
            // It goes at once, and is gone after its way out.
            eventually("dismissed", false) { toast.isShowing }
            val left = SystemClock.uptimeMillis()
            eventually("and gone", false) { toast.isOnScreen }
            note("a dismissed toast's way out took ${SystemClock.uptimeMillis() - left} ms")
        } finally { automation.setOnAccessibilityEventListener(null) }
        rests(page)
    }

    private fun AccessibilityNodeInfo.named(id: String): AccessibilityNodeInfo {
        fun all(node: AccessibilityNodeInfo): List<AccessibilityNodeInfo> = listOf(node) + (0 until node.childCount).mapNotNull(node::getChild).flatMap(::all)
        return all(this).single { it.viewIdResourceName == id }
    }

    // --- The progress bar ---

    @Test fun theBarFillsFromTheLeftWithACoralTipAndNoLayout() = over({ ProgressBarView(it, track = true) }, FrameLayout.LayoutParams(400, 20)) { page, bar ->
        onMain { bar.begin(); bar.setProgress(0.25); bar.setProgress(0.5) }
        eventually("there", 0.5) { if (bar.requestedFrameRate.isNaN()) bar.progress else 0.0 }
        val layouts = onMain { page.layouts }
        onMain { bar.setProgress(0.75) }
        eventually("moved", true) { bar.requestedFrameRate.isNaN() }
        assertEquals("a step makes no layout", layouts, onMain { page.layouts })
        onMain {
            val picture = bar.picture()
            fun at(x: Int) = picture.getPixel(x, 10)
            assertTrue("coral at the tip: ${hex(at(296))}", Color.red(at(296)) > 200 && Color.blue(at(296)) < 160)
            assertTrue("mint and blue behind it: ${hex(at(110))}", Color.red(at(110)) < 190 && Color.blue(at(110)) > 200 || Color.green(at(110)) > 180)
            assertNotEquals(at(296), at(320))
            assertEquals("round ends", 0, Color.alpha(picture.getPixel(0, 0)))
        }
        onMain { bar.finish() }
        eventually("gone", 0f) { bar.alpha }
        rests(page)
    }

    // --- The button that turns on ---

    private fun button(context: Context) = ToggleCircleButton(context, Glyph.Messages, Glyph.MessagesShown, GlyphSize.Header).apply { contentDescription = "Messages" }

    @Test fun aTapTurnsItOnFromTheFingerAndIsFeltOnce() = over(::button, FrameLayout.LayoutParams(-2, -2)) { page, button ->
        val felt = mutableListOf<HapticKind>()
        onMain {
            assertEquals("48 dp", Math.round(48 * button.resources.displayMetrics.density), button.width)
            button.feel = { felt += it }
            button.setOnClickListener { button.setOn(!button.isOn) }
        }
        val off = onMain { button.picture() }
        page.frame.tap(button.width / 2f + 5, button.height / 2f)
        eventually("on, and at rest", true) { button.isOn && button.isSelected && button.requestedFrameRate.isNaN() && felt.size == 1 }
        assertEquals(listOf(HapticKind.Tap), onMain { felt.toList() })
        onMain {
            val on = button.picture()
            val edge = button.width / 2 - (18 * button.resources.displayMetrics.density).toInt()
            assertEquals("nothing around the glyph while off", 0, Color.alpha(off.getPixel(edge, button.height / 2)))
            assertEquals("the disc at a fifth", 51, Color.alpha(on.getPixel(edge, button.height / 2)))
            assertEquals("and none outside it", 0, Color.alpha(on.getPixel(1, 1)))
            button.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)
        }
        eventually("off again", listOf(HapticKind.Tap, HapticKind.Selection)) { if (button.requestedFrameRate.isNaN()) felt.toList() else emptyList() }
        onMain { assertTrue("the outline as it was", off.sameAs(button.picture())) }
        rests(page)
    }

    /**
     * What a frame of each part costs on the main thread: recorded for the display while it moves, it makes no object. Each frame of the display is recorded a
     * second time and counted there, and the parts must have been in the middle of their way.
     */
    @Suppress("DEPRECATION") @Test fun aMovingFrameMakesNoObject() = inWindow { activity ->
        class Counted(val part: View, val value: () -> Float, val start: () -> Unit)
        lateinit var all: List<Counted>
        val frame = onMain {
            FrameLayout(activity).apply {
                val behind = GlassBackdrop(activity).apply { addView(Bars(activity)) }
                addView(behind)
                val bar = ProgressBarView(activity, track = true)
                val toggle = button(activity)
                val toast = PaperToastView(activity)
                val glass = GlassView(activity).apply { backdrop = behind; shapes = listOf(RectF(0f, 0f, 200f, 100f), RectF(150f, 0f, 400f, 100f)) }
                val coal = GlassView(activity).apply { isPrivate = true }
                addView(bar, FrameLayout.LayoutParams(400, 20))
                addView(toggle, FrameLayout.LayoutParams(-2, -2).apply { topMargin = 100 })
                addView(glass, FrameLayout.LayoutParams(400, 100).apply { topMargin = 400 })
                addView(coal, FrameLayout.LayoutParams(400, 100).apply { topMargin = 600 })
                addView(toast)
                activity.setContentView(this)
                var shown = 0
                var ink = 0f
                all = listOf(
                    Counted(bar, { bar.moves() }) { bar.begin(); bar.setProgress(0.1, animated = false); bar.setProgress(0.9) },
                    Counted(toggle, { if (toggle.requestedFrameRate.isNaN()) 0f else 0.5f }) { toggle.setOn(!toggle.isOn) },
                    Counted(toast, { toast.getChildAt(0).alpha }) { toast.hide(animated = false); toast.show(Toast("Toast ${shown++}", button = Toast.Button("Reopen"))) },
                    Counted(glass, { 0.5f }) {},
                    Counted(coal, { coal.edgeInk = 0.1f + ink % 0.8f; ink += 0.01f; 0.5f }) {},
                )
            }
        }
        eventually("laid out", true) { frame.isShown && frame.width > 0 && frame.windowVisibility == View.VISIBLE }
        frames(10)
        val node = RenderNode("counted").apply { setPosition(0, 0, 1000, 2000) }
        /** Objects made in [work], done once a frame for [count] frames, and in how many of them [value] was on its way. */
        fun count(count: Int, value: () -> Float, before: () -> Unit = {}, work: (Canvas) -> Unit): Pair<Int, Int> {
            var made = 0
            var moving = 0
            repeat(count) {
                frames(1)
                onMain {
                    val now = value()
                    if (now > 0.02f && now < 0.98f) moving++
                    val record = node.beginRecording()
                    before()
                    try {
                        Debug.startAllocCounting()
                        val earlier = Debug.getThreadAllocCount()
                        work(record)
                        made += Debug.getThreadAllocCount() - earlier
                        Debug.stopAllocCounting()
                    } finally { node.endRecording() }
                }
            }
            return made to moving
        }
        val control = arrayOfNulls<Any>(1)
        val (seen) = count(10, { 0.5f }) { control[0] = Any() }
        assertTrue("the counter sees one object a frame: $seen", seen in 10..12)
        for (counted in all) {
            // The first time round makes what is kept.
            repeat(2) { round ->
                onMain(counted.start)
                val (made, moving) = count(12, counted.value) { counted.part.draw(it) }
                if (round == 0) return@repeat
                val name = counted.part.javaClass.simpleName
                assertTrue("$name moved in $moving of 12 frames", moving >= 3)
                assertEquals("$name: objects in 12 frames", 0, made)
            }
        }
        // Glass that fades changes its ink, and makes no outline of it. To ask for the next frame costs Android an object of its own, for whatever view
        // asks first: here another view has asked already, and beside it the same steps are counted against that view alone.
        val coal = all.last().part as GlassView
        val other = all.first().part
        var ink = 0f
        val fade = { _: Canvas -> ink = (ink + 0.04f) % 1f; coal.edgeInk = ink }
        val (made) = count(20, { 0.5f }, before = other::invalidate, work = fade)
        assertEquals("objects for 20 steps of a fade", 0, made)
        val (asks) = count(20, { 0.5f }) { other.invalidate() }
        val (whole) = count(20, { 0.5f }, work = fade)
        assertTrue("a fade that asks for its frames makes $whole, any view that asks $asks", whole <= asks)
    }

    /** Its own number is where it goes, so half way for as long as it asks for frames. */
    private fun ProgressBarView.moves() = if (requestedFrameRate.isNaN()) 0f else 0.5f

    // --- Glass ---

    /** Black and white bars, as far as the eye can see. */
    private class Bars(context: Context) : View(context) {
        private val paint = Paint().apply { color = Color.BLACK }
        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(Color.WHITE)
            for (at in 0 until height step 40) canvas.drawRect(0f, at.toFloat(), width.toFloat(), at + 20f, paint)
        }
    }

    @Test fun glassBlursWhatPlainDrawsAndFollowsIt() = inWindow { activity ->
        class Parts(val scroll: ScrollView, val glass: GlassView, val page: Page)
        val parts = onMain {
            val frame = FrameLayout(activity)
            val scroll = ScrollView(activity).apply {
                // It fades out by itself after a scroll, and those frames are not the glass's.
                isVerticalScrollBarEnabled = false
                addView(LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(Bars(activity), LinearLayout.LayoutParams(-1, 2000))
                    addView(View(activity).apply { setBackgroundColor(Color.RED) }, LinearLayout.LayoutParams(-1, 4000))
                })
            }
            val behind = GlassBackdrop(activity).apply { addView(scroll) }
            val glass = GlassView(activity)
            frame.addView(behind)
            frame.addView(glass, FrameLayout.LayoutParams(400, 200).apply { topMargin = 300; leftMargin = 100 })
            activity.setContentView(frame)
            glass.backdrop = behind
            Parts(scroll, glass, Page(frame))
        }
        val glass = parts.glass
        eventually("laid out", true) { glass.isShown && glass.width > 0 && glass.windowVisibility == View.VISIBLE }
        assertEquals(GlassTier.Blur, onMain { glass.tier })
        fun lights() = (60..140 step 5).map { Color.green(activity.onScreen(glass, 200, it)) }
        val blurred = lights()
        assertTrue("the bars are no bars any more: $blurred", blurred.max() - blurred.min() < 40)
        assertTrue("sharp beside it", (0..40 step 5).map { Color.green(activity.onScreen(glass, -50, it)) }.toSet().size > 1)
        onMain { parts.scroll.scrollTo(0, 3000) }
        val red = activity.onScreen(glass, 200, 100)
        assertTrue("what is behind it now: ${hex(red)}", Color.red(red) > Color.blue(red) + 40)
        onMain { parts.page.frame.viewTreeObserver.addOnDrawListener { parts.page.draws++ } }
        rests(parts.page)
        onMain { GlassForTests.set(isOpaque = true) }
        assertEquals(GlassTier.Opaque, onMain { glass.tier })
        val opaque = activity.onScreen(glass, 200, 100)
        assertEquals("nothing shows through: ${hex(opaque)}", 0xFFFFF6E6.toInt(), opaque)
    }

    /** What lies behind cannot be drawn into a picture of memory: the glass is opaque there, not a thin tint. And hidden glass keeps no drawing. */
    @Test fun glassWithNothingToBlurIsOpaqueAndHiddenGlassKeepsNothing() = inWindow { activity ->
        val (behind, glass) = onMain {
            val frame = FrameLayout(activity)
            val behind = GlassBackdrop(activity).apply { addView(Bars(activity)) }
            val glass = GlassView(activity)
            // Drawn before what lies behind it: there is nothing to blur in the first frame.
            frame.addView(glass, FrameLayout.LayoutParams(400, 200))
            frame.addView(behind, 0)
            activity.setContentView(frame)
            glass.backdrop = behind
            behind to glass
        }
        val drawing = GlassBackdrop::class.java.methods.single { it.name.startsWith("getDrawing$") }
        fun keeps() = (drawing.invoke(behind) as RenderNode).hasDisplayList()
        eventually("kept while it is seen", true) { keeps() }
        assertEquals(GlassTier.Blur, onMain { glass.tier })
        onMain { assertEquals("opaque in memory", 255, Color.alpha(glass.picture().getPixel(200, 100))) }
        val ways = listOf<Pair<() -> Unit, () -> Unit>>(
            { glass.visibility = View.GONE } to { glass.visibility = View.VISIBLE },
            { (glass.parent as View).visibility = View.INVISIBLE } to { (glass.parent as View).visibility = View.VISIBLE },
        )
        for ((hide, show) in ways) {
            onMain(hide)
            frames(3)
            assertFalse("nothing is kept for hidden glass", onMain { behind.invalidate(); keeps() })
            onMain(show)
            eventually("kept again", true) { keeps() }
        }
        val lights = (60..140 step 5).map { Color.green(activity.onScreen(glass, 200, it)) }
        assertTrue("and blurred again: $lights", lights.max() - lights.min() < 40)
    }

    @Test fun overAPageItIsFirmWithLightOnItsRim() = over(::GlassView, FrameLayout.LayoutParams(400, 200)) { page, glass ->
        onMain { page.frame.setBackgroundColor(Color.BLACK) }
        assertEquals(GlassTier.Frost, onMain { glass.tier })
        onMain {
            val picture = glass.picture()
            assertEquals("the firm tint", 224, Color.alpha(picture.getPixel(200, 100)))
            assertTrue("light at the top", Color.alpha(picture.getPixel(200, 0)) > 224)
            assertEquals("a capsule", 0, Color.alpha(picture.getPixel(2, 2)))
        }
        page.frame.tap(200f, 100f)
        assertEquals("glass alone takes no finger", 1, page.taps())
        rests(page)
    }

    /** The looks of the first glass on the screen, frame by frame, while the phone is as [limit] makes it. */
    private fun looksOfTheFirstGlass(limit: PhoneSettings.(Boolean) -> Unit) {
        onMain { GlassForTests.set(isOpaque = null) }
        val power = InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(PowerManager::class.java)
        fun isLimited() = power.isPowerSaveMode || power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        try {
            PhoneSettings.limit(true)
            eventually("the phone is so", true) { isLimited() }
            inWindow { activity ->
                val looks = ArrayList<GlassTier>()
                onMain {
                    val glass = GlassView(activity)
                    activity.setContentView(FrameLayout(activity).apply {
                        viewTreeObserver.addOnDrawListener { looks += glass.tier }
                        addView(glass, FrameLayout.LayoutParams(400, 120))
                    })
                }
                eventually("drawn", true) { looks.isNotEmpty() }
                frames(30)
                assertEquals("the same from the first frame on", setOf(GlassTier.Opaque), onMain { looks.toSet() })
            }
        } finally {
            PhoneSettings.putBack { limit(false) }
            eventually("the phone is as it was", false) { isLimited() }
        }
    }

    /** Else the glass would change before one's eyes at each start, as long as the saver is on. */
    @Test fun withBatterySaverTheFirstFrameIsOpaqueAlready() =
        looksOfTheFirstGlass { setBatterySaver(it) }

    @Test fun onAHotPhoneTheFirstFrameIsOpaqueAlready() =
        looksOfTheFirstGlass { setHot(it) }

    /** To listen for changes takes milliseconds, and the first glass comes in a window's first frame. */
    @Test fun thePhoneIsListenedToAfterTheFrameThatBringsTheGlass() = inWindow { activity ->
        val told = mutableListOf<String>()
        val app = object : ContextWrapper(activity.applicationContext) {
            override fun createWindowContext(display: Display, type: Int, options: Bundle?): Context = super.createWindowContext(display, type, options).also { told += "listens" }
        }
        onMain {
            val frame = FrameLayout(activity)
            frame.viewTreeObserver.addOnDrawListener { if ("drawn" !in told) told += "drawn" }
            frame.addView(GlassView(object : ContextWrapper(activity) { override fun getApplicationContext() = app }), FrameLayout.LayoutParams(400, 120))
            activity.setContentView(frame)
        }
        eventually("the phone is listened to", true) { "listens" in told }
        assertEquals(listOf("drawn", "listens"), onMain { told.toList() })
    }

    /** A start with the search open has all its glass under it: the phone is asked after that first frame, and the glass is right as it comes out. */
    @Test fun coveredGlassAsksThePhoneAfterTheFirstFrame() = inWindow { activity ->
        val told = mutableListOf<String>()
        val app = object : ContextWrapper(activity.applicationContext) {
            override fun getSystemService(name: String): Any? = super.getSystemService(name).also { if (name == Context.POWER_SERVICE) told += "asks" }
        }
        onMain {
            val frame = FrameLayout(activity)
            frame.viewTreeObserver.addOnDrawListener { if ("drawn" !in told) told += "drawn" }
            val glass = GlassView(object : ContextWrapper(activity) { override fun getApplicationContext() = app }).apply { visibility = View.INVISIBLE }
            frame.addView(glass, FrameLayout.LayoutParams(400, 120))
            activity.setContentView(frame)
        }
        eventually("the phone is asked", true) { "asks" in told }
        assertEquals("drawn", onMain { told.first() })
    }

    /** Signing up and off takes milliseconds of the motion that brings the glass back or takes it away. */
    @Test fun thePhoneIsListenedToAsLongAsTheWindowOfTheGlassShows() = inWindow { activity ->
        val told = mutableListOf<String>()
        val app = object : ContextWrapper(activity.applicationContext) {
            override fun createWindowContext(display: Display, type: Int, options: Bundle?): Context = super.createWindowContext(display, type, options).also { told += "listens" }
            override fun unregisterReceiver(receiver: BroadcastReceiver) = super.unregisterReceiver(receiver).also { told += "ended" }
        }
        fun heard() = onMain { told.toList() }
        val looks = ArrayList<GlassTier>()
        val (frame, glass) = onMain {
            GlassForTests.set(isOpaque = null)
            val frame = FrameLayout(activity)
            val glass = GlassView(object : ContextWrapper(activity) { override fun getApplicationContext() = app })
            frame.addView(glass, FrameLayout.LayoutParams(400, 120))
            frame.viewTreeObserver.addOnDrawListener { if (glass.visibility == View.VISIBLE) looks += glass.tier }
            activity.setContentView(frame)
            frame to glass
        }
        eventually("the phone is listened to", listOf("listens")) { told.toList() }
        for (covered in listOf(glass, frame)) {
            onMain { covered.visibility = View.INVISIBLE }
            frames(3)
            onMain { covered.visibility = View.VISIBLE }
            frames(3)
        }
        assertEquals("nothing ends and nothing begins anew under a cover", listOf("listens"), heard())

        // Where the phone has no blurs at all it is opaque already, and the change would prove nothing.
        assertEquals(GlassTier.Frost, onMain { glass.tier })
        onMain { glass.visibility = View.INVISIBLE }
        frames(3)
        try {
            PhoneSettings.setBatterySaver(true)
            eventually("a change is heard while it is covered", GlassTier.Opaque) { glass.tier }
            onMain { looks.clear(); glass.visibility = View.VISIBLE }
            frames(3)
            assertEquals("right from the first frame on", setOf(GlassTier.Opaque), onMain { looks.toSet() })
        } finally {
            PhoneSettings.putBack { setBatterySaver(false) }
        }

        onMain { activity.window.decorView.visibility = View.GONE }
        eventually("a hidden window listens to nothing", listOf("listens", "ended")) { told.toList() }
        onMain { activity.window.decorView.visibility = View.VISIBLE }
        eventually("it is back", listOf("listens", "ended", "listens")) { told.toList() }
        onMain { frame.removeView(glass) }
        eventually("no glass, no listening", listOf("listens", "ended", "listens", "ended")) { told.toList() }
    }

    @Test fun theGlowStaysUnderItsGlass() = over({ ChromeScrim(it, FixedChoices.chromeGlowFeather, FixedChoices.chromeGlowInset, FixedChoices.chromeGlowOpacity) }, FrameLayout.LayoutParams(600, 300)) { page, scrim ->
        onMain { page.frame.setBackgroundColor(Color.BLACK); scrim.shapes = listOf(RectF(100f, 100f, 500f, 200f)) }
        val activity = scrim.context as android.app.Activity
        val inside = activity.onScreen(scrim, 300, 150)
        assertTrue("paper under the glass: ${hex(inside)}", Color.red(inside) in 225..245)
        assertEquals("nothing past it", Color.BLACK, activity.onScreen(scrim, 300, 100 - scrim.reach - 4))
        assertEquals("round at its ends", Color.BLACK, activity.onScreen(scrim, 102, 102))
        rests(page)
    }

    /** In a cold start each kind of drawing needs a shader of its own first, and a blur by the graphics chip needs six. */
    @Test fun theGlowOnlyCopiesAFinishedPicture() = over({ glow(it) }, FrameLayout.LayoutParams(600, 300)) { _, scrim ->
        val asked = mutableListOf<String>()
        val canvas = object : Canvas(Bitmap.createBitmap(600, 300, Bitmap.Config.ARGB_8888)) {
            override fun drawPath(path: Path, paint: Paint) { asked += "a path" }
            override fun drawRoundRect(rect: RectF, rx: Float, ry: Float, paint: Paint) { asked += "a rounded rectangle" }
            override fun drawBitmap(bitmap: Bitmap, src: Rect?, dst: Rect, paint: Paint?) { asked += "a picture" }
        }
        onMain {
            scrim.shapes = listOf(RectF(100f, 100f, 500f, 200f))
            scrim.draw(canvas)
        }
        assertEquals(setOf("a picture"), asked.toSet())
    }

    /** What the graphics chip makes of the iPhone's numbers is what the glow is. */
    private class BlurredByTheChip(context: Context, look: Look, private val shapes: List<RectF>) : View(context) {
        private val density = resources.displayMetrics.density
        private val inset = FixedChoices.chromeGlowInset.toFloat() * density
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.TRANSPARENT
            val ground = (if (look.isPrivate) Palette.privateBackground else Palette.background)[look]
            val ink = if (look.isDark) FixedChoices.chromeGlowOpacity.dark else FixedChoices.chromeGlowOpacity.light
            setShadowLayer((FixedChoices.chromeGlowFeather.toFloat() * density - 0.5f) / 0.57735f, 0f, 0f, ground and 0xFFFFFF or ((ink * 255).roundToInt() shl 24))
        }
        override fun onDraw(canvas: Canvas) = canvas.drawPath(Path().apply {
            for (area in shapes) (minOf(area.width(), area.height()) / 2 - inset).let { addRoundRect(area.left + inset, area.top + inset, area.right - inset, area.bottom - inset, it, it, Path.Direction.CW) }
        }, glow)
    }

    private fun glow(context: Context) = ChromeScrim(context, FixedChoices.chromeGlowFeather, FixedChoices.chromeGlowInset, FixedChoices.chromeGlowOpacity)

    /**
     * No pixel is further away than 3 of 255 and a fifth of the step to its neighbour. The chip needs that fifth: it blurs in a smaller picture, and so its glow
     * stands off its place, on each side of one shape another way: by 0.18 of a pixel at 420, where the glass begins between two pixels. At 640, where the blur is
     * 8 pixels, it is 0.37, so two fifths there. Ours is the same on all sides. Enlarged and side by side the two look alike.
     */
    @Test fun theGlowLooksAsTheChipBlursIt() {
        // A bar's row: a pill, a capsule of two buttons, a round button; and one of an odd height.
        val shapes = listOf(RectF(20f, 20f, 520f, 137f), RectF(560f, 20f, 794f, 137f), RectF(830f, 20f, 947f, 137f), RectF(20f, 180f, 420f, 279f))
        val far = ArrayList<String>()
        fun look(isNight: Boolean, isPrivate: Boolean, ground: Int, density: Int) = inWindow { activity ->
            val (ours, chip) = onMain {
                val config = Configuration(activity.resources.configuration).apply {
                    uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or if (isNight) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                    densityDpi = density
                }
                val place = android.view.ContextThemeWrapper(activity.createConfigurationContext(config), activity.applicationInfo.theme).withPrivateLook(isPrivate)
                val look = Look.of(place)
                assertEquals("the look", (isNight || isPrivate) to isPrivate, look.isDark to look.isPrivate)
                assertEquals("the density", density / 160f, place.resources.displayMetrics.density)
                val ours = glow(place).apply { this.shapes = shapes }
                val chip = BlurredByTheChip(place, look, shapes)
                activity.setContentView(FrameLayout(activity).apply {
                    setBackgroundColor(ground)
                    addView(ours, FrameLayout.LayoutParams(-1, 300).apply { topMargin = 300 })
                    addView(chip, FrameLayout.LayoutParams(-1, 300).apply { topMargin = 700 })
                })
                ours to chip
            }
            activity.onScreen(chip, 5, 5)
            val screen = activity.picture()
            fun part(view: View) = onMain { IntArray(2).also(view::getLocationInWindow) }.let { Bitmap.createBitmap(screen, it[0], it[1], view.width, view.height).pixels() }
            val mine = part(ours)
            val its = part(chip)
            val wide = onMain { chip.width }
            var most = 0
            var over = 0
            for (at in mine.indices) for (shift in listOf(16, 8, 0)) {
                fun its(other: Int) = its[other.coerceIn(its.indices)] shr shift and 0xFF
                val step = listOf(at - 1, at + 1, at - wide, at + wide).maxOf { abs(its(it) - its(at)) }
                val apart = abs((mine[at] shr shift and 0xFF) - its(at))
                most = maxOf(most, apart)
                if (apart > 3 + step * (if (density == 640) 0.4f else 0.2f)) over++
            }
            val name = "${if (isNight) "night" else "day"}${if (isPrivate) ", private" else ""}, over ${hex(ground)} at $density: at most $most of 255, $over over the mark"
            android.util.Log.i("PlainGlow", name)
            assertTrue("something glows by $name", its.toSet().size > 1)
            if (over > 0) far += name
        }
        val own = onMain { InstrumentationRegistry.getInstrumentation().targetContext.resources.configuration.densityDpi }
        for (isNight in listOf(false, true)) for (isPrivate in listOf(false, true)) for (ground in listOf(Color.BLACK, Color.WHITE)) look(isNight, isPrivate, ground, own)
        for (density in listOf(320, 360, 390, 420, 440, 480, 560, 640)) look(isNight = false, isPrivate = false, Color.BLACK, density)
        assertEquals("too far from the chip's", emptyList<String>(), far)
    }

    // --- The place mark ---

    @Test fun aPlaceComesIntoViewPulsesOnceAndIsAsItWas() = inWindow { activity ->
        lateinit var target: View
        lateinit var wide: View
        val frame = onMain {
            val column = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(View(activity), LinearLayout.LayoutParams(1, 6000))
                target = View(activity).apply { setBackgroundColor(Color.WHITE); scaleX = 0.9f }
                addView(target, LinearLayout.LayoutParams(200, 100))
                wide = View(activity).apply { setBackgroundColor(Color.WHITE) }
                addView(wide, LinearLayout.LayoutParams(-1, 100))
                addView(View(activity), LinearLayout.LayoutParams(1, 6000))
            }
            FrameLayout(activity).apply { addView(ScrollView(activity).apply { addView(column) }); activity.setContentView(this) }
        }
        eventually("laid out", true) { target.isShown && target.width > 0 && target.windowVisibility == View.VISIBLE }
        assertFalse(onMain { PlaceMark.isInView(target) })
        val marks = mutableListOf<Boolean>()
        var most = 0f
        onMain {
            frame.viewTreeObserver.addOnPreDrawListener { most = maxOf(most, target.scaleX); true }
            PlaceMark.show(target) { marks += it }
        }
        eventually("marked", listOf(true)) { marks.toList() }
        assertTrue(onMain { PlaceMark.isInView(target) })
        eventually("over", true) { most > 0.92f && target.scaleX == 0.9f && target.scaleY == 1f && target.requestedFrameRate.isNaN() }
        assertEquals(0.9f * 1.04f, most, 0.01f)
        onMain {
            // Its place takes another size in the middle of a pulse, and the wash with it.
            PlaceMark.pulse(target, scales = false)
        }
        frames(4)
        onMain { target.layoutParams = LinearLayout.LayoutParams(400, 100) }
        eventually("washed where it grew", true) { target.width == 400 && target.picture().getPixel(300, 50) != Color.WHITE }
        eventually("over again", true) { target.requestedFrameRate.isNaN() }
        onMain {
            assertEquals("and nothing stays", Color.WHITE, target.picture().getPixel(300, 50))
            assertTrue(PlaceMark.isTooWide(wide))
            PlaceMark.show(wide, wanted = { false }) { marks += it }
            assertEquals(listOf(true, false), marks)
            target.visibility = View.INVISIBLE
            PlaceMark.show(target) { marks += it }
            assertEquals("nothing to see", listOf(true, false, false), marks)
        }
    }

    private fun View.picture(): Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }
    private fun hex(color: Int) = "%08X".format(color)
}
