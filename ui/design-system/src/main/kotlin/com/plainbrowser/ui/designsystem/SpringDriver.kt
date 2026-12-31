package com.plainbrowser.ui.designsystem

import kotlin.math.abs

/**
 * Moves one value along a [Spring], frame by frame: the iPhone's `SpringDriver`. Every move that a finger can take hold of runs on one, and so
 * do taps, since Android has no public way to run a spring outside the main thread.
 *
 * [value] is always what is on the screen, because the caller sets it in `onFrame`. So a finger that comes down in the middle takes over with no
 * jump, and a new target keeps the place and the speed. `onFrame` sets translation, scale, alpha, rotation or an outline, and nothing that needs a
 * layout.
 *
 * A number that is not finite gets into no motion: with such a speed the value is at its target at once, with such a target it stays where it is, and
 * the completion is called. [jump] and [shift] leave the value alone then.
 *
 * @param restDistance in the unit of the value, half a dp in pixels for a place: the motion is over once the value is this near its target
 *   and moves less than this in a frame, for then nobody sees it any more. Without it the spring runs until it is over by itself.
 */
class SpringDriver(private val ownSpring: Spring, value: Double = 0.0, restDistance: Double? = null) : FrameDriver() {
    /** The value on the screen. */
    var value = if (value.isFinite()) value else 0.0
        private set
    /** Where the running spring ends; [value] at rest. */
    var target = this.value
        private set
    /** The motion stands at its beginning until [release]. */
    var isHeld = false
        private set

    private val rest = restDistance ?: Double.NaN
    private var spring = ownSpring
    private var origin = 0.0
    private var startSpeed = 0.0
    private var length = 0L
    private var waitsForItsFirstFrame = false
    private var showsAllOfItself = false
    private var onFrame: OnFrame? = null
    private var completion: (() -> Unit)? = null

    /** The speed at the last frame, in units a second. */
    val velocity: Double
        get() = if (!isRunning || isHeld) 0.0 else spring.velocity(target - origin, startSpeed, seconds())

    /**
     * Springs from the value on the screen to [target]. While one runs, it turns to the new target from where it is, at the speed it has.
     *
     * Where the person asked for less movement, or [on] cannot be seen, the value jumps to its target and the completion is called before this
     * returns; the caller puts [moveOrCrossfade] around the call.
     *
     * @param velocity the speed to begin with, in units a second: that of the finger that let go. NaN: the one it has.
     * @param since when the value on the screen was the finger's: the time of its last move. A lift that comes after its frame's time brings no new place, so a
     *   spring that began with the lift would show the old one once more. One that is longer ago than two frames of 60 Hz counts for nothing: the finger stood.
     * @param spring for this motion alone, when it is not the driver's own.
     * @param fromFirstFrame the time begins at the first frame after the call, so work of the same turn takes nothing from the start, and a
     *   late frame moves it on by two frames of 60 Hz at most: the whole motion is seen, never cut to its end.
     * @param held the value stands, with a call of [onFrame] for each frame, until [release].
     * @param completion when the spring comes to rest; not when it is stopped or turned.
     * @param onFrame once a frame, and once with the target at the end.
     */
    fun animate(
        to: Double, on: MotionStage, velocity: Double = Double.NaN, spring: Spring = ownSpring, fromFirstFrame: Boolean = false, held: Boolean = false,
        since: Long = Long.MIN_VALUE, completion: (() -> Unit)? = null, onFrame: OnFrame,
    ) {
        val speed = if (velocity.isNaN()) this.velocity else velocity
        this.onFrame = onFrame
        this.completion = completion
        if (!to.isFinite() || !speed.isFinite()) return finish(if (to.isFinite()) to else value)
        if (on.reducesMotion || !on.isShown || (to == value && speed == 0.0)) return finish(to)
        val wasRunning = isRunning
        val now = on.clock.now()
        // One under way goes on from the frame that is on the screen, so the turn costs no time. After a stall that frame is long gone, and one
        // that waits for its release has its beginning still ahead.
        val turns = wasRunning && !isHeld && now - last in 0..LONGEST_STEP
        this.spring = spring
        origin = value
        target = to
        startSpeed = speed
        isHeld = held
        waitsForItsFirstFrame = fromFirstFrame && !wasRunning
        showsAllOfItself = fromFirstFrame
        length = spring.settling(target - origin, speed)
        val fromFinger = since > now - LONGEST_STEP && since < now
        beginAt(if (turns) last else if (fromFinger) since else now, isFresh = !turns)
        begin(on)
    }

    /** Stops where the value is, and returns it. The completion is not called. */
    fun stop(): Double {
        end()
        target = value
        return value
    }

    override fun complete() {
        if (isRunning) finish(target)
    }

    /** Sets the value without a motion, and stops a running one. Nothing is called. */
    fun jump(to: Double) {
        if (!to.isFinite()) return
        stop()
        value = to
        target = to
    }

    /** Lets a held motion go, [after] this many nanoseconds. Called again before it moves, it sets a new beginning. */
    fun release(after: Long = 0) {
        val now = (runningOn ?: return).clock.now()
        if (!isHeld && start <= now) return
        isHeld = false
        beginAt(now + after, isFresh = after == 0L)
    }

    /** Moves the value when the frame it is measured from moved: what is drawn stays, and a running motion goes on at its speed. */
    fun shift(to: Double) {
        if (!to.isFinite()) return
        val by = to - value
        value = to
        if (!isRunning) target = to else {
            origin += by
            target += by
        }
    }

    private fun seconds() = maxOf(0L, last - start) / NANOSECONDS

    override fun step(time: Long) {
        if (isHeld) return show(value)
        if (waitsForItsFirstFrame) {
            waitsForItsFirstFrame = false
            beginAt(time, isFresh = false)
            return show(value)
        }
        val before = last
        // A late frame: the spring's time leaves the stall out.
        if (showsAllOfItself && time - before > LONGEST_STEP) start += time - before - LONGEST_STEP
        last = maxOf(time, start)
        if (last - start >= length) return finish(target)
        val elapsed = seconds()
        val next = origin + spring.value(target - origin, startSpeed, elapsed)
        if (!next.isFinite()) return finish(target)
        // A frame counts for one of 120 Hz at least: two frames at the same time are no rest, and neither is the start of a flick close to its target.
        if (elapsed > 0 && abs(target - next) <= rest && abs(spring.velocity(target - origin, startSpeed, elapsed)) * maxOf(last - before, SHORTEST_FRAME) / NANOSECONDS <= rest) {
            return finish(target)
        }
        show(next)
    }

    private fun show(next: Double) {
        value = next
        onFrame?.show(next)
    }

    private fun finish(at: Double) {
        val show = onFrame
        val ended = completion
        end()
        value = at
        target = at
        show?.show(at)
        ended?.invoke()
    }

    private fun end() {
        leave()
        isHeld = false
        waitsForItsFirstFrame = false
        onFrame = null
        completion = null
    }

    private companion object {
        const val NANOSECONDS = 1e9
        /** The most that a motion moves on in one frame when it shows all of itself: two frames of 60 Hz. */
        const val LONGEST_STEP = 1_000_000_000L / 30
        const val SHORTEST_FRAME = 1_000_000_000L / 120
    }
}
