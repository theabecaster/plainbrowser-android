package com.plainbrowser.app

import android.graphics.Rect
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.EngineView
import com.plainbrowser.engine.web.HistoryStep
import com.plainbrowser.engine.web.PageLook
import com.plainbrowser.engine.web.PageKept
import com.plainbrowser.engine.web.PageParent
import com.plainbrowser.ui.shell.PageArea
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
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
        override fun reload() = Unit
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
        override fun leaveRefused() = false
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

    @Test fun aCoverLiesAboveEveryPage() = onMain {
        val (a, b, c) = Triple(page(), page(), page())
        area.panes = listOf(left, right)
        area.add(a, 0, below = false)
        area.cover(1, tab)
        val cover = children.last()
        area.add(b, 1, below = false)
        area.add(c, 0, below = true)
        assertEquals(listOf(c.view, a.view, b.view, cover), children)
        lay()
        assertEquals(right, cover.place)
        area.cover(0, tab)
        lay()
        assertEquals("the same cover in the other pane", listOf(c.view, a.view, b.view, cover) to left, children to cover.place)
        area.uncover(tab)
        area.remove(a)
        assertEquals("gone in the same frame", listOf(c.view, b.view), children)
    }

    @Test fun aFingerOrAKeyNamesItsPane() = onMain {
        val b = page()
        area.panes = listOf(left, right)
        area.add(b, 1, below = false)
        area.cover(0, tab)
        lay()
        for (x in listOf(100f, 410f, 600f)) {
            val now = SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, 500f, 0)
            area.dispatchTouchEvent(event)
            event.recycle()
        }
        assertEquals("through the cover, between the panes, and the page", listOf(0, 1), touched)
        touched.clear()
        b.view.requestFocus()
        area.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A))
        assertEquals(listOf(1), touched)
    }
}
