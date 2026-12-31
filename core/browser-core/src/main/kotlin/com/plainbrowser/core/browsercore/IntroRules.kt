package com.plainbrowser.core.browsercore

/** What the intro may promise on this screen, and how it is laid out (`IntroRules` in ControlRules.swift). */
object IntroRules {
    /**
     * The row about unfolding shows only on a phone that folds; anywhere else it would promise something the device can't do. Never the device
     * model. On Android a `FoldingFeature` is the hinge and says it alone (FE-029): pass it as [isPhone] and [hasHinge], and no vertical bar.
     * The size classes back up an iPhone before its first answer about the hinge.
     */
    fun showsUnfoldRow(
        isPhone: Boolean, hasHinge: Boolean = false, hasVerticalBarEdge: Boolean, widthRegular: Boolean, heightRegular: Boolean,
    ): Boolean = isPhone && (hasHinge || hasVerticalBarEdge || (widthRegular && heightRegular))

    /** The intro's two columns on a wide screen, as horizontal spans in the view's coordinates. */
    data class Columns(
        /** The leading column: the words. */
        val words: ClosedFloatingPointRange<Double>,
        /** The trailing column: the dawn window, the mark and the step's demo. */
        val picture: ClosedFloatingPointRange<Double>,
    )

    /**
     * Two columns where the window is regular both ways, wider than it is tall and wide enough for two phone-width columns
     * (`FixedChoices.splitMinimumPaneWidth` each), at a text size below the accessibility sizes. Elsewhere null: one column.
     *
     * The columns meet at the fold when the window has a vertical one: always while it is folded partway (never a gutter across the crease),
     * and flat when both sides keep the minimum to its middle; else at the middle. The gutter is centered on the split and at least as wide as
     * the crease plus `chromeCreaseClearance` on each side. Without a fold the two keep to a centered `introWideMaxWidth`, so a large tablet
     * shows one composition, not two islands.
     *
     * [safe] is the safe area's horizontal span and [safeHeight] its height (0: not known, the width alone decides); [fold] the crease's
     * horizontal span when it is vertical; [foldActive] that the screen is folded partway.
     */
    fun columns(
        safe: ClosedFloatingPointRange<Double>, widthRegular: Boolean, heightRegular: Boolean, accessibilityText: Boolean = false,
        safeHeight: Double = 0.0, fold: ClosedFloatingPointRange<Double>? = null, foldActive: Boolean = false,
    ): Columns? {
        val minimum = FixedChoices.splitMinimumPaneWidth
        val width = safe.endInclusive - safe.start
        if (!widthRegular || !heightRegular || accessibilityText || width < 2 * minimum || width <= safeHeight) return null
        val crease = fold?.let { (it.start + it.endInclusive) / 2 }
        if (crease != null && (foldActive || (crease - safe.start >= minimum && safe.endInclusive - crease >= minimum))) {
            val gutter = maxOf(FixedChoices.introColumnGutter, fold.endInclusive - fold.start + 2 * FixedChoices.chromeCreaseClearance)
            return Columns(safe.start..(crease - gutter / 2), (crease + gutter / 2)..safe.endInclusive)
        }
        val middle = (safe.start + safe.endInclusive) / 2
        val half = minOf(width, FixedChoices.introWideMaxWidth) / 2
        val gutter = FixedChoices.introColumnGutter
        return Columns((middle - half)..(middle - gutter / 2), (middle + gutter / 2)..(middle + half))
    }
}
