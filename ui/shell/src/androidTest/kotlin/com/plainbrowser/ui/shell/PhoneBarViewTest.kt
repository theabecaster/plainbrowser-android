package com.plainbrowser.ui.shell

import android.content.Context
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.BarButtonKind
import com.plainbrowser.core.browsercore.BarButtonKind.Back
import com.plainbrowser.core.browsercore.BarButtonKind.Forward
import com.plainbrowser.core.browsercore.BarButtonKind.Messages
import com.plainbrowser.core.browsercore.BarButtonKind.More
import com.plainbrowser.core.browsercore.ChromeGeometry
import com.plainbrowser.core.browsercore.ControlVisibility.Shown
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HistoryMenus
import com.plainbrowser.core.browsercore.PillFit
import com.plainbrowser.core.browsercore.PillGlyphs
import com.plainbrowser.core.browsercore.PageAppearanceIndicator
import com.plainbrowser.core.browsercore.PillInk
import com.plainbrowser.core.browsercore.PillPage
import com.plainbrowser.core.browsercore.PillReloadFace
import com.plainbrowser.core.browsercore.PillText
import com.plainbrowser.core.browsercore.PillWords
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.testing.phone.SteadyFrames
import com.plainbrowser.testing.phone.StepsInTime
import com.plainbrowser.ui.designsystem.GlassForTests
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.ProgressBarView
import java.util.Collections
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The bar in a real window: what stands where, whose a touch is, and what waits for a finger. The rules themselves have their tests in browser-core. */
@RunWith(AndroidJUnit4::class)
class PhoneBarViewTest {
    private inner class Row(val activity: ComponentActivity, context: Context, isMirrored: Boolean, width: Int?) {
        val density = context.resources.displayMetrics.density
        val pressed = ArrayList<BarButtonKind>()
        val pageTouches = ArrayList<Int>()
        val bar = PhoneBarView(context).apply { pressed = { this@Row.pressed += it } }
        private var downAt = 0L

        init {
            val page = View(context).apply {
                setBackgroundColor(Color.WHITE)
                @Suppress("ClickableViewAccessibility")
                setOnTouchListener { _, event -> true.also { pageTouches += event.actionMasked } }
            }
            val root = FrameLayout(context).apply {
                layoutDirection = if (isMirrored) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                addView(page)
                // In the middle of the screen: no edge of the system's is near.
                addView(bar, FrameLayout.LayoutParams(width?.let { (it * density).toInt() } ?: -1, -2, Gravity.CENTER_VERTICAL or Gravity.LEFT))
            }
            activity.setContentView(root)
            root.windowInsetsController?.hide(WindowInsets.Type.ime())
        }

        fun view(kind: BarButtonKind): View? = bar.findViewById(
            when (kind) { Back -> R.id.browserBack; Forward -> R.id.browserForward; Messages -> R.id.browserMessages; More -> R.id.browserMore },
        )

        fun sees(kind: BarButtonKind) = view(kind)?.let { it.visibility == View.VISIBLE && it.alpha == 1f } == true
        fun isGone(kind: BarButtonKind) = view(kind)?.let { it.visibility != View.VISIBLE } != false
        fun show(model: PhoneBarModel) = onMain { bar.show(model) }

        fun touch(action: Int, view: View) {
            val (x, y) = onMain { IntArray(2).also(view::getLocationOnScreen).let { it[0] + view.width / 2f to it[1] + view.height / 2f } }
            touch(action, x, y)
        }

        fun touch(action: Int, x: Float, y: Float) {
            val now = SystemClock.uptimeMillis()
            if (action == MotionEvent.ACTION_DOWN) downAt = now
            val event = MotionEvent.obtain(downAt, now, action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            instrumentation.sendPointerSync(event)
            event.recycle()
        }

        fun tap(view: View) {
            touch(MotionEvent.ACTION_DOWN, view)
            touch(MotionEvent.ACTION_UP, view)
        }
    }

    private fun inRow(model: PhoneBarModel, isMirrored: Boolean = false, width: Int? = null, fontScale: Float = 1f, isPrivate: Boolean = false, test: Row.() -> Unit) = inWindow { activity ->
        val row = onMain { Row(activity, activity.looking(isPrivate = isPrivate, fontScale = fontScale), isMirrored, width).also { it.bar.show(model) } }
        eventually("the row stands", true) { row.bar.width > 0 && activity.hasWindowFocus() }
        row.test()
    }

    /** In a cold start the window is still being made then. Each window has a size of its own here: the drawings of another test would hide the work. */
    @Test
    fun theGlassIsDrawnByAnotherThreadBeforeTheFirstLayout() {
        val bars = listOf(
            PhoneBarModel(), PhoneBarModel(messages = Shown), PhoneBarModel(back = Shown, forward = Shown, isBesidePill = false),
        )
        for ((at, model) in bars.withIndex()) inWindow { activity ->
            val makers = Collections.synchronizedList(ArrayList<String>())
            // Opaque glass has no drawing, and an emulator without blurs has no other.
            onMain { GlassForTests.set(isOpaque = false) }
            GlassForTests.makes = { makers += Thread.currentThread().name }
            try {
                val bar = onMain { PhoneBarView(activity.looking(density = 0.81f + at * 0.07f)).apply { show(model) } }
                eventually("drawn", false) { Thread.getAllStackTraces().keys.any { it.name == "glass" } }
                val before = makers.size
                onMain { activity.setContentView(FrameLayout(activity).apply { addView(bar) }) }
                eventually("laid out", true) { bar.width > 0 && bar.isShown }
                frames(5)
                assertEquals("by the other thread alone: $makers", setOf("glass"), makers.toSet())
                assertEquals("nothing is left for the layout", before, makers.size)
            } finally {
                GlassForTests.makes = null
                onMain { GlassForTests.set(isOpaque = null) }
            }
        }
    }

    @Test
    fun theStartScreenHasMoreAloneBesideThePill() = inRow(start) {
        onMain {
            assertTrue(sees(More))
            for (kind in listOf(Back, Forward, Messages)) assertNull("$kind is not even made", view(kind))
            assertNull(bar.findViewById(R.id.browserReload))
            assertTrue(bar.pill.right < view(More)!!.right)
        }
    }

    @Test
    fun eachButtonSaysItsOwnName() = inRow(onPage(canGoForward = true, hasMessages = true)) {
        for (kind in BarButtonKind.entries) tap(view(kind)!!)
        eventually("all four", BarButtonKind.entries.toList()) { pressed.toList() }
        val words = listOf(Words.string.s_back_76900f1b, Words.string.s_forward_f1c65e14, Words.string.s_messages_04d7b483, Words.string.s_more_d47d7cb0)
        assertEquals("to TalkBack too", words.map(activity::getString), onMain { BarButtonKind.entries.map { "${view(it)!!.contentDescription}" } })
    }

    @Test
    fun aDimmedBackTakesNoTap() = inRow(onPage(canGoBack = false)) {
        onMain { assertFalse(view(Back)!!.isEnabled) }
        tap(view(Back)!!)
        tap(view(More)!!)
        eventually("More alone", listOf(More)) { pressed.toList() }
        assertEquals("nor does it fall through to the page", 0, pageTouches.size)
    }

    @Test
    fun whatIsNoGlassIsThePages() = inRow(onPage()) {
        val (x, y) = onMain {
            val at = IntArray(2).also(bar::getLocationOnScreen)
            // The gap between Back's capsule and the pill, past what each lets a finger miss it by.
            (bar.pill.left - 1f).coerceAtLeast((view(Back)!!.right + bar.pill.left) / 2f) + at[0] to at[1] + bar.height / 2f
        }
        touch(MotionEvent.ACTION_DOWN, x, y)
        touch(MotionEvent.ACTION_UP, x, y)
        eventually("the page has it", listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) { pageTouches.toList() }
        assertEquals(emptyList<BarButtonKind>(), pressed)
    }

    @Test
    fun nothingComesUnderAFinger() = inRow(onPage()) {
        val before = onMain { bar.pill.left }
        val from = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, view(Back)!!)
        show(onPage("apple.com", canGoForward = true))
        frames(12)
        onMain {
            assertTrue("no Forward while a finger is down", isGone(Forward))
            assertEquals("the pill stands still", before, bar.pill.left)
            assertTrue("but the address is told", "${bar.pill.stateDescription}".startsWith("https://apple.com/"))
        }
        touch(MotionEvent.ACTION_UP, view(Back)!!)
        eventually("the press was Back's", listOf(Back)) { pressed.toList() }
        eventually("then Forward comes", false) { isGone(Forward) }
        // Whatever waits comes after this time even if nobody lifts.
        assertTrue("with the lift", (SystemClock.uptimeMillis() - from).milliseconds < FixedChoices.barChangeHoldLimit)
        eventually("whole", true) { sees(Forward) }
        assertTrue(onMain { bar.pill.left } > before)
    }

    @Test
    fun forwardPushesThePillAsideOnASpring() = inRow(onPage()) {
        val from = onMain { bar.pill.left }
        var to = 0
        SteadyFrames.judge {
            show(onPage())
            eventually("at rest without it", true) { bar.isAtRest && bar.pill.left == from }
            val whole = FixedChoices.topBarHeight * density
            val steps = StepsInTime(fastest = (0..300).maxOf { abs(Motion.reflow.velocity(whole, 0.0, it / 1000.0)) })
            val places = ArrayList<Int>()
            val ends = eachFrame { time -> steps.add(time, bar.pill.left.toFloat()); places += bar.pill.left }
            try {
                frames(3)
                show(onPage(canGoForward = true))
                // Its button is there before the pill is: the spring goes a little too far and comes back.
                eventually("Forward is in, and at rest", true) { sees(Forward) && bar.isAtRest }
                frames(2)
            } finally { ends() }
            to = onMain { bar.pill.left }
            assertEquals("one place wider", whole, (to - from).toDouble(), 1.0)
            val first = places.takeWhile { it < to }
            assertEquals("it goes one way", first.sorted(), first)
            steps.checkNoJump()
        }
        // And back out of its middle: nothing jumps when it is turned round.
        show(onPage())
        frames(4)
        val turned = onMain { bar.pill.left }
        show(onPage(canGoForward = true))
        frames(1)
        assertTrue(kotlin.math.abs(onMain { bar.pill.left } - turned) < (to - from) / 2)
        eventually("at rest again", true) { bar.isAtRest }
        assertEquals("in again", to, onMain { bar.pill.left })
    }

    @Test
    fun aButtonThatLeavesTakesNoPress() = inRow(onPage(canGoForward = true).copy(history = HistoryMenus(back = true, forward = true, forwardInBack = false))) {
        val forward = view(Forward)!!
        onMain { assertTrue("the control: it has a menu", forward.isLongClickable) }
        show(onPage())
        onMain {
            assertFalse(forward.isClickable)
            val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, forward.width / 2f, forward.height / 2f, 0)
            assertFalse("a finger goes to what comes in its place", forward.dispatchTouchEvent(down))
            down.recycle()
            assertFalse("no menu either", forward.isLongClickable)
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, forward.importantForAccessibility)
        }
        eventually("gone", true) { isGone(Forward) }
    }

    private fun Row.read() = onMain { ArrayList<View>().also(bar::addChildrenForAccessibility).map { it.id } }

    // A short name: before a longer one Reload gives way in a narrow row.
    @Test
    fun talkBackAndTheTabKeyReadFromBackToMore() = inRow(onPage("a.io", canGoForward = true, hasMessages = true)) {
        val all = listOf(R.id.browserBack, R.id.browserForward, R.id.browserAddress, R.id.browserMessages, R.id.browserMore)
        assertEquals(all, read())
        val keys = onMain { ArrayList<View>().also { bar.addFocusables(it, View.FOCUS_FORWARD, View.FOCUSABLES_ALL) }.map { it.id } }
        assertEquals(all.take(3) + R.id.browserReload + all.drop(3), keys)
        show(start)
        assertEquals(listOf(R.id.browserAddress, R.id.browserMore), read())
    }

    @Test
    fun mirroredTheRowBeginsAtTheRight() = inRow(onPage("a.io", canGoForward = true, hasMessages = true), isMirrored = true) {
        onMain {
            val middles = listOf(More, Messages).map { view(it)!!.run { (left + right) / 2 } } + bar.pill.run { (left + right) / 2 } +
                listOf(Forward, Back).map { view(it)!!.run { (left + right) / 2 } }
            assertEquals("each further to the right than the one before", middles.distinct().sorted(), middles)
            assertTrue("Reload stands at the pill's left end", bar.findViewById<View>(R.id.browserReload)!!.left < bar.pill.width / 2)
        }
    }

    @Test
    fun aFingerFindsEveryButton() {
        for (width in listOf(320, 360, 411, 700)) inRow(onPage("a.io", canGoForward = true, hasMessages = true), width = width) {
            onMain {
                for (kind in BarButtonKind.entries) view(kind)!!.run {
                    assertTrue("$kind at $width dp is ${this.width / density} dp wide", this.width / density >= 47.9)
                    assertTrue(height / density >= 47.9)
                }
                bar.findViewById<View>(R.id.browserReload)!!.run { assertTrue("Reload at $width dp", this.width / density >= 47.9 && height / density >= 47.9) }
                assertTrue("none over the other at $width dp", view(Back)!!.right <= view(Forward)!!.left && view(Messages)!!.right <= view(More)!!.left)
            }
        }
    }

    @Test
    fun reloadAndStopShareOnePlace() = inRow(onPage()) {
        val asked = ArrayList<String>()
        onMain {
            bar.pill.onReload = { asked += "reload" }
            bar.pill.onStop = { asked += "stop" }
        }
        val button = bar.findViewById<View>(R.id.browserReload)!!
        assertEquals("Reload", onMain { "${button.contentDescription}" })
        tap(button)
        show(onPage(isLoading = true))
        assertEquals("Stop", onMain { "${button.contentDescription}" })
        tap(button)
        eventually("each its own", listOf("reload", "stop")) { asked.toList() }
        show(start)
        onMain { assertEquals(View.GONE, button.visibility) }
    }

    @Test
    fun pageAppearanceStandsAtThePillsStart() = inRow(onPage()) {
        var opened = 0
        onMain {
            bar.pill.onAppearanceMenu = { opened += 1 }
            assertNull("not made before a page needs it", bar.findViewById(R.id.browserPageAppearance))
        }
        show(onPage(appearance = PageAppearanceIndicator.Dark, isAppearanceOwn = true))
        val glyph = bar.findViewById<View>(R.id.browserPageAppearance)!!
        onMain {
            assertTrue("at once: ${glyph.left} to ${glyph.right}", glyph.left == 0 && glyph.width >= 44 * glyph.resources.displayMetrics.density && glyph.height == bar.pill.height)
            assertEquals("Page Appearance", "${glyph.contentDescription}")
            assertEquals("Dark, this site", "${glyph.stateDescription}")
            assertTrue("what a tap does", glyph.createAccessibilityNodeInfo().actionList.any { "${it.label}" == "Shows Dark, Light and Off for this site." })
            assertEquals("its name can be shown large", "Page Appearance", "${bar.labelled(bar.pill.left + glyph.width / 2f, 1f)?.label}")
            assertNull("the address has none", bar.labelled(bar.pill.left + bar.pill.width / 2f, 1f))
        }
        tap(glyph)
        eventually("a tap opens its menu", 1) { opened }
        onMain { assertTrue("and a long press", glyph.performLongClick()) }
        assertEquals(2, opened)
        show(onPage(appearance = PageAppearanceIndicator.Off))
        onMain { assertEquals("Off, all sites", "${glyph.stateDescription}") }
        show(onPage(appearance = PageAppearanceIndicator.Light))
        onMain { assertEquals("Light, all sites", "${glyph.stateDescription}") }
        show(onPage())
        onMain { assertEquals(View.GONE, glyph.visibility) }
    }

    @Test
    fun aLongHostTakesPageAppearancesRoom() = inRow(onPage(appearance = PageAppearanceIndicator.Dark), width = 360) {
        val glyph = bar.findViewById<View>(R.id.browserPageAppearance)!!
        onMain { assertEquals("the control", View.VISIBLE, glyph.visibility) }
        show(onPage(host = "a-very-long-host-name-for-one-site.com", appearance = PageAppearanceIndicator.Dark))
        onMain { assertEquals(View.GONE, glyph.visibility) }
    }

    @Test
    fun inArabicPageAppearanceIsAtTheRight() = inRow(onPage(appearance = PageAppearanceIndicator.Dark), isMirrored = true) {
        onMain { bar.findViewById<View>(R.id.browserPageAppearance)!!.let { assertEquals(bar.pill.width, it.right) } }
    }

    @Test
    fun thePillSaysItsPageAndItsTabs() = inRow(onPage(page = PillPage("http://www.example.com/a", notSecure = true))) {
        onMain {
            val said = "${bar.pill.stateDescription}"
            assertEquals("Not Secure, http://www.example.com/a, 3 tabs", said)
            assertEquals("Address", "${bar.pill.contentDescription}")
        }
        show(start)
        onMain { assertNull("an empty pill has nothing to say", bar.pill.stateDescription) }
    }

    /** What the pill has no room to show is still said: all of the address, and what the page is. */
    @Test
    fun aNarrowPillSaysTheWholeAddress() {
        val address = "http://one.two.three.a-very-long-host-name-for-one-site.com/a/b?c=d"
        val pages = listOf(
            PillPage(address) to "$address, 3 tabs",
            PillPage(address, notSecure = true) to "Not Secure, $address, 3 tabs",
            PillPage(address, isReader = true) to "Reader, $address, 3 tabs",
            PillPage(address, isPrivate = true, notSecure = true) to "Not Secure, $address, 3 tabs",
            PillPage("https://www.google.com/search?q=heron", query = "heron") to "https://www.google.com/search?q=heron, 3 tabs",
        )
        for ((page, said) in pages) inRow(onPage(canGoForward = true, hasMessages = true, page = page), width = 320, fontScale = 2f) {
            assertEquals(said, onMain { "${bar.pill.stateDescription}" })
        }
    }

    @Test
    fun aChangeOfDirectionTurnsThePillRound() = inRow(onPage()) {
        val reload = bar.findViewById<View>(R.id.browserReload)!!
        val width = onMain {
            assertEquals("at the right end", bar.pill.width, reload.right)
            (bar.parent as View).layoutDirection = View.LAYOUT_DIRECTION_RTL
            bar.pill.width
        }
        frames(5)
        onMain {
            assertEquals("the control: as wide as before", width, bar.pill.width)
            assertEquals("at the left end", 0, reload.left)
        }
    }

    @Test
    fun messagesHasItsNameForLargeText() = inRow(onPage(hasMessages = true), fontScale = 2f) {
        onMain {
            for (kind in listOf(Back, Messages, More)) view(kind)!!.run {
                val label = bar.labelled(left + width / 2f, height / 2f)
                assertEquals("$contentDescription", label?.label)
                assertNotNull("$kind: its glyph", label?.glyph)
                assertFalse(label!!.hasMenu)
            }
        }
        onMain { bar.labelled(view(Messages)!!.run { left + width / 2f }, 10f)!!.press() }
        assertEquals(listOf(Messages), pressed)
    }

    /** On its way to more room the pill is narrower than its text was fitted to. */
    @Test
    fun noLetterStandsOutsideThePill() = inWindow { activity ->
        val place = onMain { activity.looking() }
        val density = activity.resources.displayMetrics.density
        val (rest, narrow) = (300 * density).toInt() to (150 * density).toInt()
        val margin = (100 * density).toInt()
        fun dark(address: String, width: Int, from: Int, to: Int): Int = onMain {
            val pill = PillView(place)
            pill.show(PillModel(PillPage(address)), rest / density.toDouble())
            pill.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((44 * density).toInt(), View.MeasureSpec.EXACTLY))
            pill.layout(0, 0, width, pill.measuredHeight)
            val picture = Bitmap.createBitmap(width + 2 * margin, pill.height, Bitmap.Config.ARGB_8888)
            Canvas(picture).apply { drawColor(Color.WHITE); translate(margin.toFloat(), 0f); pill.draw(this) }
            (from until to).sumOf { x -> (pill.height / 3 until pill.height * 2 / 3).count { y -> Color.green(picture.getPixel(x, y)) < 110 } }
        }
        for (address in listOf("https://a-name-of-thirty-letters-x.com/", "https://one.very.long-host-that-has-no-room-in-any-pill-of-any-phone.com/")) {
            assertTrue("the control: letters inside", dark(address, narrow, margin, margin + narrow) > 0)
            assertEquals("before it", 0, dark(address, narrow, 0, margin - 2))
            assertEquals("after it", 0, dark(address, narrow, margin + narrow + 2, narrow + 2 * margin))
        }
    }

    /** A private page whose host has no room: the mark that says it is private keeps its full ink, the host's head goes into nothing. */
    @Test fun thePrivateMarkIsWholeWhereTheHostFades() { markBeforeAFade(PillPage("https://a-very-long-host-name-for-one-site.com/", isPrivate = true), "private-mark") }

    /** Letters that run from the right do not take the mark with them to the other end. */
    @Test fun thePrivateMarkIsWholeBeforeASearchInHebrew() {
        fun mark(query: String, name: String) = markBeforeAFade(PillPage("https://www.google.com/search?q=x", query = query, isPrivate = true), name)
        val (latin, hebrew) = mark("birds that cross the valley in autumn and in spring", "private-mark-search") to mark("ציפורים נודדות בעמק החולה בסתיו ובאביב", "private-mark-hebrew")
        // Letters in its place are as bright as the mark.
        val others = latin.zip(hebrew).count { (one, other) -> abs(one - other) > 24 }
        assertTrue("the same mark before both: $others of ${latin.size} points are others", latin.size == hebrew.size && others < latin.size / 50)
    }

    /** Where the fade begins between two pixels, the first column of the letters once stayed whole: a thin line beside the mark. It depends on the display's density and the pill's width. */
    @Test fun noLineStandsWhereTheTextComesOutOfNothing() {
        for (dpi in listOf(330, 360, 390, 420, 440)) for (width in 360..361) {
            val _ = markBeforeAFade(PillPage("https://www.google.com/search?q=x", query = "ציפורים נודדות בעמק החולה בסתיו ובאביב", isPrivate = true), null, dpi, width)
        }
    }

    /** @return the red of each point where the mark stands */
    private fun markBeforeAFade(page: PillPage, name: String?, dpi: Int? = null, width: Int = 360): List<Int> {
        var points = emptyList<Int>()
        inWindow { activity ->
            val pill = onMain {
                val own = activity.resources.configuration.densityDpi
                val place = activity.looking(isPrivate = true, fontScale = 2f, density = if (dpi == null) 1f else (dpi + 0.5f) / own)
                val bar = PhoneBarView(place)
                bar.show(onPage(canGoForward = true, hasMessages = true, page = page))
                activity.setContentView(FrameLayout(place).apply { addView(bar, FrameLayout.LayoutParams((width * place.resources.displayMetrics.density).toInt(), -2, Gravity.CENTER)) })
                bar.pill
            }
            eventually("the row stands", true) { pill.width > 0 && activity.hasWindowFocus() }
            frames(30)
            val picture = activity.picture()
            if (name != null) picture.keep(name)
            val at = onMain { IntArray(2).also(pill::getLocationInWindow) }
            val density = pill.resources.displayMetrics.density
            // The text's room starts 16 dp in; the mark is wider than 12.
            fun brightest(from: Double, to: Double) = ((from * density).toInt() until (to * density).toInt()).maxOf { x ->
                (at[1] + pill.height / 4 until at[1] + pill.height * 3 / 4).maxOf { y -> Color.red(picture.getPixel(at[0] + x, y)) }
            }
            val mark = brightest(16.0, 28.0)
            assertTrue("the mark's ink: $mark", mark > 215)
            val fit = PillFit(PillWords("", "Private") { "" }, PillLettering(pill.context)::width)
            val face = fit.face(page, pill.width / density.toDouble(), PillGlyphs(), PillReloadFace.Reload)
            assertTrue("the control: it fades", face.fades)
            val lead = face.leadWidth
            val soft = FixedChoices.pillHostFadeWidth
            val (first, last) = brightest(15 + lead, 16 + lead + soft / 6) to brightest(16 + lead + soft, 16 + lead + 2 * soft)
            assertTrue("the text comes out of nothing${dpi?.let { " at $it dpi, $width dp" } ?: ""}: $first, then $last", first < last - 60 && last > 180)
            val columns = (16 * density).toInt() until (28 * density).toInt()
            points = columns.flatMap { x -> (pill.height / 4 until pill.height * 3 / 4).map { y -> Color.red(picture.getPixel(at[0] + x, at[1] + y)) } }
        }
        return points
    }

    /** Seen in a picture: the bubbles are as large beside large text as beside small, and stand in the middle of their place, not of the wider one a finger has. */
    @Test fun messagesStandsInItsPlace() = messagesStands(fontScale = 1f, isMirrored = false)
    @Test fun messagesStandsInItsPlaceBesideLargeText() = messagesStands(fontScale = 2f, isMirrored = false)
    @Test fun messagesStandsInItsPlaceMirrored() = messagesStands(fontScale = 1f, isMirrored = true)

    private fun messagesStands(fontScale: Float, isMirrored: Boolean) = inWindow { activity ->
        val bar = onMain {
            val place = activity.looking(fontScale = fontScale)
            val bar = PhoneBarView(place).apply { show(onPage(hasMessages = true)) }
            activity.setContentView(FrameLayout(place).apply {
                layoutDirection = if (isMirrored) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                setBackgroundColor(Color.WHITE)
                addView(bar, FrameLayout.LayoutParams((402 * resources.displayMetrics.density).toInt(), -2, Gravity.CENTER))
            })
            bar
        }
        eventually("the row stands", true) { bar.pill.width > 0 && activity.hasWindowFocus() }
        frames(30)
        val picture = activity.picture()
        val at = onMain { IntArray(2).also(bar::getLocationInWindow) }
        val density = activity.resources.displayMetrics.density
        // Two places of 44 dp end the row, 12 dp from the side; Messages has the inner one.
        val from = if (isMirrored) 12 + 44 else 402 - 12 - 88
        val columns = (0 until (44 * density).toInt()).filter { x ->
            (at[1] + bar.height / 5 until at[1] + bar.height * 4 / 5).any { y -> Color.red(picture.getPixel(at[0] + (from * density).toInt() + x, y)) < 90 }
        }
        val said = "from ${columns.first() / density} to ${(columns.last() + 1) / density} of 44"
        assertEquals("$said: its middle", 22f, (columns.first() + columns.last() + 1) / 2f / density, 0.6f)
        assertEquals("$said: its width", 30.6f, columns.size / density, 1f)
    }

    /** Words that are cut stand in the pill's middle like whole ones, whichever way the row runs. */
    @Test fun aCutPlaceholderStandsInTheMiddle() = cutPlaceholder(isPrivate = false)
    /** The private mark before them leaves them less room. Past the pill's end their "…" would not be seen. */
    @Test fun aCutPrivatePlaceholderStandsInTheMiddle() = cutPlaceholder(isPrivate = true)

    private fun cutPlaceholder(isPrivate: Boolean) {
        val model = if (isPrivate) start.copy(pill = start.pill.copy(page = start.pill.page.copy(isPrivate = true))) else start
        for (isMirrored in listOf(false, true)) inRow(model, isMirrored, width = 320, fontScale = 2f, isPrivate = isPrivate) {
            onMain {
                val pill = bar.pill
                val drawn = Bitmap.createBitmap(pill.width, pill.height, Bitmap.Config.ARGB_8888)
                for (at in 0 until pill.childCount) pill.getChildAt(at).alpha = 0f
                pill.draw(Canvas(drawn))
                val inked = (0 until drawn.width).filter { x -> (drawn.height / 4 until drawn.height * 3 / 4).any { y -> Color.alpha(drawn.getPixel(x, y)) > 128 } }
                val (before, after) = inked.first() / density to (drawn.width - 1 - inked.last()) / density
                val said = "mirrored $isMirrored: $before dp before the words, $after after, in ${pill.width / density}"
                // Whole, the words are wider than the pill.
                val words = PillText(pill.context.getString(Words.string.s_search_or_enter_address_2384f43d), PillInk.Placeholder)
                val whole = PillLettering(pill.context).width(words)
                assertTrue("the control: they are cut, $whole dp, $said", whole > pill.width / density - 2 * PillFit.END)
                assertEquals(said, before, after, 3f)
            }
        }
    }

    /** The small pill says the whole host in its middle, whichever way the row runs, and the line of a load is as long as the pill is wide. */
    @Test fun theSmallPillSaysItInItsMiddle() {
        val middles = listOf(false, true).map { isMirrored ->
            var middle = 0f
            inRow(onPage(host = "example.com", isLoading = true), isMirrored) {
                onMain {
                    bar.fitSmall()
                    bar.collapse(1.0, ChromeGeometry(700.0, 32.0, hasButtonBar = false))
                    val pill = bar.pill
                    val beside = 120
                    val drawn = Bitmap.createBitmap(pill.width + 2 * beside, pill.height, Bitmap.Config.ARGB_8888)
                    // The letters alone: every child is glass, its glow, a button or the line.
                    for (at in 0 until pill.childCount) pill.getChildAt(at).alpha = 0f
                    Canvas(drawn).run { translate(beside.toFloat(), 0f); pill.draw(this) }
                    // Without the grabber at the lower edge.
                    val inked = (0 until drawn.width).filter { x -> (drawn.height / 4 until drawn.height * 3 / 4).any { y -> Color.alpha(drawn.getPixel(x, y)) > 128 } }
                    middle = ((inked.first() + inked.last()) / 2f - drawn.width / 2f) / density
                    val line = (0 until pill.childCount).map(pill::getChildAt).single { it is ProgressBarView }
                    assertTrue("it is longer than the pill between the buttons: ${line.left} to ${line.right} of ${pill.width}", line.left < 0 && line.right > pill.width)
                }
            }
            middle
        }
        assertTrue("$middles", middles.all { abs(it) < 3 })
    }
}
