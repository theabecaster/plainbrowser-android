package com.plainbrowser.ui.shell

import kotlin.math.roundToInt

/**
 * Where the start page's column stands, in whole pixels: in the middle of what the bars leave. Where that is low the mark gives way first, then the
 * middle. The words and the buttons never do: what still has no room is scrolled to.
 *
 * @param top the end of the bar or the cutout over the page
 * @param bottom where the free part ends: the favorites' place over the keyboard or the window's edge is not in it
 * @param lowest what the column may not pass: the resting bar under the page
 * @param rest the height of the column without its mark, the space under the mark too
 */
internal class StartPlaces(top: Int, bottom: Int, lowest: Int, rest: Int, density: Float) {
    private val first = top + (OVER * density).roundToInt()

    /** The mark's height, and its [markWidth]. */
    val markHeight = (lowest - first - rest).coerceIn(height(SMALLEST_MARK, density), height(MARK, density))
    val markWidth = (markHeight * MARK_ASPECT).roundToInt()

    private val high = rest + markHeight
    val columnTop = maxOf(first, minOf((top + bottom - high) / 2, lowest - high))
    val columnBottom = columnTop + high

    /** How much of the column lies under what it may not pass. */
    val hidden = maxOf(0, columnBottom - lowest)

    companion object {
        /** The mark's width, in dp, and the least that a low window leaves of it. */
        const val MARK = 132f
        const val SMALLEST_MARK = 56f
        /** The ring and the stem that drops out of it: 600 wide, 620 high in the icon's own units. */
        const val MARK_ASPECT = 600f / 620
        private const val OVER = 16f

        private fun height(wide: Float, density: Float) = (wide * density / MARK_ASPECT).roundToInt()
    }
}
