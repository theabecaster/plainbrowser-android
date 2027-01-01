package com.plainbrowser.app

import android.app.Activity
import android.app.ActivityOptions
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.AnimationUtils
import android.window.SplashScreen
import android.window.SplashScreenView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.LaunchArguments
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.testing.phone.PhoneSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Android's picture of the start goes off a window that is whole already. */
@RunWith(AndroidJUnit4::class)
class StartPictureOnThePhoneTest {
    private val app get() = instrumentation.targetContext.applicationContext as PlainApplication

    @After fun end() = onMain { for (window in windows.store.windows) (windows.live(window.id) as BrowserActivity?)?.finishAndRemoveTask() }

    @Test fun itFadesAndTheWindowTakesTheTouch() = fades(SplashScreen.SPLASH_SCREEN_STYLE_ICON)

    /** The start by a link. */
    @Test fun barePaperFadesTheSame() = fades(SplashScreen.SPLASH_SCREEN_STYLE_SOLID_COLOR)

    @Test fun withoutAnimationsItIsGoneAtOnce() {
        val scale = shell("settings get global animator_duration_scale").trim()
        // Android tells an app of it only while that has a window.
        val _ = watched(SplashScreen.SPLASH_SCREEN_STYLE_ICON)
        PhoneSettings.set("global", "animator_duration_scale", "0")
        try {
            eventually("animations are off") { true.takeIf { !android.animation.ValueAnimator.areAnimatorsEnabled() } }
            val seen = watched(SplashScreen.SPLASH_SCREEN_STYLE_ICON)
            assertTrue("it was handed over", seen.alphas.isNotEmpty())
            assertEquals("no frame of a fade", emptyList<Float>(), seen.alphas.filter { it < 1f })
        } finally {
            // Android keeps the last scale when the row goes: first the usual one, then the row.
            PhoneSettings.putBack {
                set("global", "animator_duration_scale", "1.0")
                eventually("animations are on again") { true.takeIf { android.animation.ValueAnimator.areAnimatorsEnabled() } }
                set("global", "animator_duration_scale", scale)
            }
        }
    }

    /** A start on a slow emulator may have few frames inside the 0.15 s, so one of five must show enough of the fade. The rest holds for each. */
    private fun fades(style: Int) {
        val starts = mutableListOf<List<Pair<Long, Float>>>()
        while (starts.size < 5 && starts.none { between(it).size >= 3 }) {
            val seen = watched(style)
            starts += seen.frames
            assertTrue("it was handed over", seen.alphas.isNotEmpty())
            assertEquals("it never comes back", seen.alphas.sortedDescending(), seen.alphas)
            assertEquals("the window takes a touch while it is there", true, seen.isTouched)
        }
        note("the picture's strength in each start, by the frames' time: $starts")
        val fade = between(starts.last())
        assertTrue("it is seen in between: $starts", fade.size >= 3)
        // How far apart two strengths are in 0.15 s of iOS's ease-in-out is how far apart their frames are.
        val (began, first) = fade.first()
        for ((time, strength) in fade.drop(1)) assertEquals("$fade", (time - began).toDouble(), easedAt(strength) - easedAt(first), 2.5)
    }

    private fun between(frames: List<Pair<Long, Float>>) = frames.filter { (_, strength) -> strength > 0f && strength < 1f }

    /** The millisecond of a fade from 1 to 0 at which it has this strength. Worked out here, not with the app's own curve. */
    private fun easedAt(strength: Float): Double {
        var low = 0.0
        var high = 1.0
        repeat(40) {
            val s = (low + high) / 2
            if (3 * (1 - s) * s * s + s * s * s < 1 - strength) low = s else high = s
        }
        return 150 * (3 * (1 - low) * (1 - low) * low * 0.42 + 3 * (1 - low) * low * low * 0.58 + low * low * low)
    }

    private class Seen : Application.ActivityLifecycleCallbacks {
        /** The time of each frame, and how strong the picture is in it. */
        val frames = mutableListOf<Pair<Long, Float>>()
        val alphas get() = frames.map { it.second }
        /** Null until a finger was sent. */
        var isTouched: Boolean? = null
        var isGone = false

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            val decor = activity.window.decorView as ViewGroup
            decor.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw() = true.also { look(activity, decor) }
            })
        }

        private fun look(activity: Activity, decor: ViewGroup) {
            val picture = List(decor.childCount, decor::getChildAt).firstOrNull { it is SplashScreenView }
            if (picture == null) { isGone = frames.isNotEmpty(); return }
            frames += AnimationUtils.currentAnimationTimeMillis() to picture.alpha
            if (isTouched != null) return
            isTouched = false
            val under = View(activity).apply { setOnTouchListener { _, _ -> isTouched = true; true } }
            activity.addContentView(under, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            // It has its size in the next frame, and the picture is still there.
            under.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                val now = SystemClock.uptimeMillis()
                val finger = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, view.width / 2f, view.height / 2f, 0)
                if (picture.isAttachedToWindow) activity.dispatchTouchEvent(finger)
                finger.recycle()
            }
        }

        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    private fun watched(style: Int): Seen {
        val seen = Seen()
        val intent = Intent().setComponent(ComponentName(instrumentation.targetContext, "com.plainbrowser.app.TestEntry"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            .putExtra("plain.args", LaunchArguments.write(listOf(TestIsolation.IN_MEMORY)))
        app.registerActivityLifecycleCallbacks(seen)
        try {
            instrumentation.targetContext.startActivity(intent, ActivityOptions.makeBasic().setSplashScreenStyle(style).toBundle())
            eventually("the picture came and went", { "alphas ${seen.alphas}" }) { true.takeIf { seen.isGone } }
        } finally { app.unregisterActivityLifecycleCallbacks(seen) }
        return seen
    }
}
