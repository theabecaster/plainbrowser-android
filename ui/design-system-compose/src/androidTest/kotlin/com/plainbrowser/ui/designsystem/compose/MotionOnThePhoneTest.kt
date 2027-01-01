package com.plainbrowser.ui.designsystem.compose

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.app.UiAutomation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.ui.designsystem.Curve
import com.plainbrowser.ui.designsystem.DisplayClock
import com.plainbrowser.ui.designsystem.FrameClock
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.designsystem.SpringDriver
import com.plainbrowser.ui.designsystem.ViewStage
import com.plainbrowser.ui.designsystem.crossfade
import com.plainbrowser.ui.designsystem.followReduceMotion
import com.plainbrowser.ui.designsystem.moveOrCrossfade
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.minutes

/** Motion with a real display, real views and the phone's own setting. */
@RunWith(AndroidJUnit4::class)
class MotionOnThePhoneTest {
    @get:Rule val motion = PhoneInMotion()

    private fun inFrame(test: (FrameLayout, View) -> Unit) = inWindow { activity ->
        val (frame, view) = onMain {
            val frame = FrameLayout(activity)
            val view = View(activity).apply { setBackgroundColor(Color.RED) }
            frame.addView(view, FrameLayout.LayoutParams(200, 200))
            activity.setContentView(frame)
            frame to view
        }
        eventually("laid out", true) { view.isShown && view.width > 0 && view.windowVisibility == View.VISIBLE }
        test(frame, view)
    }

    private fun high(view: View) = view.requestedFrameRate == View.REQUESTED_FRAME_RATE_CATEGORY_HIGH

    @Test fun aSpringRunsAndTakesItsVoteBack() = inFrame { _, view ->
        val driver = SpringDriver(Motion.zoom, restDistance = 0.5)
        var frames = 0
        var ended = 0
        onMain {
            driver.animate(300.0, ViewStage(view), completion = { ended++ }) { view.translationX = it.toFloat(); frames++ }
            assertTrue(high(view))
        }
        eventually("over", 1) { ended }
        assertEquals(300f, onMain { view.translationX }, 0f)
        assertTrue("the vote stays", onMain { view.requestedFrameRate.isNaN() })
        assertTrue("only $frames frames", frames > 8)
    }

    @Test fun aViewThatLeavesInTheMiddleEndsIt() = inFrame { frame, view ->
        val driver = SpringDriver(Motion.zoom)
        var ended = 0
        onMain {
            driver.animate(300.0, ViewStage(view), completion = { ended++ }) { view.translationX = it.toFloat() }
            frame.removeView(view)
        }
        eventually("over", 1) { ended }
        assertEquals(300f, onMain { view.translationX }, 0f)
        assertTrue("the vote stays", onMain { view.requestedFrameRate.isNaN() })
    }

    /** Frames of a motion whose clock the test holds, and how many objects this thread made in them. */
    @Suppress("DEPRECATION") private fun objectsIn(clock: HandClock, frames: Int): Int = onMain {
        clock.frame(8_333_333)
        Debug.startAllocCounting()
        val before = Debug.getThreadAllocCount()
        repeat(frames) { clock.frame(1_000_000) }
        val made = Debug.getThreadAllocCount() - before
        Debug.stopAllocCounting()
        made
    }

    @Test fun aFrameMakesNoObject() = inFrame { _, view ->
        val clock = HandClock()
        val driver = SpringDriver(Motion.zoom)
        onMain { driver.animate(300.0, ViewStage(view, view, clock = clock)) { view.translationX = it.toFloat() } }
        objectsIn(clock, 20)
        assertEquals(0, objectsIn(clock, 100))
        assertTrue(onMain { driver.isRunning && view.translationX > 0 }.also { onMain { driver.stop() } })
    }

    @Test fun lessMovementIsADissolveAndNotNothing() = inFrame { frame, view ->
        setMotion("0")
        eventually("less movement", true) { MotionPolicy.reduces }
        val driver = SpringDriver(Motion.zoom)
        onMain {
            frame.moveOrCrossfade { driver.animate(300.0, ViewStage(view)) { view.translationX = it.toFloat() } }
            assertEquals("it is there at once", 300f, view.translationX, 0f)
            assertEquals("and the old place is still seen", Color.RED, frame.seenAt(100, 100))
        }
        eventually("over", true) { frame.seenAt(100, 100) != Color.RED && frame.seenAt(400, 100) == Color.RED }
        setMotion("1.0")
        eventually("motion is on", false) { MotionPolicy.reduces }
        onMain { driver.animate(0.0, ViewStage(view)) { view.translationX = it.toFloat() } }
        assertTrue(onMain { driver.isRunning })
        eventually("over", false) { driver.isRunning }
    }

    /** Red moves over the ground: at each moment both places show their share of red and the rest of the ground, on the screen itself. */
    @Test fun aCrossfadeDissolvesBothLooks() {
        // An opaque ground of the host's own, one further out, and none at all but the window's, behind another view.
        for (case in listOf("own", "outside", "none")) inWindow { activity ->
            val clock = HandClock()
            val (host, view) = onMain {
                val outer = FrameLayout(activity)
                val host = FrameLayout(activity)
                val view = View(activity).apply { setBackgroundColor(Color.RED) }
                if (case == "own") host.setBackgroundColor(Color.WHITE)
                if (case == "outside") outer.setBackgroundColor(Color.WHITE)
                if (case == "none") {
                    activity.window.setBackgroundDrawable(ColorDrawable(0xFEFFFFFF.toInt()))
                    outer.addView(View(activity).apply { setBackgroundColor(Color.WHITE) }, FrameLayout.LayoutParams(1000, 1000))
                }
                host.addView(view, FrameLayout.LayoutParams(200, 200))
                outer.addView(host, FrameLayout.LayoutParams(1000, 1000))
                activity.setContentView(outer)
                host to view
            }
            eventually("laid out", true) { view.isShown && view.width > 0 && view.windowVisibility == View.VISIBLE }
            onMain { host.crossfade(clock = clock) { view.translationX = 400f } }
            var gone = 0L
            for (time in listOf(50L, 100L, 150L)) {
                onMain { clock.frame((time - gone) * 1_000_000) }
                gone = time
                val new = Curve.EaseInOut.at(time / 200.0)
                // Red over white: the other two parts of the colour say how much.
                val from = activity.onScreen(host, 100, 100)
                val to = activity.onScreen(host, 500, 100)
                assertEquals("$case, the old place at $time ms", new * 255, Color.green(from).toDouble(), 6.0)
                assertEquals("$case, the new place at $time ms", (1 - new) * 255, Color.green(to).toDouble(), 6.0)
                assertEquals("$case, the ground at $time ms", Color.WHITE, activity.onScreen(host, 800, 800))
            }
            onMain { clock.frame(60_000_000) }
            assertEquals(Color.WHITE, activity.onScreen(host, 100, 100))
            assertEquals(Color.RED, activity.onScreen(host, 500, 100))
            assertEquals(View.LAYER_TYPE_NONE, onMain { host.layerType })
        }
    }

    /** The old look changes its own alpha; what it lies over is not drawn again. */
    @Test fun aCrossfadeDoesNotDrawItsHostAgain() = inWindow { activity ->
        val clock = HandClock()
        var drawn = 0
        val host = onMain {
            object : FrameLayout(activity) {
                override fun dispatchDraw(canvas: Canvas) { drawn++; super.dispatchDraw(canvas) }
            }.apply { setBackgroundColor(Color.WHITE) }.also(activity::setContentView)
        }
        eventually("laid out", true) { host.isShown && host.width > 0 && host.windowVisibility == View.VISIBLE }
        onMain { host.crossfade(clock = clock) { } }
        activity.onScreen(host, 10, 10)
        val before = onMain { drawn }
        repeat(5) {
            onMain { clock.frame(20_000_000) }
            activity.onScreen(host, 10, 10)
        }
        assertEquals(before, onMain { drawn })
        onMain { clock.frame(200_000_000) }
    }

    @Test fun theShieldLeavesNoOldPicture() = inFrame { frame, view ->
        var ended = 0
        onMain {
            frame.crossfade(completion = { ended++ }) { view.setBackgroundColor(Color.BLUE) }
            assertEquals("it is there to be ended", Color.RED, frame.seenAt(100, 100))
            MotionPolicy.holdCrossfades(Motion.privateShieldLeaving)
            assertEquals(1, ended)
            assertEquals(Color.BLUE, frame.seenAt(100, 100))
            frame.crossfade(completion = { ended++ }) { view.setBackgroundColor(Color.GREEN) }
            assertEquals(2, ended)
            assertEquals(Color.GREEN, frame.seenAt(100, 100))
        }
        eventually("it ends by itself", false) { MotionPolicy.crossfadesAtOnce }
    }

    @Test fun aLoopHearsOfTheChangeWhileTheWindowStays() = inFrame { frame, view ->
        val heard = mutableListOf<Boolean>()
        onMain { view.followReduceMotion { heard += it } }
        Runtime.getRuntime().gc()
        setMotion("0")
        eventually("told", listOf(false, true)) { heard.toList() }
        onMain { frame.removeView(view) }
        setMotion("1.0")
        eventually("motion is on", false) { MotionPolicy.reduces }
        assertEquals(listOf(false, true), onMain { heard.toList() })
        onMain { frame.addView(view) }
        eventually("told as it comes back", listOf(false, true, false)) { heard.toList() }
    }

    /** Someone goes to the phone's settings and comes back. */
    @Test fun aChangeInTheBackgroundHoldsFromTheFirstFrameOfTheSameWindow() = inWindow { activity ->
        val heard = mutableListOf<Boolean>()
        val decor = activity.window.decorView
        onMain { decor.followReduceMotion { heard += it } }
        eventually("shown", View.VISIBLE) { decor.windowVisibility }
        for (scale in listOf("0", "1.0")) {
            val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            check(automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
            eventually("in the background", View.GONE) { decor.windowVisibility }
            setMotion(scale)
            FirstFrame().use { first ->
                instrumentation.targetContext.startActivity(
                    Intent(activity, ComponentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
                eventually("a frame of the same window", activity as Activity?) { first.of }
                assertEquals("its first frame, with $scale", scale == "0", onMain { first.reduces })
            }
        }
        assertEquals(listOf(false, true, false), onMain { heard.toList() })
    }

    /** Android tells an app of a change only while that has a window, and here none is left. */
    @Test fun aChangeWithoutAWindowHoldsFromTheFirstFrameOfTheNext() {
        for (scale in listOf("0", "1.0")) {
            lateinit var last: ComponentActivity
            inWindow { last = it }
            eventually("no window is left", false) { last.window.decorView.isAttachedToWindow }
            setMotion(scale)
            FirstFrame().use { first ->
                inWindow { activity ->
                    eventually("a frame of the next window", activity as Activity?) { first.of }
                    assertEquals("its first frame, with $scale", scale == "0", onMain { first.reduces })
                }
            }
        }
    }

    /** What the rule says as a window that starts is about to draw for the first time. */
    private class FirstFrame : Application.ActivityLifecycleCallbacks, AutoCloseable {
        private val app = instrumentation.targetContext.applicationContext as Application
        var of: Activity? = null
        var reduces: Boolean? = null

        init { app.registerActivityLifecycleCallbacks(this) }

        override fun close() = app.unregisterActivityLifecycleCallbacks(this)

        override fun onActivityStarted(activity: Activity) {
            val decor = activity.window.decorView
            decor.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    decor.viewTreeObserver.removeOnPreDrawListener(this)
                    if (of == null) { of = activity; reduces = MotionPolicy.reduces }
                    return true
                }
            })
        }

        override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    @Test fun aCrossfadeThatStartsInAnotherLeavesNothingBehind() = inFrame { frame, view ->
        var ended = 0
        onMain {
            frame.crossfade(completion = { ended++ }) { view.setBackgroundColor(Color.BLUE) }
            frame.crossfade(completion = { ended++ }) { view.setBackgroundColor(Color.GREEN) }
        }
        eventually("over", 2) { ended }
        eventually("only the new", Color.GREEN) { frame.seenAt(100, 100) }
    }

    /** A page's picture lies with the graphics chip. A fade that starts while another one shows it goes on from what is on the screen. */
    @Test fun aCrossfadeThatStartsInAnotherKeepsAPictureOfTheGraphicsChip() = inWindow { activity ->
        val (first, second) = HandClock() to HandClock()
        val (host, view) = onMain {
            val red = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).run { eraseColor(Color.RED); copy(Bitmap.Config.HARDWARE, false) }
            val host = FrameLayout(activity).apply { setBackgroundColor(Color.WHITE) }
            val view = ImageView(activity).apply { setImageBitmap(red) }
            host.addView(view, FrameLayout.LayoutParams(200, 200))
            activity.setContentView(host)
            host to view
        }
        eventually("laid out", true) { view.isShown && view.width > 0 && view.windowVisibility == View.VISIBLE }
        onMain {
            host.crossfade(clock = first) { view.translationX = 300f }
            first.frame(100_000_000)
        }
        val before = listOf(100, 400).map { activity.onScreen(host, it, 100) }
        assertEquals("half of each", 127.5, Color.green(before[0]).toDouble(), 6.0)
        onMain { host.crossfade(clock = second) { view.translationX = 600f } }
        for ((was, now) in before.zip(listOf(100, 400).map { activity.onScreen(host, it, 100) }))
            for (part in listOf<(Int) -> Int>(Color::red, Color::green, Color::blue)) assertEquals("it goes on from what was there", part(was).toDouble(), part(now).toDouble(), 6.0)
        onMain { second.frame(300_000_000) }
        assertEquals(listOf(Color.WHITE, Color.WHITE, Color.RED), listOf(100, 400, 700).map { activity.onScreen(host, it, 100) })
    }

    /** The old looks of the fades under way are known to the whole process: one that stayed would hold its closed window. */
    @Test fun aWindowThatClosesInTheMiddleOfAFadeLeavesNoOldLook() = inWindow { activity ->
        val looks = Class.forName("com.plainbrowser.ui.designsystem.OldView").getDeclaredField("covering").apply { isAccessible = true }.get(null) as Set<*>
        var ended = 0
        val (window, host) = onMain {
            val host = FrameLayout(activity).apply { setBackgroundColor(Color.WHITE) }
            Dialog(activity).apply { setContentView(host, FrameLayout.LayoutParams(200, 200)); show() } to host
        }
        eventually("laid out", true) { host.isShown && host.width > 0 && host.windowVisibility == View.VISIBLE }
        onMain { host.crossfade(duration = 10.minutes, completion = { ended++ }) { host.setBackgroundColor(Color.BLUE) } }
        assertEquals("under way", 1 to 0, onMain { looks.size to ended })
        onMain { window.dismiss() }
        eventually("over", 1) { ended }
        assertEquals(emptySet<Any>(), onMain { looks.toSet() })
    }

    private class Part(val stage: ComposeStage, val host: ComposeView, val driver: SpringDriver)

    private fun inCompose(clock: FrameClock, isThere: () -> Boolean = { true }, tapped: () -> Unit = {}, test: (ComponentActivity, Part) -> Unit) = inWindow { activity ->
        var stage: ComposeStage? = null
        val host = onMain {
            ComposeView(activity).apply {
                setBackgroundColor(Color.WHITE)
                setContent {
                    if (isThere()) {
                        val own = rememberMotionStage(clock).also { stage = it }
                        Box(Modifier.movesOn(own).size(with(LocalDensity.current) { 200.toDp() }).background(ComposeColor.Red).pointerInput(Unit) { detectTapGestures { tapped() } })
                    }
                }
            }.also(activity::setContentView)
        }
        eventually("shown", true) { stage?.isShown == true && host.width > 0 }
        test(activity, Part(stage!!, host, SpringDriver(Motion.zoom)))
    }

    /** With the test's clock nothing but `framed` can bring a value to the screen. */
    @Test fun composeShowsEachFrameAndAsksForTheRate() {
        val clock = HandClock()
        var taps = 0
        inCompose(clock, tapped = { taps++ }) { activity, part ->
            activity.onScreen(part.host, 0, 0)
            onMain {
                part.driver.animate(400.0, part.stage) { part.stage.translationX = it.toFloat() }
                assertTrue(part.stage.isMoving && high(part.host))
            }
            repeat(3) {
                onMain { clock.frame(33_000_000) }
                val edge = onMain { part.driver.value }.toInt()
                assertTrue("on its way: $edge", edge in 20 * (it + 1)..399)
                assertEquals("left of it at $edge", Color.WHITE, activity.onScreen(part.host, edge - 4, 100))
                assertEquals("in it at $edge", Color.RED, activity.onScreen(part.host, edge + 100, 100))
            }
            onMain { clock.frame(2_000_000_000) }
            assertTrue(onMain { !part.stage.isMoving && part.host.requestedFrameRate.isNaN() })
            assertEquals(Color.WHITE, activity.onScreen(part.host, 390, 100))
            assertEquals(Color.RED, activity.onScreen(part.host, 410, 100))
            onMain { part.host.tap(500f, 100f) }
            eventually("a finger finds it where it is", 1) { taps }
            onMain { part.host.tap(100f, 100f) }
            repeat(5) { activity.onScreen(part.host, 0, 0) }
            assertEquals("and only there", 1, onMain { taps })
        }
    }

    @Test fun aComposeFrameMakesNoObjectAndChangesNoState() {
        val clock = HandClock()
        inCompose(clock) { _, part ->
            onMain { part.driver.animate(400.0, part.stage) { part.stage.translationX = it.toFloat() } }
            var written = 0
            objectsIn(clock, 20)
            val watch = onMain { Snapshot.registerGlobalWriteObserver { written++ } }
            val made = objectsIn(clock, 100)
            onMain { watch.dispose() }
            assertEquals("objects", 0, made)
            assertEquals("states", 0, written)
            assertTrue(onMain { part.driver.isRunning && part.stage.translationX > 0 })
            onMain { part.driver.complete() }
        }
    }

    @Test fun aPartOfComposeThatLeavesEndsItsMotion() {
        val isThere = mutableStateOf(true)
        var ended = 0
        inCompose(DisplayClock, { isThere.value }) { _, part ->
            onMain {
                part.driver.animate(400.0, part.stage, completion = { ended++ }) { part.stage.translationX = it.toFloat() }
                isThere.value = false
            }
            eventually("over", 1) { ended }
            assertTrue(onMain { part.host.requestedFrameRate.isNaN() })
        }
    }

    /** A point of this view with all that lies over it, also what lies in the overlay of a group further out. */
    private fun View.seenAt(x: Int, y: Int): Int {
        val place = IntArray(2).also(::getLocationInWindow)
        val picture = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        rootView.draw(Canvas(picture).apply { translate(-(place[0] + x).toFloat(), -(place[1] + y).toFloat()) })
        return picture.getPixel(0, 0)
    }

    private fun View.tap(x: Float, y: Float) {
        val time = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) MotionEvent.obtain(time, time, action, x, y, 0).run { dispatchTouchEvent(this); recycle() }
    }

    /** Frames come when the test says so. */
    private class HandClock : FrameClock {
        private var time = 1_000_000_000L
        private var asked: Choreographer.FrameCallback? = null

        override fun now() = time
        override fun request(frame: Choreographer.FrameCallback) { asked = frame }
        override fun cancel(frame: Choreographer.FrameCallback) { asked = null }
        fun frame(by: Long) {
            time += by
            val due = asked ?: return
            asked = null
            due.doFrame(time)
        }
    }
}
