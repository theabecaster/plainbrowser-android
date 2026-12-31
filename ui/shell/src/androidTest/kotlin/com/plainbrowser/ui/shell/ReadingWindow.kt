package com.plainbrowser.ui.shell

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import androidx.activity.ComponentActivity
import com.plainbrowser.core.browsercore.LayoutFold
import com.plainbrowser.core.browsercore.WindowFacts
import com.plainbrowser.platform.android.whileStarted

/** Only the reader's part of a root view: it hands on the insets and the folds, and asks for the facts as it is laid out. */
internal class ReadingRoot(private val window: ComponentActivity, folds: List<LayoutFold> = emptyList()) : View(window) {
    private val reader = WindowReader(resources.displayMetrics.density, folds, ::requestLayout)
    /** What each layout was given, the first one first. */
    val layouts = mutableListOf<WindowFacts>()
    var whenLaidOut: (WindowFacts) -> Unit = {}

    val listening = window.whileStarted(WindowReader.folds(window)) { told += 1; reader.folds(it) }
    /** How often the library told of folds. */
    var told = 0
        private set

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        reader.insets(insets)
        return insets
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val facts = reader.facts(right - left, bottom - top)
        layouts += facts
        whenLaidOut(facts)
    }
}

/** A window that has its root view from its making on, as Plain's has: what its first layout is given counts. */
internal fun openReading(folds: List<LayoutFold> = emptyList()): Pair<ComponentActivity, ReadingRoot> {
    lateinit var root: ReadingRoot
    val app = instrumentation.targetContext.applicationContext as Application
    val made = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            root = ReadingRoot(activity as ComponentActivity, folds)
            activity.setContentView(root)
        }
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }
    app.registerActivityLifecycleCallbacks(made)
    try {
        val window = instrumentation.startActivitySync(Intent(app, ComponentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as ComponentActivity
        eventually("the first layout", true) { root.layouts.isNotEmpty() }
        return window to root
    } finally {
        app.unregisterActivityLifecycleCallbacks(made)
    }
}

/** For a person to read; `am instrument -r` prints it. */
internal fun note(text: String) = instrumentation.sendStatus(2, Bundle().apply { putString("plainNote", text) })
