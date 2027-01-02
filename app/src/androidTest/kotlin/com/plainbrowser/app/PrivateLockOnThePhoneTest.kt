package com.plainbrowser.app

import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewTreeObserver
import android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
import android.view.WindowManager.LayoutParams
import android.webkit.WebView
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.LaunchArguments
import com.plainbrowser.core.browsercore.OwnerCheck.Answer
import com.plainbrowser.core.shared.PlainCommand
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.PageSheetItem
import com.plainbrowser.core.browsercore.PrivateLockRules
import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.engine.web.Tier
import com.plainbrowser.platform.strings.localizedString
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.ui.designsystem.PrivateCoverView
import com.plainbrowser.ui.designsystem.R as Design
import com.plainbrowser.ui.designsystem.withPrivateLook
import com.plainbrowser.ui.shell.R as Shell
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The lock of the private tabs in a real window: when it closes, what is seen, and every way out of it. [TestOwner] answers in the person's place, so it runs on any
 * phone and changes none. Android's own question with a real PIN is `PrivateLockWithPinTest`'s part, and the rule itself `PrivateLockTests`'.
 */
@RunWith(AndroidJUnit4::class)
class PrivateLockOnThePhoneTest {
    private lateinit var window: BrowserActivity
    private val services get() = (window.application as PlainApplication).services
    private val cover get() = window.findViewById<PrivateCoverView>(Design.id.privateCover)
    private val isLocked get() = cover?.run { visibility == View.VISIBLE && isLocked } == true
    private val isOpen get() = cover.let { it == null || it.visibility == View.INVISIBLE }

    @Before fun begin() {
        window = launch(hasFieldSheet = false)
        onMain {
            TestOwner.hasLock = true
            TestOwner.asked = 0
            TestOwner.answer = { Answer.Cancelled }
        }
    }

    @After fun end() {
        onMain {
            windows.store.closeAllTabs(window.id, isPrivate = true)
            // It hears that nothing is left to hide as soon as somebody asks it: the next case begins open.
            check(!services.privateLock.isLocked)
            TestOwner.hasLock = false
        }
        window.end()
    }

    private fun tab(name: String, isPrivate: Boolean = true): TabID = onMain { windows.store.open(window = window.id, url = "https://$name.example/", isPrivate = isPrivate) }

    /** A private page in front, and nothing typed. */
    private fun browsePrivately() {
        val _ = tab("bittern")
        eventually("the private screen") { true.takeIf { window.showsPrivate } }
        window.clearForPage()
    }

    private fun goHome(of: BrowserActivity = window) {
        shell("input keyevent KEYCODE_HOME")
        eventually("it is left") { true.takeIf { !of.isSeen } }
    }

    private fun leaveAndReturn() {
        goHome()
        comeToFront(window)
    }

    private fun locked() {
        leaveAndReturn()
        eventually("the locked screen") { true.takeIf { isLocked } }
    }

    private fun tap(id: Int) = onMain { check(window.findViewById<View>(id).run { isShown && performClick() }) }
    private fun words(id: Int) = onMain { window.findViewById<TextView>(id).takeIf { it.isShown }?.let { "${it.contentDescription ?: it.text}" } }
    private fun asked() = onMain { TestOwner.asked }

    @Test fun whoComesBackFindsItLocked() {
        browsePrivately()
        val _ = tab("heron")
        assertTrue("open while it is used", onMain { isOpen })
        // Every frame from the way out to the way back.
        val frames = mutableListOf<Boolean>()
        val watch = ViewTreeObserver.OnPreDrawListener { true.also { frames += cover.visibility == View.VISIBLE && cover.alpha == 1f } }
        goHome()
        assertTrue("locked before anybody is back", onMain { isLocked })
        onMain { window.window.decorView.viewTreeObserver.addOnPreDrawListener(watch) }
        comeToFront(window)
        eventually("it has drawn") { true.takeIf { frames.isNotEmpty() } }
        eventually("it asks by itself") { true.takeIf { TestOwner.asked == 1 } }
        assertFalse("a frame without the locked screen: $frames", onMain { false in frames })
        assertEquals("Private Browsing is Locked", words(Design.id.privateLockTitle))
        assertEquals("2 tabs hidden", words(Design.id.privateLockCount))
        assertEquals("Unlock", words(Design.id.privateLockUnlock))
        assertEquals("Leave Private", words(Design.id.privateLockLeave))
        assertEquals("the clock is light on Coal", 0, onMain { window.window.insetsController!!.systemBarsAppearance and APPEARANCE_LIGHT_STATUS_BARS })
        assertEquals("no page stands under it", 0, onMain { pages(window).count { it is WebView && it.isShown } })
        picture("locked")
    }

    @Test fun aNoChangesNothingAndUnlockAsksAgain() {
        browsePrivately()
        locked()
        eventually("it asks by itself") { true.takeIf { TestOwner.asked == 1 } }
        instrumentation.waitForIdleSync()
        assertTrue(onMain { isLocked })
        assertEquals("once for each time that it comes", 1, asked())
        onMain { TestOwner.answer = { Answer.Failed } }
        tap(Design.id.privateLockUnlock)
        eventually("asked again") { true.takeIf { TestOwner.asked == 2 && window.findViewById<View>(Design.id.privateLockUnlock).isEnabled } }
        assertTrue(onMain { isLocked })
        onMain { TestOwner.answer = { Answer.Confirmed } }
        tap(Design.id.privateLockUnlock)
        eventually("open") { true.takeIf { isOpen } }
        assertTrue("the same page", onMain { window.showsPrivate })
        assertEquals("and used on: it is not asked for", 3, asked())
    }

    /** A yes from before the phone was left again is worth nothing. */
    @Test fun aLateYesOpensNothing() {
        browsePrivately()
        val answer = CompletableDeferred<Answer>()
        onMain { TestOwner.answer = { answer.await() } }
        locked()
        eventually("the question") { true.takeIf { TestOwner.asked == 1 } }
        goHome()
        onMain { answer.complete(Answer.Confirmed) }
        instrumentation.waitForIdleSync()
        assertTrue(onMain { isLocked })
        comeToFront(window)
        assertTrue("still locked", onMain { isLocked || TestOwner.asked == 2 })
    }

    @Test fun leavingPrivateNeedsNobody() {
        val regular = tab("plover", isPrivate = false)
        browsePrivately()
        locked()
        eventually("it asks by itself") { true.takeIf { TestOwner.asked == 1 } }
        tap(Design.id.privateLockLeave)
        eventually("an ordinary window") { true.takeIf { !window.showsPrivate && isOpen } }
        assertEquals(1, asked())
        val (tabs, hidden) = onMain { windows.store.tabs(window.id, isPrivate = false).map { it.id } to windows.store.tabs(window.id, isPrivate = true).size }
        assertTrue("the ordinary tab is there", regular in tabs)
        assertEquals("the private one waits", 1, hidden)
        onMain { window.field.setText("plover") }
        assertEquals("the window is usable", "plover", onMain { window.typed })
        // The way back is locked still.
        onMain { windows.store.select(windows.store.tabs(window.id, isPrivate = true).single().id) }
        eventually("locked again") { true.takeIf { window.showsPrivate && isLocked } }
    }

    @Test fun withoutAScreenLockNobodyIsLockedOut() {
        browsePrivately()
        onMain { TestOwner.hasLock = false }
        leaveAndReturn()
        eventually("the page") { true.takeIf { isOpen } }
        onMain { TestOwner.hasLock = true }
        locked()
        goHome()
        // Somebody took it off in the settings.
        onMain { TestOwner.hasLock = false }
        comeToFront(window)
        eventually("open") { true.takeIf { isOpen && window.showsPrivate } }
    }

    @Test fun anEmptyPrivateTabHidesNothing() {
        window.goPrivate()
        leaveAndReturn()
        eventually("open") { true.takeIf { isOpen } }
        assertEquals(0, asked())
    }

    /** It lies over the locked screen as a window of its own. */
    @Test fun aDialogOfOursIsNeitherSeenNorTouched() {
        browsePrivately()
        val dialog = onMain { AlertDialog.Builder(window).setMessage("bittern").setPositiveButton("heron", null).show() }
        eventually("the dialog has the keys") { true.takeIf { dialog.window!!.decorView.hasWindowFocus() } }
        goHome()
        window.getSystemService(android.app.ActivityManager::class.java).appTasks.first { it.taskInfo?.taskId == window.taskId }.moveToFront()
        eventually("the window itself has the keys") { true.takeIf { window.hasWindowFocus() && isLocked } }
        val decor = onMain { dialog.window!!.decorView }
        assertEquals(0f, onMain { decor.alpha })
        assertEquals("nor read aloud", View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, onMain { decor.importantForAccessibility })
        assertTrue(onMain { (decor.layoutParams as LayoutParams).flags and LayoutParams.FLAG_NOT_TOUCHABLE != 0 })
        onMain { TestOwner.answer = { Answer.Confirmed } }
        tap(Design.id.privateLockUnlock)
        eventually("it is back, with its keys") { true.takeIf { isOpen && decor.alpha == 1f && decor.hasWindowFocus() } }
        assertTrue(onMain { (decor.layoutParams as LayoutParams).flags and LayoutParams.FLAG_NOT_TOUCHABLE == 0 })
        onMain { dialog.dismiss() }
    }

    /** Nobody should open one there. If somebody does, a late answer for one, it is under the lock all the same, and there after it. */
    @Test fun aDialogThatComesLaterIsUnderItToo() {
        browsePrivately()
        locked()
        eventually("it has asked") { true.takeIf { TestOwner.asked == 1 && window.findViewById<View>(Design.id.privateLockUnlock).isEnabled } }
        val dialog = onMain { AlertDialog.Builder(window).setMessage("bittern").setPositiveButton("heron", null).show() }
        val decor = onMain { dialog.window!!.decorView }
        fun flags() = (decor.layoutParams as LayoutParams).flags and (LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_NOT_FOCUSABLE)
        eventually("neither seen nor touched") { true.takeIf { decor.alpha == 0f && flags() == LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_NOT_FOCUSABLE } }
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, onMain { decor.importantForAccessibility })
        eventually("the locked screen has its keys back") { true.takeIf { window.hasWindowFocus() && isLocked } }
        unlock()
        eventually("it is there, with its keys") { true.takeIf { isOpen && decor.alpha == 1f && flags() == 0 && decor.hasWindowFocus() } }
        onMain { dialog.dismiss() }
    }

    /** What Plain itself would load waits for the unlock: after a choice for the site, and after the end of its process. Only a right that is taken back ends at once. */
    @Test fun aLockedPagesSiteIsAskedForNothing(): Unit = HapticsOnThePhoneTest.Site("<title>bittern</title>").use { site ->
        assumePagesOpen()
        val address = "http://127.0.0.1:${site.port}/"
        val id = onMain { windows.store.open(window = window.id, url = address, isPrivate = true) }
        fun page() = services.browser().pages.tab(id)!!
        fun rests(times: Int) = eventually("the page, asked for $times times", { "${site.asked.get()} ${page().state.value}" }) { true.takeIf { site.asked.get() == times && page().state.value.run { !isLoading && title == "bittern" } } }
        fun staysAt(times: Int, what: String) = assertNull("$what: its site was asked", waitFor { true.takeIf { site.asked.get() != times } })
        val _ = rests(1)
        window.clearForPage()
        goHome()
        assertTrue(onMain { isLocked })
        // The sheet with the choice was still on its way out.
        onMain {
            page().owesReload(PageOrigin.of(address))
            page().reloadOwed()
        }
        comeToFront(window)
        eventually("locked") { true.takeIf { isLocked } }
        staysAt(1, "a choice for the site")
        unlock()
        val _ = rests(2)
        val web = onMain { pages(window).filterIsInstance<WebView>().single { it.isShown } }
        locked()
        // The person asked for it, and the page may hold the camera: at once, and once.
        onMain { services.permissions.choose(isAllowed = false, SitePermission.Camera, address.removeSuffix("/"), page()) }
        val _ = rests(3)
        staysAt(3, "a right that was taken back")
        onMain { web.loadUrl("chrome://crash") }
        eventually("its process has ended") { true.takeIf { page().tier.value == Tier.Discarded } }
        window = window.madeAnew()
        eventually("locked still") { true.takeIf { isLocked } }
        staysAt(3, "a page whose process has ended")
        unlock()
        val _ = rests(4)
    }

    /** The other version of a site comes at the unlock and not before, and so does the page after the end of its process. */
    @Test fun theOtherVersionOfASiteWaitsForTheUnlock(): Unit = HapticsOnThePhoneTest.Site("<!doctype html><title>-</title><script>document.title = navigator.userAgent.includes('X11') ? 'desktop' : 'phone'</script>").use { site ->
        assumePagesOpen()
        val address = "http://127.0.0.1:${site.port}/"
        val id = onMain { windows.store.open(window = window.id, url = address, isPrivate = true) }
        fun page() = services.browser().pages.tab(id)!!
        fun comes(title: String, times: Int) = eventually("the $title page, asked for $times times", { "${site.asked.get()} ${page().state.value}" }) {
            true.takeIf { site.asked.get() == times && page().state.value.run { !isLoading && this.title == title } }
        }
        fun staysAt(times: Int, what: String) = assertNull("$what: its site was asked", waitFor { true.takeIf { site.asked.get() != times } })
        val _ = comes("phone", 1)
        window.clearForPage()
        goHome()
        assertTrue(onMain { isLocked })
        // The sheet with the switch was still on its way out.
        onMain {
            services.siteModes.choose(isDesktop = true, "127.0.0.1", isPrivate = true)
            page().owesReload(PageOrigin.of(address))
            page().reloadOwed()
        }
        comeToFront(window)
        eventually("locked") { true.takeIf { isLocked } }
        staysAt(1, "the switch")
        unlock()
        val _ = comes("desktop", 2)
        val process = onMain { pages(window).filterIsInstance<WebView>().single { it.isShown }.webViewRenderProcess!! }
        locked()
        assertTrue(onMain { process.terminate() })
        eventually("its process has ended") { true.takeIf { page().tier.value == Tier.Discarded } }
        staysAt(2, "the end of its process")
        unlock()
        val _ = comes("desktop", 3)
    }

    /** Android may end the page's process while the tabs are locked. */
    @Test fun aPageThatEndsUnderTheLockWaitsForTheUnlock(): Unit = HapticsOnThePhoneTest.Site("<!doctype html><title>bittern</title><p>bittern</p>").use { site ->
        assumePagesOpen()
        val id = onMain { windows.store.open(window = window.id, url = "http://127.0.0.1:${site.port}/", isPrivate = true) }
        fun page() = services.browser().pages.tab(id)!!
        fun comes(times: Int) = eventually("the page, asked for $times times", { "${site.asked.get()} ${page().state.value}" }) {
            true.takeIf { site.asked.get() == times && page().state.value.run { !isLoading && title == "bittern" } && pages(window).any { it is WebView && it.isShown } }
        }
        val _ = comes(1)
        window.clearForPage()
        val process = onMain { pages(window).filterIsInstance<WebView>().single { it.isShown }.webViewRenderProcess!! }
        locked()
        assertTrue(onMain { process.terminate() })
        eventually("its process has ended") { true.takeIf { page().tier.value == Tier.Discarded } }
        assertNull("before the unlock", waitFor {
            onMain {
                when {
                    site.asked.get() != 1 -> "its site was asked"
                    !isLocked || cover.alpha != 1f -> "the locked screen has gone"
                    pages(window).any { it is WebView } -> "there is a page"
                    window.findViewById<View>(Shell.id.pageStateMessage)?.isShown == true -> "it says that the page stopped"
                    else -> null
                }
            }
        })
        picture("locked-after-the-end")
        unlock()
        val _ = comes(2)
        assertFalse("nothing is said of it", onMain { window.findViewById<View>(Shell.id.pageStateMessage)?.isShown == true })
    }

    private fun unlock() {
        eventually("the button is awake") { true.takeIf { window.findViewById<View>(Design.id.privateLockUnlock).isEnabled } }
        onMain { TestOwner.answer = { Answer.Confirmed } }
        tap(Design.id.privateLockUnlock)
        eventually("open") { true.takeIf { isOpen } }
        onMain { TestOwner.answer = { Answer.Cancelled } }
    }

    @Test fun nothingIsTypedUnderIt() {
        window.goPrivate()
        val _ = tab("heron")
        eventually("its tab") { true.takeIf { windows.store.tabs(window.id, isPrivate = true).size == 2 } }
        onMain { window.field.setText("bittern") }
        eventually("the keyboard") { true.takeIf { window.hasKeyboard } }
        locked()
        assertFalse(onMain { window.hasKeyboard || window.isInField })
        assertNull("what was typed is gone", onMain { window.typed })
        onMain { TestOwner.answer = { Answer.Confirmed } }
        tap(Design.id.privateLockUnlock)
        eventually("open") { true.takeIf { isOpen } }
        instrumentation.waitForIdleSync()
        assertFalse("no keyboard by itself", onMain { window.hasKeyboard })
    }

    /** What was chosen in the page's sheet waits for that to go, and the lock closes first. */
    @Test fun nothingOpensOverItAsASheetGoes() {
        browsePrivately()
        window.openSheet()
        pressInSheet(PageSheetItem.NewTab.id)
        onMain {
            check(window.sheet()!!.visibility == View.VISIBLE) { "the sheet has gone before the lock closed" }
            services.privateLock.appLeft()
            check(isLocked)
        }
        eventually("the sheet has gone") { true.takeIf { window.sheet()!!.visibility == View.GONE } }
        instrumentation.waitForIdleSync()
        assertEquals("no new tab", 1, onMain { windows.store.tabs(window.id, isPrivate = true).size })
        assertFalse(onMain { window.hasKeyboard || window.isInField })
    }

    /** What is sought in a private page is as private as the page. */
    @Test fun findEndsWithTheLock() = HapticsOnThePhoneTest.Site("<!doctype html><title>bittern</title><p>bittern</p>").use { site ->
        assumePagesOpen()
        val id = onMain { windows.store.open(window = window.id, url = "http://127.0.0.1:${site.port}/", isPrivate = true) }
        eventually("the private page") { true.takeIf { window.showsPrivate && services.browser().pages.tab(id)?.state?.value?.title == "bittern" } }
        window.clearForPage()
        window.openSheet()
        pressInSheet(PageSheetItem.Find.id)
        eventually("Find with the keyboard") { true.takeIf { window.screen.isFindOpen && window.hasKeyboard } }
        val words = onMain { window.findViewById<TextView>(Shell.id.findField).also { it.text = "bittern" } }
        locked()
        assertFalse(onMain { window.screen.isFindOpen || window.hasKeyboard || words.isShown })
        assertEquals("nothing of them is left in the field", "", onMain { "${words.text}" })
        assertEquals("the locked screen has the keys", true, onMain { cover.hasFocus() })
        onMain { TestOwner.answer = { Answer.Confirmed } }
        tap(Design.id.privateLockUnlock)
        eventually("the page with its own bar") { true.takeIf { isOpen && window.findViewById<View>(Shell.id.browserAddress).isShown } }
        assertFalse("no keyboard by itself", onMain { window.screen.isFindOpen || window.hasKeyboard })
    }

    /** A link from another app goes to an ordinary tab, and the lock with its tabs stays behind it. */
    @Test fun aTabFromOutsideIsSeenAtOnce() {
        browsePrivately()
        locked()
        onMain { windows.commands.add(Delivery(PlainCommand.Open("https://plover.example/"))) }
        eventually("the ordinary page") { true.takeIf { !window.showsPrivate && isOpen } }
        assertEquals(1, onMain { windows.store.tabs(window.id, isPrivate = true).size })
    }

    @Test fun theLastPrivateTabTakesTheLockAlong() {
        browsePrivately()
        locked()
        onMain { windows.store.closeAllTabs(window.id, isPrivate = true) }
        eventually("nothing is hidden any more") { true.takeIf { isOpen } }
    }

    @Test fun aWindowMadeAnewIsNotLeft() {
        browsePrivately()
        window = window.madeAnew()
        eventually("the private screen") { true.takeIf { window.showsPrivate } }
        assertTrue("open", onMain { isOpen })
        locked()
        window = window.madeAnew()
        assertTrue("its first frame is locked", onMain { isLocked })
    }

    /** With another window of Plain in front the private one is left all the same. */
    @Test fun anotherWindowInFront() {
        browsePrivately()
        val other = launch(hasFieldSheet = false)
        try {
            eventually("the private window is covered") { true.takeIf { !window.isSeen } }
            eventually("locked") { true.takeIf { isLocked } }
            assertNull("nothing lies over the ordinary one", onMain { other.findViewById<View>(Design.id.privateCover) })
        } finally { other.end() }
    }

    @Test fun backLeavesPlainAndGoesNowhereUnderIt() {
        browsePrivately()
        locked()
        val before = onMain { windows.store.selectedTabID(window.id) }
        shell("input keyevent KEYCODE_BACK")
        eventually("Plain is left") { true.takeIf { !window.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) } }
        assertEquals(before, onMain { windows.store.selectedTabID(window.id) })
    }

    /** An ordinary start page, and a private tab behind the lock. */
    private fun startPageWhileLocked() {
        browsePrivately()
        locked()
        tap(Design.id.privateLockLeave)
        eventually("an ordinary window") { true.takeIf { !window.showsPrivate && isOpen } }
        window.leaveField()
        onMain { assertTrue(services.privateLock.isLocked) }
    }

    private fun privateTabs() = onMain { windows.store.tabs(window.id, isPrivate = true).map { it.id } }

    /** The regular screen stands while somebody is asked. A no changes nothing, and a yes opens the new tab. */
    @Test fun aNewPrivateTabAsksFirst() {
        startPageWhileLocked()
        val (before, asked) = privateTabs() to asked()
        val chosen = onMain { windows.store.selectedTabID(window.id) }
        tap(Shell.id.startPrivateTab)
        eventually("it asks") { true.takeIf { TestOwner.asked == asked + 1 && !services.privateLock.isUnlocking } }
        instrumentation.waitForIdleSync()
        assertEquals("no private tab", before, privateTabs())
        onMain {
            assertEquals(chosen, windows.store.selectedTabID(window.id))
            assertFalse("the regular screen", window.showsPrivate || isLocked || window.isInField)
            TestOwner.answer = { Answer.Confirmed }
        }
        tap(Shell.id.startPrivateTab)
        eventually("the new private tab's search") { true.takeIf { window.showsPrivate && window.isInField && isOpen } }
        assertEquals("asked once more", asked + 2, asked())
        assertEquals(before.size + 1, privateTabs().size)
        onMain { assertFalse(services.privateLock.isLocked) }
    }

    /** Out of private by one button and back by the other, before the main thread has looked whether the last window left. */
    @Test fun whoLeavesPrivateAndComesBackAtOnceIsAsked() {
        startPageWhileLocked()
        onMain { TestOwner.answer = { Answer.Confirmed } }
        tap(Shell.id.startPrivateTab)
        eventually("the new private tab's search") { true.takeIf { window.showsPrivate && window.isInField && isOpen } }
        window.leaveField()
        val asked = asked()
        onMain {
            TestOwner.answer = { Answer.Cancelled }
            check(window.findViewById<View>(Shell.id.startRegularTab).run { isShown && performClick() })
            check(!window.showsPrivate && !services.privateLock.isLocked) { "the lock has closed already" }
            check(window.findViewById<View>(Shell.id.startPrivateTab).performClick())
        }
        eventually("it asks") { true.takeIf { TestOwner.asked == asked + 1 && !services.privateLock.isUnlocking } }
        instrumentation.waitForIdleSync()
        onMain { assertTrue("a no changes nothing", services.privateLock.isLocked && !window.showsPrivate) }
    }

    /** The front tab closes and the next private one shows: nobody has left. */
    @Test fun theNextPrivateTabIsNoLeaving() {
        browsePrivately()
        val front = tab("heron")
        window.clearForPage()
        onMain {
            windows.store.close(front)
            check(window.findViewById<View>(Shell.id.browserAddress).performAccessibilityAction(Shell.id.pillNewTab, null))
            assertFalse(services.privateLock.isLocked)
        }
        eventually("the new private tab's search") { true.takeIf { window.showsPrivate && window.isInField } }
        assertEquals("nobody is asked", 0, asked())
        assertEquals("the one behind it, and the new one", 2, privateTabs().size)
        assertTrue(onMain { isOpen && !services.privateLock.isLocked })
    }

    /** Its words or sizes change as the gallery with the private cards fades out, over a tab that is an ordinary one by now. */
    @Test fun aGalleryThatIsMadeAnewOnItsWayOutIsGone() {
        val plover = tab("plover", isPrivate = false)
        browsePrivately()
        onMain { window.gallery.open() }
        eventually("its cards") { true.takeIf { window.gallery.showsPrivateTabs } }
        onMain {
            window.gallery.leave()
            windows.store.select(plover)
            check(!window.showsPrivate && window.gallery.showsPrivateTabs && !services.privateLock.isLocked) { "no private cards over an ordinary tab" }
            window.gallery.remake()
            assertFalse(window.gallery.isThere)
        }
        eventually("who leaves private closes the lock") { true.takeIf { services.privateLock.isLocked } }
    }

    /** Whoever chose another tab meanwhile, or left Plain, does not find a private one in its place, and nothing is unlocked. */
    @Test fun aWishForPrivateIsForgottenElsewhere() {
        startPageWhileLocked()
        val before = privateTabs()
        val home = onMain { windows.store.selectedTabID(window.id)!! }
        val other = tab("plover", isPrivate = false)
        for ((name, leaves) in listOf<Pair<String, () -> Unit>>("another tab" to { onMain { windows.store.select(other) } }, "another app" to { leaveAndReturn() })) {
            onMain { windows.store.select(home) }
            window.leaveField()
            val answer = CompletableDeferred<Answer>()
            onMain { TestOwner.answer = { answer.await() } }
            val asked = asked()
            tap(Shell.id.startPrivateTab)
            // A second wish while the first is asked.
            tap(Shell.id.startPrivateTab)
            assertEquals("$name: asked once", asked + 1, asked())
            leaves()
            onMain { answer.complete(Answer.Confirmed) }
            eventually("$name: answered") { true.takeIf { !services.privateLock.isUnlocking } }
            instrumentation.waitForIdleSync()
            assertEquals(name, before, privateTabs())
            onMain { assertTrue("$name: still locked, and ordinary", services.privateLock.isLocked && !window.showsPrivate) }
        }
    }

    @Test fun theCardsAreLockedToo() {
        val _ = tab("plover", isPrivate = false)
        browsePrivately()
        onMain { window.gallery.open() }
        assertTrue(onMain { window.gallery.showsPrivateTabs })
        locked()
        tap(Design.id.privateLockLeave)
        eventually("an ordinary window") { true.takeIf { !window.showsPrivate && isOpen } }
    }

    /** Both buttons and the words stand in the window, whatever its size, and nothing covers another. */
    @Test fun itsPartsHaveRoom() {
        browsePrivately()
        locked()
        val places = onMain {
            listOf(Design.id.privateLockTitle, Design.id.privateLockCount, Design.id.privateLockUnlock, Design.id.privateLockLeave).map { id -> Rect().also { check(window.findViewById<View>(id).getGlobalVisibleRect(it)) } }
        }
        for ((over, under) in places.zipWithNext()) assertTrue("$places", over.bottom <= under.top)
        val density = window.resources.displayMetrics.density
        for (button in places.takeLast(2)) assertTrue("$places", button.height() >= 48 * density - 1)
    }

    /** What it was open over is hidden still: it is not given back over an ordinary page. */
    @Test fun aDialogDoesNotComeAlongOutOfPrivate() {
        browsePrivately()
        val dialog = onMain { AlertDialog.Builder(window).setMessage("bittern").show() }
        eventually("the dialog has the keys") { true.takeIf { dialog.window!!.decorView.hasWindowFocus() } }
        goHome()
        window.getSystemService(android.app.ActivityManager::class.java).appTasks.first { it.taskInfo?.taskId == window.taskId }.moveToFront()
        eventually("the window itself has the keys") { true.takeIf { window.hasWindowFocus() && isLocked } }
        tap(Design.id.privateLockLeave)
        eventually("an ordinary window") { true.takeIf { !window.showsPrivate && isOpen } }
        assertEquals(0f, onMain { dialog.window!!.decorView.alpha })
        onMain { dialog.dismiss() }
    }

    /** From the unlock on the finger is the page's, also where the buttons still fade. */
    @Test fun aFadingButtonTakesNoFinger() {
        browsePrivately()
        locked()
        fun takes() = onMain {
            val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, cover.width / 2f, cover.height - 1f, 0)
            cover.dispatchTouchEvent(down).also { down.recycle() }
        }
        assertTrue("the locked screen has them all", takes())
        onMain { TestOwner.answer = { Answer.Confirmed } }
        tap(Design.id.privateLockUnlock)
        eventually("the lock is open") { true.takeIf { !services.privateLock.isLocked } }
        assertFalse(takes())
    }

    /** In any size of window and text nothing is cut, and nothing lies over another: what has no room is not there. */
    @Test fun aLowWindowKeepsWhatItHasRoomFor() {
        val wrong = onMain {
            listOf(1f, 1.3f, 2f).flatMap { fontScale ->
                val place = window.createConfigurationContext(Configuration(window.resources.configuration).also { it.fontScale = fontScale }).withPrivateLook(true)
                val density = place.resources.displayMetrics.density
                val view = PrivateCoverView(place, PrivateCoverView.Words("covered", "Private Browsing is Locked", "Unlock", "Leave Private"))
                view.lock("12 tabs hidden", moves = false)
                (220..900 step 20).flatMap { high ->
                    listOf(220, 400, 800).mapNotNull { wide ->
                        val (w, h) = (wide * density).toInt() to (high * density).toInt()
                        view.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
                        view.layout(0, 0, w, h)
                        val parts = listOf(Design.id.privateLockTitle, Design.id.privateLockCount, Design.id.privateLockUnlock, Design.id.privateLockLeave).map { view.findViewById<TextView>(it) }.filter { it.height > 0 }
                        val isCut = parts.any { it.layout.height + it.compoundPaddingTop + it.compoundPaddingBottom > it.height }
                        val isOver = parts.zipWithNext().any { (over, under) -> over.bottom > under.top }
                        "$fontScale $wide x $high: ${parts.map { "${it.top}-${it.bottom}" }}".takeIf { isCut || isOver || parts.takeLast(2).map { it.id } != listOf(Design.id.privateLockUnlock, Design.id.privateLockLeave) || parts.last().bottom > h || parts.first().top < 0 || parts[parts.size - 2].top < BARS * density }
                    }
                }
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun itCountsWhileItStands() {
        browsePrivately()
        locked()
        assertEquals(hidden(1), words(Design.id.privateLockCount))
        val more = tab("heron")
        checkNotNull(waitFor { true.takeIf { words(Design.id.privateLockCount) == hidden(2) } }) { "not two" }
        onMain { windows.store.close(more) }
        checkNotNull(waitFor { true.takeIf { words(Design.id.privateLockCount) == hidden(1) } }) { "not one again" }
    }

    private fun hidden(tabs: Int) = PrivateLockRules.hiddenTabs(tabs).read(window::localizedString)

    /** Nobody needs a finger for it, and a screen reader finds nothing else in the window. */
    @Test fun keysAndAScreenReaderReachBothButtons() {
        browsePrivately()
        locked()
        eventually("it asks by itself") { true.takeIf { TestOwner.asked == 1 && window.findViewById<View>(Design.id.privateLockUnlock).isEnabled } }
        val named = eventually("its tree") {
            automation.clearCache()
            automation.rootInActiveWindow?.all()?.filter { it.isImportantForAccessibility }?.mapNotNull { it.viewIdResourceName?.substringAfter('/') }?.toList()?.takeIf { "privateLockLeave" in it }
        }
        assertTrue("$named", "privateLockUnlock" in named && named.none { it.startsWith("browser") })
        fun tabTo(id: Int) = checkNotNull(waitFor {
            shell("input keyevent KEYCODE_TAB")
            true.takeIf { onMain { window.currentFocus?.id == id } }
        }) { "the focus does not come" }
        val _ = tabTo(Design.id.privateLockUnlock)
        shell("input keyevent KEYCODE_ENTER")
        eventually("asked by a key") { true.takeIf { TestOwner.asked == 2 && window.findViewById<View>(Design.id.privateLockUnlock).isEnabled } }
        val _ = tabTo(Design.id.privateLockLeave)
        shell("input keyevent KEYCODE_ENTER")
        eventually("an ordinary window") { true.takeIf { !window.showsPrivate && isOpen } }
    }

    /** Every frame of a turn has the locked screen over the whole window. */
    @Test fun aTurnShowsNothing() {
        assumeTrue("it turns the phone", PhoneSettings.isEmulator)
        browsePrivately()
        locked()
        val bare = mutableListOf<String>()
        var count = 0
        val decor = window.window.decorView
        val watch = ViewTreeObserver.OnPreDrawListener {
            count += 1
            if (!isLocked || cover.alpha != 1f || cover.width != decor.width || cover.height != decor.height) bare += "${cover.width} x ${cover.height} in ${decor.width} x ${decor.height}"
            true
        }
        onMain { decor.viewTreeObserver.addOnPreDrawListener(watch) }
        try {
            for (isWide in listOf(true, false)) {
                PhoneSettings.setRotation(isTurned = isWide)
                eventually("the phone is turned") { true.takeIf { (decor.width > decor.height) == isWide } }
            }
        } finally { PhoneSettings.putBack { setRotation(isTurned = false) } }
        onMain { decor.viewTreeObserver.removeOnPreDrawListener(watch) }
        assertTrue("it was drawn", count > 0)
        assertEquals(emptyList<String>(), bare)
    }

    @Test fun oneUnlockOpensEveryWindow() {
        browsePrivately()
        val other = launch(hasFieldSheet = false)
        try {
            onMain { windows.store.open(window = other.id, url = "https://heron.example/", isPrivate = true) }
            eventually("it is private too") { true.takeIf { other.showsPrivate } }
            goHome(other)
            val before = asked()
            comeToFront(other)
            eventually("locked") { true.takeIf { other.findViewById<PrivateCoverView>(Design.id.privateCover).run { isShown && isLocked } } }
            eventually("it has asked, and the button is awake") { true.takeIf { TestOwner.asked == before + 1 && other.findViewById<View>(Design.id.privateLockUnlock).isEnabled } }
            onMain { TestOwner.answer = { Answer.Confirmed } }
            onMain { check(other.findViewById<View>(Design.id.privateLockUnlock).performClick()) }
            eventually("open") { true.takeIf { other.findViewById<View>(Design.id.privateCover).visibility == View.INVISIBLE } }
            assertFalse("the one behind has the plain cover, as each that is not seen", onMain { isLocked })
            comeToFront(window)
            eventually("open too") { true.takeIf { isOpen } }
            assertEquals("asked once for both, and a tap", before + 2, asked())
        } finally {
            onMain { windows.store.closeAllTabs(other.id, isPrivate = true) }
            other.end()
        }
    }

    /** Two halves of one screen: only the private one is locked, and the question stands over the half that asks. */
    @Test fun inASplitTheOrdinaryHalfStaysUsable() {
        assumeTrue("it splits the screen", PhoneSettings.isEmulator)
        val regular = tab("plover", isPrivate = false)
        browsePrivately()
        val private = onMain { windows.store.selectedTabID(window.id)!! }
        val other = beside()
        try {
            eventually("both are seen", { "${window.isSeen} ${other.isSeen}" }) { true.takeIf { window.isSeen && other.isSeen && window.isInMultiWindowMode && other.isInMultiWindowMode } }
            assertFalse("a split is no leaving", onMain { services.privateLock.isLocked })
            eventually("the cover of the way there has gone") { true.takeIf { isOpen } }
            onMain { windows.store.select(regular) }
            eventually("the last private page has gone") { true.takeIf { services.privateLock.isLocked && !window.showsPrivate } }
            onMain { windows.store.select(private) }
            eventually("its half is locked") { true.takeIf { window.showsPrivate && isLocked } }
            onMain { other.field.setText("heron") }
            assertEquals("the other half is used on", "heron", onMain { other.typed })
            assertNull("and has nothing over it", onMain { other.findViewById<View>(Design.id.privateCover) })
            var over: Any? = null
            onMain {
                windows.used(other.id)
                TestOwner.answer = { Answer.Confirmed.also { over = services.unlocksIn } }
            }
            eventually("the button is awake") { true.takeIf { window.findViewById<View>(Design.id.privateLockUnlock).isEnabled } }
            tap(Design.id.privateLockUnlock)
            eventually("open") { true.takeIf { isOpen } }
            assertEquals("asked over its own half", window.id, over)
            goHome()
            eventually("left with both halves") { true.takeIf { !other.isSeen && isLocked } }
        } finally { other.end() }
    }

    /** Another window in the other half of the screen. */
    private fun beside(): BrowserActivity {
        val monitor = instrumentation.addMonitor(BrowserActivity::class.java.name, null, false)
        val intent = Intent().setClassName(window, "com.plainbrowser.app.TestEntry").putExtra("plain.args", LaunchArguments.write(listOf(TestIsolation.IN_MEMORY)))
            .addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        onMain { window.startActivity(intent) }
        val other = checkNotNull(instrumentation.waitForMonitorWithTimeout(monitor, 10_000)) { "no window beside" } as BrowserActivity
        eventually("its first frame") { true.takeIf { other.firstFrame.isDrawn } }
        return other
    }

    private fun picture(name: String) {
        if (!PhoneSettings.isEmulator) return
        // The words have come, and Android's own picture of the start has gone from over the window.
        eventually("the words") { true.takeIf { window.findViewById<View>(Design.id.privateLockTitle).alpha == 1f } }
        checkNotNull(waitFor { true.takeIf { automation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false).run { Color.luminance(getPixel(width / 2, height / 5)) < 0.05f && Color.luminance(getPixel(2, height / 2)) < 0.05f } } }) { "the window is not dark" }
        val folder = File(checkNotNull(window.getExternalFilesDir(null)), "gallery").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { check(automation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    private companion object {
        /** What a status bar and the navigation buttons may take of a low window. */
        const val BARS = 48
    }
}
