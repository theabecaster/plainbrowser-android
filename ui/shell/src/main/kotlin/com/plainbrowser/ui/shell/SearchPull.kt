package com.plainbrowser.ui.shell

import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import kotlin.math.abs

/** What [SearchPull] moves. Ways and speeds are pixels, down positive. */
internal interface SearchPullActions {
    /** Whether a finger that comes down there has the search under it. */
    fun isOnSearch(x: Float, y: Float): Boolean
    /** Whether the finger that came down there still has the same search under it. */
    fun mayBegin(): Boolean
    fun began()
    fun moved(way: Float)
    /** @param at when the finger last moved, on the display's clock */
    fun ended(speed: Float, at: Long)
    /** Android took the finger away: nobody let go. */
    fun cancelled()
}

/** The finger that pulls the search down by its card or its field (`searchSheetPanned`). Only a way down begins it, more down than sideways; then it follows both ways. */
internal class SearchPull(context: Context, private val actions: SearchPullActions) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var speeds: VelocityTracker? = null
    private var isWaiting = false
    private var downX = 0f
    private var downY = 0f
    private var movedAt = Long.MIN_VALUE

    var isOn = false
        private set

    /** Of every event of the screen. @return whether the finger is this one's from now on */
    fun intercepts(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // The end of the last finger's way never came here.
                cancel()
                isWaiting = actions.isOnSearch(event.x, event.y)
                if (!isWaiting) return false
                downX = event.x
                downY = event.y
                speeds = VelocityTracker.obtain().also { it.addMovement(event) }
            }
            MotionEvent.ACTION_MOVE -> if (isWaiting) {
                speeds?.addMovement(event)
                val way = event.y - downY
                if (abs(way) <= slop && abs(event.x - downX) <= slop) return false
                // The first direction decides, as it does for the rows.
                isWaiting = false
                if (way <= slop || way <= abs(event.x - downX) || !actions.mayBegin()) return false
                isOn = true
                // That much it needed to be a pull: the rest is the search's at once, so it starts under the finger with no jump.
                downY += slop
                actions.began()
                follow(event)
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> goOnWithTheNext(event)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> drop()
        }
        return false
    }

    /** Of the events after [intercepts] has said yes. */
    fun handles(event: MotionEvent) {
        if (!isOn) return
        speeds?.addMovement(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> follow(event)
            MotionEvent.ACTION_POINTER_UP -> goOnWithTheNext(event)
            MotionEvent.ACTION_UP -> {
                val speed = speeds?.run { computeCurrentVelocity(1000); getYVelocity(event.getPointerId(0)) } ?: 0f
                drop()
                actions.ended(speed, movedAt)
            }
            MotionEvent.ACTION_CANCEL -> cancel()
        }
    }

    private fun cancel() {
        val had = isOn
        drop()
        if (had) actions.cancelled()
    }

    /** The search goes its own way: the finger that still lies there moves nothing. */
    fun drop() {
        isOn = false
        isWaiting = false
        speeds?.recycle()
        speeds = null
    }

    private fun follow(event: MotionEvent) {
        movedAt = event.eventTimeNanos
        actions.moved(event.y - downY)
    }

    /** The first of the fingers is the one that counts. When it lifts, the next one stands somewhere else. */
    private fun goOnWithTheNext(event: MotionEvent) {
        if (event.actionIndex != 0) return
        downX += event.getX(1) - event.x
        downY += event.getY(1) - event.y
    }
}
