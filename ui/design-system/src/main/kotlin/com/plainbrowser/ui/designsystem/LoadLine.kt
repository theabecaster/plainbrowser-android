package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.ProgressCreep
import kotlin.time.Duration.Companion.nanoseconds

/** What [LoadLine] sets, from 0 to 1. */
internal interface LoadLineFace {
    /** How much of the bar is filled. */
    fun setShare(share: Float)
    fun setInk(ink: Float)
}

/**
 * The rules of the progress bar (`ProgressBar` in DesignSystem/ProgressBar.swift): it never goes back within a load, moves by itself while the engine
 * says nothing, and fades once it is full.
 *
 * @param hasTrack a transfer's bar: its whole length shows from the start, empty. Without it the bar shows with its first progress.
 * @param creep null for a bar that shows only what really happened
 */
internal class LoadLine(private val face: LoadLineFace, private val stage: MotionStage, private val later: Later, private val hasTrack: Boolean, private val creep: ProgressCreep?) {
    var progress = 0.0
        private set
    private var isShown = false
    private var isEnding = false
    private var lastReport = 0L
    private var stopCreep: (() -> Unit)? = null

    /** Its view is in a window. Without one nothing creeps: a clock would hold the view, and all that it is in, for a load that nobody sees. */
    var isAttached = true
        set(value) {
            if (field == value) return
            field = value
            if (!value) endCreep() else if (isShown) waitToCreep()
        }

    private val share = SpringDriver(Motion.quick, restDistance = LEAST)
    private val fade = CurveDriver()

    /** A new load: the bar is empty, and what was left of the one before is over. */
    fun begin() {
        reset()
        if (hasTrack) show()
    }

    /** Shows the bar and moves it to [value], 0 to 1. @param animated false puts it there at once (a row that comes back on screen) */
    fun setProgress(value: Double, animated: Boolean = true) {
        // Not a number is no more than what there is.
        val to = value.coerceIn(0.0, 1.0)
        if (!(to > progress)) return
        lastReport = stage.clock.now()
        move(to, animated)
        waitToCreep()
    }

    private fun move(to: Double, animated: Boolean) {
        progress = to
        val stood = isShown
        if (!stood) show()
        if (animated && stood) share.animate(to, stage) { setShare(it) } else {
            share.jump(to)
            setShare(to)
        }
    }

    /** Fills the bar, then fades it out. */
    fun finish() {
        endCreep()
        if (!isShown || isEnding) return
        progress = 1.0
        isEnding = true
        share.animate(1.0, stage, completion = {
            fade.run(Motion.crossfadeDuration, Motion.crossfade.curve, stage, completion = ::reset) { face.setInk(1 - it.toFloat()) }
        }) { setShare(it) }
    }

    /** Hides the bar at once and empties it, ready for the next load. */
    fun reset() {
        endCreep()
        isEnding = false
        isShown = false
        fade.stop()
        share.jump(0.0)
        progress = 0.0
        face.setInk(0f)
        setShare(0.0)
    }

    private fun show() {
        isShown = true
        face.setInk(1f)
    }

    /** The spring passes its end by a little, and a full bar has no more to show. */
    private fun setShare(value: Double) = face.setShare(value.coerceIn(0.0, 1.0).toFloat())

    // --- The creep: a page that waits for its server never looks stuck ---

    private fun waitToCreep() {
        if (creep == null || !isAttached || stopCreep != null || progress >= creep.ceiling) return
        stopCreep = later.after(creep.interval.inSeconds) {
            stopCreep = null
            // The ease never quite reaches the ceiling: it ends just short of it.
            if (!isShown || progress >= creep.ceiling - SHORT_OF_CEILING) return@after
            if (stage.clock.now() - lastReport >= creep.quiet.inSeconds.inWholeNanoseconds) move(progress + (creep.ceiling - progress) * creep.step, animated = true)
            waitToCreep()
        }
    }

    private fun endCreep() {
        stopCreep?.invoke()
        stopCreep = null
    }

    private val Double.inSeconds get() = (this * 1e9).toLong().nanoseconds

    private companion object {
        const val LEAST = 0.0005
        const val SHORT_OF_CEILING = 0.01
    }
}
