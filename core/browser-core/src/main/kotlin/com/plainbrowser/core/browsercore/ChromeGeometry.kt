package com.plainbrowser.core.browsercore


/**
 * The bar's three resting states (ShellUI/ChromeModel.swift; docs/state-rules.md, "Chrome while reading"). As a collapse progress: 0 expanded, 1 the
 * pill, 2 hidden. Between expanded and the pill the bar follows the finger 1:1; from the pill to hidden, and back, it springs.
 */
enum class ChromeRest(val progress: Double) {
    /** The pill and the button bar (or the pill alone beside a vertical bar). */
    Expanded(0.0),

    /** The small pill low over the bottom edge. Taps only. */
    Pill(1.0),

    /** Nothing on screen: the page has the screen. A tap on the bottom edge brings the bar back. */
    Hidden(2.0);

    companion object {
        /** The rest a snap to [progress] ends in. */
        fun at(progress: Double): ChromeRest = if (progress >= 2) Hidden else if (progress >= 1) Pill else Expanded
    }
}

/**
 * Where the bottom bar sits, expanded and collapsed (ShellUI/ChromeModel.swift), in the root view's coordinates.
 *
 * The page is never laid out again while the bar moves: the bar moves by transform and alpha, and the page's obscured bottom follows the bar's
 * resting state, changed once per motion ([PageInsetState]). What a frame asks gives one number and makes no garbage.
 *
 * @property viewHeight the root view's height
 * @property safeBottom the root view's bottom inset (the navigation bar or the gesture handle), without the keyboard
 * @property hasButtonBar the bottom button bar shows under the pill
 * @property framelessEdge the bottom strip that brings the bars back while frameless; 0 otherwise
 * @property systemButtons the height of the system's buttons at the bottom, which take every touch there ([BottomInset.tappable]): the small pill and the
 *   strip stand above them. 0 with gestures
 */
data class ChromeGeometry(
    val viewHeight: Double, val safeBottom: Double, val hasButtonBar: Boolean, val framelessEdge: Double = 0.0, val systemButtons: Double = 0.0,
) {
    /** The bottom of the resting bar: the button bar's bottom, or the pill's. */
    val restBottom: Double get() = viewHeight - swiftMax(safeBottom, edgeMargin)

    /** The bottom of the expanded, resting pill. */
    val pillRestBottom: Double get() = if (hasButtonBar) restBottom - barHeight - gap else restBottom

    /** The top of the expanded bar (the pill's top). */
    val expandedTop: Double get() = pillRestBottom - pillHeight

    /** The bottom of the collapsed pill: low over the gesture handle. */
    val collapsedBottom: Double get() = when {
        systemButtons > 0 -> viewHeight - systemButtons - edgeMargin
        safeBottom > 0 -> viewHeight - collapsedLiftOverIndicator
        else -> restBottom
    }

    val collapsedTop: Double get() = collapsedBottom - pillHeight * compactScale

    /**
     * The top of the strip a hidden bar leaves along the bottom edge, where a tap brings the bar back. The page scrolls under it, and the page's
     * inset covers only it.
     */
    val hiddenTop: Double get() = viewHeight - swiftMax(safeBottom, systemButtons + swiftMax(revealEdgeMinimum, framelessEdge))

    /** How far the small pill sinks to be off the screen. */
    val pillSink: Double get() = viewHeight - collapsedTop + hiddenClearance

    /**
     * The pill's vertical translation at collapse [progress] (0 expanded, 1 the pill, 2 hidden), for a transform about its center with [pillScale].
     * Past 1 it sinks below the bottom edge.
     */
    fun pillTranslation(progress: Double): Double {
        val bottom = pillRestBottom + (collapsedBottom - pillRestBottom) * share(progress)
        val restCenter = pillRestBottom - pillHeight / 2
        return bottom - pillHeight * pillScale(progress) / 2 - restCenter + pillSink * share(progress - 1)
    }

    fun pillScale(progress: Double): Double = 1 - (1 - compactScale) * share(progress)

    /** The button bar's drop at [progress]: it leaves past the bottom edge. */
    fun barTranslation(progress: Double): Double = (viewHeight - restBottom + barHeight) * share(progress)

    /** The hidden bar's height over the page: the edge strip only. The smallest bottom inset the page sees. */
    fun hiddenInset(pageBottom: Double): Double = swiftMax(0.0, swiftMin(pageBottom - hiddenTop, collapsedInset(pageBottom)))

    /** The collapsed pill's height over the page, measured up from [pageBottom] (the page view's bottom in the same coordinates). */
    fun collapsedInset(pageBottom: Double): Double = swiftMax(0.0, pageBottom - collapsedTop)

    /** The expanded bar's height over the page: the largest bottom inset the page sees, always larger than the collapsed one. */
    fun expandedInset(pageBottom: Double): Double = swiftMax(pageBottom - expandedTop, collapsedInset(pageBottom) + 1)

    /** The page's obscured bottom inset for the bar resting at [rest], so it never covers fixed page footers or the page's last lines. */
    fun obscuredInset(pageBottom: Double, rest: ChromeRest): Double = when (rest) {
        ChromeRest.Expanded -> expandedInset(pageBottom)
        ChromeRest.Pill -> collapsedInset(pageBottom)
        ChromeRest.Hidden -> hiddenInset(pageBottom)
    }

    companion object {
        const val pillHeight = 48.0
        const val barHeight = 48.0

        /** Between the pill and the button bar. */
        const val gap = 6.0

        /** How close the pill and bar glass come before they merge. */
        val glassMergeSpacing: Double get() = FixedChoices.chromeGlassMergeSpacing

        /** Above the bottom edge when the window has no bottom inset. */
        const val edgeMargin = 8.0

        /** The collapsed pill's size relative to the expanded one. */
        val compactScale: Double get() = FixedChoices.compactPillScale

        /** How far above the bottom edge the collapsed pill ends over a gesture handle. */
        const val collapsedLiftOverIndicator = 18.0

        /** The shortest bottom-edge strip that brings a hidden bar back, where the window has no bottom inset. */
        const val revealEdgeMinimum = 16.0

        /** How far past the bottom edge the hidden pill's top ends: the spring's slow tail then runs off screen. */
        const val hiddenClearance = 12.0

        /** The collapse progress by which the bar's buttons are gone. */
        const val barGoneProgress = 0.6

        /**
         * The collapse progress by which the phone bar's capsules are gone: a third of the way, so the small pill's widening has the other two thirds
         * and stays near the finger's pace.
         */
        const val phoneBarCapsulesGone = 1.0 / 3.0

        /** The pill's opacity: whole down to the pill, then fading as it sinks away. */
        fun pillAlpha(progress: Double): Double = 1 - share(progress - 1)

        /** The bar's opacity: gone by 60% of the way, so it never covers the pill. */
        fun barAlpha(progress: Double): Double = swiftMax(0.0, 1 - progress / barGoneProgress)

        /** The phone bar's capsules' opacity. */
        fun phoneBarCapsulesAlpha(progress: Double): Double = swiftMax(0.0, 1 - progress / phoneBarCapsulesGone)

        /** How much of their glass is there while they have that opacity. The glow under it fades with them and covers its part of the page: the glass has the rest. */
        fun phoneBarGlassAlpha(alpha: Double): Double {
            if (alpha <= 0) return 0.0
            val open = (1 - FixedChoices.barGlassKeeps) * (1 - alpha)
            return 1 - open / (1 - FixedChoices.chromeGlowOpacity.dark * alpha)
        }

        /**
         * How far the phone bar's small pill has widened at collapse [progress], with the finger: 0 while the capsules show, then to 1 (the whole
         * row) at the small pill, at a steady pace with soft ends. No spring of its own: motion the finger starts stays tied to the finger.
         */
        fun phoneBarWidening(progress: Double): Double =
            trapezoid((progress - phoneBarCapsulesGone) / (1 - phoneBarCapsulesGone), ends = 1.0 / 6.0)

        /** 0 to 1 over [t] in 0..1 at a constant speed, its start and end eased over [ends] each (the speed's peak is 1 / (1 - ends)). */
        fun trapezoid(t: Double, ends: Double): Double {
            val x = share(t)
            val a = swiftMin(swiftMax(ends, 0.0001), 0.5)
            val peak = 1 / (1 - a)
            if (x < a) return peak * x * x / (2 * a)
            if (x > 1 - a) return 1 - peak * (1 - x) * (1 - x) / (2 * a)
            return peak * (x - a / 2)
        }

        /**
         * How far the phone bar's pill's center moves toward the row's, before the scale, at [widening] (0 between the capsules, 1 the whole row).
         * With [phoneBarOutset] it takes the pill from between the capsules to the small pill that spans the row, and nothing is laid out
         * meanwhile. Neither moves before the bar has its sizes.
         *
         * @param restWidth the pill's laid-out width between the capsules; [rowWidth] the row's; [restMidX] and [rowMidX] their centers
         */
        fun phoneBarCentring(widening: Double, scale: Double, restWidth: Double, rowWidth: Double, restMidX: Double, rowMidX: Double): Double =
            if (hasSizes(scale, restWidth, rowWidth)) (rowMidX - restMidX) * share(widening) else 0.0

        /**
         * How far its glass reaches past its laid-out frame on each side, in the pill's own points, before the scale. Until it widens, the drawn pill
         * keeps its place and width between the capsules, so it never lies over one.
         */
        fun phoneBarOutset(widening: Double, scale: Double, restWidth: Double, rowWidth: Double): Double {
            if (!hasSizes(scale, restWidth, rowWidth)) return 0.0
            val drawnWidth = restWidth + (rowWidth * compactScale - restWidth) * share(widening)
            return swiftMax(0.0, (drawnWidth / scale - restWidth) / 2)
        }

        private fun hasSizes(scale: Double, restWidth: Double, rowWidth: Double): Boolean = restWidth > 0 && rowWidth > 0 && scale > 0
    }
}
