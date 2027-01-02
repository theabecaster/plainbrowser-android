package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.signposts.Interval
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.ui.designsystem.ColorCycle
import com.plainbrowser.ui.designsystem.CurveDriver
import com.plainbrowser.ui.designsystem.Curve
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PullInk
import com.plainbrowser.ui.designsystem.SpringDriver
import com.plainbrowser.ui.designsystem.ViewStage
import com.plainbrowser.ui.designsystem.followLook
import com.plainbrowser.ui.designsystem.moveOrCrossfade
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The arrow in the gap over a pulled page. A frame of a pull looks its colour up and draws an arc: no sums of colours, no path, no object. With less movement it
 * has one colour and does not turn.
 */
@SuppressLint("ViewConstructor")
internal class PullArrow(context: Context) : View(context) {
    private enum class State { Away, Pulled, Armed, Turning }

    private val density = resources.displayMetrics.density
    private val disc = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = LINE
    }
    private val head = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 1f
    }
    private val tip = tip()
    private var look = Look.of(context)
    private var cycle = cycle()
    private var state = State.Away
    private var fraction = 0.0
    private val stage = ViewStage(this)
    private val leaves = SpringDriver(Motion.quick)
    private val rests = SpringDriver(Motion.quick, restDistance = 0.5)
    private val turns = CurveDriver()
    private var turning = Interval.None
    private val longest = Runnable(::ended)

    val isTurning get() = state == State.Turning

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        alpha = 0f
        followLook {
            look = it
            cycle = cycle()
            color()
        }
    }

    /** @param distance how far the page is pulled, in dp. */
    fun follow(distance: Double) {
        if (isTurning) return
        if (state == State.Away) {
            leaves.stop()
            // It may still have turned as it left.
            turns.stop()
            rotation = 0f
            state = State.Pulled
        }
        fraction = (distance / FixedChoices.pullToRefreshThreshold).coerceIn(0.0, 1.0)
        alpha = (fraction / SEEN).coerceAtMost(1.0).toFloat()
        // Half way down the gap, and never above its place.
        translationY = ((distance - SIZE) / 2).coerceAtLeast(0.0).toFloat() * density
        color()
    }

    /** In one frame with what is felt. */
    fun arm(isArmed: Boolean) {
        if (isTurning) return
        state = if (isArmed) State.Armed else State.Pulled
        color()
    }

    /** Let go while it is armed: it turns until the page is there, and no longer than [FixedChoices.pullSpinnerLongest]. */
    fun turn() {
        if (isTurning) return
        // That of a pull before may still fade.
        leaves.stop()
        state = State.Turning
        turning = Signposter.begin(Signposts.pullRefreshing)
        fraction = 1.0
        color()
        rests.jump(translationY.toDouble())
        moveOrCrossfade {
            alpha = 1f
            rests.animate(0.0, stage) { translationY = it.toFloat() }
        }
        if (!MotionPolicy.reduces) turnOnce()
        postDelayed(longest, FixedChoices.pullSpinnerLongest.inWholeMilliseconds)
    }

    private fun turnOnce(): Unit = turns.run(Motion.pullTurn, Curve.Linear, stage, completion = { if (isTurning && isShown) turnOnce() else rotation = 0f }) { rotation = (360 * it).toFloat() }

    /** The page is there, or nothing came. */
    fun ended() {
        if (!isTurning) return
        removeCallbacks(longest)
        Signposter.end(Signposts.pullRefreshing, turning)
        state = State.Pulled
        leave()
    }

    /** Let go before it was armed, or another page came. */
    fun leave() {
        if (isTurning || state == State.Away) return
        state = State.Away
        leaves.jump(alpha.toDouble())
        moveOrCrossfade {
            leaves.animate(0.0, stage, completion = {
                turns.stop()
                rotation = 0f
                color()
            }) { alpha = it.coerceIn(0.0, 1.0).toFloat() }
        }
    }

    /** A load goes on while nobody looks, and the arrow does not. */
    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && isTurning && !turns.isRunning && !MotionPolicy.reduces) turnOnce()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        val _ = removeCallbacks(longest)
        if (isTurning) Signposter.end(Signposts.pullRefreshing, turning)
        state = State.Away
        for (motion in listOf(leaves, rests)) { val _ = motion.stop() }
        turns.stop()
        rotation = 0f
        alpha = 0f
    }

    private fun color() {
        val isFull = state == State.Armed || state == State.Turning
        // One that fades keeps the colours it had.
        if (state == State.Away && alpha > 0) return
        disc.color = (if (isFull) PullInk.fill else Palette.surface)[look]
        val ink = when {
            isFull -> Color.WHITE
            MotionPolicy.reduces -> PullInk.rest[look]
            else -> cycle.color(ColorCycle.phase(fraction, FixedChoices.pullTintTurns))
        }
        arc.color = ink
        head.color = ink
        invalidate()
    }

    /** There and back: coral never goes straight into mint, which is grey half way. */
    private fun cycle(): ColorCycle {
        val stops = PullInk.cycle(look)
        return ColorCycle(stops + stops.reversed().drop(1).dropLast(1), look, if (look.isDark) 0.74..1.0 else 0.0..0.62)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = (SIZE * density).toInt().let { setMeasuredDimension(it, it) }

    override fun onDraw(canvas: Canvas) {
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(density, density)
        canvas.drawCircle(0f, 0f, SIZE / 2, disc)
        val open = 1 - (LEAST + (1 - LEAST) * fraction.toFloat())
        canvas.drawArc(-RADIUS, -RADIUS, RADIUS, RADIUS, FROM, SWEEP * (1 - open), false, arc)
        canvas.rotate(-open * SWEEP)
        canvas.drawPath(tip, head)
    }

    override fun hasOverlappingRendering() = true

    private companion object {
        const val SIZE = 36f
        const val RADIUS = 6.5f
        const val LINE = 2.25f
        /** Between the arc's two ends, in radians. */
        const val GAP = 0.9
        const val DEGREES = 180 / PI
        const val FROM = (-90 + GAP / 2 * DEGREES).toFloat()
        const val SWEEP = (360 - GAP * DEGREES).toFloat()
        /** So much of the arc is there as the pull begins. */
        const val LEAST = 0.12f
        /** At this share of the way the arrow is seen whole. */
        const val SEEN = 0.4

        /** Over the end of the whole arc, its point along the circle. */
        fun tip(): Path {
            val end = -PI / 2 - GAP / 2
            val along = -sin(end) to cos(end)
            fun Path.to(ahead: Double, aside: Double, isFirst: Boolean = false) {
                val x = (RADIUS + aside) * cos(end) + ahead * along.first
                val y = (RADIUS + aside) * sin(end) + ahead * along.second
                if (isFirst) moveTo(x.toFloat(), y.toFloat()) else lineTo(x.toFloat(), y.toFloat())
            }
            return Path().apply {
                to(2.76, 0.0, isFirst = true)
                to(-1.84, 3.4)
                to(-1.84, -3.4)
                close()
            }
        }
    }
}
