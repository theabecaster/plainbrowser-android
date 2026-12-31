package com.plainbrowser.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.view.Choreographer
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Nothing waits before a window's first frame (docs/decisions.md, the start decision), whoever writes the window. */
@RunWith(AndroidJUnit4::class)
class FirstFrameOnThePhoneTest {
    private val app get() = instrumentation.targetContext.applicationContext as PlainApplication

    @After fun end() = onMain {
        app.services.browserAsked = null
        for (window in windows.store.windows) (windows.live(window.id) as BrowserActivity?)?.finishAndRemoveTask()
    }

    /**
     * The engine loads a library, and Android's linker lets nobody else in meanwhile: a main thread that starts a thread of its own in its first frame, as every
     * window does, then waited 9 ms for it on a Pixel.
     */
    @Test fun nobodyAsksForTheEngineBeforeTheFirstFrame() {
        var isDrawn = false
        val early = mutableListOf<String>()
        var asked = 0
        val watch = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) =
                // Told before the first view draws: the frame is over when the next one begins, and this runs ahead of the window's own.
                activity.window.decorView.viewTreeObserver.addOnDrawListener { Choreographer.getInstance().postFrameCallback { isDrawn = true } }
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        }
        onMain {
            app.services.browserAsked = {
                asked++
                if (!isDrawn) early += Throwable().stackTrace.drop(2).take(4).joinToString(" < ") { "${it.fileName}:${it.lineNumber}" }
            }
        }
        app.registerActivityLifecycleCallbacks(watch)
        try { launch() } finally { app.unregisterActivityLifecycleCallbacks(watch) }
        eventually("the engine is asked for after it") { true.takeIf { asked > 0 } }
        onMain {
            assertTrue("a frame was drawn", isDrawn)
            assertEquals("asked before the first frame", emptyList<String>(), early.toList())
        }
    }
}
