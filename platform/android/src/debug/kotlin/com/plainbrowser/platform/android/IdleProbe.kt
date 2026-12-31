package com.plainbrowser.platform.android

import android.app.Activity
import android.app.Application
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.Menu
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.inspector.WindowInspector
import android.widget.ImageView
import android.widget.TextView
import kotlin.math.min

/**
 * `-PlainIdleProbe`: finds what keeps the app from going idle. Every animation ends, and what does not keeps the phone drawing, or awake.
 *
 * An animator and a frame callback both ask for the next frame each time they run, so the probe watches the frames of the main thread
 * through its public message log. Two seconds after they began, or after the last touch or key, it writes how long they have run, the code
 * it met in a frame, and the views that say they are animating; again every ten seconds, and once when it is over. A blinking caret is
 * idle. Android has no public list of the running animators: a callback too short to be met is counted but not named.
 */
class IdleProbe(private val app: Application, private val write: (String) -> Unit = { Log.w("PlainIdleProbe", it) }) {
    private val streak = IdleStreak()
    private val main = Looper.getMainLooper()
    private val thread = HandlerThread("plain-idle-probe")
    private lateinit var looks: Handler
    private val look = object : Runnable {
        override fun run() {
            looks.postDelayed(this, 1_000)
            when (val found = streak.look(SystemClock.uptimeMillis())) {
                IdleStreak.Look.Quiet -> Unit
                is IdleStreak.Look.Busy -> report("frames still run after ${found.age} ms; ${met()}")
                is IdleStreak.Look.IdleAgain -> write("idle again, after ${found.age} ms")
            }
        }
    }
    private val windows = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, state: Bundle?) = watch(activity.window)
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    /** On the main thread, before the first activity. */
    fun start() {
        thread.start()
        looks = Handler(thread.looper)
        // ">>>>> Dispatching to Handler (android.view.Choreographer$FrameHandler) {…} …": a frame begins, drawn or not.
        main.setMessageLogging { line -> if (line.startsWith(">") && "android.view.Choreographer" in line) streak.frame(SystemClock.uptimeMillis()) }
        app.registerActivityLifecycleCallbacks(windows)
        looks.postDelayed(look, 1_000)
    }

    fun stop() {
        main.setMessageLogging(null)
        app.unregisterActivityLifecycleCallbacks(windows)
        thread.quit()
    }

    /** Takes the input of a window that no activity owns, a dialog's or a sheet's. Without it a long drag there may be reported. */
    fun watch(window: Window) {
        val callback = window.callback ?: return
        if (callback !is Watched) window.callback = Watched(callback) { streak.input(SystemClock.uptimeMillis()) }
    }

    /** The views are the main thread's. */
    private fun report(line: String) {
        Handler(main).post {
            val moving = WindowInspector.getGlobalWindowViews().flatMap { root -> mutableListOf<String>().also { find(root, it) } }
            write(line + "; " + if (moving.isEmpty()) "no view says that it moves" else moving.joinToString())
        }
    }

    private fun find(view: View, into: MutableList<String>) {
        val drawables = listOf(view.background, view.foreground, (view as? ImageView)?.drawable) + (view as? TextView)?.compoundDrawablesRelative.orEmpty()
        if (view.animation?.hasEnded() == false) into += "${nameOf(view)}: ${view.animation.javaClass.name}"
        drawables.filter { it.isRunning() }.forEach { into += "${nameOf(view)}: ${it!!.javaClass.name}" }
        if (view is ViewGroup) for (at in 0 until view.childCount) find(view.getChildAt(at), into)
    }

    private fun Drawable?.isRunning() = this is Animatable && this.isRunning

    /** Its class and its id's name: a view's own text could be a person's. */
    private fun nameOf(view: View): String {
        val id = if (view.id == View.NO_ID) null else runCatching { view.resources.getResourceEntryName(view.id) }.getOrNull()
        return view.javaClass.name + if (id == null) "" else "#$id"
    }

    /** Looks at the main thread until it is inside a frame's callback, for at most a second, and prefers code that is not Android's. */
    private fun met(): String {
        var known: String? = null
        val limit = SystemClock.uptimeMillis() + 1_000
        while (SystemClock.uptimeMillis() < limit) {
            val stack = main.thread.stackTrace
            val frame = stack.indexOfFirst { it.className == "android.view.Choreographer" && it.methodName == "doFrame" }
            val inside = stack.take(maxOf(frame, 0)).filter { !it.className.startsWith("android.view.Choreographer") }
            val ours = inside.indexOfFirst { here -> systems.none { here.className.startsWith(it) } }
            if (ours >= 0) return "met " + inside.subList(ours, min(ours + 4, inside.size)).joinToString(" < ")
            if (known == null && inside.isNotEmpty()) known = inside.take(4).joinToString(" < ")
            Thread.sleep(1)
        }
        return if (known == null) "met no code in them" else "met only $known"
    }

    /** Passes everything on. The last two have a body in Android's interface: Kotlin leaves such functions out of `by`. */
    private class Watched(private val inner: Window.Callback, private val input: () -> Unit) : Window.Callback by inner {
        override fun dispatchTouchEvent(event: MotionEvent?): Boolean { input(); return inner.dispatchTouchEvent(event) }
        override fun dispatchTrackballEvent(event: MotionEvent?): Boolean { input(); return inner.dispatchTrackballEvent(event) }
        override fun dispatchGenericMotionEvent(event: MotionEvent?): Boolean { input(); return inner.dispatchGenericMotionEvent(event) }
        override fun dispatchKeyEvent(event: KeyEvent?): Boolean { input(); return inner.dispatchKeyEvent(event) }
        override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>?, menu: Menu?, device: Int) =
            inner.onProvideKeyboardShortcuts(data, menu, device)
        override fun onPointerCaptureChanged(hasCapture: Boolean) = inner.onPointerCaptureChanged(hasCapture)
    }

    private companion object {
        val systems = listOf("android.", "androidx.", "java.", "kotlin.", "com.android.", "dalvik.", "libcore.")
    }
}
