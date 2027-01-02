package com.plainbrowser.app

import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.OwnerCheck
import com.plainbrowser.ui.designsystem.PrivateCoverView
import com.plainbrowser.ui.designsystem.R as Design
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What Recents shows of a private window, read from the screen itself (docs/plan/03, 2.7 item 1). A plain colour stands for the private page, as it is the
 * window that is covered, whatever is in it. When the cover comes and goes is `RecentsCoverTests`' part.
 */
@RunWith(AndroidJUnit4::class)
class PrivateCoverOnThePhoneTest {
    private lateinit var window: BrowserActivity
    private val cover: View? get() = window.findViewById(Design.id.privateCover)
    private val wide get() = window.windowManager.currentWindowMetrics.bounds.width()
    private val high get() = window.windowManager.currentWindowMetrics.bounds.height()

    @Before fun begin() { window = launch() }

    @After fun end() {
        // The only window that opens next would take the private tab.
        onMain { windows.store.closeAllTabs(window.id, isPrivate = true) }
        window.end()
    }

    private fun showPage(isPrivate: Boolean) {
        if (isPrivate && !onMain { window.showsPrivate }) window.goPrivate()
        assertEquals(isPrivate, onMain { window.showsPrivate })
        window.clearForPage()
        onMain { window.findViewById<ViewGroup>(android.R.id.content).addView(View(window).apply { setBackgroundColor(PAGE) }) }
        eventually("the window has the keys") { true.takeIf { window.hasWindowFocus() } }
        checkNotNull(waitFor { true.takeIf { share(PAGE) > 0.5 } }) { "the page is not on the screen: ${share(PAGE)}" }
    }

    /** How much of the screen has this colour. */
    private fun share(color: Int): Double {
        val picture = automation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)
        val pixels = IntArray(picture.width * picture.height)
        picture.getPixels(pixels, 0, picture.width, 0, 0, picture.width, picture.height)
        fun near(a: Int, b: Int) = abs(a - b) <= 24
        return pixels.count { near(Color.red(it), Color.red(color)) && near(Color.green(it), Color.green(color)) && near(Color.blue(it), Color.blue(color)) } / pixels.size.toDouble()
    }

    private fun byButton() {
        checkOursInFront()
        shell("input keyevent KEYCODE_APP_SWITCH")
    }

    private fun finger(what: String, y: Int) { shell("input motionevent $what ${wide / 2} $y") }

    /** Up from the edge, a rest, and let go: Recents and not Home. */
    private fun bySwipe() {
        assumeTrue("this phone has buttons", Settings.Secure.getInt(window.contentResolver, "navigation_mode", 0) == 2)
        checkOursInFront()
        finger("DOWN", high - 5)
        for (step in 1..10) finger("MOVE", high - 5 - high * step / 22)
        // A finger that rests: the launcher takes one that lets go while it moves for a way Home, and tells nobody when it has seen the rest.
        Thread.sleep(600)
        finger("UP", high - 5 - high * 10 / 22)
    }

    private fun atRest() = eventually("Recents has the keys") { true.takeIf { !window.hasWindowFocus() } }

    /** The window's card is there, and has nothing of the page. The way back shows the page again. */
    private fun isHidden(way: () -> Unit) {
        way()
        atRest()
        checkNotNull(waitFor { true.takeIf { share(COAL) > 0.05 } }) { "no card in Coal: ${share(COAL)}" }
        assertEquals("of the page", 0.0, share(PAGE), 0.0005)
        assertTrue("Android has paused nothing, or this proves nothing", window.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
        comeToFront(window)
        eventually("the cover has gone") { true.takeIf { cover!!.visibility == View.INVISIBLE } }
        checkNotNull(waitFor { true.takeIf { share(PAGE) > 0.5 } }) { "the page is not back: ${share(PAGE)}" }
    }

    @Test fun aSwipeToRecents() {
        showPage(isPrivate = true)
        isHidden(::bySwipe)
    }

    @Test fun theButtonOfRecents() {
        showPage(isPrivate = true)
        isHidden(::byButton)
        // The second time nothing of the first is left.
        isHidden(::byButton)
    }

    /** Left and locked: no card and no first frame has the page. */
    @Test fun aLockedWindow() {
        onMain {
            TestOwner.answer = { OwnerCheck.Answer.Cancelled }
            TestOwner.hasLock = true
        }
        try {
            onMain { windows.store.open(window = window.id, url = "https://bittern.example/", isPrivate = true) }
            eventually("the private screen") { true.takeIf { window.showsPrivate } }
            showPage(isPrivate = true)
            shell("input keyevent KEYCODE_HOME")
            eventually("it is left") { true.takeIf { !window.isSeen } }
            shell("input keyevent KEYCODE_APP_SWITCH")
            // The launcher's cards come with a motion: none of its pictures has the page.
            repeat(10) { assertEquals("of the page", 0.0, share(PAGE), 0.0005) }
            comeToFront(window)
            eventually("the locked screen") { true.takeIf { cover!!.isShown && (cover as PrivateCoverView).isLocked } }
            repeat(5) { assertEquals("of the page", 0.0, share(PAGE), 0.0005) }
        } finally { onMain { TestOwner.hasLock = false } }
    }

    /** The control: without the cover the card is the page. */
    @Test fun anOrdinaryWindowShowsItsPage() {
        showPage(isPrivate = false)
        byButton()
        atRest()
        checkNotNull(waitFor { true.takeIf { share(PAGE) in 0.05..0.9 } }) { "no card of the page: ${share(PAGE)}" }
        assertEquals(null, onMain { cover })
    }

    @Test fun halfAShadeDoesNotTouchThePage() {
        showPage(isPrivate = true)
        val seen = mutableListOf<Int>()
        val drawn = ViewTreeObserver.OnPreDrawListener { true.also { seen += cover!!.visibility } }
        onMain { window.window.decorView.viewTreeObserver.addOnPreDrawListener(drawn) }
        var lost = false
        onMain { window.window.decorView.viewTreeObserver.addOnWindowFocusChangeListener { if (!it) lost = true } }
        checkOursInFront()
        finger("DOWN", 5)
        for (step in listOf(1, 2, 3, 4, 3, 2, 1, 0)) finger("MOVE", 5 + high * step / 10)
        finger("UP", 5)
        eventually("the shade has gone") { true.takeIf { lost && window.hasWindowFocus() } }
        assertFalse("$seen", onMain { View.VISIBLE in seen || cover!!.visibility == View.VISIBLE })
    }

    /** The suggestions of a keyboard say what was typed. Whoever comes back types on. */
    @Test fun theKeyboardGoesAndComesBack() {
        window.goPrivate()
        onMain { window.field.setText("bittern") }
        eventually("the keyboard") { true.takeIf { window.hasKeyboard } }
        byButton()
        atRest()
        eventually("the cover") { true.takeIf { cover!!.visibility == View.VISIBLE } }
        eventually("the keyboard has gone") { true.takeIf { !window.hasKeyboard } }
        comeToFront(window)
        eventually("the keyboard is back") { true.takeIf { window.hasKeyboard } }
        assertEquals("bittern", onMain { window.typed })
    }

    /** A window of its own lies over the cover, and has the keys: the browser's window hears nothing of the way back. */
    @Test fun aDialogOfOursIsHiddenToo() {
        showPage(isPrivate = true)
        val dialog = onMain { AlertDialog.Builder(window).setMessage("bittern").show().apply { window!!.setBackgroundDrawable(ColorDrawable(DIALOG)) } }
        eventually("the dialog has the keys") { true.takeIf { dialog.window!!.decorView.hasWindowFocus() } }
        checkNotNull(waitFor { true.takeIf { share(DIALOG) > 0.01 } }) { "the dialog is not on the screen: ${share(DIALOG)}" }
        byButton()
        eventually("Recents has the keys") { true.takeIf { !dialog.window!!.decorView.hasWindowFocus() } }
        checkNotNull(waitFor { true.takeIf { share(COAL) > 0.05 } }) { "no card in Coal: ${share(COAL)}" }
        assertEquals("of the dialog", 0.0, share(DIALOG), 0.0005)
        assertEquals("of the page", 0.0, share(PAGE), 0.0005)
        window.getSystemService(android.app.ActivityManager::class.java).appTasks.first { it.taskInfo?.taskId == window.taskId }.moveToFront()
        eventually("the dialog has the keys again") { true.takeIf { dialog.window!!.decorView.hasWindowFocus() } }
        eventually("the cover has gone") { true.takeIf { cover!!.visibility == View.INVISIBLE } }
        checkNotNull(waitFor { true.takeIf { share(DIALOG) > 0.01 } }) { "the dialog is not back: ${share(DIALOG)}" }
        onMain { dialog.dismiss() }
    }

    private companion object {
        const val PAGE = Color.MAGENTA
        const val DIALOG = Color.CYAN
        /** The paper of a private window. */
        const val COAL = 0xFF121212.toInt()
    }
}
