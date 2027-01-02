package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.hypot

/**
 * The lower edge of the window while the bar is small or away. It lies over the page and takes a tap on the small pill, or on the strip that a hidden bar leaves: all
 * of that finger is its, so the page never hears of it. Everywhere else it takes nothing, and the page gets the finger whole.
 */
@SuppressLint("ViewConstructor")
internal class BarEdge(context: Context, private val target: Target) : View(context), OverPages {
    interface Target {
        /** What a tap at [x] and [y] of the window does. Null: the place is the page's. */
        fun at(x: Float, y: Float): (() -> Unit)?
    }

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var act: (() -> Unit)? = null
    private var downX = 0f
    private var downY = 0f

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** It only listens. */
    override val drawnFrom: Int? = null
    override val softRows = 0

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                act = target.at(left + event.x, top + event.y)
                downX = event.x
                downY = event.y
                return act != null
            }
            // A swipe from the edge is the phone's.
            MotionEvent.ACTION_MOVE -> if (hypot(event.x - downX, event.y - downY) > slop) act = null
            MotionEvent.ACTION_UP -> act.also { act = null }?.invoke()
            MotionEvent.ACTION_CANCEL -> act = null
        }
        return true
    }
}
