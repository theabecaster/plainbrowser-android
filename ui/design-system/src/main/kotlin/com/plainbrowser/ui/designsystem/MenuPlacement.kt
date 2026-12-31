package com.plainbrowser.ui.designsystem

/**
 * Where a menu stands at its button, in pixels: under it where it fits, else over it, else on the side with more room, where its rows scroll. Its middle
 * is the button's, as far as the window's edges allow. The order of the rows is the same on both sides, as the iPhone's bars fix it.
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

    /**
     * @param areaTop to [areaBottom]: the window without what the system and the keyboard cover
     * @param apart from the button, in dp
     */
    fun place(
        buttonLeft: Float, buttonTop: Float, buttonRight: Float, buttonBottom: Float, wide: Float, high: Float,
        areaLeft: Float, areaTop: Float, areaRight: Float, areaBottom: Float, density: Float, apart: Float = GAP,
    ) {
        val gap = GAP * density
        val off = apart * density
        width = minOf(wide, areaRight - areaLeft - gap * 2)
        val middle = (buttonLeft + buttonRight) / 2
        left = (middle - width / 2).coerceIn(areaLeft + gap, areaRight - gap - width)
        pivotX = (middle - left).coerceIn(0f, width)
        // A button behind the keyboard or a bar counts as far as the edge of what is free.
        val above = minOf(buttonTop, areaBottom)
        val below = maxOf(buttonBottom, areaTop)
        val under = areaBottom - gap - (below + off)
        val over = above - off - (areaTop + gap)
        val most = areaBottom - areaTop - gap * 2
        isAbove = high > under && over > under
        height = minOf(high, maxOf(under, over))
        top = if (isAbove) above - off - height else below + off
        pivotY = if (isAbove) height else 0f
        // A button as high as the window: the menu lies over it.
        if (height < minOf(high, LEAST * density)) {
            isAbove = false
            height = minOf(high, most)
            top = areaTop + (areaBottom - areaTop - height) / 2
            pivotY = height / 2
        }
    }

    private companion object {
        /** In dp, from the button and from the window's edges. */
        const val GAP = 8f
        /** Less than two rows is no menu. */
        const val LEAST = 96f
    }
}
