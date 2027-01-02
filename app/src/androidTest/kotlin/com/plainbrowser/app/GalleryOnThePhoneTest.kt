package com.plainbrowser.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.provider.Settings
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.PageSheetItem
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.shell.R as Shell
import com.plainbrowser.ui.tabgallery.GalleryTab
import com.plainbrowser.ui.tabgallery.R as Gallery
import com.plainbrowser.ui.tabgallery.TabGallerySource
import com.plainbrowser.ui.tabgallery.TabGalleryView
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.awaitCancellation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The tab gallery over a real window. Where a card stands is `TabGalleryMetricsTests`; what a close does to the store, `GalleryTabsTests`. */
@RunWith(AndroidJUnit4::class)
class GalleryOnThePhoneTest {
    private lateinit var window: BrowserActivity
    private val store: TabStore get() = windows.store

    @Before fun begin() {
        window = start("TestEntry", Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK, listOf(TestIsolation.IN_MEMORY))
        window.leaveField()
        onMain {
            for (isPrivate in listOf(false, true)) store.closeAllTabs(window.id, isPrivate)
            // The case before may have had this very window, and what it closed would come back first.
            store.clearRecentlyClosed()
        }
    }

    @After fun end() = window.end()

    // --- What the cases share ---

    /** Without an address that a page would load. */
    private fun tab(name: String?, isPrivate: Boolean = false): TabID = onMain {
        store.open(window = window.id, isPrivate = isPrivate).also { id -> name?.let { store.updatePage(id, "https://${it.lowercase()}.example/", it) } }
    }

    private val root get() = window.findViewById<ViewGroup>(android.R.id.content)
    private val gallery get() = List(root.childCount, root::getChildAt).firstNotNullOfOrNull { it as? TabGalleryView }

    private fun View.all(): Sequence<View> = sequence { yield(this@all); (this@all as? ViewGroup)?.let { group -> for (at in 0 until group.childCount) yieldAll(group.getChildAt(at).all()) } }
    /** From left to right. */
    private fun cards() = gallery?.all().orEmpty().filter { it.id == Gallery.id.tabCard && it.visibility == View.VISIBLE }.sortedBy { it.translationZ }.toList()
    private fun names() = onMain { cards().map { "${it.contentDescription}".substringBefore(",") } }
    /** The highest thing in it that has no parts: its shadow, and over that its face. */
    private fun View.page() = all().filter { it !is ViewGroup }.toList().asReversed().maxBy { it.height }
    private fun View.close() = all().first { it.id == Gallery.id.closeTab }

    private fun openGallery() {
        onMain { window.gallery.open() }
        isOpen()
    }
    private fun isOpen() = eventually("the gallery") { gallery?.takeIf { it.alpha == 1f && it.hasWindowFocus() } }

    private fun goneBy(what: String) = eventually("the gallery has gone by $what") { true.takeIf { gallery == null } }

    private fun AccessibilityNodeInfo.all(): Sequence<AccessibilityNodeInfo> = sequence { yield(this@all); for (at in 0 until childCount) getChild(at)?.let { yieldAll(it.all()) } }
    private fun nodes(): List<AccessibilityNodeInfo> {
        automation.clearCache()
        return automation.rootInActiveWindow?.takeIf { it.packageName == window.packageName }?.all()?.toList().orEmpty()
    }
    private fun node(fits: (AccessibilityNodeInfo) -> Boolean) = nodes().firstOrNull(fits)
    /** As fast on every machine: its events say when they were, however long each takes to arrive. */
    private fun flick(fromX: Float, toX: Float, fromY: Float, toY: Float = fromY) {
        val down = SystemClock.uptimeMillis()
        finger(MotionEvent.ACTION_DOWN, fromX, fromY, down, down)
        for (step in 1..8) finger(MotionEvent.ACTION_MOVE, fromX + (toX - fromX) * step / 8, fromY + (toY - fromY) * step / 8, down, down + step * 8)
        finger(MotionEvent.ACTION_UP, toX, toY, down, down + 64)
    }

    private fun says(words: Int) = window.getString(words).let { text -> waitFor { node { it.isClickable && ("${it.text}" == text || "${it.contentDescription}" == text) } } }

    private fun saying(text: String) = node { it.isClickable && ("${it.text}" == text || "${it.contentDescription}" == text) }
    private fun offers(text: String) = checkNotNull(waitFor { saying(text) }) { "nothing says \"$text\"" }
    private fun choose(text: String) = check(offers(text).performAction(AccessibilityNodeInfo.ACTION_CLICK))
    private fun gone(text: String) = checkNotNull(waitFor { true.takeIf { saying(text) == null } }) { "\"$text\" stays" }
    private fun openMore() = onMain { check(gallery!!.findViewById<View>(Gallery.id.galleryMenu).performClick()) }

    private fun finger(action: Int, x: Float, y: Float, down: Long, now: Long = SystemClock.uptimeMillis()) {
        val event = MotionEvent.obtain(down, now, action, x, y, 0)
        instrumentation.sendPointerSync(event)
        event.recycle()
    }

    private fun swipe(fromX: Float, toX: Float, fromY: Float, toY: Float = fromY) {
        val down = SystemClock.uptimeMillis()
        finger(MotionEvent.ACTION_DOWN, fromX, fromY, down)
        for (step in 1..8) finger(MotionEvent.ACTION_MOVE, fromX + (toX - fromX) * step / 8, fromY + (toY - fromY) * step / 8, down)
        finger(MotionEvent.ACTION_UP, toX, toY, down)
    }

    /** In the middle of it, in the window. */
    private fun View.middle(): Pair<Float, Float> {
        val at = IntArray(2).also(::getLocationInWindow)
        val scale = generateSequence(this) { it.parent as? View }.fold(1f) { all, view -> all * view.scaleX }
        return at[0] + width * scale / 2 to at[1] + height * scale / 2
    }

    private fun card(name: String) = cards().first { "${it.contentDescription}".startsWith(name) }

    /** In this turn of the main thread, so that what moves or fades stands still. The click itself comes with the next turn, as Android does it. */
    private fun touch(action: Int, vararg at: Pair<Float, Float>, down: Long, now: Long = SystemClock.uptimeMillis(), firstID: Int = 0, flags: Int = 0) {
        val fingers = Array(at.size) { MotionEvent.PointerProperties().apply { id = firstID + it; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val places = Array(at.size) { MotionEvent.PointerCoords().apply { x = at[it].first; y = at[it].second; pressure = 1f; size = 1f } }
        val event = MotionEvent.obtain(down, now, action, at.size, fingers, places, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, flags)
        val _ = window.window.decorView.dispatchTouchEvent(event)
        event.recycle()
    }
    private fun tap(at: Pair<Float, Float>) {
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, at, down = down)
        touch(MotionEvent.ACTION_UP, at, down = down)
    }

    private val secondDown = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
    private val secondUp = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
    private fun Pair<Float, Float>.up(by: Float) = first to second - by

    /** On the main thread. */
    private fun stored(isPrivate: Boolean = false) = store.tabs(window.id, isPrivate).map { it.title }
    /** A tab on the screen loads its page, and that takes its title away: so it is known by its id. On the main thread. */
    private fun ids() = store.tabs(window.id).map { it.id }
    private fun titles(isPrivate: Boolean = false) = onMain { stored(isPrivate) }

    private fun withoutMotion(test: () -> Unit) {
        val row = Settings.Global.ANIMATOR_DURATION_SCALE
        val was = Settings.Global.getString(window.contentResolver, row) ?: "null"
        try {
            PhoneSettings.set("global", row, "0")
            eventually("nothing moves") { true.takeIf { MotionPolicy.reduces } }
            test()
        } finally {
            // Android keeps the last scale when the row goes: first the usual one, then the row.
            PhoneSettings.putBack {
                set("global", row, "1.0")
                eventually("motion is on again") { true.takeIf { !MotionPolicy.reduces } }
                set("global", row, was)
            }
        }
    }

    /** Until nothing has moved for a while. */
    private fun rest() {
        var last = emptyList<Float>()
        var same = 0
        eventually("the cards rest") {
            val now = cards().flatMap { card -> listOf(card, card.page()).flatMap { listOf(it.translationX, it.translationY, it.scaleX) } }
            same = if (now == last) same + 1 else 0
            last = now
            true.takeIf { same >= 10 }
        }
    }

    private fun picture(name: String) {
        if (!PhoneSettings.isEmulator) return
        rest()
        val folder = File(checkNotNull(window.getExternalFilesDir(null)), "gallery").apply { mkdirs() }
        File(folder, "$name-${root.width}x${root.height}.png").outputStream().use { check(automation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    // --- In and out ---

    @Test fun theSheetsAllTabsOpensIt() {
        val _ = tab("One")
        window.openSheet()
        val row = waitFor { node { it.viewIdResourceName == PageSheetItem.AllTabs.id } }
        check(checkNotNull(row) { "no All Tabs in the sheet" }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        val _ = isOpen()
        assertEquals(listOf("One"), names())
    }

    /** It comes into a window that stands already. */
    @Test fun itsBarRestsWhereThePagesBarDoes() {
        val _ = tab("One")
        fun bottomOf(view: View) = IntArray(2).also(view::getLocationInWindow)[1] + view.height
        val more = onMain { bottomOf(window.findViewById(Shell.id.browserMore)) }
        assertTrue("above what the system has there", more < onMain { root.height - root.rootWindowInsets.getInsets(WindowInsets.Type.navigationBars()).bottom + 1 })
        openGallery()
        assertEquals(more, onMain { bottomOf(gallery!!.findViewById<View>(Gallery.id.galleryDone).parent as View) })
    }

    @Test fun aTappedCardIsTheTabOnScreen() {
        val one = tab("One")
        val two = tab("Two")
        openGallery()
        assertEquals(listOf("One", "Two"), names())
        assertTrue("the one on screen", onMain { cards().last().isSelected })
        val light = onMain { window.window.insetsController!!.systemBarsAppearance and APPEARANCE_LIGHT_STATUS_BARS }
        assertEquals("the gallery is dark", 0, light)
        onMain { cards().first().performClick() }
        goneBy("a card")
        assertEquals(one, onMain { store.selectedTabID(window.id) })
        assertEquals(listOf(one, two), onMain { store.tabs(window.id).map { it.id } })
    }

    @Test fun doneBackEscapeAndTheSpaceBesideTheCardsChooseNothing() {
        val _ = tab("One")
        val two = tab("Two")
        val ways = listOf(
            "Done" to { onMain { gallery!!.findViewById<View>(Gallery.id.galleryDone).performClick() }; Unit },
            "Back" to { onMain { window.onBackPressedDispatcher.onBackPressed() } },
            "Escape" to { checkOursInFront(); instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ESCAPE) },
            "the space beside" to {
                val (x, y) = onMain { root.width / 2f to cards().last().let { it.translationY + it.pivotY - it.pivotY * it.scaleY } / 2 + root.rootWindowInsets.getInsets(WindowInsets.Type.systemBars()).top / 2 }
                val down = SystemClock.uptimeMillis()
                finger(MotionEvent.ACTION_DOWN, x, y, down)
                finger(MotionEvent.ACTION_UP, x, y, down)
            },
        )
        for ((name, leave) in ways) {
            openGallery()
            leave()
            goneBy(name)
            assertEquals(name, two, onMain { store.selectedTabID(window.id) })
        }
        // Then Back is the page's again.
        assertFalse(onMain { window.isFinishing })
    }

    @Test fun aNewTabComesWithItsField() {
        val one = tab("One")
        openGallery()
        onMain { gallery!!.findViewById<View>(Gallery.id.galleryNewTab).performClick() }
        eventually("the field") { true.takeIf { window.isInField } }
        goneBy("New Tab")
        assertEquals("", onMain { window.typed })
        assertEquals(2, onMain { store.tabCount(window.id) })
        assertTrue(one != onMain { store.selectedTabID(window.id) })
    }

    /** Its screen is made anew under the gallery, for the other mode. */
    @Test fun aPrivateGalleryStandsOverItsScreenAndGoesWithIt() {
        val one = tab("One")
        val hidden = tab("Hidden", isPrivate = true)
        eventually("the private screen") { true.takeIf { window.showsPrivate } }
        openGallery()
        assertEquals("the regular list is not in it", listOf("Hidden"), names())
        picture("private")
        val before = onMain { window.screen }
        onMain { store.select(one) }
        eventually("the regular screen") { true.takeIf { window.screen !== before } }
        assertNotNull("it stays over the next screen", onMain { gallery })
        onMain { store.select(hidden) }
        eventually("the private screen again") { true.takeIf { window.showsPrivate } }
        onMain { window.onBackPressedDispatcher.onBackPressed() }
        goneBy("Back")
    }

    // --- Closing ---

    @Test fun aClosedCardComesBackByItsOffer() {
        val tabs = listOf("One", "Two", "Three").map { tab(it) }
        openGallery()
        onMain { cards().last().close().performClick() }
        eventually("two cards") { true.takeIf { cards().size == 2 } }
        val offer = checkNotNull(says(Words.string.s_reopen_tab_c948b8c6)) { "no offer" }
        picture("offer")
        check(offer.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        eventually("three cards") { true.takeIf { cards().size == 3 } }
        assertEquals(tabs, onMain { ids() })
    }

    @Test fun theLastCardLeadsToAScreenAtRestThatOffersIt() {
        val _ = tab("One")
        openGallery()
        onMain { cards().single().close().performClick() }
        goneBy("the last card")
        assertFalse("nobody asked to search", onMain { window.isInField })
        val offer = checkNotNull(says(Words.string.s_reopen_a886d1dc)) { "no offer on the page" }
        check(offer.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        eventually("the tab") { true.takeIf { store.tabs(window.id).singleOrNull()?.title == "One" } }
    }

    /** The question names how many go. Back takes the question away, and after that the gallery. */
    @Test fun allTabsCloseAfterAQuestionAndComeBackTogether() {
        val tabs = listOf("One", "Two", "Three").map { tab(it) }
        openGallery()
        openMore()
        val _ = offers("Close All Tabs")
        picture("more")
        choose("Close All Tabs")
        val _ = offers("Close All 3 Tabs")
        picture("question")
        onMain { window.onBackPressedDispatcher.onBackPressed() }
        val _ = gone("Close All 3 Tabs")
        assertNotNull("the gallery stays", onMain { gallery })
        assertEquals("and nothing has closed", tabs, onMain { ids() })
        openMore()
        choose("Close All Tabs")
        choose("Close All 3 Tabs")
        goneBy("the last cards")
        assertEquals(emptyList<String>(), titles())
        assertFalse("nobody asked to search", onMain { window.isInField })
        choose("Reopen")
        eventually("all are back") { true.takeIf { ids() == tabs } }
    }

    @Test fun aPinnedTabStaysInTheGallery() {
        val pinned = tab("Pinned")
        onMain { store.setPinned(true, pinned) }
        val others = listOf("One", "Two").map { tab(it) }
        try { closesAllButThePinned(pinned, others) } finally { onMain { store.setPinned(false, pinned) } }
    }

    private fun closesAllButThePinned(pinned: TabID, others: List<TabID>) {
        openGallery()
        openMore()
        choose("Close All Tabs")
        choose("Close All 2 Tabs")
        eventually("one card") { true.takeIf { cards().size == 1 } }
        assertEquals(listOf(pinned), onMain { ids() })
        choose("Reopen Tab")
        eventually("all are back") { true.takeIf { ids() == listOf(pinned) + others } }
    }

    @Test fun moreBringsBackTheLastClosedTab() {
        val one = tab("One")
        val two = tab("Two")
        onMain { store.close(two) }
        openGallery()
        openMore()
        choose("Reopen Closed Tab")
        eventually("its card") { true.takeIf { ids() == listOf(one, two) && cards().size == 2 } }
        assertNotNull(onMain { gallery })
    }

    @Test fun privateTabsCloseForGood() {
        val closed = tab("Closed")
        onMain { store.close(closed) }
        for (name in listOf("Hidden", "Covered")) { val _ = tab(name, isPrivate = true) }
        eventually("the private screen") { true.takeIf { window.showsPrivate } }
        openGallery()
        openMore()
        val _ = offers("Close All Private Tabs")
        assertNull("nothing comes back in private", saying("Reopen Closed Tab"))
        choose("Close All Private Tabs")
        choose("Close All 2 Private Tabs")
        goneBy("the last cards")
        assertEquals(emptyList<String>(), titles(isPrivate = true))
        assertTrue("the window stays private", onMain { window.showsPrivate })
        assertNull(saying("Reopen"))
    }

    /** The question stands while another tab comes. */
    @Test fun closeAllTakesOnlyTheTabsItAskedAbout() {
        val two = listOf("One", "Two").map { tab(it) }
        openGallery()
        openMore()
        choose("Close All Tabs")
        val _ = offers("Close All 2 Tabs")
        val late = tab("Late")
        choose("Close All 2 Tabs")
        eventually("one card") { true.takeIf { ids() == listOf(late) && cards().size == 1 } }
        choose("Reopen Tab")
        eventually("the two are back") { true.takeIf { ids() == two + late } }
    }

    /** The other window has its gallery open: it goes, and the tab shows. This window's bar knew of the close. */
    @Test fun aTabClosedInAnotherWindowComesBackThere() {
        val near = tab("Near")
        onMain { store.select(near) }
        val other = start("TestEntry", Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK, listOf(TestIsolation.IN_MEMORY))
        try {
            val far = onMain {
                val _ = store.open(window = other.id)
                store.open(window = other.id).also { store.updatePage(it, "https://far.example/", "Far") }
            }
            onMain {
                store.close(far)
                other.gallery.open()
            }
            eventually("the other window's gallery") { true.takeIf { other.gallery.isOpen } }
            comeToFront(window)
            onMain { check(window.findViewById<View>(Shell.id.browserMore).performLongClick()) }
            choose("Reopen Closed Tab")
            eventually("it is back in its own window", { "${store.windowID(far)} of ${other.id}, which shows ${store.selectedTabID(other.id)}, not $far; ${store.recentlyClosed.size} closed" }) { true.takeIf { store.windowID(far) == other.id && store.selectedTabID(other.id) == far } }
            eventually("which shows it") { true.takeIf { !other.gallery.isOpen } }
            assertTrue("and this window stays in front", onMain { window.hasWindowFocus() })
            onMain { check(window.findViewById<View>(Shell.id.browserMore).performLongClick()) }
            val _ = offers("Close Tab")
            assertNull("nothing is left to reopen", saying("Reopen Closed Tab"))
        } finally { other.end() }
    }

    /** From a long press on the page's More. */
    @Test fun theTabsMenuClosesTheOthersAfterAQuestion() {
        val tabs = listOf("One", "Two", "Three").map { tab(it) }
        val two = tabs[1]
        onMain { store.select(two) }
        eventually("its page") { true.takeIf { store.selectedTabID(window.id) == two } }
        onMain { check(window.findViewById<View>(Shell.id.browserMore).performLongClick()) }
        val _ = offers("Close Tab")
        picture("tabs-menu")
        choose("Close 2 Other Tabs")
        val _ = gone("Close Tab")
        assertEquals("nothing has closed", 3, titles().size)
        choose("Close 2 Other Tabs")
        eventually("one is left") { true.takeIf { ids() == listOf(two) } }
        choose("Reopen 2 Tabs")
        eventually("all are back") { true.takeIf { ids() == tabs } }
    }

    /** With one tab and none to reopen More has nothing to offer. It fades where it stands, and a finger no longer finds it. */
    @Test fun aControlOfTheBarFadesAsItGoesAndComes() {
        val _ = tab("One")
        val two = tab("Two")
        openGallery()
        rest()
        val more = onMain { gallery!!.findViewById<View>(Gallery.id.galleryMenu) }
        fun seen() = Triple(more.visibility == View.VISIBLE, more.alpha, more.isClickable)
        assertEquals("with two tabs", Triple(true, 1f, true), onMain { seen() })
        assertEquals("it has only begun to go", Triple(true, 1f, false), onMain {
            store.close(two)
            store.clearRecentlyClosed()
            gallery!!.reload(animated = true)
            seen()
        })
        eventually("it is gone") { true.takeIf { seen() == Triple(false, 0f, false) } }
        assertEquals("it has not come yet, and nobody finds it", Triple(false, 0f, false), onMain {
            val _ = store.open(window = window.id, url = "https://three.example/")
            seen()
        })
        eventually("it is back") { true.takeIf { seen() == Triple(true, 1f, true) } }
        // Under a finger all of it is there at once.
        val at = onMain { card("One").middle() }
        val down = SystemClock.uptimeMillis()
        assertEquals("under a finger", Triple(false, 0f, false), onMain {
            touch(MotionEvent.ACTION_DOWN, at, down = down)
            store.close(store.tabs(window.id).last().id)
            store.clearRecentlyClosed()
            gallery!!.reload(animated = true)
            seen().also { touch(MotionEvent.ACTION_CANCEL, at, down = down) }
        })
    }

    // --- A held card ---

    private fun hold(name: String) = card(name).let { check(it.performLongClick()) }

    /** One that is partly covered comes to the middle, its page makes room, and everything but the page is dimmed. */
    @Test fun aHeldCardComesToTheMiddleAndOffersItsRows() {
        for (name in listOf("One", "Two", "Three")) { val _ = tab(name) }
        openGallery()
        rest()
        fun place() = onMain { card("Two").run { listOf(translationY, translationZ) to scaleX } }
        val before = place().first
        val wide = onMain { card("Two").page().width }
        onMain { hold("Two") }
        val rows = listOf("Copy Link", "Share", CLOSE, "Close 2 Other Tabs").map { offers(it) }
        picture("card-menu")
        val page = Rect()
        onMain {
            check(card("Two").page().getGlobalVisibleRect(page))
            assertEquals("its middle", root.width / 2f, page.exactCenterX(), 2f)
            assertTrue("it grows: $page from $wide", page.width() > wide * 1.02f)
            assertEquals("the row over it stays", before[0], card("Two").translationY, 0.5f)
        }
        val at = Rect()
        for (row in rows) {
            row.refresh()
            row.getBoundsInScreen(at)
            assertTrue("${row.text} lies on the page: $at, $page", at.top >= page.bottom || at.bottom <= page.top)
            assertTrue("${row.text} is cut", at.height() >= 42 * root.resources.displayMetrics.density - 1)
        }
        onMain { window.onBackPressedDispatcher.onBackPressed() }
        val _ = gone("Copy Link")
        rest()
        assertNotNull("the gallery stays", onMain { gallery })
        assertEquals("three cards, in their order", listOf("One", "Two", "Three"), names())
        assertEquals("its own height, and whole in the middle", before to 1f, place())
        assertEquals("the page is back in its card", listOf(0f, 0f, 1f), onMain { card("Two").page().run { listOf(translationX, translationY, scaleX) } })
    }

    /** For `scripts/folds-emulator.sh`: a tablet's grid, where the menu ends with its card, and a phone's menu. */
    @Test fun onAnOpenFoldAHeldCardsMenuIsAPhones() {
        assumeTrue("no hinge", InstrumentationRegistry.getArguments().getString("hinge") == "script")
        eventually("the window knows its fold") { true.takeIf { window.isOnFold } }
        for (name in listOf("One", "Two", "Three")) { val _ = tab(name) }
        openGallery()
        rest()
        onMain { hold("Two") }
        val rows = listOf("Copy Link", "Share", CLOSE, "Close 2 Other Tabs").map { offers(it) }
        picture("card-menu")
        val dp = onMain { root.resources.displayMetrics.density }
        val (page, at) = Rect() to Rect()
        onMain { check(card("Two").page().getGlobalVisibleRect(page)) }
        for (row in rows) {
            row.refresh()
            row.getBoundsInScreen(at)
            assertEquals("${row.text}: $at, $page", 250 * dp, at.width().toFloat(), 2f)
            assertEquals("${row.text} ends with its card: $at, $page", page.right.toFloat(), at.right.toFloat(), 2f)
            assertTrue("${row.text} lies on the page: $at, $page", at.top >= page.bottom || at.bottom <= page.top)
        }
    }

    /** A low window: the page makes room at the left, its menu begins at its top, and the question after it is whole. */
    @Test fun onItsSideAHeldCardsMenuStandsAtItsRight() {
        if (!PhoneSettings.isEmulator) return
        for (name in listOf("One", "Two", "Three")) { val _ = tab(name) }
        try {
            PhoneSettings.setRotation(isTurned = true, automation = automation)
            eventually("the window is turned") { true.takeIf { root.width > root.height } }
            openGallery()
            rest()
            onMain { hold("Two") }
            val rows = listOf("Copy Link", "Share", CLOSE, "Close 2 Other Tabs").map { offers(it) }
            picture("card-menu")
            val dp = onMain { root.resources.displayMetrics.density }
            val (page, at) = Rect() to Rect()
            onMain { check(card("Two").page().getGlobalVisibleRect(page)) }
            for (row in rows) {
                row.refresh()
                row.getBoundsInScreen(at)
                assertEquals("${row.text} from the page: $at, $page", page.right + 20 * dp, at.left.toFloat(), 2f)
                assertTrue("${row.text} is cut", at.height() >= 42 * dp - 1 && at.bottom <= onMain { root.height })
            }
            choose("Close 2 Other Tabs")
            val _ = gone("Copy Link")
            val question = offers("Close 2 Other Tabs")
            picture("card-question")
            question.refresh()
            question.getBoundsInScreen(at)
            assertTrue("the question is whole: $at", at.height() >= 48 * dp - 1 && at.top >= 0 && at.bottom <= onMain { root.height })
            onMain { window.onBackPressedDispatcher.onBackPressed() }
            val _ = gone("Close 2 Other Tabs")
            rest()
            // Turned with its menu open, both stand where the other window has room.
            onMain { hold("Two") }
            val _ = offers("Copy Link")
            PhoneSettings.setRotation(isTurned = false, automation = automation)
            eventually("the window is back") { true.takeIf { root.width < root.height } }
            rest()
            val row = offers("Copy Link")
            picture("card-menu-turned")
            row.refresh()
            row.getBoundsInScreen(at)
            onMain { check(card("Two").page().getGlobalVisibleRect(page)) }
            assertEquals("the page is in the middle: $page", onMain { root.width } / 2f, page.exactCenterX(), 2f)
            assertTrue("its menu under it: $at, $page", at.top >= page.bottom)
        } finally { PhoneSettings.putBack { setRotation(isTurned = false, automation = automation) } }
    }

    /** The finger that held it opens, scrolls and lifts nothing, wherever it goes. */
    @Test fun afterAHoldTheFingerDoesNothing() {
        for (name in listOf("One", "Two")) { val _ = tab(name) }
        openGallery()
        rest()
        val at = onMain { card("Two").middle() }
        val down = SystemClock.uptimeMillis()
        finger(MotionEvent.ACTION_DOWN, at.first, at.second, down)
        val _ = offers("Copy Link")
        rest()
        val places = onMain { cards().map { it.translationX to it.translationY } }
        for (step in 1..6) finger(MotionEvent.ACTION_MOVE, at.first - step * 20, at.second - step * 60, down)
        finger(MotionEvent.ACTION_UP, at.first - 120, at.second - 360, down)
        instrumentation.waitForIdleSync()
        rest()
        assertEquals("no card has moved", places, onMain { cards().map { it.translationX to it.translationY } })
        assertNotNull("the menu stays", saying("Copy Link"))
        assertEquals(2, titles().size)
    }

    @Test fun aHeldCardsLinkIsCopied() {
        val _ = tab("One")
        openGallery()
        onMain { hold("One") }
        choose("Copy Link")
        val copied = eventually("the link") { window.clips.copiedInIsolation?.getItemAt(0)?.text?.toString() }
        assertEquals("https://one.example/", copied)
    }

    /** The question stands at the card, and one Reopen brings all of them back. */
    @Test fun theOthersOfAHeldCardCloseAfterAQuestion() {
        val tabs = listOf("One", "Two", "Three").map { tab(it) }
        openGallery()
        onMain { hold("Two") }
        choose("Close 2 Other Tabs")
        val _ = gone("Copy Link")
        val _ = offers("Close 2 Other Tabs")
        picture("card-question")
        assertEquals("nothing has closed", 3, titles().size)
        choose("Close 2 Other Tabs")
        eventually("one is left") { true.takeIf { ids() == listOf(tabs[1]) } }
        choose("Reopen 2 Tabs")
        eventually("all are back") { true.takeIf { ids() == tabs } }
    }

    @Test fun aHeldCardCloses() {
        val tabs = listOf("One", "Two").map { tab(it) }
        openGallery()
        onMain { hold("One") }
        choose(CLOSE)
        eventually("the other is left") { true.takeIf { ids() == listOf(tabs[1]) } }
        rest()
        assertEquals(listOf("Two"), names())
    }

    @Test fun aSecondCloseWhileTheFirstCardFlies() {
        for (name in listOf("One", "Two", "Three", "Four")) { val _ = tab(name) }
        openGallery()
        onMain {
            cards().last().close().performClick()
            cards().first { "${it.contentDescription}".startsWith("Three") }.close().performClick()
        }
        rest()
        assertEquals(listOf("One", "Two"), names())
        assertEquals(2, onMain { store.tabCount(window.id) })
    }

    /** A swipe up takes the card along. A short, slow one lets it come back, a long one closes it, and so does a quick one, also from the ×. */
    @Test fun aCardGoesWithASwipeUp() {
        for (name in listOf("One", "Two", "Three", "Four")) { val _ = tab(name) }
        openGallery()
        rest()
        fun way() = onMain { card("Four").translationY }
        fun tall() = onMain { card("Four").run { height * scaleY } }
        val (x, y) = onMain { card("Four").middle() }
        val at = way()
        /** The finger slows down and then rests, and nothing more is heard of it: Android guesses ahead by up to half of the last step. */
        fun drag(by: Float, action: () -> Unit) {
            val down = SystemClock.uptimeMillis()
            finger(MotionEvent.ACTION_DOWN, x, y, down)
            for (step in 1..20) finger(MotionEvent.ACTION_MOVE, x, y + by * (1 - (20 - step) * (20 - step) / 400f), down)
            // Long enough for its speed to be forgotten.
            SystemClock.sleep(200)
            action()
            finger(MotionEvent.ACTION_UP, x, y + by, down)
        }
        val short = tall() * 0.15f
        drag(-short) { assertEquals("under the finger", at - short, way(), 2f) }
        rest()
        assertEquals("it came back", at, way(), 1f)
        assertEquals(listOf("One", "Two", "Three", "Four"), titles())
        assertNotNull("and opened nothing", onMain { gallery })

        drag(-tall() * 0.5f) {}
        eventually("Four is closed") { true.takeIf { stored() == listOf("One", "Two", "Three") } }
        rest()
        // From the cross, which a tap would press.
        val (crossX, crossY) = onMain { card("Three").close().middle() }
        flick(crossX, crossX, crossY, crossY - tallOfAWindow() * 0.1f)
        eventually("Three is closed") { true.takeIf { stored() == listOf("One", "Two") } }
        assertNotNull(onMain { gallery })
    }
    private fun tallOfAWindow() = onMain { root.height }

    /** Where nothing moves the old picture fades over the new places: a tap there is meant for a card that is not there any more. */
    @Test fun aTapDuringTheFadeClosesNoOtherTab() = withoutMotion {
        val two = listOf("One", "Two", "Three", "Four").associateWith { tab(it) }.getValue("Two")
        onMain { store.select(two) }
        openGallery()
        rest()
        val cross = onMain {
            val close = card("Two").close()
            close.middle().also {
                close.performClick()
                tap(it)
            }
        }
        rest()
        // Longer than the fade.
        SystemClock.sleep(400)
        assertEquals(listOf("One", "Three", "Four"), titles())
        assertNotNull(onMain { gallery })
        onMain { tap(cross) }
        val _ = eventually("once it is seen there, the next one goes") { true.takeIf { stored() == listOf("One", "Four") } }
    }

    /** While the gap closes, a cross counts where it is seen. */
    @Test fun aCrossOnItsWayClosesItsOwnCard() {
        val two = listOf("One", "Two", "Three", "Four").associateWith { tab(it) }.getValue("Two")
        onMain { store.select(two) }
        openGallery()
        rest()
        val from = onMain { card("Three").translationX.also { val _ = card("Two").close().performClick() } }
        eventually("Three is on its way") {
            true.takeIf {
                card("Three").let { it.translationX < from - 1 && it.close().visibility == View.VISIBLE }.also { if (it) tap(card("Three").close().middle()) }
            }
        }
        eventually("both are closed") { true.takeIf { stored() == listOf("One", "Four") } }
    }

    @Test fun twoFingersDoOneThing() {
        val two = listOf("One", "Two", "Three").associateWith { tab(it) }.getValue("Two")
        onMain { store.select(two) }
        openGallery()
        rest()
        onMain {
            val cross = card("Two").close().middle()
            val beside = root.width - 20f to root.height / 2f
            val down = SystemClock.uptimeMillis()
            touch(MotionEvent.ACTION_DOWN, cross, down = down)
            touch(secondDown, cross, beside, down = down)
            touch(secondUp, cross, beside, down = down)
            touch(MotionEvent.ACTION_UP, cross, down = down)
        }
        rest()
        assertEquals("the first finger's", listOf("One", "Three"), titles())
        assertNotNull("and no card was opened", onMain { gallery })
    }

    /** Whichever finger leaves first: the one that is left closes neither its own card nor the other's. */
    @Test fun aSecondFingerMakesItNoSwipe() {
        for (isPrivate in listOf(false, true)) {
            val names = if (isPrivate) listOf("Hidden", "Covered", "Veiled") else listOf("One", "Two", "Three")
            val middle = names.associateWith { tab(it, isPrivate) }.getValue(names[1])
            onMain { store.select(middle) }
            eventually("its screen") { true.takeIf { window.showsPrivate == isPrivate } }
            openGallery()
            rest()
            for (leavesFirst in listOf(0, 1)) {
                onMain {
                    val first = card(names[1]).middle()
                    val second = root.width - 20f to first.second
                    assertTrue("the second finger is on another card", second.first < card(names[2]).run { translationX + pivotX + width * scaleX / 2 })
                    val down = SystemClock.uptimeMillis()
                    touch(MotionEvent.ACTION_DOWN, first, down = down)
                    touch(secondDown, first, second, down = down)
                    touch(if (leavesFirst == 0) MotionEvent.ACTION_POINTER_UP else secondUp, first, second, down = down)
                    val (left, id) = if (leavesFirst == 0) second to 1 else first to 0
                    for (step in 1..8) touch(MotionEvent.ACTION_MOVE, left.up(root.height * 0.05f * step), down = down, now = down + step * 8, firstID = id)
                    touch(MotionEvent.ACTION_UP, left.up(root.height * 0.4f), down = down, now = down + 64, firstID = id)
                }
                rest()
                assertEquals("finger $leavesFirst left first", names, titles(isPrivate))
                assertNotNull("and no card was opened", onMain { gallery })
            }
            val (x, y) = onMain { card(names[1]).middle() }
            flick(x, x, y, y - tallOfAWindow() * 0.2f)
            eventually("the next touch is a swipe again") { true.takeIf { stored(isPrivate) == names - names[1] } }
            onMain { window.onBackPressedDispatcher.onBackPressed() }
            goneBy("Back")
        }
    }

    /** The phone took the finger for the side of a hand: nobody let the card go. */
    @Test fun aFingerThatAndroidTakesBackClosesNothing() {
        val names = listOf("One", "Two", "Three")
        val two = names.associateWith { tab(it) }.getValue("Two")
        onMain { store.select(two) }
        openGallery()
        rest()
        val at = onMain { card("Two").translationY }
        fun lifted(ends: (up: Pair<Float, Float>, beside: Pair<Float, Float>, down: Long) -> Unit) = onMain {
            val first = card("Two").middle()
            val beside = root.width - 20f to first.second
            val down = SystemClock.uptimeMillis()
            touch(MotionEvent.ACTION_DOWN, first, down = down)
            for (step in 1..8) touch(MotionEvent.ACTION_MOVE, first.up(root.height * 0.05f * step), down = down, now = down + step * 8)
            val up = first.up(root.height * 0.4f)
            touch(secondDown, up, beside, down = down, now = down + 72)
            ends(up, beside, down)
        }
        lifted { up, beside, down ->
            touch(MotionEvent.ACTION_POINTER_UP, up, beside, down = down, now = down + 80, flags = MotionEvent.FLAG_CANCELED)
            touch(MotionEvent.ACTION_UP, beside, down = down, now = down + 88, firstID = 1)
        }
        rest()
        assertEquals(names, titles())
        assertEquals("it came back", at, onMain { card("Two").translationY }, 1f)
        // Let go by its own finger it closes, with the other one still down.
        lifted { up, beside, down ->
            touch(MotionEvent.ACTION_POINTER_UP, up, beside, down = down, now = down + 80)
            touch(MotionEvent.ACTION_UP, beside, down = down, now = down + 88, firstID = 1)
        }
        eventually("Two is closed") { true.takeIf { stored() == listOf("One", "Three") } }
    }

    /** Far off the screen the card of a held tab has no view any more. */
    @Test fun aHeldTabThatGoesAwayClosesNothingAndLeavesTheOffer() {
        val ids = onMain { List(30) { at -> store.open(window = window.id, inBackground = at > 0).also { store.updatePage(it, "https://site$at.example/", "Site $at") } } }
        onMain { store.select(ids[20]) }
        openGallery()
        rest()
        onMain { val _ = card("Site 21").close().performClick() }
        eventually("Site 21 is closed") { true.takeIf { store.tabs[ids[21]] == null } }
        rest()
        onMain {
            // A page that did not load is called by its host.
            fun isHeld(card: View) = "site20.example" in "${card.contentDescription}"
            val held = cards().first(::isHeld)
            val from = held.middle()
            val down = SystemClock.uptimeMillis()
            touch(MotionEvent.ACTION_DOWN, from, down = down)
            for (step in 1..8) touch(MotionEvent.ACTION_MOVE, from.up(root.height * 0.05f * step), down = down, now = down + step * 8)
            val list = gallery!!.findViewById<View>(Gallery.id.tabGallery)
            repeat(6) { list.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null) }
            assertTrue("its card is off the screen", cards().none(::isHeld))
            store.close(ids[20])
            touch(MotionEvent.ACTION_UP, from.up(root.height * 0.4f), down = down, now = down + 72)
        }
        check(checkNotNull(says(Words.string.s_reopen_tab_c948b8c6)) { "the offer is gone" }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        eventually("Site 21 is back") { true.takeIf { stored().let { "Site 21" in it && it.size == 29 } } }
    }

    /** While it goes, the page under it has TalkBack's ear again. */
    @Test fun aGalleryOnItsWayOutTellsAndDoesNothing() {
        val one = tab("One")
        val _ = tab("Hidden", isPrivate = true)
        eventually("the private screen") { true.takeIf { window.showsPrivate } }
        openGallery()
        onMain { store.select(one) }
        eventually("the regular screen") { true.takeIf { !window.showsPrivate } }
        onMain {
            window.onBackPressedDispatcher.onBackPressed()
            val leaving = checkNotNull(gallery) { "it is gone at once" }
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, leaving.importantForAccessibility)
            val card = cards().single()
            card.performAccessibilityAction(Gallery.id.closeTab, null)
            card.close().performClick()
            card.performClick()
        }
        goneBy("Back")
        assertEquals(listOf("Hidden"), titles(isPrivate = true))
        assertFalse(onMain { window.showsPrivate })
    }

    /** Another size of text makes the gallery anew. */
    @Test fun anotherSizeOfTextKeepsTheOfferAndTheCard() {
        onMain { repeat(9) { at -> val id = store.open(window = window.id, inBackground = at > 0); store.updatePage(id, "https://site$at.example/", "Site $at") } }
        onMain { store.select(store.tabs(window.id)[6].id) }
        openGallery()
        rest()
        flick(root.width * 0.3f, root.width * 0.8f, root.height / 2f)
        rest()
        onMain { val _ = cards().first { it.close().visibility == View.VISIBLE }.close().performClick() }
        rest()
        assertNotNull("the offer", says(Words.string.s_reopen_tab_c948b8c6))
        val before = names()
        assertFalse("not where it opens: $before", before.any { "6" in it } && before.last().contains("7"))
        onMain { window.gallery.remake() }
        rest()
        assertEquals(before, names())
        check(checkNotNull(says(Words.string.s_reopen_tab_c948b8c6)) { "the offer is gone" }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        eventually("it is back") { true.takeIf { store.tabs(window.id).size == 9 } }
    }

    /** Who needs longer has the longer time once, however often the gallery is made anew. */
    @Test fun anOfferIsNotMadeLongerByAnotherGallery() {
        for (name in listOf("One", "Two", "Three")) { val _ = tab(name) }
        val row = "accessibility_interactive_ui_timeout_ms"
        val was = Settings.Secure.getString(window.contentResolver, row) ?: "null"
        try {
            PhoneSettings.set("secure", row, "30000")
            val accessibility = window.getSystemService(AccessibilityManager::class.java)
            eventually("the longer time") { true.takeIf { accessibility.getRecommendedTimeoutMillis(1_000, AccessibilityManager.FLAG_CONTENT_CONTROLS) == 30_000 } }
            openGallery()
            onMain { val _ = card("Three").close().performClick() }
            val before = eventually("the offer's clock runs") { gallery?.offerEnds?.takeIf { it - System.nanoTime() in 1..29.seconds.inWholeNanoseconds } }
            onMain { window.gallery.remake() }
            rest()
            assertEquals(before, onMain { gallery!!.offerEnds })
        } finally { PhoneSettings.putBack { set("secure", row, was) } }
    }

    // --- Many tabs ---

    /** The list gets shorter while it still runs on to what was there. */
    @Test fun aFlickEndsAtTheLastCardThatIsLeft() {
        onMain { repeat(40) { at -> val id = store.open(window = window.id, inBackground = at > 0); store.updatePage(id, "https://site$at.example/", "Site $at") } }
        onMain { store.select(store.tabs(window.id)[20].id) }
        openGallery()
        rest()
        flick(root.width * 0.9f, root.width * 0.1f, root.height / 2f)
        // The flick would go on for several cards. One is left after the card that is in the middle now.
        val left = onMain {
            val middle = root.width / 2
            val at = cards().filter { it.close().visibility == View.VISIBLE }.minBy { abs(it.translationX + it.pivotX - middle) }.contentDescription.toString().substringBefore(",").removePrefix("Site ").toInt()
            for (tab in store.tabs(window.id).drop(at + 2)) store.close(tab.id)
            at + 1
        }
        rest()
        assertEquals("Site $left", names().lastOrNull())
        assertEquals("the last one is in the middle", root.width / 2f, onMain { cards().last().run { translationX + pivotX } }, 2f)
    }

    /** A layout of the window in a frame of a scroll is what makes a list of cards stutter. */
    @Test fun twoHundredTabsScrollWithoutALayout() {
        onMain { repeat(200) { at -> val id = store.open(window = window.id, inBackground = at > 0); store.updatePage(id, "https://site$at.example/", "Site $at") } }
        onMain { store.select(store.tabs(window.id)[100].id) }
        openGallery()
        rest()
        assertTrue("the tab on screen is in the middle: ${names()}", names().any { "100" in it })
        val before = names()
        picture("two-hundred")
        var layouts = 0
        val listener = ViewTreeObserver.OnGlobalLayoutListener { layouts++ }
        onMain { root.viewTreeObserver.addOnGlobalLayoutListener(listener) }
        var most = 0
        val (wide, y) = onMain { root.width.toFloat() to root.height / 2f }
        repeat(4) {
            swipe(wide * 0.15f, wide * 0.85f, y)
            most = maxOf(most, onMain { cards().size })
        }
        rest()
        repeat(2) { swipe(wide * 0.85f, wide * 0.15f, y) }
        rest()
        onMain { root.viewTreeObserver.removeOnGlobalLayoutListener(listener) }
        note("two hundred tabs: $most cards at most, from $before to ${names()}")
        assertTrue("it has moved: ${names()}", names() != before)
        assertEquals("layouts while it scrolls", 0, layouts)
        val made = onMain { gallery!!.all().count { it.id == Gallery.id.tabCard } }
        assertTrue("$made cards were made for 200 tabs", made <= MOST_CARDS)
    }

    @Test fun aFingerPastTheFirstCardStretchesAndComesBack() {
        for (name in listOf("One", "Two", "Three")) { val _ = tab(name) }
        onMain { store.select(store.tabs(window.id).first().id) }
        openGallery()
        rest()
        val (from, wide, y) = onMain { Triple(cards().first().translationX, root.width.toFloat(), root.height / 2f) }
        val down = SystemClock.uptimeMillis()
        finger(MotionEvent.ACTION_DOWN, wide * 0.3f, y, down)
        for (step in 1..8) finger(MotionEvent.ACTION_MOVE, wide * (0.3f + 0.06f * step), y, down)
        val way = onMain { cards().first().translationX } - from
        assertTrue("it follows less than the finger: $way", way > 0 && way < wide * 0.48f)
        finger(MotionEvent.ACTION_UP, wide * 0.78f, y, down)
        rest()
        assertTrue(abs(onMain { cards().first().translationX } - from) <= 1f)
        assertNotNull("a drag opens no tab", onMain { gallery })
    }

    // --- TalkBack ---

    @Test fun aScreenReaderFindsTheCardsInOrderAndClosesOne() {
        for (name in listOf("One", "Two", "Three")) { val _ = tab(name) }
        openGallery()
        val cards = checkNotNull(waitFor { nodes().filter { it.viewIdResourceName?.endsWith("tabCard") == true }.takeIf { it.size == 3 } }) { "no three cards" }
        assertEquals(listOf("One, one.example", "Two, two.example", "Three, three.example"), cards.map { "${it.contentDescription}" })
        assertEquals(listOf("android.widget.Button"), cards.map { "${it.className}" }.distinct())
        assertTrue(cards.last().isSelected)
        assertNull("the page under it is out of reach", node { it.viewIdResourceName?.endsWith("browserMore") == true && it.isImportantForAccessibility })
        val close = cards[1].actionList.single { "${it.label}" == window.getString(Words.string.s_close_tab_f271892d) }
        check(cards[1].performAction(close.id))
        eventually("Two is closed") { true.takeIf { store.tabs(window.id).map { it.title } == listOf("One", "Three") } }
        val list = checkNotNull(node { it.viewIdResourceName?.endsWith("tabGallery") == true })
        assertEquals(2, list.collectionInfo.columnCount)
    }

    private fun somebodyReads(test: () -> Unit) {
        assumeTrue("it turns on a way of touching for the whole phone", PhoneSettings.isEmulator)
        val info = automation.serviceInfo
        val flags = info.flags
        try {
            automation.serviceInfo = info.apply { this.flags = flags or AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE }
            val accessibility = window.getSystemService(AccessibilityManager::class.java)
            eventually("somebody reads") { true.takeIf { accessibility.isTouchExplorationEnabled } }
            test()
        } finally { automation.serviceInfo = info.apply { this.flags = flags } }
    }
    private fun View.read() = assertTrue(performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null))
    private fun read() = onMain { cards().filter { it.isAccessibilityFocused }.map { "${it.contentDescription}".substringBefore(",") } }

    /** TalkBack goes on with the card that took the place of the closed one, and at the end of the list with the one before. */
    @Test fun aScreenReaderGoesOnWithTheNextCard() = somebodyReads {
        val ids = listOf("One", "Two", "Three", "Four").associateWith { tab(it) }
        onMain { store.select(ids.getValue("Two")) }
        openGallery()
        rest()
        onMain { card("Two").read() }
        for ((closed, next) in listOf("Two" to "Three", "Three" to "Four", "Four" to "One")) {
            assertEquals(listOf(closed), read())
            onMain { card(closed).performAccessibilityAction(Gallery.id.closeTab, null) }
            rest()
            assertEquals("after $closed", listOf(next), read())
        }
    }

    /** The next one is the next that is left, whatever else went with it. */
    @Test fun aScreenReaderGoesOnWithTheNextCardThatIsLeft() = somebodyReads {
        val ids = listOf("One", "Two", "Three", "Four", "Five").map { tab(it) }
        onMain { store.select(ids[2]) }
        val source = Pictures(onMain { store.tabs(window.id).map { GalleryTab(it.id, it.url, it.title.orEmpty(), isPrivate = false, picture = null) } }, ids[2]) { null }
        val view = galleryOf(source)
        try {
            rest()
            onMain {
                card("Three").read()
                source.tabs = source.tabs.filter { it.id != ids[0] && it.id != ids[2] }
                view.reload(animated = true)
            }
            rest()
            assertEquals(listOf("Four"), read())
        } finally { onMain { root.removeView(view) } }
    }

    /** In a grid the next card comes from the page after: there is no view of it yet. */
    @Test fun aScreenReaderWaitsForACardOfTheNextPage() = somebodyReads {
        for (then in listOf("it waits", "the person goes elsewhere", "the gallery leaves")) {
            val source = Pictures(sites(40)) { null }
            val view = galleryOf(source, wide = 900, high = 1_000)
            try {
                rest()
                val last = onMain { cards().size - 1 }
                assertTrue("$then, a page of a grid and more: ${names()} in ${view.width} by ${view.height}, and ${onMain { gallery === view }}", last in 3..30)
                onMain {
                    card("Site $last").run {
                        read()
                        performAccessibilityAction(Gallery.id.closeTab, null)
                    }
                    when (then) {
                        "the person goes elsewhere" -> card("Site 1").read()
                        "the gallery leaves" -> view.isLeaving = true
                    }
                }
                rest()
                assertEquals(then, when (then) { "it waits" -> listOf("Site ${last + 1}"); "the person goes elsewhere" -> listOf("Site 1"); else -> emptyList() }, read())
            } finally { onMain { root.removeView(view) } }
        }
    }

    /** The card that is read need not be the one in the middle. */
    @Test fun anotherSizeOfTextKeepsTheCardThatIsRead() = somebodyReads {
        val two = listOf("One", "Two", "Three").associateWith { tab(it) }.getValue("Two")
        onMain { store.select(two) }
        openGallery()
        rest()
        val places = onMain { cards().map { it.translationX } }
        onMain {
            card("Three").read()
            window.gallery.remake()
        }
        rest()
        assertEquals(listOf("Three"), read())
        assertEquals("the same card in the middle", places, onMain { cards().map { it.translationX } })
    }

    // --- Pictures ---

    private class Pictures(override var tabs: List<GalleryTab>, override val selected: TabID? = tabs.first().id, private val gives: suspend () -> Bitmap?) : TabGallerySource {
        override val isPrivate = false
        override fun cached(id: TabID): Bitmap? = null
        override suspend fun picture(id: TabID) = gives()
        override fun open(id: TabID) = Unit
        override fun returnToPage() = Unit
        override fun newTab() = Unit
        override fun close(id: TabID) { tabs = tabs.filter { it.id != id } }
        override fun reopen(): TabID? = null
        override val closable get() = tabs.map { it.id }
        override fun closeAll(confirmed: List<TabID>) = false
        override fun others(id: TabID) = closable - id
        override fun closeOthers(keeping: TabID, confirmed: List<TabID>) = 0
        override fun copyLink(address: String) = Unit
        override fun share(address: String) = Unit
        override val canReopen = false
        override fun reopenLast(): TabID? = null
        override fun lastClosed(offersReopen: Boolean) = Unit
    }
    private val heron = GalleryTab(UUID.randomUUID(), "https://heron.example/", "Heron", isPrivate = false, picture = 1)
    private fun sites(count: Int, picture: Int? = null) = List(count) { GalleryTab(UUID.randomUUID(), "https://site$it.example/", "Site $it", isPrivate = false, picture) }
    /** @param wide in dp, past the window too; the whole window without it */
    private fun galleryOf(source: TabGallerySource, wide: Int? = null, high: Int? = null) = onMain {
        fun px(dp: Int?) = dp?.let { (it * window.resources.displayMetrics.density).roundToInt() } ?: ViewGroup.LayoutParams.MATCH_PARENT
        TabGalleryView(window, source, window.lifecycleScope).also {
            root.addView(it, ViewGroup.LayoutParams(px(wide), px(high)))
            it.prepareToShow()
        }
    }

    /** One that is still being read would hold the whole gallery until it is there. */
    @Test fun nobodyWaitsForPicturesOfAGalleryThatIsGone() {
        var asked = 0
        var over = 0
        val view = galleryOf(Pictures(listOf(heron)) {
            asked++
            try { awaitCancellation() } finally { over++ }
        })
        // The ground asks once more when its size is known, and its first question ends.
        eventually("the card and the ground ask") { true.takeIf { asked - over >= 2 } }
        onMain { root.removeView(view) }
        eventually("nobody waits") { true.takeIf { over == asked } }
    }

    /** It goes in the middle of a motion that would bring other cards, and hears of another list after that. */
    @Test fun aGalleryThatIsGoneAsksForNoPicture() {
        var asked = 0
        val all = sites(20, picture = 1)
        val source = Pictures(all) {
            asked++
            null
        }
        val view = galleryOf(source)
        rest()
        val before = onMain {
            source.tabs = all.take(1) + all.drop(6)
            view.reload(animated = true)
            root.removeView(view)
            asked
        }
        // Longer than the frame that was asked for.
        SystemClock.sleep(200)
        assertEquals("after the motion", before, onMain { asked })
        onMain {
            source.tabs = all.drop(9)
            view.reload(animated = false)
        }
        assertEquals("for another list", before, onMain { asked })
    }

    /** The tabs' pictures come with another step: a source of the test's own gives one. */
    @Test fun behindTheCardsLiesThePageBlurred() {
        val page = Bitmap.createBitmap(540, 1000, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.BLACK)
            Canvas(this).drawRect(0f, 0f, 540f, 500f, Paint().apply { color = Color.WHITE })
        }
        val view = galleryOf(Pictures(listOf(heron)) { page })
        // Above the shade, and beside the cards.
        fun at(y: Float) = checkNotNull(automation.takeScreenshot()).copy(Bitmap.Config.ARGB_8888, false).getPixel(root.width - 6, (root.height * y).toInt())
        fun isNear(red: Int, color: Int) = abs(Color.red(color) - red) <= 3
        try {
            eventually("a white page is grey there, as on the iPhone") { at(0.2f).takeIf { isNear(77, it) } }
            assertTrue("the black half is darker", eventually("the lower half") { at(0.75f).takeIf { Color.red(it) < 25 } } != 0)
            picture("page behind")
        } finally { onMain { root.removeView(view) } }
    }

    /** Its colours are the iPhone's over the same page, down to the shade's end. */
    @Test fun aWhitePageBehindTheCardsHasTheIPhonesColours() {
        val page = Bitmap.createBitmap(540, 1000, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val view = galleryOf(Pictures(listOf(heron)) { page })
        fun at(y: Float) = checkNotNull(automation.takeScreenshot()).copy(Bitmap.Config.ARGB_8888, false).getPixel(root.width - 6, (root.height * y).toInt()).let { listOf(Color.red(it), Color.green(it), Color.blue(it)) }
        try {
            for ((y, there) in listOf(0.12f to listOf(77, 87, 94), 0.5f to listOf(68, 76, 83), 0.9f to listOf(47, 53, 58))) {
                var seen = emptyList<Int>()
                val isThere = waitFor { at(y).also { seen = it }.takeIf { it.zip(there).all { (here, wanted) -> abs(here - wanted) <= 3 } } } != null
                assertTrue("$there at $y, and it is $seen", isThere)
                note("ground at $y: $seen, the iPhone's $there")
            }
            picture("white page behind")
        } finally { onMain { root.removeView(view) } }
    }

    @Test fun pictures() {
        for (name in listOf("Wikipedia", "The heron and its long walk along the river in winter", "Weather")) { val _ = tab(name) }
        val _ = tab(null)
        onMain { store.select(store.tabs(window.id)[2].id) }
        openGallery()
        picture("cascade")
        onMain { cards().first { it.isSelected }.close().performClick() }
        rest()
        picture("closed")
        for (left in 2 downTo 1) { onMain { cards().last().close().performClick() }; rest() }
        picture("one")
        assertEquals(1, names().size)
    }

    private companion object {
        const val MOST_CARDS = 16
        /** The row of a card's menu, as it is read with its second line. */
        const val CLOSE = "Close Tab, Or swipe the card up"
    }
}
