package com.plainbrowser.app

import android.app.Activity
import android.view.View
import android.window.SplashScreenView
import com.plainbrowser.ui.designsystem.Curve
import com.plainbrowser.ui.designsystem.CurveDriver
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.designsystem.ViewStage
import kotlin.time.Duration.Companion.seconds

/** As long as iOS takes from its launch screen to the first frame. */
private val length = 0.15.seconds

/**
 * Android's picture of the start fades off the window. The window is whole under it: Android hands the picture over after the first frame, and it takes
 * no touch. Without animations it is gone at once.
 */
internal fun Activity.fadeStartPicture() = splashScreen.setOnExitAnimationListener(::fade)

private fun fade(picture: SplashScreenView) {
    picture.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    if (MotionPolicy.reduces) return picture.remove()
    CurveDriver().run(length, Curve.EaseInOut, ViewStage(picture), completion = picture::remove) { picture.alpha = (1 - it).toFloat() }
}
