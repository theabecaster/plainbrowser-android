package com.plainbrowser.platform.android

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.view.Choreographer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IdleProbeTests {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val lines = LinkedBlockingQueue<String>()
    private lateinit var activity: Activity
    private lateinit var probe: IdleProbe

    @Before fun open() {
        instrumentation.runOnMainSync {
            probe = IdleProbe(instrumentation.targetContext.applicationContext as Application) { lines += it }
            probe.start()
        }
        val intent = Intent(instrumentation.context, BareActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        activity = instrumentation.startActivitySync(intent)
    }

    @After fun close() {
        instrumentation.runOnMainSync { probe.stop(); if (::activity.isInitialized) activity.finish() }
    }

    private fun next(seconds: Long = 8) = lines.poll(seconds, TimeUnit.SECONDS)

    /** The control of every other case: an open window that shows something still is silent. */
    @Test fun aStillScreenIsSilent() = assertNull(next(5))

    @Test fun anEndlessAnimatorIsNamedUntilItStops() {
        lateinit var animator: ValueAnimator
        instrumentation.runOnMainSync {
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                repeatCount = ValueAnimator.INFINITE
                addUpdateListener { activity.window.decorView.alpha = 0.5f + it.animatedFraction / 2; spin() }
                start()
            }
        }
        val busy = next()
        assertTrue("$busy", busy.orEmpty().startsWith("frames still run"))
        assertTrue("it names our code: $busy", "IdleProbeTests" in busy.orEmpty())
        instrumentation.runOnMainSync { animator.cancel() }
        assertTrue(next().orEmpty().startsWith("idle again"))
        assertNull(next(4))
    }

    /** A callback that draws nothing keeps the phone awake all the same. */
    @Test fun aFrameCallbackThatDrawsNothingIsSeen() {
        var again = true
        val callback = object : Choreographer.FrameCallback {
            override fun doFrame(now: Long) { if (again) Choreographer.getInstance().postFrameCallback(this) }
        }
        instrumentation.runOnMainSync { Choreographer.getInstance().postFrameCallback(callback) }
        assertTrue(next().orEmpty().startsWith("frames still run"))
        instrumentation.runOnMainSync { again = false }
        assertTrue(next().orEmpty().startsWith("idle again"))
    }

    /** Work that a look at the main thread's stack can meet. */
    private fun spin() {
        val until = System.nanoTime() + 1_000_000
        while (System.nanoTime() < until) Thread.onSpinWait()
    }
}
