package com.plainbrowser.ui.designsystem.compose

/**
 * Where the title stands in a sheet's header (`titlePlace` in FeatureUI/Style.swift): in the middle of the sheet, and off it only as far as a button
 * pushes it. Counted from the leading side, in pixels.
 */
internal data class HeaderPlace(val center: Int, val room: Int) {
    companion object {
        /**
         * The widths of the two buttons, from what each needs: side by side with the [gap] between them, whatever they say. One that needs more than there is
         * gets what the other leaves, at least half of it.
         */
        fun sides(leading: Int, trailing: Int, width: Int, gap: Int): Pair<Int, Int> {
            if (leading == 0 || trailing == 0) return minOf(leading, width) to minOf(trailing, width)
            val free = maxOf(0, width - gap)
            val half = free / 2
            return when {
                leading + trailing <= free -> leading to trailing
                leading <= half -> leading to free - leading
                trailing <= half -> free - trailing to trailing
                else -> half to half
            }
        }

        /** @param title its own width. A button that is not there is 0 wide */
        fun of(title: Int, width: Int, leading: Int, trailing: Int, gap: Int): HeaderPlace {
            val start = if (leading > 0) leading + gap else 0
            val end = width - if (trailing > 0) trailing + gap else 0
            val room = maxOf(0, end - start)
            val half = minOf(title, room) / 2
            return HeaderPlace(minOf(maxOf(width / 2, start + half), maxOf(start, end) - half), room)
        }
    }
}
