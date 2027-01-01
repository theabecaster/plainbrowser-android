package com.plainbrowser.ui.feature.sheets

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.ui.designsystem.Spacing

/**
 * The page sheet's space above, between and under its rows: the regular one, or closed up as far as the rows need to show in a room that is too low for them
 * (`PageSheetSpacing` in ShellUI/PageSheet.swift). In the whole pixels of the layout, or a sheet that fits by one of them would scroll.
 */
internal data class PageSheetSpacing(val top: Int, val gap: Int, val bottom: Int) {
    fun height(rows: Int, gaps: Int) = top + rows + gaps * gap + bottom

    companion object {
        fun regular(pixels: (Float) -> Int) = PageSheetSpacing(pixels(Spacing.xl), pixels(Spacing.m), pixels(Spacing.l))

        /**
         * A popover stops at the narrowest gap, and its rows scroll past that. A sheet keeps its last row as far above its end as the rows are from its sides; where that
         * row would be cut even so, the sheet scrolls anyway and keeps the regular space.
         *
         * @param pixels of a length in dp
         */
        fun of(rows: Int, gaps: Int, room: Int, isPopover: Boolean, pixels: (Float) -> Int): PageSheetSpacing {
            val regular = regular(pixels)
            if (regular.height(rows, gaps) <= room) return regular
            val tight = FixedChoices.pageSheetTightSpacing
            val top = pixels(tight.top.toFloat())
            val bottom = if (isPopover) pixels(tight.bottom.toFloat()) else regular.bottom
            val gap = Math.floorDiv(room - rows - top - bottom, maxOf(gaps, 1)).coerceIn(pixels(tight.minimumRows.toFloat()), regular.gap)
            val closed = PageSheetSpacing(top, gap, bottom)
            return if (isPopover || closed.height(rows, gaps) <= room) closed else regular
        }
    }
}
