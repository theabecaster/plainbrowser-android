package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.FixedChoices

/** How high a sheet stands that is as high as its content, in dp (ShellUI/FittedSheet.swift). */
object FittedSheet {
    /**
     * @param content its own height; null while nobody knows it, which gives all there is
     * @param room from the sheet's foot to the top of the safe area
     * @param isCompactHeight a low window: a part of the page stays in sight, by share
     * @param belowSystemItems what [roomBelowSystemItems] says
     */
    fun height(content: Double?, room: Double, isCompactHeight: Boolean, belowSystemItems: Double?): Double {
        val most = if (isCompactHeight) room * FixedChoices.compactHeightSheetFraction else minOf(room - FixedChoices.fittedSheetTopGap, belowSystemItems ?: Double.MAX_VALUE)
        return maxOf(0.0, minOf(content ?: most, most))
    }

    /** The room under what the system has at the top of the window, a camera or the clock of a window; null where it has nothing there. */
    fun roomBelowSystemItems(windowHeight: Double, safeBottom: Double, items: List<ClosedRange<Double>>): Double? =
        items.filter { (it.start + it.endInclusive) / 2 < windowHeight / 2 }.maxOfOrNull { it.endInclusive }
            ?.let { windowHeight - it - safeBottom - FixedChoices.floatingSheetInset }
}
