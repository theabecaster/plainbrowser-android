package com.plainbrowser.ui.tabgallery

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.core.browsercore.ThresholdLatch
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.MotionStage
import com.plainbrowser.ui.designsystem.SpringDriver
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** The rules of the swipe up that closes a card (`CardSwipe`). Ways and speeds are down the card, in its own dp and dp in a second: up is negative. */
internal object CardSwipe {
    private const val CLOSE_SHARE = 0.4
    /** A flick up this fast closes from any height. */
    private const val CLOSE_SPEED = 500.0
    /** One that goes down faster than this keeps the card, wherever it is. */
    private const val KEEP_SPEED = 300.0
    private const val SLOWING = 0.99
    private const val GIVE = 0.55
    /** Up within 60 degrees of straight up, since a thumb swipes in an arc. Down an even half: there a card only gives a little. */
    private const val UP_SLOPE = 0.577

    fun isLift(across: Double, down: Double) = if (down < 0) -down > abs(across) * UP_SLOPE else down > abs(across)

    /** From here up it closes when it is let go at rest. */
    fun closeLine(height: Double) = height * CLOSE_SHARE

    fun closes(offset: Double, speed: Double, height: Double) = when {
        speed < -CLOSE_SPEED -> true
        speed > KEEP_SPEED -> false
        else -> offset + speed / 1_000 * SLOWING / (1 - SLOWING) < -closeLine(height)
    }

    /** Where the card shows for a finger that has gone so far: with it upward, less and less downward. */
    fun offset(way: Double, height: Double) = if (way <= 0 || height <= 0) way else (1 - 1 / (way * GIVE / height + 1)) * height

    /** The finger's way for a card that shows there. */
    fun way(offset: Double, height: Double) =
        if (offset <= 0 || height <= 0) offset else (1 / (1 - min(offset / height, 0.999)) - 1) * height / GIVE
}

/**
 * One card under a finger, and on its way back from it (CardDrag.swift). It can be caught again on the way.
 *
 * @param height of the card's page
 * @param onFrame after [offset] moved by itself
 */
internal class CardLift(private val height: Double, private val onFrame: () -> Unit) {
    private val driver = SpringDriver(Motion.cardReturn, restDistance = 0.5)
    private val latch = ThresholdLatch(CardSwipe.closeLine(height), FixedChoices.hapticThresholdHysteresis)
    private var from = 0.0
    private var takeUp = 0.0

    /** Where the card shows beside its place. */
    val offset get() = driver.value
    /** Of the finger that let it go to be closed. */
    var speed = 0.0
        private set

    /** @param way the finger's, by which its direction was found: the card pays it back little by little and does not jump */
    fun begin(way: Double) {
        from = CardSwipe.way(driver.stop(), height)
        takeUp = way
        driver.jump(shown(way))
        latch.sync(-offset)
    }

    /** @return what is felt: the card has crossed the line from which it closes, or came back over it */
    fun drag(way: Double): HapticKind? {
        driver.jump(shown(way))
        return latch.update(-offset)
    }

    private fun shown(way: Double) = CardSwipe.offset(from + way - takeUp * max(0.0, 1 - abs(way - takeUp) / TAKE_UP), height)

    /** Whether the card closes: then it stays where it is, for the throw. */
    fun letGo(speed: Double): Boolean {
        this.speed = speed
        return CardSwipe.closes(offset, speed, height)
    }

    /** Back to its place. @return what is felt: it was past the line */
    fun goBack(speed: Double, on: MotionStage, done: () -> Unit): HapticKind? {
        val wasArmed = latch.isArmed
        latch.reset()
        this.speed = 0.0
        driver.animate(0.0, on, velocity = speed, completion = done) { onFrame() }
        return if (wasArmed) HapticKind.Selection else null
    }

    fun end() { val _ = driver.stop() }

    private companion object {
        const val TAKE_UP = 12.0
    }
}
