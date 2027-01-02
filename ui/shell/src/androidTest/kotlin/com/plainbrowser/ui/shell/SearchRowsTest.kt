package com.plainbrowser.ui.shell

import android.app.UiModeManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.provider.Settings
import android.text.TextPaint
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.AddressBarSuggestion
import com.plainbrowser.core.browsercore.OpenTabSearch
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.ui.designsystem.Metrics
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.typeface
import com.plainbrowser.ui.designsystem.withPrivateLook
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The rows under the field in a window of their own (iOS: SearchSheetTests, SearchSheetRowTests). */
@RunWith(AndroidJUnit4::class)
class SearchRowsTest {
    private val picks = ArrayList<SearchRow>()
    private val closes = ArrayList<SearchRow>()
    private var edits = 0

    private fun page(name: String, title: String? = "About $name", isFavorite: Boolean = false, isSaved: Boolean = false) =
        SearchRow.Suggested(AddressBarSuggestion.Page("https://www.$name.com/path", title, isFavorite, isSaved))
    private fun search(words: String) = SearchRow.Suggested(AddressBarSuggestion.Search(words))
    private val tab = UUID.randomUUID()
    private fun openTab(isElsewhere: Boolean = false) =
        SearchRow.OpenTab(OpenTabSearch.Candidate(tab, "https://www.heron.com/", "Herons", Instant.fromEpochSeconds(0), isElsewhere))

    private fun showing(
        fontScale: Float = 1f, language: String = "en", high: Int = 300, isDark: Boolean = false, isPrivate: Boolean = false, wide: Int = 360, test: (SearchRows) -> Unit,
    ) = inWindow { activity ->
        val rows = onMain {
            val context = activity.looking(isDark = isDark, isPrivate = isPrivate, fontScale = fontScale, language = language)
            val density = context.resources.displayMetrics.density
            SearchRows(context, { closes += it }, { edits++ }) { picks += it }.also { list ->
                val place = FrameLayout(context)
                // The window turns round for a language only as a whole.
                place.layoutDirection = context.resources.configuration.layoutDirection
                place.addView(list, FrameLayout.LayoutParams((wide * density).roundToInt(), (high * density).roundToInt()).apply { topMargin = (100 * density).roundToInt() })
                activity.setContentView(place)
            }
        }
        eventually("in the window", true) { rows.isLaidOut && rows.isShown }
        test(rows)
    }

    private val SearchRows.content get() = getChildAt(0) as ViewGroup
    private val SearchRows.all get() = (0 until content.childCount).mapNotNull { content.getChildAt(it) as? SuggestionRow }
    private fun SearchRows.row(place: Int) = all.single { it.place == place && !it.isLeaving }
    private fun SearchRows.put(vararg next: SearchRow) {
        onMain { show(next.toList()) }
        eventually("the list", next.toList()) { shown }
        frames(2)
    }
    private fun SearchRows.settled(count: Int) = eventually("nothing fades", count to true) { all.size to all.all { it.alpha == 1f } }
    private fun View.dp(value: Float) = value * resources.displayMetrics.density

    private fun SuggestionRow.drawn() = onMain { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) } }
    /** Where there is ink in these columns; null without any. */
    private fun Bitmap.ink(columns: IntRange = 0 until width): Rect? {
        var box: Rect? = null
        for (x in columns) for (y in 0 until height) if (Color.alpha(getPixel(x, y)) > 40) box = (box ?: Rect(x, y, x + 1, y + 1)).apply { union(x, y, x + 1, y + 1) }
        return box
    }

    @Test
    fun aRowHasTheIPhonesPlaces() = showing { list ->
        list.put(page("heron"), search("herons in winter"), openTab(), page("no-title", title = null))
        for (place in 0..3) {
            val row = list.row(place)
            assertEquals("the height", row.dp(52f), row.height.toFloat(), 0.6f)
            assertEquals("the place", row.dp(52f) * place, row.top.toFloat(), 2f)
            val picture = row.drawn()
            val icon = picture.ink(0 until row.dp(48f - 6).toInt())!!
            assertEquals("the symbol in its column", row.dp(24f), icon.exactCenterX(), row.dp(1f))
            assertEquals("the symbol in the middle", row.dp(26f), icon.exactCenterY(), row.dp(1.5f))
            val words = picture.ink(row.dp(48f - 4).toInt() until picture.width)!!
            assertEquals("the words' edge", row.dp(48f), words.left.toFloat(), row.dp(2f))
            assertTrue("over and under the words", words.top >= row.dp(5f) && words.bottom <= row.dp(47f))
        }
    }

    /** Where the letters and the lines of a sign are fullest, each has the system's own text colour, and nothing of the paper's ink. */
    private fun theInks(isDark: Boolean = false, isPrivate: Boolean = false, words: Long, quiet: Long) = showing(isDark = isDark, isPrivate = isPrivate) { list ->
        list.fills()
        list.writesIn(words, quiet)
    }

    private fun SearchRows.fills() {
        put(page("heron"), search("herons"), page("egret", isFavorite = true), page("stork", isSaved = true))
        settled(4)
    }

    private fun SearchRows.writesIn(words: Long, quiet: Long) {
        val wrong = ArrayList<String>()
        fun same(what: String, expected: Long, seen: Int) {
            val off = listOf(24, 16, 8, 0).maxOf { abs((expected shr it and 255).toInt() - (seen ushr it and 255)) }
            if (off > 2) wrong += "$what: %08X, not %08X".format(seen, expected)
        }
        for (place in 0..3) {
            val row = row(place)
            val picture = row.drawn()
            fun fullest(across: IntRange, down: IntRange) = across.flatMap { x -> down.map { y -> picture.getPixel(x, y) } }.maxBy(Color::alpha)
            fun across(from: Float, to: Float) = row.dp(from).toInt()..row.dp(to).toInt()
            // Of a row 52 dp high: a larger text makes the row higher, and its lines move with it.
            fun down(from: Float, to: Float) = (row.height * from / 52f).toInt()..(row.height * to / 52f).toInt()
            val text = row.dp(46f).toInt() until picture.width
            same("the sign of row $place", quiet, fullest(across(4f, 42f), down(6f, 46f)))
            if (place == 1) same("what is searched for", words, fullest(text, down(6f, 46f)))
            else {
                same("the title of row $place", words, fullest(text, down(6f, 26f)))
                same("under the title of row $place", quiet, fullest(text, down(32f, 46f)))
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun theInksByDay() = theInks(words = 0xFF000000, quiet = 0x993C3C43)
    @Test fun theInksByNight() = theInks(isDark = true, words = 0xFFFFFFFF, quiet = 0x99EBEBF5)
    @Test fun theInksInPrivate() = theInks(isDark = true, isPrivate = true, words = 0xFFFFFFFF, quiet = 0x99EBEBF5)

    @Test
    fun higherContrastMakesTheQuietInkFirmer() = inHigherContrast {
        theInks(words = 0xFF000000, quiet = 0xCC3C3C43)
        theInks(isDark = true, words = 0xFFFFFFFF, quiet = 0xB2EBEBF5)
        theInks(isDark = true, isPrivate = true, words = 0xFFFFFFFF, quiet = 0xB2EBEBF5)
    }

    /** The same rows and the same field by day, by night, in higher contrast and back. What is private is dark by day too. */
    @Test
    fun whatStandsThereTakesEachLook() = inWindow { activity ->
        val modes = instrumentation.targetContext.getSystemService(UiModeManager::class.java)
        try {
            modes.setApplicationNightMode(UiModeManager.MODE_NIGHT_NO)
            val (usual, coal) = onMain {
                listOf(activity, activity.withPrivateLook(true)).map { SearchRows(it, {}) { row -> picks += row } }.also { lists ->
                    val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    for (list in lists) column.addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
                    activity.setContentView(column)
                }
            }
            val field = onMain { AddressText(activity) { }.also { (usual.parent as ViewGroup).addView(it) } }
            for (list in listOf(usual, coal)) list.fills()
            fun look(isDark: Boolean, words: Long, quiet: Long, privateQuiet: Long) {
                modes.setApplicationNightMode(if (isDark) UiModeManager.MODE_NIGHT_YES else UiModeManager.MODE_NIGHT_NO)
                eventually("dark $isDark", isDark) { activity.resources.configuration.isNightModeActive }
                frames(3)
                usual.writesIn(words, quiet)
                coal.writesIn(0xFFFFFFFF, privateQuiet)
                assertEquals("what is typed", words.toInt(), onMain { field.currentTextColor })
            }
            look(false, 0xFF000000, 0x993C3C43, 0x99EBEBF5)
            look(true, 0xFFFFFFFF, 0x99EBEBF5, 0x99EBEBF5)
            inHigherContrast {
                look(true, 0xFFFFFFFF, 0xB2EBEBF5, 0xB2EBEBF5)
                look(false, 0xFF000000, 0xCC3C3C43, 0xB2EBEBF5)
            }
            look(false, 0xFF000000, 0x993C3C43, 0x99EBEBF5)
        } finally { modes.setApplicationNightMode(UiModeManager.MODE_NIGHT_AUTO) }
    }

    @Test
    fun inArabicARowIsTurnedRound() = showing(language = "ar") { list ->
        list.put(page("heron"), openTab())
        for (row in listOf(list.row(0), list.row(1))) {
            val picture = row.drawn()
            assertEquals("the symbol", row.width - row.dp(24f), picture.ink(row.width - row.dp(42f).toInt() until row.width)!!.exactCenterX(), row.dp(1f))
            assertEquals("the words", row.width - row.dp(48f), picture.ink(0 until row.width - row.dp(44f).toInt())!!.right.toFloat(), row.dp(2f))
        }
    }

    /** With the largest text a row grows, and a long title and address are cut to their one line. */
    @Test
    fun theLargestTextFits() = showing(fontScale = 2f) { list ->
        val long = "a very long name that goes on and on and does not end before the row does"
        list.put(page("heron", title = long), SearchRow.Suggested(AddressBarSuggestion.Page("https://heron.com/${long.replace(' ', '-')}/end", "Herons", isFavorite = true)))
        for (row in listOf(list.row(0), list.row(1))) {
            assertTrue("it grows: ${row.height}", row.height > row.dp(60f))
            val ink = row.drawn().ink()!!
            assertTrue("inside: $ink", ink.top >= row.dp(5f) && ink.bottom <= row.height - row.dp(5f) && ink.right <= row.width - row.dp(11f))
        }
    }

    /** The first list is there at once, to be read on the key's own frame. */
    @Test
    fun theFirstListDoesNotFade() = showing { list ->
        onMain { list.show(listOf(page("heron"))); list.showNow() }
        assertEquals(listOf(1f), onMain { list.all.map { it.alpha } })
    }

    @Test
    fun twoListsOfOneFrameAreOneChange() = showing { list ->
        list.put(page("heron"))
        onMain { list.show(listOf(page("egret"))); list.show(listOf(page("heron"))) }
        frames(3)
        assertEquals(1, onMain { list.all.size })
    }

    private val reminds = SearchRow.DefaultBrowser(isDone = false)
    private val isDefault = SearchRow.DefaultBrowser(isDone = true)
    private fun SuggestionRow.close() = (0 until childCount).map(::getChildAt).singleOrNull { it.isShown }

    /** Its words are all there in every language and size, beside its Close, and the answer moves nothing. */
    @Test
    fun theReminderShowsAllItsWordsAndIsAsTallWithTheAnswer() {
        for (language in listOf("en", "es", "ar")) for (scale in listOf(1f, 1.3f, 2f)) showing(scale, language, high = 500) { list ->
            val at = "$language at $scale"
            list.put(reminds)
            val row = onMain { list.row(0) }
            val asks = row.drawn()
            val close = checkNotNull(onMain { row.close() }) { at }
            assertEquals("$at, what the finger has", row.dp(Metrics.tapTarget), close.width.toFloat(), 1f)
            assertEquals(at, if (language == "ar") 0 else row.width - close.width, close.left)
            val ink = asks.ink(close.left until close.right)!!
            assertEquals("$at, the sign of Close", row.dp(13f), ink.width().toFloat(), row.dp(4f))
            val fromEnd = if (language == "ar") ink.exactCenterX() else row.width - ink.exactCenterX()
            assertEquals("$at, seen in the middle of 44 that stand 4 from the end", row.dp(4f + 44f / 2), fromEnd, 1f)
            val words = asks.ink(if (language == "ar") close.right until row.width else 0 until close.left)!!
            assertTrue("$at, over and under the words: $words in ${row.height}", words.top >= row.dp(4f) && words.bottom <= row.height - row.dp(4f))
            val free = if (language == "ar") words.left else row.width - words.right
            assertTrue("$at, the words end 4 before those 44: $free", free >= row.dp(52f) - 1f)
            val high = row.height
            if (language == "en" && scale == 1f) assertEquals("$at, a title over two lines that stand 18 apart", row.dp(20f + 2f + 18f + 15f + 2 * 5f), high.toFloat(), row.dp(1f))
            list.put(isDefault)
            assertSame("$at, one row", row, onMain { list.row(0) })
            assertEquals("$at, the answer", high, row.height)
            assertEquals("$at, no Close", null, onMain { row.close() })
            assertTrue("$at, other words", !asks.sameAs(row.drawn()))
            // The view is used again for a page, which has no Close and its usual height.
            onMain { list.clear() }
            list.put(page("heron"))
            assertSame("$at, used again", row, onMain { list.row(0) })
            assertEquals(at, null, onMain { row.close() })
            if (scale == 1f) assertEquals(at, row.dp(52f), row.height.toFloat(), 0.6f)
        }
    }

    /** The widths are the screens'; the list lies in from both edges. */
    @Test
    fun theReminderLeavesNoShortWordAlone() {
        for ((language, two) in listOf("en" to "blocking on.", "es" to "bloqueo activado.")) for (scale in listOf(1f, 1.3f)) for (wide in listOf(360, 384, 402, 411, 430)) showing(scale, language, high = 500, wide = wide - 2 * Spacing.s.toInt()) { list ->
            for (shown in listOf(reminds, isDefault)) {
                list.put(shown)
                val row = onMain { list.row(0) }
                val picture = row.drawn()
                val words = row.dp(46f).toInt() until row.width - row.dp(52f).toInt()
                val end = picture.ink(words)!!.bottom
                val last = Bitmap.createBitmap(picture, 0, end - row.dp(8f).toInt(), picture.width, row.dp(8f).toInt()).ink(words)!!
                val lastTwo = TextPaint().apply { textSize = row.dp(TextStyle.Footnote.sp * scale); typeface = TextStyle.Footnote.typeface }.measureText(two)
                val at = "$language at $scale, $wide wide: the last line has ${last.width()}, its last two words $lastTwo"
                assertTrue(at, last.width() > lastTwo - row.dp(3f))
                // The iPhone's own break: "... in Plain, with / blocking on."
                if (shown == reminds && language == "en" && scale == 1f && wide == 402) assertEquals(at, lastTwo, last.width().toFloat(), row.dp(3f))
            }
        }
    }

    @Test
    fun theReminderIsTakenAndClosedEachByItself() = showing { list ->
        list.put(reminds)
        val row = onMain { list.row(0) }
        list.finger(row.height / 2f, row.height / 2f)
        eventually("taken", listOf<SearchRow>(reminds) to 0) { picks.toList() to closes.size }
        val close = onMain { row.close()!! }
        list.finger(row.height / 2f, row.height / 2f, x = close.left + close.width / 2f)
        eventually("closed", 1 to listOf<SearchRow>(reminds)) { picks.size to closes.toList() }
        list.put(isDefault)
        list.finger(row.height / 2f, row.height / 2f)
        frames(5)
        assertEquals("the answer leads nowhere", 1 to 1, onMain { picks.size to closes.size })
    }

    /** Also with the largest text, where the sentence is not drawn. */
    @Test
    fun theReminderIsReadWhole() = showing(fontScale = 2f) { list ->
        list.put(reminds)
        val asks = onMain { list.row(0).createAccessibilityNodeInfo() }
        assertEquals("Set as Default Browser, Open links from every app in Plain, with blocking on.", asks.text.toString())
        assertEquals("focus.defaultBrowser" to true, asks.viewIdResourceName to asks.isClickable)
        val close = onMain { list.row(0).close()!!.createAccessibilityNodeInfo() }
        assertEquals("Close" to "focus.defaultBrowser.close", close.contentDescription to close.viewIdResourceName)
        list.put(isDefault)
        val done = onMain { list.row(0).createAccessibilityNodeInfo() }
        assertEquals("Plain is your default, Links from every app open here, with blocking on.", done.text.toString())
        assertEquals("focus.defaultBrowser.done" to false, done.viewIdResourceName to done.isClickable)
    }

    /** A day counts only for a row of which more than half is there to be seen. */
    @Test
    fun halfOfTheReminderIsInSightOrItIsNot() = showing(high = 100) { list ->
        list.put(page("heron"))
        assertEquals(false, onMain { list.showsReminder })
        list.put(*(listOf(reminds) + many(page("heron"))).take(8).toTypedArray())
        list.settled(8)
        val half = onMain { list.row(0).height / 2 }
        var told = 0
        onMain { list.moved = { told++ } }
        for ((y, isSeen) in listOf(half - 2 to true, half + 2 to false, 0 to true)) assertEquals("$y", isSeen, onMain { list.scrollTo(0, y); list.showsReminder })
        assertEquals("each step is told", 3, told)
    }

    /** What stays at its place keeps its row and is never touched. What changes only fades, where it is, and a place never has more or less than one row's worth of ink. */
    @Test
    fun nothingSlidesAndTheFadesAddUp() = showing { list ->
        list.put(page("heron"), page("egret"), search("bittern"))
        val stays = onMain { list.row(0) }
        val seen = ArrayList<String>()
        var middle = 0
        val high = onMain { list.row(0).height }
        val stop = eachFrame {
            if (list.shown.size != 2) return@eachFrame
            val rows = list.all
            if (stays.alpha != 1f || stays.top != 0) seen += "the one that stays: ${stays.alpha} at ${stays.top}"
            for (row in rows) if (row.isLaidOut && row.top % high != 0) seen += "between two places: ${row.top}"
            val second = rows.filter { it.place == 1 }
            if (second.size == 2) {
                val sum = second.sumOf { it.alpha.toDouble() }
                if (abs(sum - 1) > 0.02) seen += "the second place: $sum"
                if (second.all { it.alpha > 0.05f }) middle++
            }
        }
        onMain { list.show(listOf(page("heron"), search("bittern"))) }
        eventually("changed", 2) { list.shown.size }
        list.settled(2)
        stop()
        assertEquals(emptyList<String>(), seen)
        assertTrue("the control: it was seen on its way", middle > 0)
        assertSame(stays, onMain { list.row(0) })
        assertEquals("search bittern", onMain { list.row(1).shown!!.identity })
    }

    /** One that comes back while it still goes is the same row, and goes on from what is seen of it. */
    @Test
    fun aRowThatComesBackIsTheSame() = showing { list ->
        list.put(page("heron"), page("egret"))
        val egret = onMain { list.row(1) }
        onMain { list.show(listOf(page("heron"), page("stork"))); list.showNow() }
        eventually("on its way", true) { egret.alpha < 0.9f }
        val (before, after) = onMain { val was = egret.alpha; list.show(listOf(page("heron"), page("egret"))); list.showNow(); was to egret.alpha }
        assertEquals(before, after, 0.01f)
        assertSame(egret, onMain { list.row(1) })
        list.settled(2)
        assertTrue(onMain { egret.isEnabled })
    }

    private fun many(vararg first: SearchRow) = (first.toList() + (1..8).map { page("bird$it") }).take(8).toTypedArray()

    @Test
    fun theListGoesToItsTopOnlyForAnotherFirstRow() = showing(high = 150) { list ->
        list.put(*many(page("heron")))
        onMain { list.scrollTo(0, 100) }
        list.put(*many(page("heron"), page("egret")))
        assertEquals("the same first row", 100, onMain { list.scrollY })
        list.settled(8)
        onMain { list.fling(4000) }
        frames(3)
        val was = onMain { list.row(1) }
        val y = onMain { list.show(many(page("stork")).toList()); (was.top - list.scrollY).also { list.showNow() } }
        frames(1)
        assertEquals("another one", 0, onMain { list.scrollY })
        // It leaves where it was seen, though the list under it went to its top.
        assertTrue("it goes", onMain { was.isLeaving })
        assertEquals(y, onMain { was.top })
        frames(20)
        assertEquals("the glide has ended", 0, onMain { list.scrollY })
        list.settled(8)
    }

    @Test
    fun aShorterListIsNotScrolledPastItsEnd() = showing(high = 150) { list ->
        list.put(*many(page("heron")))
        onMain { list.scrollTo(0, 10_000) }
        list.put(page("heron"), page("egret"), page("stork"))
        assertEquals(onMain { list.content.height - list.height }, onMain { list.scrollY })
        list.put(page("heron"))
        assertEquals(0, onMain { list.scrollY })
    }

    @Test
    fun withoutMotionTheListIsCrossfaded() = showing { list ->
        list.put(page("heron"))
        val setting = Settings.Global.ANIMATOR_DURATION_SCALE
        val was = Settings.Global.getString(list.context.contentResolver, setting) ?: "null"
        try {
            PhoneSettings.set("global", setting, "0")
            eventually("nothing moves", true) { MotionPolicy.reduces }
            onMain { list.show(listOf(page("egret"))); list.showNow() }
            assertEquals("one row, whole", listOf(1f), onMain { list.all.map { it.alpha } })
        } finally {
            PhoneSettings.putBack {
                set("global", setting, "1.0")
                eventually("motion is on again", false) { MotionPolicy.reduces }
                set("global", setting, was)
            }
        }
    }

    private fun SearchRows.finger(from: Float, to: Float, steps: Int = 8, x: Float = width / 2f) = onMain {
        val down = SystemClock.uptimeMillis()
        fun tell(action: Int, y: Float, at: Long) = MotionEvent.obtain(down, at, action, x, y, 0).also { dispatchTouchEvent(it); it.recycle() }
        tell(MotionEvent.ACTION_DOWN, from, down)
        if (to != from) for (step in 1..steps) tell(MotionEvent.ACTION_MOVE, from + (to - from) * step / steps, down + 8L * step)
        tell(MotionEvent.ACTION_UP, to, down + 8L * steps + 8)
    }

    @Test
    fun aTapPicksAndADragDoesNot() = showing { list ->
        list.put(page("heron"), openTab())
        val high = onMain { list.row(0).height }
        list.finger(high * 1.5f, high * 1.5f)
        eventually("the tab", listOf<SearchRow>(openTab())) { picks.toList() }
        // It ends on the row that it began on.
        list.finger(high * 0.1f, high * 0.9f)
        frames(5)
        assertEquals(1, onMain { picks.size })
        // A row on its way out is no row for a finger.
        onMain { list.show(listOf(page("egret"))); list.showNow() }
        val gone = onMain { list.all.first { it.isLeaving } }
        onMain { gone.performClick() }
        assertEquals("the one under the empty place", 1, onMain { picks.size })
    }

    @Test
    fun underTheLastRowAFingerIsTheCards() = showing { list ->
        list.put(page("heron"))
        val event = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 50f, onMain { list.height - 5f }, 0)
        assertEquals(false, onMain { list.dispatchTouchEvent(event) })
        event.recycle()
    }

    /** The names are the iPhone's, and what is read is the title, then what stands under it. */
    @Test
    fun theRowsAreReadBestFirst() = showing { list ->
        list.put(openTab(), page("heron", isFavorite = true), search("herons"), openTab(isElsewhere = true))
        val nodes = onMain { list.heard().map(View::createAccessibilityNodeInfo) }
        assertEquals(listOf("suggestion.tab.0", "suggestion.page.1", "suggestion.search.2", "suggestion.tab.3"), nodes.map { it.viewIdResourceName })
        assertEquals(
            listOf("Herons, Switch to Tab · heron.com", "About heron, heron.com/path", "herons", "Herons, Switch to Window · heron.com"),
            nodes.map { it.text.toString() },
        )
        assertEquals(listOf("Shows this open tab", null, null, "Shows this tab in its window"), nodes.map { it.actionList.single { a -> a.id == AccessibilityNodeInfo.ACTION_CLICK }.label })
    }

    /** A row that stays keeps its view, which then is no longer in the order of the places. */
    @Test
    fun rowsThatChangedAreReadBestFirstToo() = showing { list ->
        list.put(page("heron"), page("egret"), page("stork"))
        list.settled(3)
        list.put(page("crane"), page("egret"), page("ibis"))
        list.settled(3)
        assertTrue("the control: the views stand in another order", onMain { list.all.map { it.place } } != listOf(0, 1, 2))
        assertEquals(listOf(0, 1, 2), onMain { list.heard().map { (it as SuggestionRow).place } })
    }

    // The favorites over the rows.

    private val birds = listOf("heron", "egret", "stork", "crane", "ibis", "wren", "robin", "finch").map { AddressBarSuggestion.Page("https://www.$it.com/", it.replaceFirstChar(Char::uppercase), isFavorite = true) }
    private val SearchRows.strip get() = content.findViewById<FavoritesStrip>(R.id.searchFavorites)
    private val FavoritesStrip.tiles get() = (getChildAt(0) as ViewGroup).let { all -> (0 until all.childCount).map(all::getChildAt) }
    private fun SearchRows.put(favorites: List<AddressBarSuggestion.Page>, vararg next: SearchRow) {
        onMain { show(next.toList(), favorites); showNow() }
        frames(2)
    }
    private fun SearchRows.drag(fromX: Float, fromY: Float, byX: Float, byY: Float, steps: Int = 10) = onMain {
        val down = SystemClock.uptimeMillis()
        fun tell(action: Int, share: Float, at: Long) = MotionEvent.obtain(down, at, action, fromX + byX * share, fromY + byY * share, 0).also { dispatchTouchEvent(it); it.recycle() }
        tell(MotionEvent.ACTION_DOWN, 0f, down)
        for (step in 1..steps) tell(MotionEvent.ACTION_MOVE, step / steps.toFloat(), down + 16L * step)
        tell(MotionEvent.ACTION_UP, 1f, down + 16L * steps + 300)
    }

    @Test
    fun theFavoritesHaveTheIPhonesPlaces() = showing { list ->
        list.put(birds, page("owl"))
        val strip = onMain { list.strip }
        assertEquals("the strip", strip.dp(88f), strip.height.toFloat(), 0.6f)
        assertEquals("the first row", strip.dp(88f), onMain { list.row(0).top }.toFloat(), 0.6f)
        for (place in 0..2) {
            val tile = onMain { strip.tiles[place] }
            val picture = onMain { Bitmap.createBitmap(tile.width, tile.height, Bitmap.Config.ARGB_8888).also { tile.draw(Canvas(it)) } }
            val disc = Bitmap.createBitmap(picture, 0, 0, picture.width, tile.dp(53f).toInt()).ink()!!
            assertEquals("the disc is round", tile.dp(52f), disc.width().toFloat(), 2f)
            assertEquals(tile.dp(52f), disc.height().toFloat(), 2f)
            assertEquals("one every 76", tile.dp(76f * place + 34f), tile.left + disc.exactCenterX(), 2f)
            assertEquals("under the field", tile.dp(8f), tile.top.toFloat(), 1f)
            val name = Bitmap.createBitmap(picture, 0, tile.dp(54f).toInt(), picture.width, picture.height - tile.dp(54f).toInt()).ink()!!
            assertTrue("the name is whole", name.bottom + tile.dp(54f) < tile.height - 1)
        }
    }

    @Test
    fun aFavoriteIsTakenAndHeldAndOneThatLeavesIsNeither() = showing { list ->
        list.put(birds, page("owl"), page("kite"))
        val y = onMain { list.dp(34f) }
        list.finger(y, y, x = onMain { list.dp(76f + 34f) })
        eventually("the second", listOf<SearchRow>(SearchRow.Suggested(birds[1]))) { picks.toList() }
        val held = onMain { list.strip.tiles[0].performLongClick() }
        assertEquals(true to 1, held to edits)
        onMain { list.show(listOf(page("hawk"), page("lark"))); list.showNow() }
        assertTrue("it leaves", onMain { list.strip.isLeaving })
        assertEquals("nor by TalkBack", 1, onMain { list.strip.tiles[0].performLongClick(); list.strip.tiles[0].performClick(); edits })
        assertEquals(1, onMain { picks.size })
        frames(1)
        list.finger(y, y, x = onMain { list.dp(34f) })
        eventually("the row that stands there now", SearchRow.Suggested((page("hawk") as SearchRow.Suggested).suggestion) as SearchRow) { picks.last() }
        list.settled(2)
        assertEquals(View.GONE, onMain { list.strip.visibility })
    }

    /** The rows under it stand elsewhere then: they fade too, and none slides. */
    @Test
    fun typingAndErasingTenTimesLeavesNothingBehind() = showing { list ->
        val typed = arrayOf<SearchRow>(page("owl"), search("owls"))
        val untyped = listOf<SearchRow>(page("owl"), page("kite"))
        list.put(birds, *untyped.toTypedArray())
        val slid = ArrayList<String>()
        val high = onMain { list.dp(52f) }
        val stop = eachFrame {
            for (row in list.all) if (row.isLaidOut && listOf(0f, list.dp(88f)).none { from -> abs((row.top - from) / high - ((row.top - from) / high).roundToInt()) < 0.03f }) slid += "${row.top}"
        }
        repeat(10) {
            onMain { list.show(typed.toList()); list.showNow() }
            frames(it % 4)
            onMain { list.show(untyped, birds); list.showNow() }
            frames(it % 3)
        }
        list.settled(2)
        assertEquals("the favorites are back", listOf(1f, 0f), onMain { listOf(list.strip.alpha, list.strip.top.toFloat()) })
        onMain { list.show(typed.toList()); list.showNow() }
        list.settled(2)
        stop()
        assertEquals(emptyList<String>(), slid)
        assertEquals(View.GONE to 0, onMain { list.strip.visibility to list.row(0).top })
        assertEquals("nothing for TalkBack", listOf(0, 1), onMain { list.heard().map { (it as SuggestionRow).place } })
    }

    /** Each with a slant of 30 degrees. The quick one has as few moves as a finger has; the first of them only says whose it is. */
    @Test
    fun sidewaysIsTheFavoritesAndDownIsTheLists() = showing(high = 200) { list ->
        list.put(birds, *many())
        val (x, y) = onMain { list.dp(200f) to list.dp(40f) }
        for (steps in listOf(10, 3)) {
            onMain { list.strip.scrollTo(0, 0) }
            list.drag(x, y, -list.dp(100f), -list.dp(57f), steps)
            assertTrue("sideways in $steps: ${onMain { list.strip.scrollX }}", onMain { list.strip.scrollX } > 0)
            assertEquals("and not down", 0, onMain { list.scrollY })
        }
        onMain { list.strip.scrollTo(0, 0) }
        list.drag(x, y, -list.dp(20f), -list.dp(35f))
        assertTrue("down", onMain { list.scrollY } > 0)
        assertEquals(0, onMain { list.strip.scrollX })
        assertEquals("no drag takes one", 0, onMain { picks.size })
    }

    @Test
    fun ofHundredsOnlyThoseThatOneSeesAreMade() = showing { list ->
        val many = List(400) { AddressBarSuggestion.Page("https://bird$it.example/", "Bird $it", isFavorite = true) }
        list.put(many)
        // 360 wide: five are seen, and two wait at each end.
        fun views() = onMain { list.strip.tiles.size }
        assertTrue("${views()}", views() in 5..10)
        for (to in 0..400 step 7) {
            onMain { list.strip.scrollTo((to * list.dp(76f)).toInt(), 0) }
            assertTrue("${views()} at $to", views() in 5..10)
            assertTrue("whole at $to", onMain { list.strip.run { tiles.first().left <= scrollX && tiles.last().right >= scrollX + width - dp(8f) } })
        }
        frames(3)
        val made = onMain { list.strip.tiles.toSet() }
        onMain { list.strip.scrollBy(-list.dp(76f).toInt() * 3, 0) }
        assertTrue("they are used again", onMain { list.strip.tiles.count { it in made } } >= 5)
        assertEquals("in the order that one sees", onMain { list.strip.tiles.map { it.left }.sorted() }, onMain { list.strip.tiles.map { it.left } })
        onMain { list.strip.scrollTo(Int.MAX_VALUE / 2, 0) }
        assertEquals("the last one", "favorite.399", onMain { list.strip.tiles.last().createAccessibilityNodeInfo().viewIdResourceName })
        assertEquals("to its edge", onMain { list.strip.tiles.last().right }.toFloat(), onMain { list.strip.scrollX + list.strip.width }.toFloat(), 1f)
        list.put(birds.take(2))
        assertEquals(2 to 0, onMain { list.strip.tiles.size to list.strip.scrollX })
        list.put(many)
        onMain { list.layoutParams = list.layoutParams.apply { width = list.dp(200f).toInt() } }
        eventually("a narrow one needs fewer", true) { list.strip.tiles.size in 3..7 }
    }

    /** One finger's events, as they come: another list may come in between. */
    private inner class Finger(private val list: SearchRows, private val x: Float, private val y: Float) {
        private val down = SystemClock.uptimeMillis()
        fun tell(action: Int) = onMain { MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).also { list.dispatchTouchEvent(it); it.recycle() } }
    }
    /** So long that Android would have told of a hold. */
    private fun holdTime() {
        val end = SystemClock.uptimeMillis() + ViewConfiguration.getLongPressTimeout() + 200
        while (SystemClock.uptimeMillis() < end) frames(1)
    }

    /** Its place has another one when the finger lifts, or stays down. */
    @Test
    fun aFingerOpensTheFavoriteThatItWentDownOnOrNothing() = showing { list ->
        list.put(birds)
        val finger = Finger(list, onMain { list.dp(34f) }, onMain { list.dp(34f) })
        finger.tell(MotionEvent.ACTION_DOWN)
        list.put(birds.drop(1))
        finger.tell(MotionEvent.ACTION_UP)
        frames(5)
        finger.tell(MotionEvent.ACTION_DOWN)
        list.put(birds.drop(2))
        holdTime()
        finger.tell(MotionEvent.ACTION_UP)
        frames(5)
        assertEquals(emptyList<SearchRow>() to 0, onMain { picks.toList() to edits })
        finger.tell(MotionEvent.ACTION_DOWN)
        list.put(birds.drop(2).map { it.copy(title = "Another name") })
        finger.tell(MotionEvent.ACTION_UP)
        eventually("the same page is meant", birds[2].url) { ((picks.singleOrNull() as? SearchRow.Suggested)?.suggestion as? AddressBarSuggestion.Page)?.url }
    }

    /** Erased before the rows came: the circles are live again, and the finger of before has nothing. */
    @Test
    fun withTheFirstLetterTheFavoritesTakeNothingUntilTheyAreThereAnew() = showing { list ->
        list.put(birds, page("owl"))
        val finger = Finger(list, onMain { list.dp(34f) }, onMain { list.dp(34f) })
        finger.tell(MotionEvent.ACTION_DOWN)
        onMain { list.typing() }
        assertEquals("seen, and nothing for TalkBack", true to true, onMain { list.strip.isShown to list.heard().all { it is SuggestionRow } })
        assertTrue("its press is over", onMain { list.strip.tiles.none { it.isPressed } })
        list.put(birds, page("owl"))
        holdTime()
        finger.tell(MotionEvent.ACTION_UP)
        frames(5)
        assertEquals(emptyList<SearchRow>() to 0, onMain { picks.toList() to edits })
        onMain { list.typing() }
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) finger.tell(action)
        frames(5)
        assertEquals(0, onMain { picks.size })
        list.put(birds, page("owl"))
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) finger.tell(action)
        eventually("a new press", 1) { picks.size }
        assertTrue(onMain { list.heard().any { it !is SuggestionRow } })
    }

    /** The first opens what it is on, though the second came down and lifted beside it. */
    @Test
    fun aSecondFingerOnTheFavoritesDoesNothing() = showing { list ->
        list.put(birds)
        val at = onMain { listOf(list.dp(34f), list.dp(34f + 76f)) }
        val y = onMain { list.dp(34f) }
        val down = SystemClock.uptimeMillis()
        fun tell(action: Int, vararg fingers: Int) = onMain {
            val which = Array(fingers.size) { MotionEvent.PointerProperties().apply { id = fingers[it]; toolType = MotionEvent.TOOL_TYPE_FINGER } }
            val where = Array(fingers.size) { MotionEvent.PointerCoords().apply { x = at[fingers[it]]; this.y = y; pressure = 1f; size = 1f } }
            MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, fingers.size, which, where, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0).also { list.dispatchTouchEvent(it); it.recycle() }
        }
        val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        tell(MotionEvent.ACTION_DOWN, 0)
        tell(MotionEvent.ACTION_POINTER_DOWN or second, 0, 1)
        assertEquals("one is pressed", listOf(0), onMain { list.strip.tiles.indices.filter { list.strip.tiles[it].isPressed } })
        tell(MotionEvent.ACTION_POINTER_UP or second, 0, 1)
        tell(MotionEvent.ACTION_UP, 0)
        eventually("the first finger's", listOf<SearchRow>(SearchRow.Suggested(birds[0]))) { picks.toList() }
        tell(MotionEvent.ACTION_DOWN, 0)
        tell(MotionEvent.ACTION_POINTER_DOWN or second, 0, 1)
        tell(MotionEvent.ACTION_POINTER_UP, 0, 1)
        tell(MotionEvent.ACTION_UP, 1)
        frames(5)
        assertEquals("the one that stays takes nothing", List(2) { SearchRow.Suggested(birds[0]) }, onMain { picks.toList() })
    }

    @Test
    fun aStripThatIsGoneIsNotMeasured() = showing { list ->
        list.put(birds, page("owl"))
        list.put(page("owl"))
        eventually("it is gone", View.GONE) { list.strip.visibility }
        onMain { list.strip.requestLayout(); list.layoutParams = list.layoutParams.apply { width = list.dp(300f).toInt() } }
        frames(3)
        assertEquals(onMain { list.dp(360f).roundToInt() }, onMain { list.strip.measuredWidth })
        list.put(birds, page("owl"))
        eventually("it comes back as wide as the list", onMain { list.width }) { list.strip.width }
    }

    @Test
    fun strangeNamesAreSigns() = showing { list ->
        val face = "\uD83D\uDC69\u200D\uD83D\uDE80"
        fun named(title: String?, url: String = "https://www.heron.com/") = AddressBarSuggestion.Page(url, title, isFavorite = true)
        list.put(listOf(named(null), named("  "), named("$face moon"), named("x".repeat(65_536)), named("\u0637\u064a\u0648\u0631"), named(null, "data:,")))
        val heard = onMain { list.strip.tiles.map { it.createAccessibilityNodeInfo().text.toString() } }
        assertEquals("as the iPhone: a name is what is not empty", listOf("heron.com", "  ", "$face moon"), heard.take(3))
        assertEquals("data:,", heard.last())
        for ((place, tile) in onMain { list.strip.tiles }.withIndex()) {
            val picture = onMain { Bitmap.createBitmap(tile.width, tile.height, Bitmap.Config.ARGB_8888).also { tile.draw(Canvas(it)) } }
            // The disc's own colour stands beside the letter.
            val disc = picture.getPixel(tile.width / 2, tile.dp(4f).toInt())
            val across = (tile.width / 2 - tile.dp(14f).toInt())..(tile.width / 2 + tile.dp(14f).toInt())
            val inked = across.sumOf { x -> (tile.dp(12f).toInt()..tile.dp(40f).toInt()).count { picture.getPixel(x, it) != disc } }
            assertEquals("a letter on $place: $inked", place != 1, inked > 20)
        }
    }

    /** The largest text: the names stop growing where they would leave the strip. Mirrored: the first stands at the right. */
    @Test
    fun largeAndMirroredTheyFit() {
        showing(fontScale = 2f) { list ->
            list.put(birds)
            val tile = onMain { list.strip.tiles[1] }
            val picture = onMain { Bitmap.createBitmap(tile.width, tile.height, Bitmap.Config.ARGB_8888).also { tile.draw(Canvas(it)) } }
            assertTrue("the name is whole", picture.ink()!!.bottom < tile.height)
        }
        showing(language = "ar") { list ->
            list.put(birds)
            frames(3)
            val strip = onMain { list.strip }
            assertEquals("the first is at the right end", onMain { strip.scrollX + strip.width }, onMain { strip.tiles[0].right })
            assertTrue("the second left of it", onMain { strip.tiles[1].right < strip.tiles[0].left })
        }
    }

    /** Closing the reminder is the person's own act: the rows under it keep their views and move up. */
    @Test
    fun underAClosedRowTheOthersMoveUp() = showing { list ->
        list.put(birds, reminds, page("owl"), page("kite"))
        val (owl, from) = onMain { list.row(1).let { it to it.top } }
        val seen = ArrayList<Float>()
        val stop = eachFrame { seen += owl.y }
        onMain { list.closesGap(); list.show(listOf(page("owl"), page("kite")), birds); list.showNow() }
        list.settled(2)
        eventually("at its place", onMain { list.dp(88f) }) { owl.y }
        stop()
        assertSame(owl, onMain { list.row(0) })
        assertTrue("it began where it was: $seen", seen.first { it != from.toFloat() } > from - list.dp(30f))
        assertTrue("it was seen on its way", seen.count { it < from - 2 && it > list.dp(90f) } > 1)
        assertEquals("never back", seen.sortedDescending(), seen)
    }

    @Test
    fun aClosedTabAndASentenceSayWhatTheyAre() = showing { list ->
        val batch = UUID.randomUUID()
        list.put(
            SearchRow.Closed(batch, "https://www.heron.com/a", "Herons", 1), SearchRow.Closed(batch, "https://www.heron.com/a", "", 3),
            SearchRow.Closed(batch, null, null, 1), SearchRow.Hint(isPrivate = false), SearchRow.Hint(isPrivate = true),
        )
        val nodes = onMain { (0..4).map { list.row(it).createAccessibilityNodeInfo() } }
        assertEquals(
            listOf(
                "Herons, heron.com/a", "heron.com/a, and 2 more tabs", "Closed Tab", "Pages you visit and your favorites show up here.",
                "Private tab: Plain keeps no history of the pages you visit here.",
            ), nodes.map { it.text.toString() },
        )
        assertEquals(listOf("focus.closed.0", "focus.closed.1", "focus.closed.2", "focus.hint", "focus.hint"), nodes.map { it.viewIdResourceName })
        assertEquals(listOf(true, true, true, false, false), nodes.map { it.isClickable })
        assertEquals("Reopens the closed tab", nodes[0].actionList.single { it.id == AccessibilityNodeInfo.ACTION_CLICK }.label)
    }

    /** In Android's own order for TalkBack. */
    private fun SearchRows.heard() = ArrayList<View>().also(content::addChildrenForAccessibility)

    /** After the search has closed nothing is left, and the next first list comes at once again. */
    @Test
    fun anEmptiedListStartsAnew() = showing { list ->
        list.put(page("heron"), page("egret"))
        val used = onMain { list.row(0) }
        onMain { list.show(listOf(page("stork"))); list.clear() }
        frames(3)
        assertEquals(0, onMain { list.all.size })
        onMain { list.show(listOf(page("stork"), page("heron"))); list.showNow() }
        assertEquals(listOf(1f, 1f), onMain { list.all.map { it.alpha } })
        assertTrue("its views are used again", onMain { used in list.all })
        assertNotSame(onMain { list.row(0) }, onMain { list.row(1) })
    }
}
