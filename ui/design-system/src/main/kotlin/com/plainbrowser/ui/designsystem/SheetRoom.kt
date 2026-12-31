package com.plainbrowser.ui.designsystem

/**
 * The part of the window that a sheet may stand in, in whole pixels: what no bar and no cutout takes, and beside a fold only the
 * half that is clear.
 *
 * @param width the window's, and [height]
 * @param safe the window without what the system covers
 * @param clear the half beside a fold; null: there is none
 * @param cardFrom from this width on a sheet is a card
 * @param lowBelow a window less high than this has no card, however wide it is: a phone on its side. The keyboard does not make a window low
 */
internal class SheetRoom(width: Int, height: Int, safe: Part, clear: Part?, cardFrom: Float, lowBelow: Float) {
    class Part(val left: Int, val top: Int, val right: Int, val bottom: Int)

    val isLow = height < lowBelow
    val isCard = !isLow && (if (clear == null) width else clear.right - clear.left) >= cardFrom
    /** A low window keeps on both sides what its wider side needs, as iOS does: the sheet stands in its middle, and no corner of it touches the edge. */
    private val side = if (isLow && clear == null) maxOf(safe.left, width - safe.right) else 0
    val left = maxOf(safe.left, clear?.left ?: 0, side)
    val width = maxOf(0, minOf(safe.right, clear?.right ?: width, width - side) - left)
    val top = maxOf(safe.top, clear?.top ?: 0)
    /** Where a card ends at the latest. A sheet from below goes on to the window's edge. */
    val bottom = minOf(safe.bottom, clear?.bottom ?: safe.bottom)

    /** What the window's end keeps of a sheet from below: the bar's height, or a cutout's that is deeper. The sheet is higher by it, and its content's foot is it. */
    val under = if (isCard) 0 else height - safe.bottom

    /** The left side of something [wide] in its middle. */
    fun start(wide: Int) = left + (this.width - wide) / 2
}
