package com.plainbrowser.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.EngineView
import com.plainbrowser.engine.web.HistoryStep
import com.plainbrowser.engine.web.PageLook
import com.plainbrowser.engine.web.PageKept
import com.plainbrowser.engine.web.PageParent
import com.plainbrowser.engine.web.PageShown
import com.plainbrowser.ui.shell.DidYouMeanView
import com.plainbrowser.ui.shell.PageArea
import com.plainbrowser.ui.shell.PageStateView
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Where a window's pages stand: the panes, the covers above all pages, and who is told of a finger or a key. The pages here are plain views. */
@RunWith(AndroidJUnit4::class)
class PageAreaTest {
    private class Page(override val view: View) : EngineView {
        override val holdsKeys = false
        override fun hostIn(parent: PageParent?) = Unit
        override fun stand(look: PageLook) = Unit
        override fun keepDrawn(isOn: Boolean) = Unit
        override fun rest(isResting: Boolean) = Unit
        override fun waive(isWaived: Boolean) = Unit
        override fun takeKeys() = Unit
        override fun whenDrawn(then: () -> Unit) = Unit
        override fun drawAgain() = Unit
        override fun load(address: String, isReturn: Boolean) = Unit
        override fun stop() = Unit
        override fun loadFromNobody(address: String) = Unit
        override fun reload(maySendForm: Boolean) = Unit
        override fun goBack() = Unit
        override fun goForward() = Unit
        override fun canGo(forward: Boolean) = false
        override fun tellList() = Unit
        override fun letGoOfList() = Unit
        override fun givesBack(kept: PageKept) = Unit
        override fun askPlace(then: () -> Unit) = then()
        override fun reloadFromOrigin() = Unit
        override fun loadFromOrigin(address: String, isReturn: Boolean) = Unit
        override fun historySteps(forward: Boolean, limit: Int) = emptyList<HistoryStep>()
        override fun go(step: HistoryStep) = Unit
        override fun close() = Unit
    }

    private lateinit var window: BrowserActivity
    private lateinit var area: PageArea
    private lateinit var tab: EngineTab
    private val touched = mutableListOf<Int>()
    private val left = Rect(0, 0, 400, 1000)
    private val right = Rect(420, 0, 800, 1000)

    @Before fun begin() {
        window = launch()
        onMain {
            area = PageArea(window)
            area.touched = touched::add
            tab = (window.application as PlainApplication).services.browser().pool.makeTab(UUID.randomUUID(), null, "")
        }
    }

    @After fun end() {
        onMain { (window.application as PlainApplication).services.browser().pool.close(tab) }
        window.end()
    }

    private fun page() = Page(View(window).apply { isFocusable = true; isFocusableInTouchMode = true })
    private fun lay() {
        area.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY))
        area.layout(0, 0, 800, 1000)
    }
    private val View.place get() = Rect(left, top, right, bottom)
    private val children get() = List(area.childCount, area::getChildAt)

    @Test fun eachPageFillsItsPane() = onMain {
        val (a, b) = page() to page()
        area.add(a, 0, below = false)
        lay()
        assertEquals("one pane is the whole area", Rect(0, 0, 800, 1000), a.view.place)
        area.panes = listOf(left, right)
        area.add(b, 1, below = false)
        lay()
        assertEquals(left to right, a.view.place to b.view.place)
        area.move(a, 1)
        area.move(b, 0)
        lay()
        assertEquals("they traded places", right to left, a.view.place to b.view.place)
    }

    /** Its picture is as wide as the pane, and the paper is under it. With no page on its way there is the paper alone. */
    @Test fun aCoverShowsThePictureOfItsPage() = onMain {
        val picture = Bitmap.createBitmap(40, 50, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        area.pictureOf = { asked -> picture.takeIf { asked === tab } }
        fun shown(): Pair<Int, Int> {
            lay()
            val drawn = Bitmap.createBitmap(800, 1000, Bitmap.Config.ARGB_8888).also { area.draw(Canvas(it)) }
            return drawn.getPixel(400, 990) to drawn.getPixel(400, 10)
        }
        area.panes = listOf(Rect(0, 0, 800, 1000))
        area.cover(0, tab, comes = true, isDrawn = true)
        assertEquals(Color.RED to Color.RED, shown())
        area.panes = listOf(Rect(0, 0, 400, 1000), Rect(400, 0, 800, 1000))
        area.cover(1, tab, comes = true, isDrawn = true)
        val (below, above) = shown()
        assertEquals(Color.RED, above)
        assertNotEquals("the picture ends at 500", Color.RED, below)
        area.uncover(tab)
        area.cover(1, tab, comes = false, isDrawn = true)
        assertNotEquals(Color.RED, shown().second)
        area.uncover(tab)
    }

    /** A page may be there before the next layout, and a scroll at its load needs the size. */
    @Test fun aPageHasItsSizeAtOnce() = onMain {
        val (a, b) = page() to page()
        area.add(a, 0, below = false)
        assertEquals("the area has none itself", Rect(), a.view.place)
        lay()
        area.panes = listOf(left, right)
        area.add(b, 1, below = false)
        assertEquals(right, b.view.place)
    }

    /** A bar that went over the page and is back where it was: the window still has the frame before, and the page is no less a page for that. */
    @Test fun aPageThatTheBarHasLeftIsDrawnAndThenCopied() {
        val a = onMain {
            window.addContentView(area, ViewGroup.LayoutParams(-1, -1))
            page().also { area.add(it, 0, below = false) }
        }
        fun isCopied() = eventually("the window has it") { true.takeIf { area.showing(a) is PageShown.At } }
        isCopied()
        onMain {
            area.barMoves()
            assertEquals("on its way", PageShown.Apart, area.showing(a))
            area.standsAnew()
            assertEquals("just back", PageShown.Apart, area.showing(a))
        }
        isCopied()
        // A window that is left asks twice, with no frame between.
        onMain {
            a.view.run { layout(left, top, right, bottom - 40) }
            assertEquals("another size", List(2) { PageShown.Apart }, List(2) { area.showing(a) })
        }
        isCopied()
        // One that is new has nothing to show yet, whatever the bar did.
        onMain {
            area.barMoves()
            area.standsAnew()
            area.drawsAnew(a)
            assertEquals("new", PageShown.NotYet, area.showing(a))
        }
        isCopied()
    }

    @Test fun aCoverLiesAboveEveryPage() = onMain {
        val (a, b, c) = Triple(page(), page(), page())
        area.panes = listOf(left, right)
        area.add(a, 0, below = false)
        area.cover(1, tab, comes = true, isDrawn = true)
        val cover = children.last()
        area.add(b, 1, below = false)
        area.add(c, 0, below = true)
        assertEquals(listOf(c.view, a.view, b.view, cover), children)
        lay()
        assertEquals(right, cover.place)
        area.cover(0, tab, comes = true, isDrawn = true)
        lay()
        assertEquals("the same cover in the other pane", listOf(c.view, a.view, b.view, cover) to left, children to cover.place)
        area.uncover(tab)
        area.remove(a)
        assertEquals("gone in the same frame", listOf(c.view, b.view), children)
    }

    /** Over the paper that was there while Plain looked, so the page under it is never seen. */
    @Test fun theSitesThatMayBeMeantFadeIn() {
        val offer = DidYouMeanView.Content("a.clm", listOf("a.com"), "a.clm", {}, {}, {})
        val shares = mutableListOf<Float>()
        onMain {
            window.setContentView(area)
            area.say(PageStateView.State("", null))
        }
        eventually("it is there") { true.takeIf { area.isShown && area.width > 0 } }
        onMain {
            area.offer(offer)
            assertEquals("the paper stays under it", listOf(PageStateView::class.java, DidYouMeanView::class.java), children.map { it.javaClass })
            area.viewTreeObserver.addOnPreDrawListener { children.lastOrNull()?.let { shares += it.alpha }; true }
        }
        eventually("it is there alone") { true.takeIf { children.size == 1 && children.single().alpha == 1f } }
        onMain {
            assertTrue("$shares", shares.any { it > 0f && it < 1f } && shares == shares.sorted())
            area.offer(offer)
            assertEquals("the same one again", 1, children.size)
            area.say(null)
            assertEquals(0, children.size)
        }
    }

    @Test fun theWordsComeBackAfterTheyWent() = onMain {
        val state = PageStateView.State("", null)
        repeat(2) {
            area.say(state)
            assertEquals("turn $it", listOf(PageStateView::class.java), children.map { child -> child.javaClass })
            area.say(null)
            assertEquals("turn $it", 0, children.size)
        }
    }

    private fun finger(action: Int, x: Float) {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, action, x, 500f, 0)
        area.dispatchTouchEvent(event)
        event.recycle()
    }

    /** Nobody can mean what they do not see. The page beside it is in use as ever. */
    @Test fun aPageUnderItsCoverIsOutOfReach() = onMain {
        val (a, b) = page() to page()
        val fingers = mutableListOf<View>()
        for (page in listOf(a, b)) page.view.setOnTouchListener { view, _ -> fingers.add(view) }
        val reached = { ArrayList<View>().also(area::addChildrenForAccessibility) }
        // Android names nothing for TalkBack that is in no window.
        window.setContentView(area)
        area.panes = listOf(left, right)
        area.add(a, 0, below = false)
        area.add(b, 1, below = false)
        area.cover(0, tab, comes = true, isDrawn = true)
        lay()
        for (x in listOf(100f, 600f)) for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) finger(action, x)
        assertEquals(listOf(b.view, b.view), fingers)
        assertEquals(listOf(b.view), reached())
        a.view.requestFocus()
        assertTrue("it may take the keys, for who types goes on", a.view.hasFocus())
        area.cover(1, tab, comes = true, isDrawn = true)
        assertEquals("the cover went to the other pane", listOf(a.view), reached())
        area.uncover(tab)
        fingers.clear()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) finger(action, 100f)
        assertEquals(listOf(a.view, a.view), fingers)
        assertEquals(listOf(a.view, b.view), reached())
        b.view.foreground = ColorDrawable(Color.BLACK)
        assertEquals("under a cover of its own", listOf(a.view), reached())
    }

    /** The cover of a page that was drawn is short, and who types goes on. */
    @Test fun aPageThatWasNeverDrawnGetsNoKey() = onMain {
        val (a, b) = page() to page()
        val keys = mutableListOf<Triple<View, Int, Int>>()
        for (page in listOf(a, b)) page.view.setOnKeyListener { view, code, event -> true.also { keys += Triple(view, code, event.action) } }
        fun key(action: Int, code: Int, repeat: Int = 0, keyboard: Int = 1) = area.dispatchKeyEvent(KeyEvent(0, 0, action, code, repeat, 0, keyboard, 0))
        fun both(view: View, code: Int) = listOf(Triple(view, code, KeyEvent.ACTION_DOWN), Triple(view, code, KeyEvent.ACTION_UP))
        window.setContentView(area)
        area.panes = listOf(left, right)
        area.add(a, 0, below = false)
        area.add(b, 1, below = false)
        lay()
        area.cover(0, tab, comes = true, isDrawn = false)
        a.view.requestFocus()
        for (code in listOf(KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_ESCAPE))
            for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) assertEquals("$code is left to Plain and the phone", false, key(action, code))
        assertEquals(emptyList<Any>() to true, keys to a.view.hasFocus())
        b.view.requestFocus()
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) key(action, KeyEvent.KEYCODE_ENTER)
        assertEquals("the pane beside it", both(b.view, KeyEvent.KEYCODE_ENTER), keys)
        keys.clear()
        a.view.requestFocus()
        key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)
        area.uncover(tab)
        key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, repeat = 1)
        key(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER)
        assertEquals("the rest of a key that began under the cover", emptyList<Any>(), keys)
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) key(action, KeyEvent.KEYCODE_ENTER)
        assertEquals("and the next one", both(a.view, KeyEvent.KEYCODE_ENTER), keys)
        keys.clear()
        area.cover(0, tab, comes = true, isDrawn = false)
        key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)
        b.view.requestFocus()
        key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, keyboard = 2)
        key(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER)
        assertEquals("the same key of another keyboard", listOf(Triple(b.view, KeyEvent.KEYCODE_ENTER, KeyEvent.ACTION_DOWN)), keys)
        key(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, keyboard = 2)
        assertEquals(both(b.view, KeyEvent.KEYCODE_ENTER), keys)
        keys.clear()
        a.view.requestFocus()
        area.cover(0, tab, comes = true, isDrawn = true)
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) key(action, KeyEvent.KEYCODE_A)
        assertEquals("under the cover of a page that was drawn", both(a.view, KeyEvent.KEYCODE_A), keys)
    }

    @Test fun aFingerOrAKeyNamesItsPane() = onMain {
        val b = page()
        area.panes = listOf(left, right)
        area.add(b, 1, below = false)
        area.cover(0, tab, comes = true, isDrawn = true)
        lay()
        for (x in listOf(100f, 410f, 600f)) finger(MotionEvent.ACTION_DOWN, x)
        assertEquals("on the cover, between the panes, and the page", listOf(0, 1), touched)
        touched.clear()
        b.view.requestFocus()
        area.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A))
        assertEquals(listOf(1), touched)
    }
}
