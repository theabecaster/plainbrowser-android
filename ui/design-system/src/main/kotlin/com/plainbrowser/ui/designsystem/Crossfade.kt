package com.plainbrowser.ui.designsystem

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Picture
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.time.Duration

/** Makes [changes], which start springs on this view or in it. Where the person asked for less movement they are made at once, inside a crossfade. */
fun View.moveOrCrossfade(changes: () -> Unit) = if (MotionPolicy.reduces) crossfade(changes = changes) else changes()

/**
 * The same for a view that draws as far as [past] pixels below its own edge: the old look and the new one dissolve there too.
 *
 * @param gone after a crossfade: its old look is not seen any more
 */
fun View.moveOrCrossfade(past: Int, gone: () -> Unit, changes: () -> Unit) = if (MotionPolicy.reduces) crossfade(past = past, completion = gone, changes = changes) else changes()

/** Whether the old look of a crossfade is still seen over [area] of this view's window. It lies in an overlay, which no walk through the views finds. */
fun View.isUnderOldLook(area: Rect): Boolean = OldView.isOver(this, area)

/**
 * Makes [changes] at once and dissolves how this view looked into how it looks now: half way through, half of each is seen. Nothing in it moves.
 * The new contents take touches from the first frame. One that starts during another goes on from what is on the screen.
 *
 * While the private shield goes ([MotionPolicy.holdCrossfades]) the changes are made and nothing else: no picture is taken.
 *
 * What is drawn on a surface of its own, a video or the page of an engine that has one, is not in the picture: such a page brings its own.
 */
fun View.crossfade(
    duration: Duration = Motion.crossfadeDuration, clock: FrameClock = DisplayClock, completion: (() -> Unit)? = null, past: Int = 0, changes: () -> Unit,
) = crossfades.run(this, duration, clock, { OldView.of(this, past) }, completion, changes)

internal val crossfades by lazy(LazyThreadSafetyMode.NONE) {
    val main = Handler(Looper.getMainLooper())
    Crossfades(MomentHold(System::nanoTime) { main.post(it) }) { host, old, clock -> ViewStage(host as View, (old as OldView).view, clock = clock) }
}

/** How something looked, over how it looks now. */
internal interface OldLook {
    /** So much of what is seen is the old look, and the rest is the new one. */
    fun show(share: Double)
    fun remove()
}

/** The crossfades under way, one for each host. Main thread only. */
internal class Crossfades(private val moment: MomentHold, private val stageOf: (host: Any, old: OldLook, clock: FrameClock) -> MotionStage) {
    private val running = mutableMapOf<Any, CurveDriver>()

    val isHeld get() = moment.isOn

    /** [picture] gives how the host looks now, or null where it cannot be seen. */
    fun run(host: Any, duration: Duration, clock: FrameClock, picture: () -> OldLook?, completion: (() -> Unit)?, changes: () -> Unit) {
        // With what is left of a fade under way. Only then does that one end.
        val old = if (isHeld) null else picture()
        running[host]?.complete()
        if (old == null) {
            changes()
            completion?.invoke()
            return
        }
        val fade = CurveDriver()
        running[host] = fade
        old.show(1.0)
        changes()
        fade.run(duration, Motion.crossfade.curve, stageOf(host, old, clock), completion = {
            if (running[host] === fade) running -= host
            old.remove()
            completion?.invoke()
        }) { old.show(1 - it) }
        // The moment began inside the changes.
        if (isHeld) fade.complete()
    }

    fun hold(duration: Duration) {
        moment.start(duration)
        for (fade in running.values.toList()) fade.complete()
    }
}

/**
 * On from [start], through the work of the turn that started it however long that takes, and for a time after the main thread is free again. A time, not
 * a flag, so it always ends: no animation, view or window has to report anything.
 */
internal class MomentHold(private val now: () -> Long, private val afterThisTurn: (() -> Unit) -> Unit) {
    private var until = Long.MIN_VALUE
    private var turns = 0

    val isOn get() = turns > 0 || now() < until

    fun start(duration: Duration) {
        turns++
        afterThisTurn {
            turns--
            until = maxOf(until, now() + duration.inWholeNanoseconds)
        }
    }
}

/** The nearest one, [from] itself first, that [covers] what lies behind it. */
internal fun <T : Any> nearestGround(from: T, around: (T) -> T?, covers: (T) -> Boolean): T? = generateSequence(from, around).firstOrNull(covers)

/**
 * The old look in a view of its own, in the overlay of a group. The picture is a list of drawing commands and no bitmap: nothing is painted for it on the
 * main thread, and what the views do next does not change it. A frame of the fade changes this view alone; the host is not drawn again.
 *
 * It is taken of the nearest group around the host with an opaque ground, as far as the host reaches. Opaque over the new look, its alpha alone makes
 * a true dissolve. Where nothing around is opaque both looks are weighed in a layer of the host's own.
 */
private class OldView(private val group: ViewGroup, area: Rect, isOverGround: Boolean) : OldLook {
    private val picture = Picture()
    val view: Drawn = if (isOverGround) Covering(group, picture) else Blending(group, picture)
    /** In the group, as it is seen. */
    private val place = Rect(area)

    /** Of the host, while both looks are weighed: what lies behind it must stay out of that. */
    private val makesLayer = !isOverGround && group.layerType == View.LAYER_TYPE_NONE

    init {
        val canvas = picture.beginRecording(area.width(), area.height())
        canvas.translate(-area.left.toFloat(), -area.top.toFloat())
        canvas.clipRect(area)
        canvas.translate(-group.scrollX.toFloat(), -group.scrollY.toFloat())
        // Android paints a layer inside a recording into a bitmap of the main memory, and ends the app where a bitmap of the graphics chip lies in it.
        for (old in covering) old.setLayerType(View.LAYER_TYPE_NONE, null)
        group.draw(canvas)
        if (view is Covering) covering += view
        // Painted once by the graphics chip, and only its alpha changes.
        for (old in covering) old.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        picture.endRecording()
        if (makesLayer) group.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        area.offset(group.scrollX, group.scrollY)
        view.layout(area.left, area.top, area.right, area.bottom)
        group.overlay.add(view)
        shown += this
    }

    override fun show(share: Double) = view.show(share.toFloat())

    override fun remove() {
        shown -= this
        group.overlay.remove(view)
        covering -= view
        if (makesLayer) group.setLayerType(View.LAYER_TYPE_NONE, null)
    }

    abstract class Drawn(group: ViewGroup, protected val picture: Picture) : View(group.context) {
        abstract fun show(share: Float)
    }

    @SuppressLint("ViewConstructor")
    private class Covering(group: ViewGroup, picture: Picture) : Drawn(group, picture) {
        override fun show(share: Float) { alpha = share }

        /** Into the recording of another fade a picture with bitmaps of the graphics chip goes only as one such bitmap. */
        override fun onDraw(canvas: Canvas) {
            if (canvas.isHardwareAccelerated || !picture.requiresHardwareAcceleration()) canvas.drawPicture(picture) else canvas.drawBitmap(Bitmap.createBitmap(picture), 0f, 0f, null)
        }
    }

    /** New look times its share, and the old one times the rest on top: the sum, also where both let something through. */
    @SuppressLint("ViewConstructor")
    private class Blending(group: ViewGroup, picture: Picture) : Drawn(group, picture) {
        private val new = Paint().apply { blendMode = BlendMode.DST_IN }
        private val old = Paint().apply { blendMode = BlendMode.PLUS }

        override fun show(share: Float) {
            old.alpha = Math.round(share * 255)
            new.alpha = 255 - old.alpha
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val right = width.toFloat()
            val bottom = height.toFloat()
            canvas.drawRect(0f, 0f, right, bottom, new)
            canvas.saveLayer(0f, 0f, right, bottom, old)
            canvas.drawPicture(picture)
            canvas.restore()
        }
    }

    companion object {
        /** The old looks of the fades under way. */
        private val covering = mutableSetOf<View>()
        private val shown = mutableSetOf<OldView>()

        fun isOver(view: View, area: Rect) = shown.any { old ->
            old.group.rootView === view.rootView && IntArray(2).also(old.group::getLocationInWindow).let { (x, y) -> Rect.intersects(area, Rect(old.place).apply { offset(x, y) }) }
        }

        fun of(host: View, past: Int): OldView? {
            if (!ViewStage(host).isShown || host.width == 0 || host.height == 0) return null
            // Only a group can hold a view over itself.
            val own = host as? ViewGroup ?: host.parent as? ViewGroup ?: return null
            val ground = nearestGround(own, { it.parent as? ViewGroup }, { it.isOpaque && it.alpha == 1f })
            val group = ground ?: own
            val place = RectF(0f, 0f, host.width.toFloat(), host.height.toFloat() + past)
            val matrix = Matrix()
            host.transformMatrixToGlobal(matrix)
            group.transformMatrixToLocal(matrix)
            matrix.mapRect(place)
            val area = Rect(floor(place.left).toInt(), floor(place.top).toInt(), ceil(place.right).toInt(), ceil(place.bottom).toInt())
            if (!area.intersect(0, 0, group.width, group.height)) return null
            return OldView(group, area, isOverGround = ground != null)
        }
    }
}
