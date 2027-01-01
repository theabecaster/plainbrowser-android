package com.plainbrowser.ui.designsystem

import android.view.WindowInsets
import com.plainbrowser.core.browsercore.BottomInset

/** What lies at a window's lower edge, in dp. Everything that rests there reads it here, so that all of it rests at one height. */
fun WindowInsets.atTheBottom(density: Float): BottomInset {
    fun dp(type: Int) = getInsets(type).bottom / density.toDouble()
    val sides = getInsets(WindowInsets.Type.systemGestures())
    return BottomInset(
        mandatoryGestures = dp(WindowInsets.Type.mandatorySystemGestures()),
        tappable = dp(WindowInsets.Type.tappableElement()),
        navigationBar = dp(WindowInsets.Type.navigationBars()),
        sideGestures = maxOf(sides.left, sides.right) / density.toDouble(),
    )
}
