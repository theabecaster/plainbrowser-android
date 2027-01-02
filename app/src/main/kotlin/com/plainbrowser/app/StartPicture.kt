package com.plainbrowser.app

import android.app.Activity
import android.view.View
import android.window.SplashScreenView
import com.plainbrowser.ui.designsystem.Curve
import com.plainbrowser.ui.designsystem.CurveDriver
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.designsystem.ViewStage
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

/** As long as iOS takes from its launch screen to the first frame. */
private val length = 0.15.seconds

/**
 * Android's picture of the start fades off the window. The window is whole under it: Android hands the picture over after the first frame, and it takes
 * no touch. Without animations it is gone at once.
 *
 * [bareBy]: when it has to be off, on the clock of the frames. Handed over late, it fades in the time that is left. Null: nothing waits for it.
 */
internal fun Activity.fadeStartPicture(bareBy: () -> Long?) = splashScreen.setOnExitAnimationListener { fade(it, bareBy()) }

private fun fade(picture: SplashScreenView, bareBy: Long?) {
    picture.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    if (MotionPolicy.reduces) return picture.remove()
    val left = bareBy?.let { (it - System.nanoTime()).nanoseconds } ?: length
    if (left <= Duration.ZERO) return picture.remove()
    CurveDriver().run(minOf(length, left), Curve.EaseInOut, ViewStage(picture), completion = picture::remove) { picture.alpha = (1 - it).toFloat() }
}
