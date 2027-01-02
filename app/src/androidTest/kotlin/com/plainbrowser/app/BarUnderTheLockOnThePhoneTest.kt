package com.plainbrowser.app

import android.graphics.Rect
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.OwnerCheck.Answer
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.ui.designsystem.PrivateCoverView
import com.plainbrowser.ui.designsystem.R as Design
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The locked screen stands over a page whose bar is small or away, and whoever unlocks finds page and bar as they were. */
@RunWith(AndroidJUnit4::class)
class BarUnderTheLockOnThePhoneTest : BarAndPageTest() {
    private val cover get() = first.findViewById<PrivateCoverView>(Design.id.privateCover)
    private val isLocked get() = cover?.run { visibility == View.VISIBLE && alpha == 1f && isLocked } == true
    private val hasClock get() = first.window.decorView.rootWindowInsets.isVisible(WindowInsets.Type.statusBars())

    @Before fun lockIsSet() = onMain {
        TestOwner.hasLock = true
        TestOwner.answer = { Answer.Cancelled }
    }

    @After fun lockIsOff() = onMain {
        windows.store.closeAllTabs(first.id, isPrivate = true)
        check(!services.privateLock.isLocked)
        TestOwner.hasLock = false
    }

    private data class Stand(val rest: Rest, val bar: String, val pageEnd: Int, val scroll: Int, val hasClock: Boolean)

    private fun stand(): Stand {
        val rest = rest()
        return Stand(rest, "${place()}", pageEnd, onMain { (first.web as WebView).scrollY }, onMain { hasClock })
    }

    private fun lockAndUnlock(rest: Rest, name: String) {
        val before = stand()
        assertEquals(rest, before.rest)
        shell("input keyevent KEYCODE_HOME")
        eventually("it is left") { true.takeIf { !first.isSeen } }
        comeToFront(first)
        eventually("the locked screen") { true.takeIf { isLocked && first.findViewById<View>(Design.id.privateLockUnlock).isEnabled } }
        picture("$name-locked")
        onMain {
            val decor = first.window.decorView
            assertEquals("it has the whole window", decor.width to decor.height, cover.width to cover.height)
            assertEquals("the clock is as it was", before.hasClock, hasClock)
            assertEquals("and light on Coal", 0, first.window.insetsController!!.systemBarsAppearance and APPEARANCE_LIGHT_STATUS_BARS)
            val bars = decor.rootWindowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val room = Rect(bars.left, bars.top, decor.width - bars.right, decor.height - bars.bottom)
            for (id in listOf(Design.id.privateLockUnlock, Design.id.privateLockLeave)) {
                val button = first.findViewById<View>(id)
                val at = Rect()
                assertTrue("a button is seen whole", button.getGlobalVisibleRect(at) && at.width() == button.width && at.height() == button.height)
                assertTrue("$at stands clear of the phone's own in $room", room.contains(at))
            }
            assertFalse("the page is not under it", first.web is WebView)
            TestOwner.answer = { Answer.Confirmed }
            check(first.findViewById<View>(Design.id.privateLockUnlock).performClick())
        }
        eventually("open") { true.takeIf { cover.visibility == View.INVISIBLE && first.web is WebView } }
        val after = stand()
        picture("$name-unlocked")
        note("$name: $before, then $after")
        assertEquals(before, after)
    }

    /** The bar still goes by the page's scroll, and not by another count. */
    private fun comesBack() {
        Finger(y = window * 0.4f).goes(down = 60.0, steps = 14).run { stands(); leaves() }
        assertEquals(Rest.Whole, rest())
    }

    @Test fun theSmallPillStaysSmall() = onPage(isPrivate = true) { _, _ ->
        Finger().goes(down = -90.0, steps = 20).run { stands(); leaves() }
        lockAndUnlock(Rest.Small, "lock-pill")
        comesBack()
    }

    @Test fun aBarThatIsAwayStaysAway() = onPage(isPrivate = true) { _, _ ->
        Finger().goes(down = -260.0, steps = 6).leaves()
        lockAndUnlock(Rest.Away, "lock-away")
        comesBack()
    }

    /** There the phone's clock is away too, before the lock, under it and after it. */
    @Test fun soItIsOnItsSide() {
        assumeTrue("it turns the phone", PhoneSettings.isEmulator)
        onPage(isPrivate = true) { _, _ ->
            try {
                PhoneSettings.setRotation(isTurned = true, automation)
                eventually("the window is turned") { true.takeIf { first.window.decorView.run { width > height } } }
                rests()
                assertFalse("the clock is away", onMain { hasClock })
                Finger(y = window * 0.75f).goes(down = -220.0, steps = 6).leaves()
                lockAndUnlock(Rest.Away, "lock-side")
            } finally {
                PhoneSettings.putBack { setRotation(isTurned = false, automation) }
            }
        }
    }

    /** Small, then locked, and [does] in the page under the lock. Where the bar is after the unlock. */
    private fun afterTheLock(id: TabID, does: String, address: String): Rest {
        Finger().goes(down = -90.0, steps = 20).run { stands(); leaves() }
        assertEquals(Rest.Small, rest())
        val web = onMain { first.web as WebView }
        shell("input keyevent KEYCODE_HOME")
        eventually("it is left") { true.takeIf { !first.isSeen } }
        comeToFront(first)
        eventually("the locked screen") { true.takeIf { isLocked && first.findViewById<View>(Design.id.privateLockUnlock).isEnabled } }
        onMain { web.evaluateJavascript(does, null) }
        eventually("the page is there", { "${tab(id).state.value}" }) { true.takeIf { tab(id).state.value.run { this.address?.endsWith(address) == true && !isLoading } } }
        onMain {
            assertTrue("locked still", isLocked)
            TestOwner.answer = { Answer.Confirmed }
            check(first.findViewById<View>(Design.id.privateLockUnlock).performClick())
        }
        eventually("open") { true.takeIf { cover.visibility == View.INVISIBLE && first.web is WebView } }
        return rest()
    }

    /** As with any load: it begins at its top, where nobody has scrolled. */
    @Test fun aPageThatWentOnUnderTheLockHasTheWholeBar() = onPage(isPrivate = true) { id, _ ->
        assertEquals(Rest.Whole, afterTheLock(id, "location.href = '/?next'", "/?next"))
    }

    @Test fun aMoveInsideThePageLeavesIt() = onPage(isPrivate = true) { id, _ ->
        assertEquals(Rest.Small, afterTheLock(id, "history.pushState(null, '', '/?inside')", "/?inside"))
    }

    /** What the bar waited for does not come back: it is whole over whatever is there then. */
    @Test fun withoutItsPageTheBarIsWhole() = onPage(isPrivate = true) { id, _ ->
        Finger().goes(down = -90.0, steps = 20).run { stands(); leaves() }
        assertEquals(Rest.Small, rest())
        shell("input keyevent KEYCODE_HOME")
        eventually("it is left") { true.takeIf { !first.isSeen } }
        comeToFront(first)
        eventually("the locked screen") { true.takeIf { isLocked } }
        onMain { windows.store.close(id) }
        eventually("nothing is hidden any more") { true.takeIf { cover.let { it == null || it.visibility == View.INVISIBLE } } }
        assertEquals(Rest.Whole, rest())
    }
}
