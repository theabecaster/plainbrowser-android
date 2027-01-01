package com.plainbrowser.app

import android.app.UiModeManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
import android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
import androidx.core.view.children
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.ui.designsystem.PlainSheet
import com.plainbrowser.ui.shell.R as Shell
import java.io.File
import java.util.Base64
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The clock and the signs of the status bar over a page, as they are on the screen. Day and night are the app's own here, and no setting of the phone. */
abstract class SignsTest(hasFieldSheet: Boolean = true) : PagesTest(hasFieldSheet) {
    private val modes = instrumentation.targetContext.getSystemService(UiModeManager::class.java)

    @After fun theDayIsThePhones() = modes.setApplicationNightMode(UiModeManager.MODE_NIGHT_AUTO)

    protected fun night(isOn: Boolean) {
        modes.setApplicationNightMode(if (isOn) UiModeManager.MODE_NIGHT_YES else UiModeManager.MODE_NIGHT_NO)
        eventually("night $isOn") { true.takeIf { (first.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES) == isOn } }
    }

    protected fun opens(color: String, isPrivate: Boolean = false): TabID {
        val html = "<!doctype html><meta name=viewport content='width=device-width'><title>$color</title><body style='background:$color;color:gray;height:3000px'>A page<script>onscroll = () => { document.body.style.background = scrollY > 500 ? '#101418' : '$color' }</script>"
        val id = onMain { windows.store.open(url = "data:text/html;base64," + Base64.getEncoder().encodeToString(html.toByteArray()), window = first.id, isPrivate = isPrivate) }
        eventually("the page speaks") { true.takeIf { windows.store.tabs[id]?.title == color } }
        first.clearForPage()
        eventually("it is drawn") { true.takeIf { first.web != null && covers(first) == 0 } }
        return id
    }

    /** On the main thread. */
    protected fun lightBars(which: Int) = first.window.insetsController!!.systemBarsAppearance and which != 0
    private val areSignsDark get() = lightBars(APPEARANCE_LIGHT_STATUS_BARS)

    /** A picture of the strip, and where the phone has something in it. */
    protected class Strip(private val colors: IntArray, private val width: Int) {
        private val high = colors.size / width
        val ground = colors.toList().groupingBy { it }.eachCount().maxBy { it.value }.key

        /** How far what stands between [from] and [to] of its width stands out from the ground, of 255. A dot is no sign: [part] of the place has to stand out so far. */
        private fun contrast(from: Double, to: Double, part: Double): Float {
            val place = (high / 3 until high * 2 / 3).flatMap { y -> ((width * from).toInt() until (width * to).toInt()).map { x -> colors[y * width + x] } }
            return place.map { abs(Color.luminance(it) - Color.luminance(ground)) * 255 }.sortedDescending()[(place.size * part).toInt()]
        }

        /** The clock, the signs of the networks, and the battery, of whose ink a part is green by day and by night. */
        val contrasts get() = listOf(contrast(0.0, 0.1, 0.05), if (isWide) contrast(0.83, 0.885, 0.05) else contrast(0.75, 0.855, 0.05), contrast(if (isWide) 0.885 else 0.86, 0.95, 0.02))
        /** An open fold's strip: its signs keep their size and stand closer to the end. */
        private val isWide get() = width > high * 16
        /** Black on a white page under a sheet at night, 5.4 to 1, stands out by 57. */
        val isReadable get() = contrasts.all { it > 50 }
        /** What stands out most, wherever it is. */
        val loudest get() = colors.maxOf { abs(Color.luminance(it) - Color.luminance(ground)) } * 255
    }

    /** What the screen shows of it, once Android has given the signs their colour. */
    private fun strip(name: String): Strip {
        val high = onMain { first.window.decorView.rootWindowInsets.getInsets(WindowInsets.Type.statusBars()).top }
        val since = TimeSource.Monotonic.markNow()
        checkNotNull(waitFor { true.takeIf { since.elapsedNow() > 1.5.seconds } })
        val picture = automation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)
        val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "signs").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Strip(IntArray(picture.width * high).also { picture.getPixels(it, 0, picture.width, 0, 0, picture.width, high) }, picture.width)
            .also { note("$name: strip ${it.ground.toUInt().toString(16)}, contrast ${it.contrasts}") }
    }

    /** The page [color] under a whole sheet: the iPhone's dimming, black of 0.20 by day and of 0.48 at night. */
    protected fun dims(name: String, color: Int, isNight: Boolean) {
        val ground = Color.green(strip(name).ground)
        val wanted = color * if (isNight) 0.52 else 0.8
        assertTrue("$name: $ground, not $wanted", abs(ground - wanted) < 2)
    }

    protected fun isReadable(name: String, color: Int?, isDark: Boolean) {
        eventually("$name: the signs turn") { true.takeIf { areSignsDark == !isDark } }
        val strip = strip(name)
        if (color != null) assertEquals(name, color, strip.ground)
        assertTrue("$name: the signs cannot be seen, ${strip.contrasts}", strip.isReadable)
    }

    /** All that the window hears of its signs from now on, on the main thread. */
    protected fun hears(heard: MutableList<Boolean>) {
        val before = first.screen.signsChanged
        first.screen.signsChanged = { before?.invoke(it); heard += it }
        heard.clear()
    }

    protected fun sheetNow(): PlainSheet {
        fun sheets(view: View): List<PlainSheet> = if (view is PlainSheet) listOf(view) else (view as? ViewGroup)?.children?.flatMap(::sheets)?.toList().orEmpty()
        return sheets(first.screen).single { it.isOpen }
    }
}

@RunWith(AndroidJUnit4::class)
class SignsOnThePhoneTest : SignsTest() {
    /** The check itself: signs that are hardly there, and one dark dot where the clock is. */
    @Test fun aDotIsNoClock() {
        val (width, high) = 1080 to 142
        fun strip(ink: Int) = IntArray(width * high) { at ->
            val (x, y) = at % width to at / width
            val isSign = y in 50..85 && x % 12 < 6 && (x in 12..100 || x in 815..1016)
            if (x in 40..47 && y in 60..67) Color.BLACK else if (isSign) ink else 0xFFFAFAFA.toInt()
        }
        val hardly = Strip(strip(0xFFE8E8E8.toInt()), width)
        assertTrue("the dot is loud, ${hardly.loudest}", hardly.loudest > 60)
        assertFalse("and no sign, ${hardly.contrasts}", hardly.isReadable)
        assertTrue(Strip(strip(Color.BLACK), width).isReadable)
    }

    @Test fun theyFollowThePageByDayAndByNight() {
        for (isNight in listOf(false, true)) {
            night(isNight)
            val phase = if (isNight) "night" else "day"
            val light = opens("#fafafa")
            isReadable("$phase-light", 0xFFFAFAFA.toInt(), isDark = false)
            assertEquals("the other bar stands on the window's ground", !isNight, onMain { lightBars(APPEARANCE_LIGHT_NAVIGATION_BARS) })
            opens("#101418")
            isReadable("$phase-dark", 0xFF101418.toInt(), isDark = true)
            onMain { windows.store.select(light) }
            isReadable("$phase-light-again", 0xFFFAFAFA.toInt(), isDark = false)
        }
    }

    @Test fun aLightPageInAPrivateWindowHasDarkSigns() {
        night(false)
        first.goPrivate()
        isReadable("private-empty", null, isDark = true)
        opens("#fafafa", isPrivate = true)
        isReadable("private-light", 0xFFFAFAFA.toInt(), isDark = false)
        opens("#101418", isPrivate = true)
        isReadable("private-dark", 0xFF101418.toInt(), isDark = true)
    }

    /** It may do so while it is scrolled. */
    @Test fun theyFollowAPageThatChangesItsColour() {
        night(false)
        opens("#fafafa")
        isReadable("before", 0xFFFAFAFA.toInt(), isDark = false)
        onMain { first.web!!.scrollTo(0, 3000) }
        isReadable("scrolled", 0xFF101418.toInt(), isDark = true)
        onMain { first.web!!.scrollTo(0, 0) }
        isReadable("back", 0xFFFAFAFA.toInt(), isDark = false)
    }

    /** The colour of the page before is of another tab. */
    @Test fun aNewTabBeginsWithTheWindowsGround() {
        night(true)
        opens("#fafafa")
        isReadable("the page before", 0xFFFAFAFA.toInt(), isDark = false)
        onMain { windows.store.open(window = first.id) }
        isReadable("new-tab", null, isDark = true)
    }

    /** The sheet dims the strip with the page. */
    @Test fun aSheetLeavesThemReadable() {
        for (isNight in listOf(false, true)) {
            night(isNight)
            val name = if (isNight) "night-sheet" else "day-sheet"
            opens("#fafafa")
            onMain { first.findViewById<View>(Shell.id.browserMore).performClick() }
            eventually("the sheet") { true.takeIf { first.screen.isSheetOpen } }
            isReadable(name, null, isDark = false)
            dims(name, 0xFA, isNight)
            onMain { first.screen.back() }
            eventually("it is gone") { true.takeIf { !first.screen.isSheetOpen } }
            // Light enough by itself, and not under the sheet at night.
            opens("#999999")
            isReadable("$name-gray-before", 0xFF999999.toInt(), isDark = false)
            onMain { first.findViewById<View>(Shell.id.browserMore).performClick() }
            isReadable("$name-gray", null, isDark = true)
            onMain { first.screen.back() }
            isReadable("$name-gray-after", 0xFF999999.toInt(), isDark = false)
        }
    }

    /** The window is dark by day too, and the page behind its sheet is dimmed as in any other. */
    @Test fun aSheetInAPrivateWindowDimsByThePhonesDayAndNight() {
        night(false)
        first.goPrivate()
        opens("#fafafa", isPrivate = true)
        onMain { first.findViewById<View>(Shell.id.browserMore).performClick() }
        eventually("the sheet") { true.takeIf { first.screen.isSheetOpen } }
        isReadable("private-day-sheet", null, isDark = false)
        dims("private-day-sheet", 0xFA, isNight = false)
        night(true)
        dims("private-sheet-as-night-comes", 0xFA, isNight = true)
        onMain { first.screen.back() }
        eventually("it is gone") { true.takeIf { !first.screen.isSheetOpen } }
        night(true)
        onMain { first.findViewById<View>(Shell.id.browserMore).performClick() }
        eventually("the sheet at night") { true.takeIf { first.screen.isSheetOpen } }
        dims("private-night-sheet", 0xFA, isNight = true)
    }

    /** Before it has its place nobody knows whether the sheet dims the page: a popover does not. */
    @Test fun aSheetThatHasNoPlaceYetTurnsNothing() {
        night(true)
        opens("#999999")
        isReadable("before-the-sheet", 0xFF999999.toInt(), isDark = false)
        val heard = mutableListOf<Boolean>()
        onMain {
            hears(heard)
            first.findViewById<View>(Shell.id.browserMore).performClick()
            assertTrue("it is open", first.screen.isSheetOpen)
            assertEquals("nothing is dark yet", emptyList<Boolean>(), heard.toList())
        }
        eventually("they turn with it") { true.takeIf { heard.toList() == listOf(true) } }
    }

    /** The finger holds the sheet almost out of the window, where the page is light again, and brings it back. */
    @Test fun theyFollowASheetUnderAFinger() {
        night(true)
        opens("#999999")
        onMain { first.findViewById<View>(Shell.id.browserMore).performClick() }
        isReadable("finger-sheet", null, isDark = true)
        val at = IntArray(2)
        val (sheet, paper) = onMain { sheetNow().let { it to it.getChildAt(1) } }
        onMain { paper.getLocationOnScreen(at) }
        val (x, top) = at[0] + paper.width / 2f to at[1] + 20f
        val bottom = sheet.height - 40f
        val down = SystemClock.uptimeMillis()
        fun finger(action: Int, y: Float) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            try { assertTrue(automation.injectInputEvent(event, true)) } finally { event.recycle() }
        }
        fun moves(from: Float, to: Float) = (1..20).forEach { finger(MotionEvent.ACTION_MOVE, from + (to - from) * it / 20) }
        finger(MotionEvent.ACTION_DOWN, top)
        try {
            moves(top, bottom)
            isReadable("finger-low", null, isDark = false)
            assertTrue("the finger has it still", onMain { sheet.isOpen })
            moves(bottom, top)
            isReadable("finger-back", null, isDark = true)
        } finally {
            finger(MotionEvent.ACTION_UP, top)
        }
    }
}

/** In the wide window of an open fold, where More hangs from its button and the page keeps its light. */
@RunWith(AndroidJUnit4::class)
class SignsOverAPopoverTest : SignsTest(hasFieldSheet = false) {
    @Test fun aPopoverTurnsNothing() {
        night(true)
        opens("#999999")
        val gray = 0xFF999999.toInt()
        isReadable("popover-before", gray, isDark = false)
        val heard = mutableListOf<Boolean>()
        onMain {
            hears(heard)
            assertTrue(first.findViewById<View>(Shell.id.browserMore).performClick())
        }
        eventually("it is open") { true.takeIf { first.screen.isSheetOpen && sheetNow().getChildAt(1).run { isLaidOut && width > 0 } } }
        // Waits, so that it stands, and the strip has the page's own gray: nothing dims it, as a card would.
        isReadable("popover", gray, isDark = false)
        onMain { sheetNow().let { assertTrue("a popover, ${it.getChildAt(1).width} of ${it.width}", it.getChildAt(1).width < it.width * 2 / 3) } }
        onMain { first.screen.back() }
        eventually("it is gone") { true.takeIf { !first.screen.isSheetOpen } }
        isReadable("popover-after", gray, isDark = false)
        assertEquals("the signs never turned", emptyList<Boolean>(), onMain { heard.toList() })
    }
}
