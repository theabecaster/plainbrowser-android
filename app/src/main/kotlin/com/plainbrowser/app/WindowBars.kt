package com.plainbrowser.app

import android.app.Activity
import android.view.WindowInsets
import android.view.WindowInsetsController
import com.plainbrowser.core.browsercore.SystemBars
import com.plainbrowser.core.browsercore.SystemBarsRule
import com.plainbrowser.platform.android.WindowOnDisplay

/** Hides and shows the system's bars of one window, and is the only one that does. */
class WindowBars(private val activity: Activity) {
    private var shown = SystemBars(hidesStatus = false, hidesNavigation = false, SystemBars.ComesBack.ForAMoment)

    /** At the window's start and whenever its size changes: before the layout for the new size, so there is only that one. */
    fun fit() {
        val wanted = WindowOnDisplay.of(activity).run { SystemBarsRule(width, height, displayWidth, displayHeight) }.bars
        if (wanted == shown) return
        val controller = activity.window.insetsController ?: return
        shown = wanted
        controller.systemBarsBehavior = when (wanted.comesBack) {
            SystemBars.ComesBack.ForAMoment -> WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            SystemBars.ComesBack.ToStay -> WindowInsetsController.BEHAVIOR_DEFAULT
        }
        fun set(which: Int, hides: Boolean) = if (hides) controller.hide(which) else controller.show(which)
        set(WindowInsets.Type.statusBars(), wanted.hidesStatus)
        set(WindowInsets.Type.navigationBars(), wanted.hidesNavigation)
    }
}
