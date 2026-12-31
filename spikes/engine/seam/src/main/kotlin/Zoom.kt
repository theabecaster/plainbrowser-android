package com.plainbrowser.spike.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** Where a page's view shows, in pixels of the pane. [radius]: of its corners, as seen. */
data class PanePlace(val left: Float, val top: Float, val width: Float, val height: Float, val radius: Float) {
    fun toward(to: PanePlace, part: Float): PanePlace {
        fun between(a: Float, b: Float) = a + (b - a) * part
        return PanePlace(between(left, to.left), between(top, to.top), between(width, to.width), between(height, to.height), maxOf(0f, between(radius, to.radius)))
    }
}

/** What a view of a fixed size needs to show there: moved, scaled from its upper left corner, and cut below [height] with corners of [radius], both in the view's own pixels. */
data class Transform(val left: Float, val top: Float, val scale: Float, val height: Float, val radius: Float)

/** Always numbers: a view without a size yet, or one that shows nowhere, has no rows. Android ends an app that scales a view by a number that is none. */
fun PanePlace.of(viewWidth: Float, viewHeight: Float): Transform {
    if (viewWidth <= 0 || width <= 0) return Transform(left, top, if (viewWidth <= 0) 1f else 0f, 0f, 0f)
    val scale = width / viewWidth
    return Transform(left, top, scale, minOf(viewHeight, height / scale), radius / scale)
}

/** A frame of a motion: where the page shows, and whether that is its end. */
class Moved(val shown: PanePlace, val isOver: Boolean)

/** The ways of probe 3 over a page of this size. */
class MovePlan private constructor(private val width: Float, private val height: Float, density: Float) {
    val whole = PanePlace(0f, 0f, width, height, 0f)

    /** Where each kind ends: a card at the left, a third of the pane wide and 1.4 times as high as wide; the page further down; the page with round corners. */
    private val ends = mapOf("zoom" to PanePlace(16 * density, height * 0.35f, width * 0.33f, width * 0.33f * 1.4f, 10 * density), "move" to whole.copy(top = height * 0.4f), "corners" to whole.copy(radius = 32 * density))

    /** [after]: seconds since the first frame. */
    fun at(kind: String, isBack: Boolean, after: Float, seconds: Float = 0.3f): Moved {
        val far = ends.getValue(kind)
        val (from, to) = if (isBack) far to whole else whole to far
        val spring = ZoomSpring(seconds, 0.1f)
        return if (spring.isOver(after, height)) Moved(to, true) else Moved(from.toward(to, spring.at(after)), false)
    }

    fun of(shown: PanePlace) = shown.of(width, height)

    companion object {
        /** Null while the page has no size: before its first layout there is nothing to move. */
        fun of(width: Int, height: Int, density: Float) = if (width > 0 && height > 0) MovePlan(width.toFloat(), height.toFloat(), density) else null
    }
}

/** From 0 to 1 as the iPhone's `Spring(duration:bounce:)` goes, with a bounce from 0 up to 1, without a speed at its start. */
class ZoomSpring(seconds: Float, bounce: Float) {
    private val stiffness = 2 * PI.toFloat() / seconds
    private val damping = 1 - bounce

    fun at(after: Float): Float {
        val fall = exp(-damping * stiffness * after)
        if (damping >= 1) return 1 - (1 + stiffness * after) * fall
        val swing = stiffness * sqrt(1 - damping * damping)
        return 1 - fall * (cos(swing * after) + damping * stiffness / swing * sin(swing * after))
    }

    /** Nothing on a way of [pixels] is half a pixel from its end any more, now or later. */
    fun isOver(after: Float, pixels: Float): Boolean {
        val most = if (damping >= 1) 1 + stiffness * after else 1 / sqrt(1 - damping * damping)
        return abs(pixels) * most * exp(-damping * stiffness * after) < 0.5f
    }
}
