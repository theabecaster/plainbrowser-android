package com.plainbrowser.app

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.OwnerCheck
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.engine.web.Tier
import com.plainbrowser.ui.shell.R as Shell
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Real pages in Plain's own windows. */
@RunWith(AndroidJUnit4::class)
class PagesOnThePhoneTest : PagesTest() {
    @Test fun anAddressInTheFieldOpensItsPage() {
        onMain {
            first.field.setText("about:blank#heron")
            first.field.onEditorAction(EditorInfo.IME_ACTION_GO)
        }
        val id = eventually("the window has a tab") { windows.store.selectedTabID(first.id) }
        eventually("its page is there") { true.takeIf { tab(id).state.value.run { address == "about:blank#heron" && !isLoading } } }
        val web = eventually("the page is on the screen") { first.web }
        assertTrue(onMain { web.width > 0 && web.height > 0 })
    }

    /** As on the iPhone: the field has closed and the keyboard is gone from the page. (With a keyboard of keys the iPhone's page gets them; else the browser has them.) */
    @Test fun afterReturnTheKeyboardIsGone() {
        onMain { first.field.run { requestFocus(); setText("about:blank#egret") } }
        eventually("the keyboard on the screen") { true.takeIf { first.hasKeyboard } }
        checkOursInFront()
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER)
        eventually("its page is there") { true.takeIf { windows.store.selectedTabID(first.id)?.let { tab(it).state.value.address } == "about:blank#egret" } }
        assertFalse("the keys have gone from the field at once", onMain { first.isInField })
        assertTrue("the browser itself has the keys", onMain { first.currentFocus === first.screen })
        eventually("the keyboard goes too, or it would lie over the page") { true.takeIf { !first.hasKeyboard } }
        eventually("and the field is back in the bar") { true.takeIf { first.typed == null } }
    }

    @Test fun aTabComesBackWithoutALoad() {
        val a = first.open("heron")
        val view = onMain { first.web }
        val born = onMain { said(a)!!.born }
        val b = first.open("ibis")
        assertNotSame(view, eventually("the other page is on the screen") { first.web })
        assertEquals(Tier.Hidden, onMain { tab(a).tier.value })
        onMain { windows.store.select(a) }
        assertSame(view, eventually("the first is back") { first.web })
        ticks("it goes on", a)
        assertEquals("the same document", born, onMain { said(a)!!.born })
        assertEquals(Tier.Hidden, onMain { tab(b).tier.value })
    }

    @Test fun aNewActivityShowsTheSamePage() {
        val a = first.open("heron")
        val (view, born) = onMain { first.web to said(a)!!.born }
        val next = first.madeAnew()
        assertSame(view, eventually("the page is on the screen") { next.web })
        ticks("it goes on", a)
        assertEquals("the same document", born, onMain { said(a)!!.born })
    }

    @Test fun aTabGoesToAnotherWindowWithoutALoad() {
        val a = first.open("heron")
        val (view, born) = onMain { first.web to said(a)!!.born }
        val second = launch()
        onMain { windows.store.mergeWindow(first.id, second.id); windows.store.select(a) }
        assertSame(view, eventually("the page is in the second window") { second.web })
        ticks("it goes on", a)
        assertEquals("the same document", born, onMain { said(a)!!.born })
    }

    /** The one that a window had shown goes to another, which keeps the tab that it shows. The first window has no tab any more, and nothing it asks for reaches the other. */
    @Test fun aWindowThatIsGoneShowsNothingAndAsksForNothing() {
        val a = first.open("heron")
        val second = launch()
        val b = second.open("ibis")
        try {
            onMain {
                windows.store.mergeWindow(first.id, second.id)
                windows.store.select(b)
            }
            eventually("the tab of the window that is gone is on no screen") { true.takeIf { tab(a).tier.value == Tier.Hidden } }
            assertEquals(emptyList<View>(), onMain { pages(first).filter { it.isShown } })
            assertEquals("the other window shows its own still", Tier.Live, onMain { tab(b).tier.value })
            val tabs = onMain { windows.store.tabs.keys.toSet() }
            onMain {
                first.field.setText("about:blank#egret")
                first.field.onEditorAction(EditorInfo.IME_ACTION_GO)
            }
            assertEquals("no other window gets a tab", tabs, onMain { windows.store.tabs.keys.toSet() })
        } finally { first.end() }
    }

    /** The window has one place for a page. Both panes come with the split (docs/plan/03, P3-26). */
    @Test fun ofASplitThePaneInUseIsShown() {
        val a = first.open("heron")
        val pageOfA = onMain { first.web!! }
        val b = first.open("ibis")
        val pageOfB = onMain { first.web!! }
        assertNotSame(pageOfA, pageOfB)
        onMain { windows.store.split(first.id, showing = a) }
        assertEquals("the window is split, and the second pane is in use", listOf(b, a) to a, onMain { windows.store.window(first.id)!!.run { panes to selectedTabID } })
        fun shows(what: String, id: TabID, page: View) = eventually(what) { true.takeIf { tab(id).tier.value == Tier.Live && first.web === page } }
        shows("the second pane's page, alone", a, pageOfA)
        onMain { windows.store.select(b) }
        shows("the first pane's page, alone", b, pageOfB)
    }

    /**
     * A finger and a key that come in the very frame in which the page goes. The main thread is held after the change, and what was sent meanwhile is there before the next
     * frame begins.
     */
    @Test fun aPageThatLeavesGetsNoFingerAndNoKey() {
        first.clearForPage()
        val a = first.open("heron")
        val b = first.open("ibis")
        val pageOfB = onMain { first.web!! }
        val at = IntArray(2)
        val place = onMain { first.web!!.run { getLocationOnScreen(at); at[0] + width / 2f to at[1] + height / 2f } }
        fun whileItLeaves(events: List<InputEvent>) {
            val (isLeaving, areSent) = CountDownLatch(1) to CountDownLatch(1)
            var state: Pair<Float, Boolean>? = null
            onMain {
                val leaves = first.web!!.also { it.requestFocus() }
                first.window.decorView.post {
                    windows.store.select(a)
                    state = leaves.alpha to leaves.hasFocus()
                    isLeaving.countDown()
                    areSent.await(3, TimeUnit.SECONDS)
                    // Nothing says when the events have reached the window, whose own thread is the one that is held.
                    SystemClock.sleep(300)
                }
            }
            isLeaving.await()
            try {
                checkOursInFront()
                events.forEach { automation.injectInputEvent(it, false) }
            } finally {
                areSent.countDown()
            }
            instrumentation.waitForIdleSync()
            assertEquals("not to be seen, and with the keys still", 0f to true, state)
        }
        val now = SystemClock.uptimeMillis()
        whileItLeaves(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).map { MotionEvent.obtain(now, now, it, place.first, place.second, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN } })
        plays("the page that came has the finger", a)
        assertEquals("the page that left has not", 0, onMain { said(b)!!.played })
        onMain { windows.store.select(b) }
        eventually("the other page is back") { true.takeIf { tab(b).tier.value == Tier.Live && first.web === pageOfB } }
        whileItLeaves(listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).map {
            // A key without a time is an old one to Android, which drops it.
            val time = SystemClock.uptimeMillis()
            KeyEvent(time, time, it, KeyEvent.KEYCODE_A, 0)
        })
        eventually("the page that came has the key") { true.takeIf { said(a)!!.keys == 1 } }
        ticks("the page that left still speaks", b)
        assertEquals("and has not", 0, onMain { said(b)!!.keys })
    }

    /** A resting page keeps what it has drawn: the first frames of the return have the colour of the page, each of them. */
    @Test fun aReturnToTheAppShowsThePageAtOnce() {
        first.open("heron")
        val at = IntArray(2)
        val place = onMain { first.web!!.run { getLocationInWindow(at); Rect(at[0] + width / 4, at[1] + height / 4, at[0] + width / 4 + 1, at[1] + height / 4 + 1) } }
        val handler = Handler(Looper.getMainLooper())
        fun look(told: (Int?) -> Unit) {
            val picture = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            // It throws while the window has no surface yet.
            try { PixelCopy.request(first.window, place, picture, { told(picture.getPixel(0, 0).takeIf { _ -> it == PixelCopy.SUCCESS }) }, handler) } catch (_: IllegalArgumentException) { told(null) }
        }
        fun now(): Int {
            var got: Int? = null
            onMain { look { got = it } }
            return eventually("a picture") { got }
        }
        val page = waitForSame(::now)
        repeat(3) { time ->
            first.leave()
            val seen = mutableListOf<Int?>()
            onMain {
                val frames = Choreographer.getInstance()
                fun next(left: Int) { if (left > 0) frames.postFrameCallback { look { seen += it }; next(left - 1) } }
                next(120)
            }
            comeToFront(first)
            eventually("pictures of the return") { true.takeIf { seen.count { it != null } >= 20 } }
            assertEquals("return $time: every picture has the page's colour", setOf(page), onMain { seen.filterNotNull().toSet() })
        }
    }

    private fun waitForSame(now: () -> Int): Int {
        var last = now()
        return checkNotNull(waitFor { val next = now(); next.takeIf { it == last }.also { last = next } }) { "the page never stood still" }
    }

    /** The tab that opened it shows next only after a child on its first page. */
    @Test fun aChildThatWentOnGivesWayToItsNeighbour() {
        val opener = first.open("heron")
        val neighbour = first.open("ibis")
        first.clearForPage()
        for (wentOn in listOf(false, true)) {
            val child = onMain {
                windows.store.select(opener)
                windows.store.open(window = first.id, opener = opener, url = "about:blank#egret")
            }
            eventually("its first page") { true.takeIf { tab(child).state.value.run { address == "about:blank#egret" && !isLoading && !canGoBack } } }
            if (wentOn) {
                onMain { tab(child).load("about:blank#crane") }
                eventually("its second page") { true.takeIf { tab(child).state.value.run { address == "about:blank#crane" && !isLoading && canGoBack } } }
            }
            onMain { check(first.findViewById<View>(Shell.id.browserMore).performLongClick()) }
            val row = eventually("the menu") { first.menuRow("menu.closeTab") }
            onMain { check(row.performClick()) }
            eventually("it is closed") { true.takeIf { child !in windows.store.tabs } }
            assertEquals("after ${if (wentOn) "its second" else "its first"} page", if (wentOn) neighbour else opener, onMain { windows.store.selectedTabID(first.id) })
        }
    }

    /** Two pages before its tab's first one: a view that was made ahead has an empty page, and one that was not has none. Back reaches neither. */
    @Test fun backNeverReachesAnEmptyPage() {
        for (name in listOf("heron", "ibis")) {
            val id = first.open(name)
            val tab = onMain { tab(id) }
            assertEquals("$name begins its list", false to 0, onMain { tab.state.value.canGoBack to tab.historySteps(forward = false).size })
            val own = onMain { tab.state.value.address!! }
            onMain { tab.load("about:blank#egret") }
            eventually("$name went on") { true.takeIf { tab.state.value.run { address == "about:blank#egret" && !isLoading && canGoBack } } }
            assertEquals("one step back", listOf(own), onMain { tab.historySteps(forward = false).map { it.address } })
            onMain { tab.goBack() }
            eventually("$name is back") { true.takeIf { tab.state.value.run { address == own && !isLoading } } }
            assertEquals("and there the list ends", false to 0, onMain { tab.state.value.canGoBack to tab.historySteps(forward = false).size })
        }
    }

    /** The tab beside the one on screen, long left and out of the window: its page comes in below, and nothing of it is seen before it is chosen. */
    @Test fun aNeighbourIsPutBackUnseen() {
        val a = first.open("heron")
        val (page, born) = onMain { first.web!! to said(a)!!.born }
        for (name in listOf("ibis", "egret", "crane")) first.open(name)
        val e = first.open("stork")
        val shown = onMain { first.web!! }
        assertNull("the page is in no window", onMain { page.parent })
        onMain { first.engines!!.neighbours = setOf(a) }
        assertTrue("it is in the window again", onMain { page in pages(first) })
        assertTrue("and not to be seen", onMain { !page.isShown && page.parent.let { (it as ViewGroup).indexOfChild(page) < it.indexOfChild(shown) } })
        assertSame("the page on the screen stays", shown, onMain { first.web })
        ticks("which goes on", e)
        onMain { windows.store.select(a) }
        assertSame(page, eventually("it is on the screen") { first.web })
        ticks("it goes on", a)
        assertEquals("the same document", born, onMain { said(a)!!.born })
    }

    /** A call has a stream for its sound. The microphone comes with the permissions; that one is in use is then the engine's word, and the pool's tests have it. */
    @Test fun theSoundOfACallGoesOn() {
        val a = first.open("heron", STREAM)
        first.tapPage()
        eventually("it plays, and the script of the page has said so") { true.takeIf { said(a)!!.played > 0 && tab(a).state.value.use.isAudible } }
        first.open("ibis")
        plays("it plays behind another tab", a)
        first.leave()
        plays("it plays behind another app", a)
    }

    /** What is heard goes on unlocked, and the lock closes the next time that Plain is left without it. */
    @Test fun aPrivatePageThatIsHeardIsLockedLater() {
        onMain {
            TestOwner.answer = { OwnerCheck.Answer.Cancelled }
            TestOwner.hasLock = true
        }
        try {
            val a = first.open("heron", isPrivate = true)
            first.tapPage()
            eventually("it plays") { true.takeIf { said(a)!!.played > 0 && tab(a).state.value.use.isAudible } }
            first.leave()
            plays("it plays behind another app", a)
            assertFalse("not while it is heard", onMain { services.privateLock.isLocked })
            comeToFront(first)
            assertFalse("nor on the way back", onMain { services.privateLock.isLocked })
            // The same page without a sound.
            onMain { tab(a).reload() }
            eventually("it is quiet") { true.takeIf { said(a)?.played == 0 && !tab(a).state.value.use.isAudible } }
            first.leave()
            assertTrue("locked", onMain { services.privateLock.isLocked })
        } finally { onMain { TestOwner.hasLock = false } }
    }

    /** In the ten seconds that it is away it would show 250 pictures. */
    @Test fun aFilmWithoutSoundStopsWhenTheAppLeaves() {
        val a = first.open("heron", FILM)
        eventually("it plays") { true.takeIf { said(a)!!.played > 500 } }
        first.leave()
        val (ticks, before) = onMain { said(a)!!.run { ticks to played / 100 } }
        assertNull("the page stands", waitFor { onMain { said(a)!!.ticks }.takeIf { it > ticks + 2 } })
        comeToFront(first)
        val after = eventually("the page speaks") { said(a)!!.takeIf { it.ticks > ticks + 2 }?.run { played / 100 } }
        assertTrue("${after - before} pictures came meanwhile", after - before < 100)
        eventually("it plays again") { true.takeIf { said(a)!!.played / 100 > after + 10 } }
    }

    // --- After the last private tab ---

    private fun site() = HapticsOnThePhoneTest.Site("<!doctype html><title>heron</title><p>heron</p>")
    private fun BrowserActivity.opens(address: String, isPrivate: Boolean): TabID {
        val id = onMain { windows.store.open(url = address, window = this.id, isPrivate = isPrivate) }
        loads(id, address)
        eventually("its page is on the screen, private: $isPrivate") { true.takeIf { web != null && showsPrivate == isPrivate } }
        return id
    }

    /** The session has ended with its last tab: an ordinary page loads in the same window, and the next private one too. */
    private fun goesOn(address: String) {
        val _ = first.opens("$address#ordinary", isPrivate = false)
        val _ = first.opens("$address#private", isPrivate = true)
    }

    @Test fun anOrdinaryPageLoadsAfterTheLastPrivateTab() = site().use { site ->
        val address = "http://127.0.0.1:${site.port}/"
        val private = first.opens(address, isPrivate = true)
        onMain { windows.store.close(private) }
        goesOn(address)
    }

    @Test fun theOrdinaryTabOfBeforeIsThereAfterTheLastPrivateOne() = site().use { site ->
        val address = "http://127.0.0.1:${site.port}/"
        val ordinary = first.open("ibis")
        val (view, born) = onMain { first.web to said(ordinary)!!.born }
        val private = first.opens(address, isPrivate = true)
        onMain { windows.store.close(private); windows.store.select(ordinary) }
        assertSame(view, eventually("its page is back") { first.web })
        ticks("it goes on", ordinary)
        assertEquals("the same document", born, onMain { said(ordinary)!!.born })
        goesOn(address)
    }

    @Test fun aTabWithoutItsViewLoadsAfterTheLastPrivateOne() = site().use { site ->
        val address = "http://127.0.0.1:${site.port}/"
        val ordinary = first.opens(address, isPrivate = false)
        val private = first.opens("$address#private", isPrivate = true)
        onMain { services.browser().pool.giveBackMemory() }
        eventually("the ordinary tab has no view") { true.takeIf { tab(ordinary).tier.value == Tier.Discarded } }
        val before = site.asked.get()
        onMain { windows.store.close(private); windows.store.select(ordinary) }
        eventually("its page is on the screen") { true.takeIf { first.web != null && !first.showsPrivate } }
        loads(ordinary, address)
        eventually("it was asked for again") { true.takeIf { site.asked.get() == before + 1 } }
        goesOn(address)
    }

    @Test fun anOrdinaryPageLoadsAfterCloseAll() = site().use { site ->
        val address = "http://127.0.0.1:${site.port}/"
        repeat(2) { val _ = first.opens("$address#$it", isPrivate = true) }
        onMain { windows.store.closeAllTabs(first.id, isPrivate = true) }
        goesOn(address)
    }

    /** Behind another tab, and then behind another app. There half a second of sound has to come within ten seconds; a maker's battery rules may hold it back. */
    @Test fun whatIsHeardGoesOn() {
        val a = first.open("heron")
        first.tapPage()
        eventually("it plays, and the script of the page has said so") { true.takeIf { said(a)!!.played > 0 && tab(a).state.value.use.isAudible } }
        first.open("ibis")
        plays("it plays behind another tab", a)
        first.leave()
        plays("it plays behind another app", a)
    }

    /**
     * What makes the test above say something: without a sound nothing goes on that nobody sees. A maker that freezes an app sooner than others would make this
     * pass by itself, so on such a phone it does not show that Plain stops the timers.
     */
    @Test fun aQuietPageThatNobodySeesStands() {
        val a = first.open("heron")
        val born = onMain { said(a)!!.born }
        first.leave()
        val now = onMain { said(a)!!.ticks }
        // One or two may have been on their way.
        assertNull("its timers stand for ten seconds", waitFor { onMain { said(a)!!.ticks }.takeIf { it > now + 2 } })
        comeToFront(first)
        ticks("they go on once it is seen", a)
        assertEquals("the same document", born, onMain { said(a)!!.born })
    }

    /** One window is left and the other seen, side by side or not: its timers go on. */
    @Test fun aSeenWindowKeepsItsTimers() {
        first.open("heron")
        val second = launch()
        val b = second.open("ibis")
        assertTrue("the first has stopped", onMain { !first.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) })
        ticks("the second goes on", b)
    }
}
