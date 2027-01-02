package com.plainbrowser.ui.shell

import android.app.Activity
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.plainbrowser.core.browsercore.StartShortcut
import com.plainbrowser.platform.strings.R.string
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The start page at rest, on a phone. Its arithmetic is in `StartPlacesTests`. */
class StartPageTest {
    private val picks = ArrayList<StartShortcut>()
    private var searches = 0
    private val both = listOf(StartShortcut.PrivateTab, StartShortcut.ReopenClosedTab)

    private fun showing(
        shortcuts: List<StartShortcut> = both, profile: String? = null, fontScale: Float = 1f, language: String = "en", high: Int = 620, wide: Int = 360,
        isDark: Boolean = false, isPrivate: Boolean = false, test: (StartPage) -> Unit,
    ) = inWindow { activity ->
        val page = onMain {
            val context = activity.looking(isDark = isDark, isPrivate = isPrivate, fontScale = fontScale, language = language)
            val density = context.resources.displayMetrics.density
            StartPage(context).also { page ->
                page.search = { searches++ }
                page.pressed = { picks += it }
                page.show(StartPage.Content(profile, shortcuts))
                val place = FrameLayout(context)
                place.layoutDirection = context.resources.configuration.layoutDirection
                place.addView(page, FrameLayout.LayoutParams((wide * density).roundToInt(), (high * density).roundToInt()).apply { topMargin = (60 * density).roundToInt() })
                activity.setContentView(place)
            }
        }
        eventually("in the window", true) { page.isLaidOut && page.isShown }
        frames(2)
        test(page)
    }

    private fun View.dp(value: Float) = value * resources.displayMetrics.density
    private fun StartPage.at(view: View) = Rect(0, 0, view.width, view.height).also { offsetDescendantRectToMyCoords(view, it) }
    private fun StartPage.part(id: Int): View = findViewById(id)
    private val StartPage.column get() = getChildAt(0) as ViewGroup
    private val StartPage.items get() = (part(R.id.startShortcuts) as ViewGroup).let { row -> (0 until row.childCount).map { row.getChildAt(it) as TextView } }
    private val StartPage.sentence get() = (part(R.id.startSentence) as TextView).text.toString()
    /** As a finger does it: through the page, at the middle of the thing. */
    private fun StartPage.tap(view: View) = onMain {
        val place = at(view)
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, down + 20L * action, action, place.exactCenterX(), place.exactCenterY(), 0)
            dispatchTouchEvent(event)
            event.recycle()
        }
    }

    @Test
    fun theColumnHasTheIPhonesPlaces() = showing { page ->
        val mark = page.at(page.part(R.id.startMark))
        val sentence = page.at(page.part(R.id.startSentence))
        val button = page.at(page.part(R.id.startSearch))
        val row = page.at(page.part(R.id.startShortcuts))
        assertEquals("the mark's place", page.dp(132f), mark.width().toFloat(), 1.5f)
        assertEquals("under the mark", page.dp(24f), (sentence.top - mark.bottom).toFloat(), 1.5f)
        // What is seen of the button begins two under what a finger has.
        assertEquals("over the button", page.dp(16f - 2f), (button.top - sentence.bottom).toFloat(), 1.5f)
        assertEquals("under the button", page.dp(16f - 2f), (row.top - button.bottom).toFloat(), 1.5f)
        for (part in listOf(mark, sentence, button, row)) assertEquals("in the middle", page.width / 2f, part.exactCenterX(), 1.5f)
        assertEquals("in the middle of what is free", (page.height - page.dp(156f)) / 2, (mark.top + row.bottom) / 2f, 2f)
    }

    @Test
    fun theShortcutsAreColumnsOfOneWidth() = showing(listOf(StartShortcut.PrivateTab, StartShortcut.ReopenClosedTab, StartShortcut.ImportData)) { page ->
        assertEquals(1, page.items.map { it.width }.toSet().size)
        assertTrue(page.items.all { it.width <= page.dp(108f) + 1 && it.width >= page.dp(48f) - 1 && it.height >= page.dp(48f) - 1 })
        val lefts = page.items.map { page.at(it) }
        for ((one, next) in lefts.zipWithNext()) assertEquals(page.dp(8f), (next.left - one.right).toFloat(), 1.5f)
        assertEquals("the whole name is said", page.context.getString(string.s_reopen_closed_tab_c5a521a2), page.items[1].contentDescription)
    }

    /** What is seen of Private Tab's sign, read from the iPhone's picture: 22.3 wide and 26.7 high. It ends with its word. */
    @Test
    fun thePrivateSignIsAsLargeAsTheIPhones() {
        for ((fontScale, grown) in listOf(1f to 1f, 2f to 23f / 17f)) showing(listOf(StartShortcut.PrivateTab), fontScale = fontScale) { page ->
            val sign = onMain { page.items.single().compoundDrawablesRelative[1] }
            val picture = Bitmap.createBitmap(sign.bounds.width(), sign.bounds.height(), Bitmap.Config.ARGB_8888)
            onMain { sign.draw(Canvas(picture)) }
            fun seen(x: Int, y: Int) = Color.alpha(picture.getPixel(x, y)) > 127
            val columns = (0 until picture.width).filter { x -> (0 until picture.height).any { seen(x, it) } }
            val rows = (0 until picture.height).filter { y -> (0 until picture.width).any { seen(it, y) } }
            assertEquals("wide at $fontScale", page.dp(22.3f) * grown, (columns.last() - columns.first() + 1).toFloat(), page.dp(0.8f))
            assertEquals("high at $fontScale", page.dp(26.7f) * grown, (rows.last() - rows.first() + 1).toFloat(), page.dp(0.8f))
        }
    }

    /** Read from the iPhone's pictures, in the icon's units: 600 wide, 620 high. It is the same by day and by night. */
    @Test
    fun theMarkHasTheIPhonesColors() {
        val paper = mapOf((45 to 300) to 0xFFF6E6, (45 to 560) to 0xFFF6E6, (300 to 555) to 0xFFF6E6, (447 to 153) to 0xFF9275, (420 to 180) to 0xFC675C, (403 to 197) to 0xED4B57)
        val dawn = mapOf((250 to 110) to 0x3536C3, (250 to 300) to 0xAFAFD6, (250 to 345) to 0xFF8D6F, (300 to 340) to 0xFFCEB7, (200 to 355) to 0xCFC5CF, (300 to 450) to 0x13195B)
        val eye = mapOf((250 to 110) to 0x4B4E50, (300 to 308) to 0xECECEC, (300 to 345) to 0xECECEC, (250 to 345) to 0x292929, (300 to 480) to 0x111111)
        for ((isDark, isPrivate) in listOf(false to false, true to false, false to true)) showing(isDark = isDark, isPrivate = isPrivate) { page ->
            val mark = page.part(R.id.startMark)
            val picture = Bitmap.createBitmap(mark.width, mark.height, Bitmap.Config.ARGB_8888)
            onMain { mark.draw(Canvas(picture)) }
            for ((at, color) in paper + if (isPrivate) eye else dawn) {
                val seen = picture.getPixel(at.first * mark.width / 600, at.second * mark.height / 620)
                val off = listOf(0, 8, 16).maxOf { abs((seen shr it and 0xFF) - (color shr it and 0xFF)) }
                assertTrue("dark $isDark, private $isPrivate, $at: ${Integer.toHexString(seen)}", off <= 6)
            }
            assertTrue("the corner is folded away", Color.alpha(picture.getPixel(mark.width * 560 / 600, mark.height * 60 / 620)) < 60)
        }
    }

    /** The layer that is shown against the same drawing in memory: a shadow under the ring, past the view's end, and nothing else. */
    @Test
    fun theMarkOnTheScreenIsWholeWithItsShadow() = showing { page ->
        val mark = page.part(R.id.startMark)
        val place = IntArray(2).also { onMain { mark.getLocationInWindow(it) } }
        val around = mark.dp(20f).roundToInt()
        val seen = Bitmap.createBitmap(mark.width + 2 * around, mark.height + 2 * around, Bitmap.Config.ARGB_8888)
        val copied = CompletableFuture<Int>()
        val from = Rect(place[0] - around, place[1] - around, place[0] + mark.width + around, place[1] + mark.height + around)
        val window = generateSequence(page.context) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().first().window
        PixelCopy.request(window, from, seen, { copied.complete(it) }, Handler(Looper.getMainLooper()))
        assertEquals(PixelCopy.SUCCESS, copied.get(10, TimeUnit.SECONDS))
        fun light(x: Int, y: Int) = seen.getPixel(x, y).let { Color.red(it) + Color.green(it) + Color.blue(it) }
        val middle = seen.width / 2
        val ground = light(middle, 2)
        assertTrue("the ring", abs(Color.blue(seen.getPixel(middle, around + mark.height * 30 / 620)) - 0xE6) <= 3)
        val under = around + mark.height * 600 / 620 + mark.dp(3f).roundToInt()
        assertTrue("its shadow: ${light(middle, under)} on $ground", light(middle, under) < ground - 40)
        val foot = around + mark.width * 45 / 600
        assertTrue("under the stem, outside the view", light(foot, around + mark.height + mark.dp(3f).roundToInt()) < ground - 40)
    }

    /** Read from the iPhone's picture: 21 from the button to the sign, 3.4 from the sign to its word's capital. */
    @Test
    fun theSignStandsCloseToItsWord() = showing(listOf(StartShortcut.PrivateTab)) { page ->
        val item = page.items.single()
        val button = page.at(page.part(R.id.startSearch))
        val picture = Bitmap.createBitmap(item.width, item.height, Bitmap.Config.ARGB_8888)
        onMain { item.draw(Canvas(picture)) }
        val rows = (0 until picture.height).filter { y -> (0 until picture.width).any { Color.alpha(picture.getPixel(it, y)) > 127 } }
        val gap = rows.zipWithNext().first { (one, next) -> next > one + 1 }
        assertEquals("to the word", page.dp(3.4f), (gap.second - gap.first - 1).toFloat(), page.dp(0.8f))
        // What is seen of the button ends two over its end.
        assertEquals("from the button", page.dp(21f - 2f), (page.at(item).top + rows.first() - button.bottom).toFloat(), page.dp(1f))
    }

    @Test
    fun aTapDoesWhatItSaysOnce() = showing { page ->
        page.tap(page.part(R.id.startSearch))
        eventually("Search", 1) { searches }
        for (item in page.items) page.tap(item)
        eventually("the shortcuts", both) { picks.toList() }
    }

    /** The open search lies over them. */
    @Test
    fun nothingIsPressedUnderTheSearch() = showing { page ->
        onMain { page.isFieldOpen = true }
        for (view in listOf(page.part(R.id.startSearch)) + page.items) page.tap(view)
        frames(3)
        assertEquals(0 to 0, searches to picks.size)
        eventually("they are gone", 0f to 0f) { page.part(R.id.startSearch).alpha to page.part(R.id.startShortcuts).alpha }
        assertEquals("the mark and the sentence stay", 1f, onMain { page.column.alpha }, 0f)
        onMain { page.isFieldOpen = false }
        eventually("they are back", 1f to 1f) { page.part(R.id.startSearch).alpha to page.part(R.id.startShortcuts).alpha }
        page.tap(page.items[0])
        eventually("the shortcut", listOf(StartShortcut.PrivateTab)) { picks.toList() }
    }

    @Test
    fun itStepsBackAndComesWholeEvenInTheMiddleOfItsWay() = showing { page ->
        onMain { page.setReceded(true, animated = true) }
        frames(3)
        page.tap(page.part(R.id.startSearch))
        onMain { page.setReceded(false, animated = true) }
        eventually("whole", true) { page.column.alpha == 1f && page.column.scaleX == 1f && page.column.translationY == 0f }
        assertEquals(0, searches)
        onMain { page.setReceded(true, animated = false) }
        assertEquals(0f, onMain { page.column.alpha }, 0f)
        assertEquals("nothing for TalkBack", View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, onMain { page.column.importantForAccessibility })
    }

    @Test
    fun theSentenceSaysWhereItSearches() {
        showing { assertEquals("Start with a search or an address.", it.sentence) }
        showing(profile = "Work") { assertEquals("Start with a search or an address in Work.", it.sentence) }
    }

    @Test
    fun aPrivateTabSaysSo() = showing(listOf(StartShortcut.RegularTab), profile = "Work", isPrivate = true) { page ->
        assertTrue(page.part(R.id.startPrivateTitle).isShown)
        assertEquals("Plain keeps no history of private tabs.", page.sentence)
        assertEquals("one line", 1, page.items.single().lineCount)
    }

    @Test
    fun whatIsNotBuiltHasNoPlace() = showing(listOf(StartShortcut.ArchivedTabs)) { page ->
        assertTrue(page.items.isEmpty())
        assertEquals(View.GONE, page.part(R.id.startShortcuts).visibility)
    }

    /** What has no room is scrolled to, and no word is cut. */
    @Test
    fun theLargestWordsInASmallWindow() {
        for (language in listOf("en", "es", "ar")) for (isPrivate in listOf(false, true)) {
            val all = listOf(if (isPrivate) StartShortcut.RegularTab else StartShortcut.PrivateTab, StartShortcut.ReopenClosedTab, StartShortcut.ImportData)
            showing(all, fontScale = 2f, language = language, high = 300, wide = 320, isPrivate = isPrivate) { page ->
                val name = "$language, private $isPrivate"
                onMain { page.scrollTo(0, page.column.height) }
                frames(2)
                for (view in page.items + page.part(R.id.startSearch) + page.part(R.id.startSentence)) {
                    val place = page.at(view)
                    assertTrue("$name: $place in ${page.width}", place.left >= 0 && place.right <= page.width)
                    val words = (view as TextView).layout
                    assertNotNull(words)
                    assertTrue("$name: ${view.text} is cut below", words.height <= view.height - view.totalPaddingTop - view.totalPaddingBottom)
                    for (line in 0 until words.lineCount) assertEquals("$name: ${view.text}", 0, words.getEllipsisCount(line))
                }
                val last = page.at(page.items.last())
                assertTrue("$name: the last one is reached", last.bottom - page.scrollY <= page.height)
                if (language == "ar") assertTrue("from the right", page.at(page.items[0]).left > page.at(page.items[1]).left)
            }
        }
    }

    /** Pictures to look at. They prove nothing by themselves. */
    @Test
    fun pictures() {
        for (isDark in listOf(false, true)) for (isPrivate in listOf(false, true)) inWindow { activity ->
            onMain {
                activity.setContentView(StartPage(activity.looking(isDark = isDark, isPrivate = isPrivate)).apply {
                    show(StartPage.Content(null, listOf(if (isPrivate) StartShortcut.RegularTab else StartShortcut.PrivateTab, StartShortcut.ReopenClosedTab)))
                })
            }
            frames(20)
            activity.picture().keep("start-page${if (isPrivate) "-private" else ""}${if (isDark) "-dark" else ""}")
        }
    }
}
