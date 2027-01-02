package com.plainbrowser.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.shared.LinkOrigin
import com.plainbrowser.core.shared.PlainCommand
import com.plainbrowser.core.storage.LaunchMemory
import com.plainbrowser.core.storage.LaunchRecord
import com.plainbrowser.platform.android.launchFolder
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.ui.designsystem.PaperLayer
import com.plainbrowser.ui.designsystem.SplashCover
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The splash in a real window, from its first frame to each of its ends. Only the first window of a process has one, so each test is a process of its own, and the
 * first leaves the pictures that the others need: `scripts/first-window-phone.sh` runs them in this order.
 */
@RunWith(AndroidJUnit4::class)
class SplashOnThePhoneTest {
    private val services get() = (instrumentation.targetContext.applicationContext as PlainApplication).services
    private val ends = mutableListOf<String>()
    /** When the keyboard was first seen, and the splash gone, since the first frame. */
    private var keyboard: Long? = null
    private var gone: Long? = null
    private var first = 0L
    private var wasThere = false
    /** The first frame's status bar has dark signs, and the splash's field wants them. */
    private var signs: Pair<Boolean, Boolean?>? = null
    private var layers = 0
    /** Right after the window is made, and as its first frame is drawn. */
    private var made: (BrowserActivity) -> Unit = {}
    private var drawn: (BrowserActivity) -> Unit = {}
    private var making: (Activity) -> Unit = {}

    private fun all(view: View): Sequence<View> = sequenceOf(view) + if (view is ViewGroup) (0 until view.childCount).asSequence().flatMap { all(view.getChildAt(it)) } else emptySequence()

    private var before: ((String) -> Unit)? = null
    private val hears: (String) -> Unit = { event ->
        if (event.startsWith("splash ")) {
            ends += event.removePrefix("splash ")
            gone = SystemClock.uptimeMillis() - first
        }
        before?.invoke(event)
    }

    private fun begin(vararg arguments: String = arrayOf(TestIsolation.IN_MEMORY)): BrowserActivity {
        val app = instrumentation.targetContext.applicationContext as Application
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPreCreated(activity: Activity, state: Bundle?) = making(activity)

            override fun onActivityPostCreated(activity: Activity, state: Bundle?) {
                val window = activity as? BrowserActivity ?: return
                val decor = window.window.decorView
                // A window sets the build's own listener as it is made.
                if (TestIsolation.noted !== hears) before = TestIsolation.noted
                TestIsolation.noted = hears
                decor.viewTreeObserver.addOnDrawListener(ViewTreeObserver.OnDrawListener {
                    if (first == 0L) {
                        first = SystemClock.uptimeMillis()
                        wasThere = all(decor).any { it is SplashCover && it.isOn }
                        signs = (checkNotNull(decor.windowInsetsController).systemBarsAppearance and WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS != 0) to window.splash?.signsAreLight
                        decor.post { drawn(window) }
                    }
                    layers = maxOf(layers, all(decor).count { it is PaperLayer })
                })
                decor.setOnApplyWindowInsetsListener { view, insets ->
                    if (keyboard == null && insets.isVisible(android.view.WindowInsets.Type.ime())) keyboard = SystemClock.uptimeMillis() - first
                    view.onApplyWindowInsets(insets)
                }
                made(window)
            }
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        return start("TestEntry", 0, listOf("-PlainSplash", *arguments))
    }

    private fun ended(window: BrowserActivity): String {
        val how = eventually("the splash's end") { ends.firstOrNull() }
        eventually("the app alone") { true.takeIf { window.splash == null && all(window.window.decorView).none { it is SplashCover } && window.screen.scaleX == 1f } }
        assertEquals("one end", listOf(how), onMain { ends.toList() })
        assertEquals("the app is drawn", 1f, onMain { window.screen.transitionAlpha })
        val wish = window.packageManager.getActivityInfo(window.componentName, 0).softInputMode
        if (onMain { window.hasWindowFocus() }) eventually("the window's own wish for the keyboard") { true.takeIf { window.window.attributes.softInputMode and STATE == wish and STATE } }
        note("$how after $gone ms, the keyboard after $keyboard ms")
        return how
    }

    private fun tap(window: BrowserActivity, act: (BrowserActivity) -> Boolean): Boolean = onMain { act(window) }

    private fun BrowserActivity.finger(action: Int): Boolean {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, action, window.decorView.width / 2f, window.decorView.height / 2f, 0)
        return dispatchTouchEvent(event).also { event.recycle() }
    }

    /** A busy Mac's emulator may read the pictures later than the first frame, which waits for nobody. Then it says nothing, and the script tries again. On a phone it is a fault, and so is every other reason. */
    private fun wasShown(window: BrowserActivity) {
        val none = onMain { services.splashes.none }
        if (!wasThere && none == NoSplash.PicturesLate && PhoneSettings.isEmulator && waitFor { true.takeIf { services.splashes.hasAllPictures } } != null) {
            onMain { window.moveTaskToBack(true) }
            assumeTrue("read too late for the first frame", false)
        }
        assertTrue("it is on the first frame: $none", wasThere)
        assertEquals("a reason for none", null, none)
        assertEquals("the status bar is its picture's", false, signs!!.second?.let { it == signs!!.first })
    }

    private fun key(window: BrowserActivity, code: Int) = listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).map { action -> onMain { window.dispatchKeyEvent(KeyEvent(action, code)) } }

    /** Without its pictures there is none, and nobody waits for them. They are there at the next start. */
    @Test fun aFirstStartDrawsThem() {
        val window = begin()
        assertEquals("missed None", ended(window))
        assertFalse("nothing of it is seen", wasThere)
        // A slow disk has not yet said that they are not there.
        val none = onMain { services.splashes.none }
        assertTrue("$none", none == NoSplash.PicturesMissing || none == NoSplash.PicturesLate)
        eventually("the keyboard") { keyboard }
        val folder = instrumentation.targetContext.cacheDir.resolve("splash-of-a-test")
        // Not on the main thread: it may not read the disk.
        assertNotNull("the pictures on the disk", waitFor { true.takeIf { folder.list().orEmpty().count { !it.endsWith(".new") } == 4 } })
        window.end()
    }

    @Test fun thenItPlaysAndTheKeyboardComesAsItOpens() {
        val window = begin()
        wasShown(window)
        onMain { assertTrue("the field has the focus under it", window.isInField) }
        val how = ended(window)
        assertEquals("it was given its layer", 1, layers)
        // An emulator may have the layer too late for the first movement: the plain views then play all of it, and the times are the same. Nothing else is allowed there.
        if (how != "iris Late" || !PhoneSettings.isEmulator) assertEquals("metal Plays", how)
        eventually("the keyboard") { keyboard }
        // 1.46 s to the dive, and 0.45 into it.
        assertTrue("the keyboard after $keyboard ms", keyboard!! >= 1_900)
        window.end()
    }

    @Test fun thenATouchEndsItAndDoesNothingElse() {
        val window = begin()
        wasShown(window)
        var touches = 0
        onMain {
            val under = View(window).apply { setOnTouchListener { _, event -> true.also { if (event.actionMasked == MotionEvent.ACTION_DOWN) touches++ } } }
            window.addContentView(under, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        eventually("the press") { true.takeIf { SystemClock.uptimeMillis() - first > 300 } }
        assertTrue("it takes the finger", onMain { window.finger(MotionEvent.ACTION_DOWN) })
        onMain { assertFalse(window.splash?.isOn == true) }
        val _ = onMain { window.finger(MotionEvent.ACTION_UP) }
        assertEquals("the app has nothing of it", 0, touches)
        val _ = onMain { window.finger(MotionEvent.ACTION_DOWN) }
        val _ = onMain { window.finger(MotionEvent.ACTION_UP) }
        assertEquals("the next one is the app's, while it fades", 1, touches)
        assertTrue(ended(window).startsWith("skipped "))
        onMain { assertTrue("the search stays open", window.isInField) }
        eventually("the keyboard") { keyboard }
        window.end()
    }

    @Test fun thenALetterEndsItAndIsTyped() {
        val window = begin()
        wasShown(window)
        val _ = key(window, KeyEvent.KEYCODE_P)
        assertTrue(ended(window).startsWith("skipped "))
        assertEquals("p", onMain { window.typed })
        window.end()
    }

    /** Escape would close the search. */
    @Test fun thenAnotherKeyEndsItAndDoesNothingElse() {
        val window = begin()
        wasShown(window)
        assertEquals(listOf(true, true), key(window, KeyEvent.KEYCODE_ESCAPE))
        assertTrue(ended(window).startsWith("skipped "))
        onMain { assertTrue("the search stays open", window.isInField) }
        window.end()
    }

    @Test fun thenBackEndsItAndNothingElse() {
        val window = begin()
        wasShown(window)
        onMain { window.onBackPressedDispatcher.onBackPressed() }
        assertTrue(ended(window).startsWith("skipped "))
        onMain { assertTrue("the search stays open", window.isInField) }
        window.end()
    }

    @Test fun thenASecondWindowHasNone() {
        val window = begin()
        wasShown(window)
        val second = start("TestEntry", Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK, listOf("-PlainSplash", TestIsolation.IN_MEMORY))
        assertNull(onMain { second.splash })
        val how = eventually("the first one's end, out of sight") { ends.firstOrNull() }
        // Android may take the surface away before it says that the window is out of sight.
        assertTrue(how, how.startsWith("left ") || how == "skipped Plays")
        second.end()
        window.end()
    }

    private fun open(address: String) = Delivery(PlainCommand.Open(address, LinkOrigin.entries.first()))

    /** It comes as a new intent before the window has drawn anything. */
    @Test fun thenALinkBeforeTheFirstFrameLeavesNone() {
        made = { window ->
            val link = Intent(window, BrowserActivity::class.java).also { CommandCopy.write(open(HERON), it) }
            instrumentation.callActivityOnNewIntent(window, link)
        }
        val window = begin()
        assertEquals("skipped None", ended(window))
        assertFalse(wasThere)
        assertEquals(NoSplash.Ended, onMain { services.splashes.none })
        eventually("its page") { true.takeIf { !window.isInField && windows.store.selectedTabID(window.id)?.let { windows.store.tabs[it]?.url } == HERON } }
        assertNull("the keyboard", keyboard)
        window.end()
    }

    /** One that waited in the queue, so the window gets no intent. */
    @Test fun thenACommandEndsItAndBringsNoKeyboard() {
        val window = begin()
        wasShown(window)
        onMain { windows.arrived(window, window.id, open(HERON)) }
        assertTrue(ended(window).startsWith("skipped "))
        eventually("its page") { true.takeIf { !window.isInField && windows.store.selectedTabID(window.id)?.let { windows.store.tabs[it]?.url } == HERON } }
        assertNull("the keyboard", keyboard)
        window.end()
    }

    @Test fun thenOneThatGoesBeforeItsFirstFrameLeavesNone() {
        var isGone = false
        made = { window ->
            if (!isGone) {
                isGone = true
                window.splash!!.leave()
                assertFalse(window.splash?.isOn == true)
            }
        }
        val window = begin()
        assertEquals("left None", ended(window))
        assertFalse(wasThere)
        assertEquals(NoSplash.Ended, onMain { services.splashes.none })
        window.end()
    }

    /** What is read out lies under its picture. */
    @Test fun thenWithAScreenReaderThereIsNone() {
        assumeTrue("it turns on a way of touching for the whole phone", PhoneSettings.isEmulator)
        val info = automation.serviceInfo
        val flags = info.flags
        try {
            automation.serviceInfo = info.apply { this.flags = flags or AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE }
            val accessibility = instrumentation.targetContext.getSystemService(AccessibilityManager::class.java)
            eventually("somebody reads") { true.takeIf { accessibility.isTouchExplorationEnabled } }
            val window = begin()
            assertEquals("missed None", ended(window))
            assertFalse(wasThere)
            assertEquals(NoSplash.ReadOut, onMain { services.splashes.none })
            window.end()
        } finally { automation.serviceInfo = info.apply { this.flags = flags } }
    }

    /** Who wants a page does not wait for the sums of the next start's picture. */
    @Test fun thenAStartByALinkMeasuresNothingBeforeItsFirstFrame() {
        var measured: Boolean? = null
        making = { activity ->
            // The test's arguments count first; from then on it is the window of a link.
            TestLaunch.begin(activity, restored = false)
            activity.intent = Intent(activity, BrowserActivity::class.java).also { CommandCopy.write(open(HERON), it) }
        }
        made = { window -> window.window.decorView.viewTreeObserver.addOnDrawListener { if (measured == null) measured = services.splashes.hasMeasured } }
        val window = begin()
        assertNull(onMain { window.splash })
        assertEquals(NoSplash.NotForIt, onMain { services.splashes.none })
        assertEquals("measured before its first frame", false, measured)
        eventually("the sums for the next start") { true.takeIf { services.splashes.hasMeasured } }
        window.end()
    }

    @Test fun thenWithoutAnimationsItFades() {
        val scale = shell("settings get global animator_duration_scale").trim()
        PhoneSettings.set("global", "animator_duration_scale", "0")
        try {
            val window = begin()
            wasShown(window)
            assertEquals("crossfade None", ended(window))
            assertEquals("no layer", 0, layers)
            assertTrue("after $gone ms", gone!! in FixedChoices.splashHandoff.inWholeMilliseconds..1_500)
            window.end()
        } finally {
            // Android keeps the last scale when the row goes: first the usual one, then the row.
            PhoneSettings.putBack {
                set("global", "animator_duration_scale", "1.0")
                eventually("animations are on again") { true.takeIf { ValueAnimator.areAnimatorsEnabled() } }
                set("global", "animator_duration_scale", scale)
            }
        }
    }

    /** For the next one: a page that was there when Plain was left. */
    @Test fun thenAPageIsLeft() {
        val window = begin(TestIsolation.TEST_STORE, TestIsolation.RESET)
        val _ = ended(window)
        onMain { val _ = windows.store.open(HERON, window = window.id) }
        onMain { window.moveTaskToBack(true) }
        assertNotNull("its page is kept", waitFor { LaunchMemory(launchFolder(instrumentation.targetContext)).read(null) as? LaunchRecord.LastTab })
    }

    /** Over a page Back would leave Plain. */
    @Test fun thenOverThePageBackEndsItAndPlainStays() {
        drawn = { window -> if (wasThere) window.onBackPressedDispatcher.onBackPressed() }
        val window = begin(TestIsolation.TEST_STORE)
        wasShown(window)
        assertTrue(ended(window).startsWith("skipped "))
        onMain {
            assertFalse("the page is there, not the search", window.isInField)
            assertTrue("Plain stays", window.hasWindowFocus() && !window.isFinishing)
        }
        assertNull("the keyboard", keyboard)
        window.end()
    }

    private companion object {
        const val HERON = "https://heron.example/"
        const val STATE = WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE
    }
}
