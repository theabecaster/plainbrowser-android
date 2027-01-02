package com.plainbrowser.platform.android

import android.app.Activity

/** A window's size beside its display's, in dp: whether a phone lies on its side with one window on it. For the system's bars, never for a layout. */
data class WindowOnDisplay(val width: Double, val height: Double, val displayWidth: Double, val displayHeight: Double) {
    companion object {
        fun of(activity: Activity): WindowOnDisplay {
            val density = activity.resources.displayMetrics.density.toDouble()
            val window = activity.windowManager.currentWindowMetrics.bounds
            val display = activity.windowManager.maximumWindowMetrics.bounds
            return WindowOnDisplay(window.width() / density, window.height() / density, display.width() / density, display.height() / density)
        }
    }
}
