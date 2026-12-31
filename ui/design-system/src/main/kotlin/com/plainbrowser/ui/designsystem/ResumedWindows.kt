package com.plainbrowser.ui.designsystem

import android.app.Activity
import android.app.Application
import android.os.Bundle

/**
 * Whether a window of Plain is active, as the iPhone's `applicationState` says it. One that is only seen, under another app's question, is not; in a split
 * screen both are. [none]: the last one paused.
 */
internal class ResumedWindows(private val none: () -> Unit) : Application.ActivityLifecycleCallbacks {
    private var count = 0
    val hasOne get() = count > 0

    override fun onActivityResumed(activity: Activity) { count++ }
    override fun onActivityPaused(activity: Activity) { if (--count == 0) none() }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
