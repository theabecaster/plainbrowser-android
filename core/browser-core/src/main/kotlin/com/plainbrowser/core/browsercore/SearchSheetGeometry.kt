package com.plainbrowser.core.browsercore

import kotlin.math.floor

/**
 * The search sheet's open and close as plain numbers (ShellUI/SearchSheetGeometry.swift): how its parts follow one progress, 0 the resting pill and
 * 1 the open sheet. Measured from Arc Search; the numbers that are Plain's own say so. What a frame asks gives one number and makes no garbage.
 */
object SearchSheetGeometry {
    /** The sheet's top never comes closer to the safe area's top than this. */
    const val TOP_MARGIN = 8.0

    /** The field's distance under the sheet's top edge (Arc Search: 16); the handle sits in it. */
    const val FIELD_INSET = 16.0

    /** The bar's buttons ride up with the sheet and are gone by this progress (Arc Search: about 100 ms into a 280 ms move). */
    const val BAR_FADE_END = 0.35

    /**
     * What comes waits this much further than what goes, so the two never show together. The iPhone's render server needs the gap; here it keeps the
     * same picture at the same progress.
     */
    const val TURN_GAP = 0.14

    private const val WORDS_TURN = 0.2
    private const val HANDLES_TURN = 0.15

    /** The open sheet's top edge, from the window's top. */
    fun sheetTop(height: Double, safeTop: Double): Double {
        val least = safeTop + TOP_MARGIN
        if (height < FixedChoices.searchSheetShortScreen) return least
        return swiftMax(least, floor(height * FixedChoices.searchSheetTopShare + 0.5))
    }

    fun barAlpha(progress: Double) = 1 - share(progress / BAR_FADE_END)

    /** Cancel beside a top bar's field stands where the bar's buttons were, so it comes once they are gone. */
    fun cancelAlpha(progress: Double) = share((progress - BAR_FADE_END - TURN_GAP) / 0.3)

    /** The resting site's name goes before the open field's text comes. */
    fun hostAlpha(progress: Double) = 1 - share(progress / WORDS_TURN)
    fun fieldAlpha(progress: Double) = share((progress - WORDS_TURN - TURN_GAP) / 0.25)

    /** The bar's handle gives way to the sheet's: the sheet stands just over the bar as it leaves, and two are never drawn. */
    fun barHandleAlpha(progress: Double) = 1 - share(progress / HANDLES_TURN)
    fun sheetHandleAlpha(progress: Double) = share((progress - HANDLES_TURN - TURN_GAP) / 0.2)

    /** Under a finger that has moved [translation] down from where it took the sheet at [start]. A pull up on the open sheet has nowhere to go. */
    fun progress(start: Double, translation: Double, travel: Double) = if (travel > 0) share(start - translation / travel) else start

    /** @param velocity of the finger that let go, in dp a second, down positive */
    fun collapses(progress: Double, velocity: Double) = when {
        velocity >= FixedChoices.searchSheetFlickVelocity -> true
        velocity <= -FixedChoices.searchSheetFlickVelocity -> false
        else -> progress < FixedChoices.searchSheetCollapseProgress
    }

    /**
     * A place or a size on the way from [rest] to [open]. The field moves and its glass is drawn at the size between: never a scale, for the ends of the
     * pill stay round.
     */
    fun between(rest: Double, open: Double, progress: Double) = open + (rest - open) * (1 - share(progress))

    private fun share(value: Double) = swiftMin(swiftMax(value, 0.0), 1.0)
}
