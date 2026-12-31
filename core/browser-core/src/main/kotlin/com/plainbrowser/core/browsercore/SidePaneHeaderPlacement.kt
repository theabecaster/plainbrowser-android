package com.plainbrowser.core.browsercore


/**
 * Where the side pane's header sits against the top bar's row ([TopChromeGeometry]) and the status items' corner
 * (ShellUI/SidePaneHeaderPlacement.swift). One row, never split: where it does not fit beside the status items it sits under them, whole.
 *
 * @property top the header's top, from the column's top
 * @property trailingClearance how far the header's trailing end keeps in from the column's trailing edge on the status line, clear of the items; 0
 *   elsewhere
 */
data class SidePaneHeaderPlacement(val arrangement: Arrangement, val top: Double, val trailingClearance: Double) {
    enum class Arrangement {
        /** Nothing over the column: the header on the top bar's row. */
        BarRow,

        /** The status items over the column's trailing end: the whole header on their row, ending before them. */
        StatusLine,

        /** No room beside the status items for the picker's glyphs and both buttons: the header under them. */
        UnderStatusItems,

        /**
         * The top bar is over the column (the pane with the whole width, or the divider dragged past the page's minimum): the header under its row.
         */
        UnderBar,
    }

    companion object {
        /**
         * The placement for a column shown at [shown] (window coordinates, physical left to right) under the bar described by [geometry].
         *
         * @param barOverColumn the top bar's lane reaches over the column
         * @param rightToLeft the column's trailing edge is its left
         * @param headerWidth the header's width with the picker's glyphs at full size (no word) and both buttons
         * @param holdsBelow the divider is moving and the header is under the items: it stays there until the pane rests, so a drag across the line
         *   moves it once
         */
        fun make(
            geometry: TopChromeGeometry, shown: LayoutRect, barOverColumn: Boolean, rightToLeft: Boolean, headerWidth: Double,
            holdsBelow: Boolean = false,
        ): SidePaneHeaderPlacement {
            if (barOverColumn) return SidePaneHeaderPlacement(Arrangement.UnderBar, geometry.rowBottom + TopChromeGeometry.gap, 0.0)
            val corner = geometry.corner
            if (corner == null || !(corner.maxX > shown.minX && corner.minX < shown.maxX)) {
                return SidePaneHeaderPlacement(Arrangement.BarRow, geometry.rowTop, 0.0)
            }
            val under = SidePaneHeaderPlacement(Arrangement.UnderStatusItems, swiftMax(geometry.rowBottom, corner.maxY) + TopChromeGeometry.gap, 0.0)
            // The items keep to the column's trailing end; over its leading end nothing on the line would read as the pane's.
            val onRight = corner.midX >= shown.midX
            if (onRight == rightToLeft || holdsBelow) return under
            val covered = if (onRight) shown.maxX - corner.minX else corner.maxX - shown.minX
            val clearance = swiftMax(0.0, covered + FixedChoices.sidePaneStatusItemsGap)
            if (!(shown.width - clearance >= headerWidth)) return under
            return SidePaneHeaderPlacement(Arrangement.StatusLine, geometry.rowTop, clearance)
        }
    }
}
