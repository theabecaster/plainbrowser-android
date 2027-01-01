package com.plainbrowser.app

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.ui.shell.R as Shell
import java.util.Base64
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What a page has of the window: its last line above the bar, and the field that has the keys above the keyboard. */
@RunWith(AndroidJUnit4::class)
class KeyboardOnThePhoneTest : PagesTest() {
    /** Places in CSS pixels, from the upper edge of what the page shows. */
    private class Places(title: String, width: Int) {
        private val words = title.split(' ')
        val field = words[1].toFloat()
        val seen = words[2].toFloat()
        val inner = words[3].toFloat()
        val scrolled = words[4].toFloat()

        /** Pixels of the screen for one of the page's: the page is a whole number of its own pixels wide, so this is not quite the phone's density. */
        val density = width / words[5].toFloat()
    }

    private fun places(id: TabID) = windows.store.tabs[id]?.title?.takeIf { it.startsWith("places ") }?.let { Places(it, first.web!!.width) }

    private fun opens(style: String): TabID {
        val html = """<!doctype html><meta name=viewport content="width=device-width"><title>none</title><body style="margin:0;height:3000px"><input id=f style="$style;left:20px;width:200px;height:40px;box-sizing:border-box"><script>
            setInterval(() => { const v = visualViewport, r = f.getBoundingClientRect();
            document.title = ['places', r.bottom - v.offsetTop, v.height, innerHeight, scrollY, v.width].map(n => n.toFixed ? n.toFixed(2) : n).join(' ') }, 50)</script>"""
        val id = onMain { windows.store.open(url = "data:text/html;base64," + Base64.getEncoder().encodeToString(html.toByteArray()), window = first.id) }
        eventually("the page speaks") { places(id) }
        // The new tab's field has the keys when Plain starts with no tab.
        first.clearForPage()
        eventually("the page is drawn") { true.takeIf { first.web != null && covers(first) == 0 } }
        return id
    }

    private val top: Int get() = IntArray(2).also(first.web!!::getLocationInWindow)[1]
    private val keyboard: Int get() = first.window.decorView.run { height - rootWindowInsets.getInsets(WindowInsets.Type.ime()).bottom }

    private fun tap(x: Float, y: Float) {
        first.clearForPage()
        val at = onMain { IntArray(2).also(first.web!!::getLocationOnScreen) }
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at[0] + x, at[1] + y, 0).run {
            instrumentation.sendPointerSync(this)
            recycle()
        }
    }

    /** The place of the page once nothing of it has moved for half a second. */
    private fun rested(id: TabID): Places {
        var last: Pair<String?, Long> = "" to 0L
        return eventually("the page is at rest") {
            val now = SystemClock.uptimeMillis()
            val title = windows.store.tabs[id]!!.title
            if (title != last.first) last = title to now
            places(id).takeIf { now - last.second > 500 }
        }
    }

    private fun isFreeOfTheKeyboard(style: String) {
        val id = opens(style)
        val before = rested(id)
        val whole = onMain { first.web!!.height }
        assertEquals("the page has the whole pane", whole / before.density, before.seen, 1f)
        tap(100 * before.density, (before.field - 20) * before.density)
        eventually("the keyboard is there") { true.takeIf { first.hasKeyboard } }
        val typing = rested(id)
        val (line, edge) = onMain { top + typing.field * typing.density to keyboard }
        assertTrue("the field ends at $line, the keyboard begins at $edge; the page sees ${typing.seen} of ${typing.inner}", line <= edge + 1)
        val end = onMain { top } + typing.seen * typing.density
        assertTrue("the page sees up to $end, the keyboard begins at $edge", abs(end - edge) <= 2 * typing.density)
        assertEquals("its layout stays", before.inner, typing.inner, 1f)
        assertEquals("the view keeps its size", whole, onMain { first.web!!.height })
        onMain { first.web!!.windowInsetsController!!.hide(WindowInsets.Type.ime()) }
        eventually("the keyboard is gone") { true.takeIf { !first.hasKeyboard } }
        assertEquals("all of the page is seen again", before.seen, rested(id).seen, 1f)
    }

    @Test fun aFieldAtThePagesLowerEdgeStandsAboveTheKeyboard() = isFreeOfTheKeyboard("position:fixed;bottom:0")

    @Test fun aFieldFarDownInTheTextStandsAboveTheKeyboard() = isFreeOfTheKeyboard("position:absolute;top:calc(100vh - 60px)")

    /** What is fixed to the page's lower edge stands over the bar, and nothing of the page is under it. */
    @Test fun thePagesLowerEdgeIsAboveTheBar() {
        val id = opens("position:fixed;bottom:0")
        val places = rested(id)
        val (end, bar) = onMain { top + places.field * places.density to IntArray(2).also(first.findViewById<View>(Shell.id.browserAddress)::getLocationInWindow)[1] }
        assertTrue("the page ends at $end, the bar begins at $bar", end <= bar)
    }
}
