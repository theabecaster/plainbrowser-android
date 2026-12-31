package com.plainbrowser.ui.designsystem

import android.graphics.Path
import com.plainbrowser.core.browsercore.FixedChoices
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan

/**
 * A popover's card and its arrow as one closed shape (PaperPopoverBackground.swift), in pixels: round corners that sit concentric with the cards inside, and an arrow
 * with soft shoulders and tip. Near a corner, that corner rounds less; closer still, the arrow's side runs straight on into the card's.
 */
internal object PopoverShape {
    /** In dp. */
    const val CORNER = Radius.large + Spacing.l

    /** One round corner: it leaves the edge at [fromX], [fromY], bends round [x], [y] and ends at [toX], [toY]. A circle's arc is a conic of this [weight]. */
    class Bend(val fromX: Double, val fromY: Double, val x: Double, val y: Double, val toX: Double, val toY: Double, val weight: Double)

    private class Corner(val x: Double, val y: Double, val radius: Double)

    /**
     * The corners, going round with the clock from the one after the start of the arrow's edge; upside down against it.
     *
     * @param height with the arrow
     * @param tip where the arrow points, from the left edge
     * @param isAbove the popover stands over its button: the arrow is at its foot
     */
    fun bends(width: Double, height: Double, tip: Double, isAbove: Boolean, density: Double): List<Bend> {
        val arrow = FixedChoices.pageSheetPopoverArrow
        val high = arrow.height * density
        val half = arrow.base * density / 2
        val shoulder = arrow.shoulder * density
        val point = arrow.tip * density
        val round = CORNER * density
        val center = tip.coerceIn(point + density, width - point - density)
        val before = center - half
        val after = width - center - half
        val corners = buildList {
            if (before >= shoulder + 2 * density) {
                add(Corner(0.0, high, minOf(round, before - shoulder)))
                add(Corner(before, high, shoulder))
            } else add(Corner(0.0, high * center / half, shoulder))
            add(Corner(center, 0.0, point))
            if (after >= shoulder + 2 * density) {
                add(Corner(center + half, high, shoulder))
                add(Corner(width, high, minOf(round, after - shoulder)))
            } else add(Corner(width, high * (width - center) / half, shoulder))
            add(Corner(width, height, round))
            add(Corner(0.0, height, round))
        }.map { if (isAbove) Corner(it.x, height - it.y, it.radius) else it }
        return corners.indices.map { at -> bend(corners[(at + corners.size - 1) % corners.size], corners[at], corners[(at + 1) % corners.size]) }
    }

    private fun bend(before: Corner, corner: Corner, after: Corner): Bend {
        val inLength = hypot(before.x - corner.x, before.y - corner.y)
        val outLength = hypot(after.x - corner.x, after.y - corner.y)
        val inX = (before.x - corner.x) / inLength
        val inY = (before.y - corner.y) / inLength
        val outX = (after.x - corner.x) / outLength
        val outY = (after.y - corner.y) / outLength
        val half = acos((inX * outX + inY * outY).coerceIn(-1.0, 1.0)) / 2
        val way = corner.radius / tan(half)
        return Bend(corner.x + inX * way, corner.y + inY * way, corner.x, corner.y, corner.x + outX * way, corner.y + outY * way, sin(half))
    }

    fun draw(into: Path, width: Int, height: Int, tip: Float, isAbove: Boolean, density: Float) {
        into.rewind()
        bends(width.toDouble(), height.toDouble(), tip.toDouble(), isAbove, density.toDouble()).forEachIndexed { at, bend ->
            if (at == 0) into.moveTo(bend.fromX.toFloat(), bend.fromY.toFloat()) else into.lineTo(bend.fromX.toFloat(), bend.fromY.toFloat())
            into.conicTo(bend.x.toFloat(), bend.y.toFloat(), bend.toX.toFloat(), bend.toY.toFloat(), bend.weight.toFloat())
        }
        into.close()
    }
}
