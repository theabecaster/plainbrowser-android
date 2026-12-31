package com.plainbrowser.ui.designsystem

import android.animation.ValueAnimator
import android.content.Context
import android.os.PowerManager
import android.view.View
import kotlin.time.Duration

/**
 * Whether the person asked for less movement, and what is shown then. What stands for a movement is what the iPhone shows with Reduce Motion:
 *
 * - A spring's move: its end at once, inside a crossfade of 0.2 s ([moveOrCrossfade]).
 * - A fade ([CurveDriver], the change of mode, new suggestions): the same as always. It moves nothing.
 * - What a finger holds: the same as always. Only what runs after it lets go is a crossfade.
 * - Paper that folds or turns: the crossfade of a change of mode ([playsPaper]).
 * - A loop, a breathing symbol: it stands still in its resting state ([followReduceMotion]).
 */
object MotionPolicy {
    /**
     * Android's "Remove animations" (Accessibility) and an animator duration scale of 0 (the developer's options) are one value, and this is it.
     * Another scale counts as none: motion keeps its pace, or no measured time could be compared. The system keeps it up to date while the app
     * runs, so it is asked at each start of a motion and never kept.
     */
    val reduces: Boolean get() = !ValueAnimator.areAnimatorsEnabled()

    /**
     * Crossfades change their contents at once while it is on, in every window: the picture that they would show may be a private page's, and the cover
     * over it is just going. Paper does not move then either.
     */
    val crossfadesAtOnce: Boolean get() = crossfades.isHeld

    /** Turns that on for this long, from when the main thread is free again, and ends each crossfade under way. The private shield: [Motion.privateShieldLeaving]. */
    fun holdCrossfades(duration: Duration) = crossfades.hold(duration)

    /** Whether a change may move as paper now. Battery Saver and a hot phone keep the crossfade too. Not for every frame: it asks the system. */
    fun playsPaper(context: Context): Boolean {
        if (reduces || crossfadesAtOnce) return false
        val power = context.getSystemService(PowerManager::class.java)
        return playsPaper(reduces = false, savesBattery = power.isPowerSaveMode, heat = power.currentThermalStatus)
    }

    /** The iPhone's line is `serious`, "significantly impacts performance"; Android's is severe, where it slows the phone down. */
    internal fun playsPaper(reduces: Boolean, savesBattery: Boolean, heat: Int) = !reduces && !savesBattery && heat < PowerManager.THERMAL_STATUS_SEVERE
}

/**
 * Calls [change] with whether the person asked for less movement: now, and on the main thread when that changes while the view is in a window.
 * For what runs on by itself, a loop, and must stop then. A move asks [MotionPolicy.reduces] as it starts and needs none of this.
 *
 * @return ends it, for a caller that goes before the view does.
 */
fun View.followReduceMotion(change: (Boolean) -> Unit): () -> Unit {
    val follower = ReduceMotionFollower(change)
    addOnAttachStateChangeListener(follower)
    if (isAttachedToWindow) follower.onViewAttachedToWindow(this)
    return {
        removeOnAttachStateChangeListener(follower)
        follower.onViewDetachedFromWindow(this)
    }
}

private class ReduceMotionFollower(private val change: (Boolean) -> Unit) : View.OnAttachStateChangeListener, ValueAnimator.DurationScaleChangeListener {
    private var reduces = MotionPolicy.reduces.also(change)

    private fun update() {
        val now = MotionPolicy.reduces
        if (now == reduces) return
        reduces = now
        change(now)
    }

    // Android keeps the listener weakly; the view, which has this as its own listener, keeps it alive.
    override fun onViewAttachedToWindow(v: View) {
        ValueAnimator.registerDurationScaleChangeListener(this)
        update()
    }

    override fun onViewDetachedFromWindow(v: View) { ValueAnimator.unregisterDurationScaleChangeListener(this) }
    override fun onChanged(scale: Float) = update()
}
