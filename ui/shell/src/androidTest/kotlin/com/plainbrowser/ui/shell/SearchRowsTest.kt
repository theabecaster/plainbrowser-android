package com.plainbrowser.ui.shell

import android.app.UiAutomation
import android.app.UiModeManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.AddressBarSuggestion
import com.plainbrowser.core.browsercore.OpenTabSearch
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.testing.phone.PhoneShell
import com.plainbrowser.ui.designsystem.MotionPolicy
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

    private fun page(name: String, title: String? = "About $name", isFavorite: Boolean = false, isSaved: Boolean = false) =
        SearchRow.Suggested(AddressBarSuggestion.Page("https://www.$name.com/path", title, isFavorite, isSaved))
    private fun search(words: String) = SearchRow.Suggested(AddressBarSuggestion.Search(words))
    private val tab = UUID.randomUUID()
    private fun openTab(isElsewhere: Boolean = false) =
        SearchRow.OpenTab(OpenTabSearch.Candidate(tab, "https://www.heron.com/", "Herons", Instant.fromEpochSeconds(0), isElsewhere))

    private fun showing(
        fontScale: Float = 1f, language: String = "en", high: Int = 300, isDark: Boolean = false, isPrivate: Boolean = false, test: (SearchRows) -> Unit,
    ) = inWindow { activity ->
        val rows = onMain {
            val context = activity.looking(isDark = isDark, isPrivate = isPrivate, fontScale = fontScale, language = language)
            val density = context.resources.displayMetrics.density
            SearchRows(context) { picks += it }.also { list ->
                val place = FrameLayout(context)
                // The window turns round for a language only as a whole.
                place.layoutDirection = context.resources.configuration.layoutDirection
                place.addView(list, FrameLayout.LayoutParams((360 * density).roundToInt(), (high * density).roundToInt()).apply { topMargin = (100 * density).roundToInt() })
                activity.setContentView(place)
            }
        }
        eventually("in the window", true) { rows.isLaidOut && rows.isShown }
        test(rows)
    }

    private val SearchRows.content get() = getChildAt(0) as ViewGroup
    private val SearchRows.all get() = (0 until content.childCount).map { content.getChildAt(it) as SuggestionRow }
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
            fun dp(from: Float, to: Float) = row.dp(from).toInt()..row.dp(to).toInt()
            val text = row.dp(46f).toInt() until picture.width
            same("the sign of row $place", quiet, fullest(dp(4f, 42f), dp(6f, 46f)))
            if (place == 1) same("what is searched for", words, fullest(text, dp(6f, 46f)))
            else {
                same("the title of row $place", words, fullest(text, dp(6f, 26f)))
                same("under the title of row $place", quiet, fullest(text, dp(32f, 46f)))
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
                listOf(activity, activity.withPrivateLook(true)).map { SearchRows(it) { row -> picks += row } }.also { lists ->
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

    private fun inHigherContrast(work: () -> Unit) {
        val shell = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val was = PhoneShell.ask(shell, "settings get secure contrast_level").trim()
        val modes = instrumentation.targetContext.getSystemService(UiModeManager::class.java)
        val before = modes.contrast
        try {
            PhoneSettings.set("secure", "contrast_level", "1.0")
            eventually("higher contrast", 1f) { modes.contrast }
            work()
        } finally {
            PhoneSettings.putBack {
                set("secure", "contrast_level", was)
                eventually("the contrast is as it was", before) { modes.contrast }
            }
        }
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

    private fun SearchRows.finger(from: Float, to: Float, steps: Int = 8) = onMain {
        val down = SystemClock.uptimeMillis()
        fun tell(action: Int, y: Float, at: Long) = MotionEvent.obtain(down, at, action, width / 2f, y, 0).also { dispatchTouchEvent(it); it.recycle() }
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
