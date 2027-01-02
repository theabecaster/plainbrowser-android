package com.plainbrowser.ui.designsystem

/**
 * Where a menu stands at its button, in pixels. It lies over the button: from the button's top down where it fits, else from its foot up, else on the side with
 * more room, where its rows scroll. What was held in a list stays to be seen, and there the menu stands beside it, as a popover does. Its middle is the
 * button's, as far as the window's edges allow. The order of the rows is the same on both sides, as the iPhone's bars fix it.
 */
internal class MenuPlacement {
    var left = 0f; private set
    var top = 0f; private set
    var width = 0f; private set
    var height = 0f; private set
    /** The point it grows out of, from its own top left. */
    var pivotX = 0f; private set
    var pivotY = 0f; private set
    var isAbove = false; private set
    /** The side of the card that points at the button. Null: it points at nothing. */
    var pointsFrom: CardSide? = null; private set

    /**
     * @param areaTop to [areaBottom]: the window without what the system and the keyboard cover
     * @param apart from the button, in dp
     * @param edge from the window's edges, in dp
     * @param covers it lies over the button
     * @param asks it points at the button, whose edge its tip touches, and stands over it where it fits
     * @param sideways beside a small button, where it fits there
     * @param flush with this side of the button, and not with its middle
     * @param insideX and [insideY]: what it asks about has this point inside. Without room for all of it over or under the button it points there. Not a number: nothing has
     */
    fun place(
        buttonLeft: Float, buttonTop: Float, buttonRight: Float, buttonBottom: Float, wide: Float, high: Float,
        areaLeft: Float, areaTop: Float, areaRight: Float, areaBottom: Float, density: Float, apart: Float = GAP, edge: Float = GAP, covers: Boolean = false, asks: Boolean = false, sideways: Boolean = false,
        flush: CardSide? = null, insideX: Float = Float.NaN, insideY: Float = Float.NaN,
    ) {
        if (asks && sideways && standsAtTheSide(buttonLeft, buttonTop, buttonRight, buttonBottom, wide, high, areaLeft, areaTop, areaRight, areaBottom, density)) return
        val gap = edge * density
        val off = if (covers) 0f else if (asks) CardOutline.POINTER * density else apart * density
        val side = if (covers) SIDE * density else gap
        width = minOf(wide, areaRight - areaLeft - side * 2).coerceAtLeast(0f)
        val middle = (buttonLeft + buttonRight) / 2
        left = (when (flush) {
            CardSide.Left -> buttonLeft
            CardSide.Right -> buttonRight - width
            else -> middle - width / 2
        }).coerceAtMost(areaRight - side - width).coerceAtLeast(areaLeft + side)
        pivotX = (middle - left).coerceIn(0f, width)
        pointsFrom = null
        if (asks) (CardOutline.LEAST * density).let { pivotX = pivotX.coerceIn(minOf(it, width / 2), maxOf(width - it, width / 2)) }
        // A button behind the keyboard or a bar counts as far as the edge of what is free.
        val above = minOf(if (covers) buttonBottom else buttonTop, areaBottom)
        val below = maxOf(if (covers) buttonTop else buttonBottom, areaTop)
        val under = areaBottom - gap - (below + off)
        val over = above - off - (areaTop + gap)
        if (asks && !insideX.isNaN() && maxOf(under, over) < minOf(high, HIGHEST * density)) {
            place(insideX, insideY, insideX, insideY, wide, high, areaLeft, areaTop, areaRight, areaBottom, density, apart, edge, asks = true)
            // Rather without its pointer than cut.
            if (height < minOf(high, HIGHEST * density)) liesOver(high, areaTop, areaBottom, gap, density)
            return
        }
        isAbove = if (asks) minOf(high, HIGHEST * density) <= over || over > under else minOf(high, HIGHEST * density) > under && over > under
        height = minOf(high, maxOf(under, over), HIGHEST * density)
        top = if (isAbove) above - off - height else below + off
        pivotY = if (covers) ((buttonTop + buttonBottom) / 2 - top).coerceIn(0f, height) else (if (isAbove) height else 0f) + (if (!asks) 0f else if (isAbove) off else -off)
        if (asks) pointsFrom = if (isAbove) CardSide.Bottom else CardSide.Top
        // A button as high as the window: the menu lies over it.
        if (height < minOf(high, LEAST * density)) liesOver(high, areaTop, areaBottom, gap, density)
    }

    private fun liesOver(high: Float, areaTop: Float, areaBottom: Float, gap: Float, density: Float) {
        isAbove = false
        pointsFrom = null
        height = minOf(high, areaBottom - areaTop - gap * 2, HIGHEST * density).coerceAtLeast(0f)
        top = areaTop + (areaBottom - areaTop - height) / 2
        pivotY = height / 2
    }

    /** At the right of what was held, whose top is its own as far as the window allows. [areaTop] to [areaBottom]: without the edges. */
    fun placeAside(from: Float, heldTop: Float, wide: Float, high: Float, areaTop: Float, areaBottom: Float, density: Float) {
        width = wide
        height = minOf(high, areaBottom - areaTop, HIGHEST * density)
        left = from
        top = minOf(heldTop, areaBottom - height).coerceAtLeast(areaTop)
        pivotX = 0f
        pivotY = 0f
        isAbove = false
        pointsFrom = null
    }

    /** As the iPhone's question of a bar's button: its middle is the button's as far as the window allows. */
    private fun standsAtTheSide(
        buttonLeft: Float, buttonTop: Float, buttonRight: Float, buttonBottom: Float, wide: Float, high: Float, areaLeft: Float, areaTop: Float, areaRight: Float, areaBottom: Float, density: Float,
    ): Boolean {
        val pointer = CardOutline.POINTER * density
        val needs = pointer + wide + GAP * density
        val middle = (buttonTop + buttonBottom) / 2
        val least = CardOutline.LEAST * density
        if (buttonRight - buttonLeft >= wide || high > minOf(areaBottom - areaTop, HIGHEST * density) || middle - least < areaTop || middle + least > areaBottom) return false
        val isRight = buttonRight + needs <= areaRight
        if (!isRight && buttonLeft - needs < areaLeft) return false
        width = wide
        height = high
        left = if (isRight) buttonRight + pointer else buttonLeft - pointer - wide
        top = (middle - high / 2).coerceIn(areaTop, areaBottom - high)
        isAbove = false
        pointsFrom = if (isRight) CardSide.Left else CardSide.Right
        pivotX = if (isRight) -pointer else wide + pointer
        pivotY = middle - top
        return true
    }

    private companion object {
        /** In dp, from the button and from the window's edges. */
        const val GAP = 8f
        /** The iPhone's menus keep this from the window's sides. */
        const val SIDE = 12f
        /** A longer list scrolls: the same on the iPhone's smallest and its largest screen. */
        const val HIGHEST = 520f
        /** Less than two rows is no menu. */
        const val LEAST = 96f
    }
}
