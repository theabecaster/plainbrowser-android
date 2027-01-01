package com.plainbrowser.ui.designsystem

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration

/**
 * What a surface resolves its colours with: light or dark, inside what is private or not, and the system's higher contrast. The iPhone has
 * these as traits. A number, not an object: a view keeps it and hears of another one with [followLook].
 */
@JvmInline value class Look private constructor(internal val index: Int) {
    constructor(isDark: Boolean, isPrivate: Boolean = false, isHighContrast: Boolean = false) :
        this((if (isDark) DARK else 0) or (if (isPrivate) PRIVATE else 0) or (if (isHighContrast) HIGH else 0))

    val isDark get() = index and DARK != 0
    val isPrivate get() = index and PRIVATE != 0
    val isHighContrast get() = index and HIGH != 0

    /** The look of a private surface: Coal, drawn dark whatever the app is (`setPrivateLook` on the iPhone). */
    val inPrivate get() = Look(index or DARK or PRIVATE)

    companion object {
        private const val DARK = 1
        private const val PRIVATE = 2
        private const val HIGH = 4
        internal const val COUNT = 8

        val Day = Look(isDark = false)
        val Night = Look(isDark = true)
        val Coal = Look(isDark = true, isPrivate = true)

        /** The contrast from which on Android's own colours are the stronger ones; its setting runs from 0 to 1. */
        private const val HIGH_FROM = 0.5f

        /** Whether a contrast of Android's setting is higher contrast. */
        fun isHigh(contrast: Float) = contrast >= HIGH_FROM

        /** The phone's own look, whatever the window is: for what is over a page and no private surface itself. */
        fun ofPhone(context: Context): Look {
            val dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            val high = isHigh(context.getSystemService(UiModeManager::class.java).contrast)
            return Look(isDark = dark, isHighContrast = high)
        }

        /** The look of what is drawn with this context. Not for `onDraw`: it asks the system. */
        fun of(context: Context): Look = ofPhone(context).let { if (context.isPrivateLook) it.inPrivate else it }
    }
}
