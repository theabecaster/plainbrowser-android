package com.plainbrowser.ui.designsystem

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.helpPlaceMarkScalesBelow
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The mark on a place that a help card opened (DesignSystem/PlaceMark.swift; docs/plan/03, 2.9.20): the place comes into view, then pulses once, out to
 * [Motion.pulseScale] and back, with the wash of a pressed row coming in and fading. Never a loop. Where the person asked for less movement nothing
 * scales: the wash alone. TalkBack moves to the place and reads it. A finger goes through to the place itself.
 */
object PlaceMark {
    /**
     * @param wanted false once the mark is no longer asked for (a newer Open): asked before the way there and after it
     * @param marked true as the pulse begins; false, and no pulse, when the place is not in a window, not wanted, or still out of view
     */
    fun show(target: View, wanted: () -> Boolean = { true }, marked: (Boolean) -> Unit = {}) = reveal(target, wanted) { isInView ->
        if (isInView) pulse(target, scales = !isTooWide(target))
        marked(isInView)
    }

    /** Brings [target] into view in the nearest container that scrolls. In view already: at once. */
    fun reveal(target: View, wanted: () -> Boolean = { true }, done: (Boolean) -> Unit) {
        if (!target.isAttachedToWindow || !wanted()) return done(false)
        val container = scroller(target)
        val by = container?.let { way(target, it) }
        if (container == null || by == null || (by.first == 0 && by.second == 0)) return done(isInView(target))
        Travel(container, by.first, by.second) { done(target.isAttachedToWindow && wanted() && isInView(target)) }.go()
    }

    /** In view: shown, with everything it sits in, and at least half of it inside all that clips it. */
    fun isInView(target: View): Boolean {
        if (!target.isAttachedToWindow || target.windowVisibility != View.VISIBLE || !target.isShown) return false
        if (generateSequence(target) { it.parent as? View }.any { it.alpha < LEAST_INK }) return false
        val seen = Rect()
        if (!target.getGlobalVisibleRect(seen)) return false
        return PlaceSight.isSeen(target.width.toFloat(), target.height.toFloat(), seen.width().toFloat(), seen.height().toFloat())
    }

    /** A row as wide as its card would grow past the card's margins: it keeps the wash alone. */
    fun isTooWide(target: View): Boolean {
        val container = scroller(target)?.width ?: target.rootView.width
        return PlaceSight.isTooWide(target.width.toFloat(), container.toFloat(), FixedChoices.helpPlaceMarkScalesBelow)
    }

    /** The pulse alone, on a place already in view. A second one goes on from what the first shows. */
    fun pulse(target: View, scales: Boolean = true) {
        val mark = target.getTag(R.id.plain_pulse) as ViewPulse? ?: ViewPulse(target).also { target.setTag(R.id.plain_pulse, it) }
        mark.play(scales)
        val accessibility = target.context.getSystemService(AccessibilityManager::class.java)
        if (accessibility.isTouchExplorationEnabled) target.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
    }

    private fun scroller(target: View): ViewGroup? = generateSequence(target.parent as? ViewGroup) { it.parent as? ViewGroup }
        .firstOrNull { it.canScrollVertically(1) || it.canScrollVertically(-1) || it.canScrollHorizontally(1) || it.canScrollHorizontally(-1) }

    /** How far [container] has to scroll for [target], across and down. */
    private fun way(target: View, container: ViewGroup): Pair<Int, Int> {
        val place = Rect(0, 0, target.width, target.height)
        container.offsetDescendantRectToMyCoords(target, place)
        place.offset(-container.scrollX, -container.scrollY)
        val across = PlaceSight.scroll(place.left.toFloat(), place.right.toFloat(), container.paddingLeft.toFloat(), (container.width - container.paddingRight).toFloat())
        val down = PlaceSight.scroll(place.top.toFloat(), place.bottom.toFloat(), container.paddingTop.toFloat(), (container.height - container.paddingBottom).toFloat())
        return across.roundToInt() to down.roundToInt()
    }

    private const val LEAST_INK = 0.01f
}

/** What of a place is seen, and how far a list has to go for it. */
internal object PlaceSight {
    fun isSeen(width: Float, height: Float, seenWidth: Float, seenHeight: Float) = width > 0 && height > 0 && seenWidth >= width / 2 && seenHeight >= height / 2

    fun isTooWide(width: Float, container: Float, fraction: Double) = container <= 0 || width >= container * fraction

    /** 0 where [start] to [end] is within [from] to [to], or passes it by a pixel; else what brings it to the middle. */
    fun scroll(start: Float, end: Float, from: Float, to: Float) = if (start + 1 >= from && end - 1 <= to) 0f else (start + end) / 2 - (from + to) / 2
}

/** One way of a list, on [Motion.content]. The list itself holds it at its ends. */
private class Travel(private val container: ViewGroup, private val across: Int, private val down: Int, private val done: () -> Unit) {
    private val way = SpringDriver(Motion.content, restDistance = 0.5 / maxOf(abs(across), abs(down), 1))
    private var goneAcross = 0
    private var goneDown = 0

    fun go() = way.animate(1.0, ViewStage(container), completion = done) { share ->
        val x = (across * share).roundToInt()
        val y = (down * share).roundToInt()
        container.scrollBy(x - goneAcross, y - goneDown)
        goneAcross = x
        goneDown = y
    }
}

/** One pulse: the wash in on `quick` and out on `content`, the size out on `quick` and back on `zoomReturn`. */
internal class Pulse(stage: MotionStage, private val setWash: (Float) -> Unit, private val setScale: (Float) -> Unit, private val ended: () -> Unit) {
    private val scaling = stage
    // Ink moves nothing: it comes and goes on its own springs also where the person asked for less movement.
    private val washing = object : MotionStage by stage { override val reducesMotion get() = false }
    private val wash = SpringDriver(Motion.quick, restDistance = LEAST_INK)
    private val scale = SpringDriver(Motion.quick, value = 1.0, restDistance = LEAST_SCALE)

    fun play(scales: Boolean) {
        val grows = scales && !scaling.reducesMotion
        // An earlier pulse's growth goes back from where it is.
        if (grows) grow(Motion.pulseScale, Motion.quick) { comeBack() } else if (scale.value != 1.0) comeBack()
        tint(1.0, Motion.quick) { tint(0.0, Motion.content, ::endOnce) }
    }

    private fun comeBack() = grow(1.0, Motion.zoomReturn, ::endOnce)
    private fun grow(to: Double, spring: Spring, then: () -> Unit) = scale.animate(to, scaling, spring = spring, completion = then) { setScale(it.toFloat()) }
    private fun tint(to: Double, spring: Spring, then: () -> Unit) = wash.animate(to, washing, spring = spring, completion = then) { setWash(it.toFloat().coerceIn(0f, 1f)) }

    private fun endOnce() { if (!wash.isRunning && !scale.isRunning) ended() }

    private companion object {
        const val LEAST_INK = 0.004
        const val LEAST_SCALE = 0.0005
    }
}

/** A pulse on a view. The size it had is the one it gets back, also when a second pulse comes in the middle of the first. */
private class ViewPulse(private val target: View) : View.OnLayoutChangeListener {
    private val wash = Wash()
    private var restX = 1f
    private var restY = 1f
    private var isPlaying = false
    private val pulse = Pulse(ViewStage(target), { wash.setInk(it) }, ::scaleTo, ::end)

    fun play(scales: Boolean) {
        if (!isPlaying) {
            isPlaying = true
            restX = target.scaleX
            restY = target.scaleY
            fit()
            target.overlay.add(wash)
            target.addOnLayoutChangeListener(this)
        }
        wash.color = Palette.pressed[Look.of(target.context)]
        pulse.play(scales)
    }

    private fun fit() {
        val outline = Outline()
        target.outlineProvider?.getOutline(target, outline)
        wash.corner = PlaceCorner.of(outline.radius, target.height.toFloat(), target.resources.displayMetrics.density)
        wash.setBounds(0, 0, target.width, target.height)
    }

    /** The window took another size, or the phone was unfolded. */
    override fun onLayoutChange(view: View, left: Int, top: Int, right: Int, bottom: Int, oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int) = fit()

    private fun scaleTo(scale: Float) {
        target.scaleX = restX * scale
        target.scaleY = restY * scale
    }

    private fun end() {
        isPlaying = false
        target.removeOnLayoutChangeListener(this)
        target.overlay.remove(wash)
        target.setTag(R.id.plain_pulse, null)
    }

    private class Wash : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var ink = 0f
        var corner = 0f
        var color = 0

        fun setInk(ink: Float) {
            this.ink = ink
            invalidateSelf()
        }

        override fun draw(canvas: Canvas) {
            paint.color = color
            paint.alpha = ((color ushr 24) * ink).roundToInt()
            val area = bounds
            canvas.drawRoundRect(area.left.toFloat(), area.top.toFloat(), area.right.toFloat(), area.bottom.toFloat(), corner, corner, paint)
        }

        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit
        @Deprecated("Android asks it no more") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}

/** The corner of a mark: its place's own, or [Radius.large] where that has none. */
internal object PlaceCorner {
    fun of(own: Float, height: Float, density: Float) = minOf(if (own > 0) own else Radius.large * density, height / 2)
}
