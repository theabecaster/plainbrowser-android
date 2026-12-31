package com.plainbrowser.engine.webwebview

import android.view.MotionEvent
import kotlin.math.hypot

/** Which touches are taps: one finger that comes up where it went down, however long it stayed. A scroll and a pinch are none. */
internal class PageTaps(private val slop: Int) {
    private var isStill = false
    private var x = 0f
    private var y = 0f

    /** True as the finger comes up. */
    fun isTap(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isStill = true
                x = event.x
                y = event.y
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> isStill = false
            else -> if (hypot(event.x - x, event.y - y) > slop) isStill = false
        }
        return event.actionMasked == MotionEvent.ACTION_UP && isStill
    }
}
