package com.plainbrowser.ui.designsystem

/**
 * Where something high that was held stands while its menu is open, in pixels. It grows a little, and stays if the menu fits under or over it; else it goes up
 * until the menu fits under it. Where the window is too low for both, the gap between them goes first. Where it would then get smaller, and there is more room
 * for it with the menu at its side, it goes to the left, and the menu stands at its right.
 */
internal class HeldPlace {
    /** From its own place. */
    var across = 0f; private set
    var down = 0f; private set
    /** About its middle. */
    var scale = 1f; private set
    /** From the menu. */
    var apart = 0f; private set
    /** The menu stands at its right. */
    var isAside = false; private set

    /**
     * @param wide and [high]: the whole menu
     * @param areaLeft to [areaRight]: what it may take of the window, without the edges
     * @param areaTop to [areaBottom]: the window without what the system covers
     * @param isSpacious as [HeldThing.isSpacious]
     */
    fun place(
        left: Float, top: Float, right: Float, bottom: Float, wide: Float, high: Float, areaLeft: Float, areaTop: Float, areaRight: Float, areaBottom: Float, density: Float, isSpacious: Boolean = false,
    ) {
        val edge = edge(isSpacious) * density
        val (first, last) = areaTop + edge to areaBottom - edge
        val (ownWide, ownHigh) = right - left to bottom - top
        if (ownWide <= 0 || ownHigh <= 0) {
            across = 0f
            down = 0f
            scale = 1f
            apart = 0f
            isAside = false
            return
        }
        val grows = 1 + GROWS * density / maxOf(ownWide, ownHigh)
        val room = last - first - high
        val stacked = room / ownHigh
        val beside = minOf((areaRight - areaLeft - ASIDE * density - wide) / ownWide, (last - first) / ownHigh)
        isAside = stacked < 1 && beside > maxOf(stacked, LEAST_SCALE)
        scale = (if (isAside) beside else minOf(stacked, (areaRight - areaLeft) / ownWide)).coerceIn(LEAST_SCALE, grows)
        val (halfWide, half) = ownWide * scale / 2 to ownHigh * scale / 2
        val (x, y) = (left + right) / 2 to (top + bottom) / 2
        if (isAside) {
            apart = ASIDE * density
            across = minOf(x, areaRight - wide - apart - halfWide).coerceAtLeast(areaLeft + halfWide) - x
            down = minOf(y, last - half).coerceAtLeast(first + half) - y
            return
        }
        apart = (room - half * 2).coerceIn(0f, edge)
        across = minOf(x, areaRight - halfWide).coerceAtLeast(areaLeft + halfWide) - x
        val needs = half + apart + high
        val lowest = minOf(y, last - half)
        down = (if (lowest - needs >= first) lowest else minOf(y, last - needs).coerceAtLeast(first + half)) - y
    }

    companion object {
        /** In dp, what it and its menu keep from the window's edges, and from each other where there is room. */
        fun edge(isSpacious: Boolean) = if (isSpacious) 20f else 16f
        /** In dp, to a menu at its side. */
        private const val ASIDE = 20f
        /** In dp, by how much its longer side grows, whatever its size. */
        private const val GROWS = 26f
        /** Smaller it is no page any more; then the menu scrolls. */
        private const val LEAST_SCALE = 0.5f
    }
}
