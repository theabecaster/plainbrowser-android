package com.plainbrowser.app

import android.os.SystemClock
import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.TabID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Who gets the keys of a keyboard (docs/plan/02, WE-001). They are sent as a keyboard sends them, to the window in front. The frame in which a page leaves is in [PagesOnThePhoneTest]. */
@RunWith(AndroidJUnit4::class)
class KeysOnThePhoneTest : PagesTest() {
    /** The first window of a process opens to the search, which has the keys. */
    @Before fun atThePages() = first.clearForPage()

    private fun press(waits: Boolean = true) {
        checkOursInFront()
        // A key without a time is an old one to Android, which drops it.
        val time = SystemClock.uptimeMillis()
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) automation.injectInputEvent(KeyEvent(time, time, action, KeyEvent.KEYCODE_A, 0), waits)
    }

    private fun has(id: TabID, keys: Int) = eventually("${onMain { said(id)!!.name }} has $keys keys") { true.takeIf { said(id)!!.keys == keys } }

    /** The page has spoken twice since: what it got before is in its word. */
    private fun still(id: TabID, keys: Int) {
        ticks("the page speaks", id)
        assertEquals("${onMain { said(id)!!.name }} got no key more", keys, onMain { said(id)!!.keys })
    }

    @Test fun fromPageToPage() {
        val a = first.open("heron")
        val b = first.open("ibis")
        onMain { windows.store.select(a) }
        eventually("the first is on the screen") { first.web }.let { onMain { it.requestFocus() } }
        press()
        has(a, 1)
        for ((time, next) in listOf(b to a, a to b, b to a).withIndex()) {
            val (to, from) = next
            val before = onMain { said(to)!!.keys to said(from)!!.keys }
            // The first key comes as soon as the tab has changed, whatever has been drawn.
            onMain { windows.store.select(to) }
            press()
            press()
            has(to, before.first + 2)
            onMain { windows.store.select(from) }
            eventually("the other is on the screen, change $time") { first.web }
            still(from, before.second)
            onMain { windows.store.select(to) }
        }
    }

    /** No page leaves here, so the pool has no part in it: this is about the phone. On the emulator no fault in the pool's hand-over turned it red. */
    @Test fun fromThePageToTheAddressFieldAndBack() {
        val a = first.open("heron")
        val page = onMain { first.web!!.also { it.requestFocus() } }
        press()
        has(a, 1)
        onMain { first.field.setText(""); first.field.requestFocus() }
        press()
        eventually("the field has the letter") { true.takeIf { "${first.field.text}" == "a" } }
        assertFalse(onMain { page.hasFocus() })
        still(a, 1)
        // While the field is open the page is covered, and the keys are not to be had for it.
        assertFalse(onMain { page.requestFocus() })
        onMain {
            first.onBackPressedDispatcher.onBackPressed()
            page.requestFocus()
        }
        eventually("the page has the keys") { true.takeIf { page.hasFocus() } }
        press()
        has(a, 2)
        eventually("the field is back in the bar") { true.takeIf { first.typed == null } }
    }

    /** The field takes the keys in the very moment in which the page goes: neither page may have them after that. */
    @Test fun theFieldTakesThemFromAPageThatLeaves() {
        val a = first.open("heron")
        val b = first.open("ibis")
        onMain { first.web!!.requestFocus() }
        press()
        has(b, 1)
        onMain {
            windows.store.select(a)
            first.field.setText("")
            first.field.requestFocus()
        }
        press()
        eventually("the field has the letter") { true.takeIf { "${first.field.text}" == "a" } }
        still(a, 0)
        onMain { windows.store.select(b) }
        eventually("the other is on the screen") { first.web }
        still(b, 1)
    }

    /**
     * The keys are there before the window that they are for has gone. On the emulator this holds also when the page that left never lets go of them, so it is Android
     * that gives a closing window none. Another phone may, and then this says so.
     */
    @Test fun theWindowClosesInBetween() {
        val second = launch()
        val b = second.open("ibis")
        val third = launch()
        val c = third.open("heron")
        onMain { third.web!!.requestFocus() }
        press()
        has(c, 1)
        val (isClosing, isSent) = CountDownLatch(1) to CountDownLatch(1)
        onMain {
            third.window.decorView.post {
                // The tab goes on in the window that stays, so that its page can say what it got.
                windows.store.mergeWindow(third.id, second.id)
                windows.store.select(b)
                third.finishAndRemoveTask()
                isClosing.countDown()
                // The key comes while this thread is held, however long the look at the window in front takes. Nothing says when it has reached the window.
                isSent.await(3, TimeUnit.SECONDS)
                SystemClock.sleep(300)
            }
        }
        isClosing.await()
        try { press(waits = false) } finally { isSent.countDown() }
        instrumentation.waitForIdleSync()
        eventually("the window is gone") { true.takeIf { third.isDestroyed } }
        comeToFront(second)
        eventually("the page that stays is on the screen") { second.web }.let { onMain { it.requestFocus() } }
        val before = onMain { said(b)!!.keys }
        press()
        has(b, before + 1)
        onMain { windows.store.select(c) }
        eventually("the page of the window that is gone") { second.web }
        still(c, 1)
    }
}
