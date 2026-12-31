package com.plainbrowser.ui.shell

import kotlin.math.max
import kotlin.math.min

/**
 * When the search field's border shows, and how much of it (FocusRim.swift). As the field opens it comes out of the place the finger touched, softly, and runs to
 * both ends in its own time: the field is most of the way there before the eye finds the border. Closing, it fades with the field, so it is never seen on the
 * pill as it lands.
 *
 * @param asks how the border comes in, asked as it leaves either end and not at every step: a setting may change while it is open
 */
class FocusRimMotion(private val asks: () -> Entrance) {
    enum class Entrance { Bloom, Fade, AtOnce }

    /** What the border shows through on its way: solid but for [soft] at each end, in dp from the field's left edge. */
    class Veil(val start: Double, val end: Double, val soft: Double)

    private var entrance = Entrance.Bloom
    private var progress = 0.0
    private var isMoving = false

    /** The progress the field began to leave from: the border fades with it. Null while it comes, or stands. */
    private var leavesFrom: Double? = null

    /** A finger has the field: an end of its way is not a rest. */
    private var isHeld = false

    /** The opening has been asked for and its motion has not begun. */
    private var growthWaits = false

    /** A growth that runs goes on. False once the field has closed. */
    var mayGrow = false
        private set

    val ink: Double
        get() = when (entrance) {
            Entrance.Fade -> progress
            // Whole in the first frames; it does not pop as the field lands closed.
            Entrance.AtOnce -> min(1.0, progress / 0.1)
            Entrance.Bloom -> leavesFrom?.let { leaving(progress, it) } ?: if (progress > 0 || isMoving) 1.0 else 0.0
        }

    /** The field starts to open, from rest or turned around: a border still seen comes back as it went; one that is gone runs again from the finger. */
    fun comes() {
        isHeld = false
        val from = leavesFrom
        if (from != null && progress > 0 && leaving(progress, from) > 0) return
        if (from == null && progress != 0.0) return
        leavesFrom = null
        growthWaits = true
    }

    /** The field starts to close, or a finger takes it, at [from]. */
    fun leaves(from: Double, isHeld: Boolean = false) {
        this.isHeld = isHeld
        growthWaits = false
        if (leavesFrom == null) leavesFrom = max(from, 0.01)
    }

    /** [next]: 0 resting, 1 open. [isMoving]: a motion's ends are read or played, not a rest. */
    fun setProgress(next: Double, isMoving: Boolean) {
        val now = next.coerceIn(0.0, 1.0)
        if ((progress == 0.0 || progress == 1.0) && now != progress) entrance = asks()
        progress = now
        this.isMoving = isMoving
        if (isMoving || isHeld) return
        if (now == 0.0 || now == 1.0) leavesFrom = null
        if (now == 0.0) mayGrow = false
    }

    /** True once for each opening that runs out of the finger's place. */
    fun takesGrowth(): Boolean {
        if (!growthWaits || entrance != Entrance.Bloom) return false
        growthWaits = false
        mayGrow = true
        return true
    }

    companion object {
        /** In dp, a third of a phone's field, so no end of the line is ever seen. */
        const val SOFT_END = 72.0

        fun entrance(isHighContrast: Boolean, isPlain: Boolean) = if (isHighContrast) Entrance.AtOnce else if (isPlain) Entrance.Fade else Entrance.Bloom

        /** The border's ink on the way out: gone with a fifth of the way left. Any shorter it reads as a blink. */
        fun leaving(progress: Double, from: Double) = ((progress / from - 0.2) / 0.7).coerceIn(0.0, 1.0)

        /** [origin]: where the finger touched, as a share of the field's [width] from its left. [share]: how far the growth is. */
        fun veil(origin: Double, width: Double, share: Double): Veil {
            val reach = (max(origin, 1 - origin) * width + SOFT_END) * share
            return Veil(origin * width - reach, origin * width + reach, min(SOFT_END, reach))
        }
    }
}
