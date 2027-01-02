package com.plainbrowser.ui.feature.sheets

import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.ChromeState
import com.plainbrowser.core.browsercore.ControlRules
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.ListenFace
import com.plainbrowser.core.browsercore.PageMarks
import com.plainbrowser.core.browsercore.PagePackageFace
import com.plainbrowser.core.browsercore.PageSheetActions
import com.plainbrowser.core.browsercore.PageSheetFacts
import com.plainbrowser.core.browsercore.PageSheetItem
import com.plainbrowser.core.browsercore.PageSheetModel
import com.plainbrowser.core.browsercore.pageSheetChipScale
import com.plainbrowser.ui.designsystem.Menu
import com.plainbrowser.ui.designsystem.MenuItem
import com.plainbrowser.ui.designsystem.MenuSection
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.designsystem.PlainSheet
import com.plainbrowser.ui.designsystem.SheetForm
import com.plainbrowser.ui.designsystem.SheetStop
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.withPrivateLook
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What the page sheet says to TalkBack and to a tap, and pictures of it for a person to look at, in this app's folder `page-sheet`. It touches no setting of the phone. */
@RunWith(AndroidJUnit4::class)
class PageSheetOnThePhoneTest {
    private val instrumentation: Instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val asked = ArrayList<String>()
    private val actions = object : PageSheetActions {
        override fun chosen(item: PageSheetItem) { asked += item.id }
        override fun editAddress() { asked += "edit" }
    }

    private val article = ChromeState(
        hasTab = true, hasPage = true, isWebPage = true, isRecordable = true, canGoBack = true, listCount = 2, isReaderAvailable = true, isAIAvailable = true, hasDownloads = true,
    )
    private val facts = PageSheetFacts(
        "developer.example.com", isNotSecure = true, profile = "Work", marks = PageMarks(isFavorite = false, isSaved = false), packageFace = PagePackageFace.Unsaved, canSend = true,
        commentsHost = "example.com", mayHideControls = true, hasOtherWindows = true, runningDownloads = 2,
    )
    private fun all(state: ChromeState = article, facts: PageSheetFacts = this.facts) = PageSheetModel.of(ControlRules(state), facts, { true }, { true })
    private fun today(state: ChromeState = article, facts: PageSheetFacts = PageSheetFacts("example.com")) = PageSheetModel.of(ControlRules(state), facts)

    private fun <T> onMain(work: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(work) }
        return result!!.getOrThrow()
    }

    private fun <T : Any> waitFor(what: String, value: () -> T?): T {
        val end = System.nanoTime() + 10_000_000_000
        while (System.nanoTime() < end) {
            value()?.let { return it }
            // Another process is asked, and it tells nobody when it has changed.
            Thread.sleep(16)
        }
        error("$what did not come")
    }

    /**
     * @param width of the host in dp, where it is not the window's
     * @param button makes the window a wide one, 720 dp, with the button this far down at its right side
     * @param height of the host, where it is not the window's
     */
    private fun inSheet(
        model: PageSheetModel, isDark: Boolean = false, isPrivate: Boolean = false, language: String? = "en", fontScale: Float = 1f, width: Int? = null, button: Float? = null, height: Int? = null, test: (ComponentActivity, PlainSheet) -> Unit,
    ) {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, ComponentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as ComponentActivity
        try {
            val sheet = onMain {
                activity.window.setDecorFitsSystemWindows(false)
                val place = activity.looking(isDark, language, fontScale, isWide = button != null).withPrivateLook(isPrivate)
                val sheet = PlainSheet(place, pageSheet(place, "more", MutableStateFlow(model), actions), listOf(SheetStop.Fitted), "More", SheetForm.Floating)
                if (button != null) sheet.anchor = { spot ->
                    val density = place.resources.displayMetrics.density
                    spot.set(660 * density, button * density, 704 * density, (button + 44) * density)
                    true
                }
                val host = FrameLayout(place).apply {
                    addView(View(place).apply { setBackgroundColor(if (isDark || isPrivate) 0xFF303030.toInt() else 0xFFFFFFFF.toInt()) })
                    addView(sheet)
                }
                activity.setContentView(FrameLayout(activity).apply { addView(host, FrameLayout.LayoutParams(width?.let { (it * resources.displayMetrics.density).roundToInt() } ?: -1, height?.let { (it * place.resources.displayMetrics.density).roundToInt() } ?: -1)) })
                sheet
            }
            waitFor("the window") { true.takeIf { onMain { activity.hasWindowFocus() && (sheet.parent as View).height > 0 } } }
            onMain { sheet.open() }
            var last = Float.NaN
            var same = 0
            waitFor("its rest") {
                val now = onMain { sheet.getChildAt(1).translationY }
                same = if (now == last && sheet.getChildAt(1).run { scaleX == 1f && alpha == 1f }) same + 1 else 0
                last = now
                true.takeIf { same > 12 }
            }
            test(activity, sheet)
        } finally { onMain { activity.finish() } }
    }

    /** Without a [language] everything is the phone's own. The sheet sets its text's size over this, and of two such settings only the last one holds: a language given here is lost with large text. */
    private fun Context.looking(isDark: Boolean, language: String?, scale: Float, isWide: Boolean): Context {
        if (language == null) return ContextThemeWrapper(this, android.R.style.Theme_DeviceDefault_NoActionBar)
        val own = Configuration(resources.configuration).apply {
            uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or (if (isDark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
            setLocale(Locale.forLanguageTag(language))
            fontScale = scale
            if (isWide) densityDpi = resources.displayMetrics.widthPixels * 160 / 720
        }
        return ContextThemeWrapper(createConfigurationContext(own), android.R.style.Theme_DeviceDefault_NoActionBar)
    }

    private fun AccessibilityNodeInfo.all(): Sequence<AccessibilityNodeInfo> = sequence {
        yield(this@all)
        for (at in 0 until childCount) getChild(at)?.let { yieldAll(it.all()) }
    }

    /** As TalkBack finds them, by the ids that the iPhone's tests use too. */
    private fun nodes(): Map<String, AccessibilityNodeInfo> {
        instrumentation.uiAutomation.clearCache()
        return instrumentation.uiAutomation.rootInActiveWindow?.all()?.filter { it.viewIdResourceName != null }?.associateBy { it.viewIdResourceName }.orEmpty()
    }
    private fun node(id: String) = waitFor(id) { nodes()[id] }
    private fun tap(id: String) = check(node(id).performAction(AccessibilityNodeInfo.ACTION_CLICK)) { id }

    // --- What it says ---

    @Test fun eachCellHasItsNameAndTellsOfItsTap() = inSheet(all()) { _, _ ->
        val names = mapOf(
            "pageSheet.back" to "Back", "pageSheet.address" to "developer.example.com, Work, Not Secure", "menu.copyLink" to "Copy Link", "menu.reload" to "Reload", "menu.find" to "Find on Page",
            "menu.reader" to "Show Reader", "menu.summarize" to "Summarize Page", "menu.share" to "Share", "menu.favorite" to "Add to Favorites", "menu.readLater" to "Read Later",
            "menu.sendInPlain" to "Send in Plain", "menu.siteComments" to "Site Comments", "menu.siteSettings" to "Site Settings",
        )
        assertEquals(names, names.keys.associateWith { "${node(it).contentDescription}" })
        for (id in listOf("pageSheet.back", "menu.reload", "menu.share", "menu.favorite", "menu.siteSettings")) tap(id)
        tap("pageSheet.address")
        assertEquals(listOf("pageSheet.back", "menu.reload", "menu.share", "menu.favorite", "menu.siteSettings", "edit"), onMain { asked.toList() })
    }

    @Test fun whatIsOnSaysSoAndNamesTheWayBack() {
        val kept = facts.copy(marks = PageMarks(isFavorite = true, isSaved = false), listen = ListenFace.Paused)
        // What Compose calls selected is checked to Android, for all but tabs.
        inSheet(all(facts = kept)) { _, _ ->
            assertEquals("2 in progress", "${node("menu.downloads").stateDescription}")
            assertEquals("Remove from Favorites" to true, node("menu.favorite").run { "$contentDescription" to isChecked })
            assertEquals("Read Later" to false, node("menu.readLater").run { "$contentDescription" to isChecked })
        }
    }

    @Test fun aDimmedPlaceTakesNoTap() = inSheet(all(facts = facts.copy(arePlacesReady = false))) { _, _ ->
        assertEquals(false, node("menu.history").isEnabled)
        assertEquals(true, node("menu.share").isEnabled)
    }

    /** It says so where it stands, for a moment, also for a second copy. */
    @Test fun aCopyShowsACheck() = inSheet(today()) { _, _ ->
        repeat(2) {
            tap("menu.copyLink")
            waitFor("Copied") { true.takeIf { "${nodes()["menu.copyLink"]?.contentDescription}" == "Copied" } }
            val _ = waitFor("the link again") { true.takeIf { "${nodes()["menu.copyLink"]?.contentDescription}" == "Copy Link" } }
        }
        assertEquals(listOf("menu.copyLink", "menu.copyLink"), onMain { asked.toList() })
    }

    /** By the middle of what TalkBack finds. */
    @Test fun aFingerFindsTheCellUnderIt() = inSheet(all(), fontScale = 2f) { _, sheet ->
        val at = android.graphics.Rect().also { node("menu.share").getBoundsInScreen(it) }
        val place = onMain { IntArray(2).also(sheet::getLocationOnScreen) }
        fun under(x: Int, y: Int) = onMain { sheet.labelled((x - place[0]).toFloat(), (y - place[1]).toFloat()) }
        assertEquals("Share", under(at.centerX(), at.centerY())!!.label)
        assertNull("the dimmed page", under(at.centerX(), place[1] + 5))
        under(at.centerX(), at.centerY())!!.let { onMain(it::press) }
        assertEquals(listOf("menu.share"), onMain { asked.toList() })
    }

    /** The place of a row is that of the same layout, so a menu that opens from it goes along as the window changes. */
    @Test fun aRowTellsItsPlaceAsTheWindowChanges() = inSheet(all()) { _, sheet ->
        val row = RectF()
        assertEquals(false, onMain { sheet.place("menu.nothing", row) })
        // Before the menu lies over it, and TalkBack finds it no more.
        val seen = android.graphics.Rect().also { node("menu.siteSettings").getBoundsInScreen(it) }
        val origin = onMain { IntArray(2).also(sheet.rootView::getLocationOnScreen) }
        assertTrue(onMain { sheet.place("menu.siteSettings", row) })
        // TalkBack finds it 48 high, a little into the gaps.
        val reach = (48 * sheet.resources.displayMetrics.density - row.height()) / 2
        assertTrue("lower than a finger needs: $row", reach > 0)
        for ((at, place) in listOf(seen.left - origin[0] to row.left, seen.right - origin[0] to row.right, seen.top - origin[1] to row.top - reach, seen.bottom - origin[1] to row.bottom + reach)) {
            assertEquals("as TalkBack finds it", place, at.toFloat(), 1.01f)
        }
        val asked = RectF()
        val menu = onMain {
            PlainMenu(sheet.context).also { menu ->
                (sheet.parent as FrameLayout).addView(menu)
                menu.open(Menu(listOf(MenuSection(listOf(MenuItem.Action("Desktop Site") {})))), "Site Settings") { sheet.place("menu.siteSettings", it).also { _ -> asked.set(it) } }
            }
        }
        val before = row.width()
        onMain { (sheet.parent as View).run { layoutParams = layoutParams.also { it.width = width - 200 } } }
        waitFor("the narrower row") { true.takeIf { onMain { sheet.place("menu.siteSettings", row) && row.width() < before && !menu.isLayoutRequested } } }
        assertEquals("the menu knows it", row, onMain { asked })
        assertTrue(onMain { menu.isOpen })
        onMain { sheet.close() }
        assertEquals("a sheet that goes has no place for it", false, onMain { sheet.place("menu.siteSettings", row) })
    }

    /** The iPhone's, whatever the size of the text: the sheet has one. */
    @Test fun itsCardsAreAsHighAsTheIPhones() {
        for (scale in listOf(1f, 1.3f, 2f)) inSheet(all(), fontScale = scale) { _, sheet ->
            val density = sheet.resources.displayMetrics.density
            fun place(id: String) = RectF().also { assertTrue(id, onMain { sheet.place(id, it) }) }
            val (tile, listen, settings) = listOf("menu.share", "menu.listen", "menu.siteSettings").map(::place)
            // The chips' card lies between the tiles and Listen, with the gap of two rows on both sides.
            val chips = listen.top - tile.bottom - 2 * (settings.top - listen.bottom)
            // The site's name is as high as the card it stands in.
            val address = android.graphics.Rect().also { node("pageSheet.address").getBoundsInScreen(it) }.height().toFloat()
            val cards = mapOf("address" to (address to 50f), "tile" to (tile.height() to 69.3f), "chips" to (chips to 61.7f), "row" to (settings.height() to 46f))
            val wrong = cards.mapNotNull { (card, heights) -> "$card ${heights.first / density} for ${heights.second}".takeIf { abs(heights.first / density - heights.second) > 0.6f } }
            assertEquals("at $scale", emptyList<String>(), wrong)
        }
    }

    /** A row is lower than a finger needs, and the gap under it still belongs to it. */
    @Test fun aFingerAtTheEdgeOfARowFindsIt() = inSheet(all()) { _, sheet ->
        val row = RectF()
        assertTrue(onMain { sheet.place("menu.siteSettings", row) })
        val reach = (48 * sheet.resources.displayMetrics.density - row.height()) / 2
        // Only what says that it is a finger gets the wider reach.
        val finger = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val place = MotionEvent.PointerCoords().apply { x = row.centerX(); y = row.bottom + reach - 0.5f; pressure = 1f; size = 1f }
        onMain {
            val start = SystemClock.uptimeMillis()
            for ((action, at) in listOf(MotionEvent.ACTION_DOWN to start, MotionEvent.ACTION_UP to start + 30)) {
                MotionEvent.obtain(start, at, action, 1, arrayOf(finger), arrayOf(place), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0).also(sheet.rootView::dispatchTouchEvent).recycle()
            }
        }
        assertEquals(listOf("menu.siteSettings"), waitFor("its tap") { onMain { asked.toList() }.ifEmpty { null } })
    }

    /** Where there is room for it, by the ink of its letters. */
    @Test fun theHostHasItsWholeSize() = inSheet(today(facts = PageSheetFacts("en.example.com"))) { activity, _ ->
        val density = activity.resources.displayMetrics.density
        val wide = android.graphics.Rect().also { Paint().apply { typeface = Typeface.create(Typeface.DEFAULT, 600, false); textSize = 17 * density }.getTextBounds("en.example.com", 0, 14, it) }.width()
        val place = android.graphics.Rect().also { node("pageSheet.address").getBoundsInScreen(it) }
        assertTrue("the control: room for $wide in $place", place.width() > wide + 16 * density)
        val picture = activity.picture()
        val ground = picture.getPixel(place.left + (4 * density).toInt(), place.centerY())
        fun isInk(x: Int, y: Int) = picture.getPixel(x, y).let { abs(Color.red(it) - Color.red(ground)) + abs(Color.green(it) - Color.green(ground)) + abs(Color.blue(it) - Color.blue(ground)) > 120 }
        val inner = (4 * density).toInt()
        val columns = (place.left + inner until place.right - inner).filter { x -> (place.centerY() - inner * 2..place.centerY() + inner * 2).any { isInk(x, it) } }
        assertEquals(wide.toFloat(), (columns.last() - columns.first() + 1).toFloat(), 3f)
    }

    /** By the ink of the letters: a word that was cut would be wider for its size than its neighbour. */
    @Test fun theWordsOfARowShrinkTogetherOnlyWhereOneWouldBeCut() {
        val tiles = listOf("menu.summarize" to "Summarize", "menu.share" to "Share")
        val places = listOf("menu.readingList" to "Reading List", "menu.history" to "History")
        class Row(val width: Int, val model: PageSheetModel, val words: List<Pair<String, String>>, val shrinks: Boolean)
        for (row in listOf(Row(375, all(), tiles, false), Row(375, today(), places, false), Row(360, all(), tiles, true), Row(320, today(), places, true))) inSheet(row.model, width = row.width) { activity, _ ->
            val picture = activity.picture()
            val density = activity.resources.displayMetrics.density
            // A tile's edge is no ink. A word of the last row may fill its cell.
            val edge = if (row.words === tiles) (3 * density).toInt() else 0
            val shares = row.words.map { (id, word) ->
                val place = android.graphics.Rect().also { node(id).getBoundsInScreen(it) }
                val paint = Paint().apply { typeface = Typeface.create(Typeface.DEFAULT, TextStyle.Footnote.weight, false); textSize = TextStyle.Footnote.sp * density }
                val whole = android.graphics.Rect().also { paint.getTextBounds(word, 0, word.length, it) }.width()
                picture.inkWidth(place.left + edge, place.right - edge, place.bottom - (25 * density).toInt(), place.bottom - (6 * density).toInt()) / whole.toFloat()
            }
            if (row.shrinks) {
                assertTrue("${row.width}: $shares", shares.all { it in FixedChoices.pageSheetChipScale - 0.03f..0.98f })
                assertEquals("${row.width}: one size for both", shares[0], shares[1], 0.03f)
            } else for (share in shares) assertEquals("${row.width}: $shares", 1f, share, 0.03f)
        }
    }

    private fun Bitmap.inkWidth(left: Int, right: Int, top: Int, bottom: Int): Int {
        val ground = getPixel(left, top)
        fun isInk(x: Int, y: Int) = getPixel(x, y).let { abs(Color.red(it) - Color.red(ground)) + abs(Color.green(it) - Color.green(ground)) + abs(Color.blue(it) - Color.blue(ground)) > 90 }
        val columns = (left until right).filter { x -> (top..bottom).any { isInk(x, it) } }
        return columns.last() - columns.first() + 1
    }

    /** The card lies under the gesture line or the three buttons, its rows do not. Only the three buttons are higher than the gap and the space under the last row: with them it says most. */
    @Test fun eachRowEndsOverTheSystemsButtons() = inSheet(all()) { activity, sheet ->
        val end = onMain { IntArray(2).also(sheet::getLocationOnScreen)[1] + sheet.height - activity.window.decorView.rootWindowInsets.getInsets(WindowInsets.Type.systemBars()).bottom }
        assertFalse("all of it shows", node("pageSheet").isScrollable)
        val rows = nodes().filterKeys { it.startsWith("menu.") || it.startsWith("more.") }.mapValues { (_, cell) -> android.graphics.Rect().also(cell::getBoundsInScreen) }
        assertTrue("${rows.keys}", rows.size > 8)
        for ((id, place) in rows) assertTrue("$id ends at ${place.bottom}, the buttons begin at $end", place.bottom <= end)
    }

    /** A little too low, its rows close up and each shows; far too low, it scrolls. */
    @Test fun aSheetThatIsALittleTooLowClosesItsRowsUp() {
        var needs = 0f
        inSheet(all()) { _, sheet ->
            val column = node("pageSheet")
            assertEquals("all of it shows in the whole window", false, column.isScrollable)
            val top = android.graphics.Rect().also(column::getBoundsInScreen).top
            needs = onMain {
                val bars = sheet.rootWindowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).top
                (IntArray(2).also(sheet::getLocationOnScreen)[1] + sheet.height - top + bars) / sheet.resources.displayMetrics.density + FixedChoices.fittedSheetTopGap.toFloat()
            }
        }
        for ((less, scrolls) in listOf(20 to false, 120 to true)) inSheet(all(), height = (needs - less).roundToInt()) { _, _ ->
            assertEquals("$less dp too low", scrolls, node("pageSheet").isScrollable)
        }
    }

    // --- Pictures ---

    private val inWide = article.copy(usesTopBar = true, canSplit = true, canShowSidePane = true)

    @Test fun day() = picture("day", all())
    @Test fun night() = picture("night", all(), isDark = true)
    @Test fun narrow() = picture("day-360", all(), width = 360)
    @Test fun narrowByNight() = picture("night-360", all(), isDark = true, width = 360)
    @Test fun coal() = picture("private", all(article.copy(isPrivate = true)), isPrivate = true)
    @Test fun spanish() = picture("spanish", all(), language = "es")
    @Test fun spanishNarrow() = picture("spanish-360", all(), language = "es", width = 360)
    @Test fun spanishNarrowNow() = picture("spanish-now-360", today(), language = "es", width = 360)
    @Test fun spanishNarrowest() = picture("spanish-now-320", today(), language = "es", width = 320)
    @Test fun spanishTilesNarrowest() = picture("spanish-320", all(), language = "es", width = 320)
    @Test fun asThePhoneIsSet() = picture("phones-own-320", today(), language = null, width = 320)
    @Test fun tilesNarrow() = picture("tiles-360", all(), width = 360)
    @Test fun narrowNow() = picture("now-360", today(), width = 360)
    @Test fun narrowestNow() = picture("now-320", today(), width = 320, fontScale = 2f)
    @Test fun largeText() = picture("large-text", all(), fontScale = 2f)
    @Test fun popover() = picture("popover", all(inWide), button = 60f)
    @Test fun popoverByNight() = picture("popover-night", all(inWide), isDark = true, button = 60f)
    @Test fun popoverInPrivate() = picture("popover-private", all(inWide.copy(isPrivate = true)), isPrivate = true, button = 60f)
    @Test fun popoverOverItsButton() = picture("popover-above", today(), button = 1480f)
    /** Its rows close up, and each shows. */
    @Test fun popoverWithLittleRoom() = picture("popover-tight", all(inWide), button = 640f, height = 700)
    @Test fun kept() = picture(
        "kept", all(article.copy(isReaderOpen = true, canGoForward = true), facts.copy(marks = PageMarks(isFavorite = true, isSaved = true), packageFace = PagePackageFace.Saved, listen = ListenFace.Playing)),
    )
    @Test fun longHost() = picture("long-host", today(article.copy(canGoForward = true), PageSheetFacts("a-very-long-name-of-a-site.en.wikipedia.example.org", isNotSecure = true)), width = 360)
    @Test fun withoutAPage() = picture("start", all(ChromeState(hasTab = true)))
    @Test fun now() = picture("now", today())
    @Test fun nowByNight() = picture("now-night", today(), isDark = true)

    private fun ComponentActivity.picture(): Bitmap {
        val picture = onMain { Bitmap.createBitmap(window.decorView.width, window.decorView.height, Bitmap.Config.ARGB_8888) }
        val copied = CountDownLatch(1)
        PixelCopy.request(window, picture, { copied.countDown() }, Handler(Looper.getMainLooper()))
        assertTrue(copied.await(5, TimeUnit.SECONDS))
        return picture
    }

    private fun picture(
        name: String, model: PageSheetModel, isDark: Boolean = false, isPrivate: Boolean = false, language: String? = "en", fontScale: Float = 1f, width: Int? = null, button: Float? = null, height: Int? = null,
    ) = inSheet(model, isDark, isPrivate, language, fontScale, width, button, height) { activity, sheet ->
        val picture = activity.picture()
        val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "page-sheet").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("it is open", onMain { sheet.isOpen })
    }
}
