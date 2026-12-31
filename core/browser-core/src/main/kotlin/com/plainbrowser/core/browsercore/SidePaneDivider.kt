package com.plainbrowser.core.browsercore

import kotlin.math.abs
import kotlin.time.DurationUnit

// The side pane's divider as plain values (ShellUI/SidePaneDivider.swift; iPhone: docs/research/resizable-pane.md). The shell feeds it the
// pages' span from `DuoLayout` and the finger's travel, and applies what it returns.

/**
 * The width the side pane rests at in a window, narrowest first. One width for Reader, Find and History: switching what the pane shows never
 * moves the page.
 */
enum class SidePaneWidth {
    Narrow, Half, Wide;

    /** Its share of the pages' width. */
    val fraction: Double
        get() = when (this) {
            Narrow -> FixedChoices.sidePaneFraction
            Half -> FixedChoices.sidePaneHalfFraction
            Wide -> FixedChoices.sidePaneWideFraction
        }

    /** What TalkBack and the divider's menu call it. */
    val title: Localized
        get() = when (this) {
            Narrow -> Localized("Narrow")
            Half -> Localized("Half")
            Wide -> Localized("Two Thirds")
        }
}

/**
 * Where the divider can rest for one layout: the pages' span, the rests that fit it, and the two lines past which letting go closes the pane or
 * hands it the whole width.
 *
 * @property span the pages' span (between the sidebar and the window's edge): the pane and the page share it
 * @property rests the rests that fit, narrowest first; Narrow is always one
 */
@ConsistentCopyVisibility
data class SidePaneDividerGeometry private constructor(val span: Lane, val rests: List<Rest>) {
    /** One place the divider rests: the width it stands for and the pane's width there. */
    data class Rest(val width: SidePaneWidth, val paneWidth: Double)

    /**
     * The rests for a [span]: Narrow (at least the pane's minimum), then Half and Two Thirds where each leaves the page its minimum and sits
     * clear of the rest before it.
     */
    constructor(span: Lane) : this(span, restsOf(span))

    /** One rest only, at [onlyRest] (a split: the pane holds the second pane's place). */
    constructor(span: Lane, onlyRest: Double) : this(span, listOf(Rest(SidePaneWidth.Narrow, onlyRest)))

    // Kept apart from the span, whose ends are objects: a drag asks on every frame.
    val width: Double = span.width
    private val end: Double = span.endInclusive

    /** The pane at or under this width when the finger lifts: it closes. */
    val closeLine: Double get() = FixedChoices.sidePaneMinimumWidth * FixedChoices.sidePaneDismissShare

    /** The pane at or over this width (the page at or under its share of the minimum): it takes the whole width. */
    val takeOverLine: Double get() = width - FixedChoices.sidePanePageMinimumWidth * FixedChoices.sidePaneDismissShare

    /**
     * The rest a [request] shows as here: itself where it fits, else the widest that does below it (Half asked for in a narrow window shows
     * Narrow, and comes back with the room).
     */
    fun rest(request: SidePaneWidth): Rest = rests.lastOrNull { it.width <= request } ?: rests[0]

    /** The divider's x for a pane [paneWidth] wide. */
    fun dividerX(paneWidth: Double): Double = end - paneWidth

    /** The pane's width for a divider at [x], kept inside the span. */
    fun paneWidth(dividerX: Double): Double = swiftMin(width, swiftMax(0.0, end - dividerX))

    private companion object {
        fun restsOf(span: Lane): List<Rest> {
            val width = span.width
            val narrow = swiftMax(FixedChoices.sidePaneMinimumWidth, rounded(width * SidePaneWidth.Narrow.fraction))
            val rests = mutableListOf(Rest(SidePaneWidth.Narrow, narrow))
            for (candidate in listOf(SidePaneWidth.Half, SidePaneWidth.Wide)) {
                val pane = rounded(width * candidate.fraction)
                val fits = pane >= FixedChoices.sidePaneMinimumWidth && width - pane >= FixedChoices.sidePanePageMinimumWidth
                if (fits && pane - rests.last().paneWidth >= FixedChoices.sidePaneSnapSpacing) rests += Rest(candidate, pane)
            }
            return rests
        }
    }
}

/** Where the divider goes when the finger lifts. */
sealed interface SidePaneDividerOutcome {
    data class Rest(val width: SidePaneWidth) : SidePaneDividerOutcome

    data object Close : SidePaneDividerOutcome

    data object TakeOver : SidePaneDividerOutcome

    /** It ends at the edge: the pane closed or full width. */
    val isDismissal: Boolean get() = this == Close || this == TakeOver
}

/**
 * One drag of the divider: the pane's width under the finger, the haptics it calls for on the way (a tick at each rest it passes, the threshold
 * where closing or taking over arms, a tick where either disarms) and where it settles on release.
 *
 * @property startWidth the pane's width when the finger came down (the full width when it had taken over)
 */
class SidePaneDividerDrag(val geometry: SidePaneDividerGeometry, val startWidth: Double) {
    var paneWidth = startWidth
        private set

    // The finger is past the close line or the take-over line: letting go there does it. Both take a value that grows toward their outcome.
    private val close = ThresholdLatch(-geometry.closeLine, FixedChoices.hapticThresholdHysteresis).apply { sync(-startWidth) }
    private val takeOver = ThresholdLatch(geometry.takeOverLine, FixedChoices.hapticThresholdHysteresis).apply { sync(startWidth) }

    /**
     * Which side of each rest the divider is on (-1 narrower, 1 wider), 0 while it sits on the rest it started from: leaving that rest is not
     * passing it. Changes only past the hysteresis.
     */
    private val sides = IntArray(geometry.rests.size) { index ->
        val rest = geometry.rests[index].paneWidth
        if (abs(startWidth - rest) < FixedChoices.sidePaneSnapTickHysteresis) 0 else if (startWidth > rest) 1 else -1
    }

    val isCloseArmed: Boolean get() = close.isArmed
    val isTakeOverArmed: Boolean get() = takeOver.isArmed

    /**
     * The finger moved the divider by [travel] (positive toward the trailing edge, which narrows the pane). Returns the haptic this frame calls
     * for, if any: a line crossed wins over a rest passed in the same frame.
     */
    fun move(travel: Double): HapticKind? {
        paneWidth = swiftMin(geometry.width, swiftMax(0.0, startWidth - travel))
        val line = close.update(-paneWidth) ?: takeOver.update(paneWidth)
        val tick = updateRests()
        // Past a line the rests are behind the finger: only the line speaks.
        return line ?: if (close.isArmed || takeOver.isArmed) null else tick
    }

    private fun updateRests(): HapticKind? {
        var passed = false
        for (index in sides.indices) {
            val rest = geometry.rests[index].paneWidth
            // Only once clear of the rest, so a finger resting on it never chatters.
            val side = when {
                paneWidth >= rest + FixedChoices.sidePaneSnapTickHysteresis -> 1
                paneWidth <= rest - FixedChoices.sidePaneSnapTickHysteresis -> -1
                else -> sides[index]
            }
            if (side != sides[index]) {
                if (sides[index] != 0) passed = true
                sides[index] = side
            }
        }
        return if (passed) HapticKind.Selection else null
    }

    /**
     * Where the divider settles when the finger lifts moving at [velocity] dp a second (positive widens the pane):
     * - past a line (armed): closes or takes over;
     * - a fast release outward beyond the last rest: closes or takes over without the line;
     * - a flick: the next rest in its direction;
     * - else the rest nearest where the release would carry it.
     */
    fun outcome(velocity: Double): SidePaneDividerOutcome {
        if (close.isArmed) return SidePaneDividerOutcome.Close
        if (takeOver.isArmed) return SidePaneDividerOutcome.TakeOver
        val rests = geometry.rests
        val dismissFlick = FixedChoices.sidePaneDividerDismissFlick
        if (velocity <= -dismissFlick && paneWidth < rests.first().paneWidth - 0.5) return SidePaneDividerOutcome.Close
        if (velocity >= dismissFlick && paneWidth > rests.last().paneWidth + 0.5) return SidePaneDividerOutcome.TakeOver
        if (abs(velocity) >= FixedChoices.sidePaneDividerFlick) {
            val next =
                if (velocity > 0) rests.firstOrNull { it.paneWidth > paneWidth + 0.5 } ?: rests.last()
                else rests.lastOrNull { it.paneWidth < paneWidth - 0.5 } ?: rests.first()
            return SidePaneDividerOutcome.Rest(next.width)
        }
        val projected = paneWidth + velocity * FixedChoices.sidePaneProjection.toDouble(DurationUnit.SECONDS)
        return SidePaneDividerOutcome.Rest(rests.minBy { abs(it.paneWidth - projected) }.width)
    }

    /**
     * The haptic the release plays: nothing when a line was announced while the finger was down or the divider settles on a rest (the ticks on
     * the way said it); a tap for a flick that closes or takes over without having armed.
     */
    fun releaseHaptic(outcome: SidePaneDividerOutcome): HapticKind? =
        if (outcome.isDismissal && !close.isArmed && !takeOver.isArmed) HapticKind.Tap else null
}

/**
 * The divider's steps for TalkBack's adjust and the keyboard: Narrow, the rests that fit, then the whole width. Neither closes the pane (its ×
 * and Hide Side Pane do).
 */
data class SidePaneDividerStep(val width: SidePaneWidth, val takesOver: Boolean) {
    companion object {
        /** The state one step wider ([wider]) or narrower than [from] ([takesOver] for the whole width), null at the end. */
        fun step(from: SidePaneWidth, takesOver: Boolean, wider: Boolean, geometry: SidePaneDividerGeometry): SidePaneDividerStep? {
            val index = geometry.rests.indexOf(geometry.rest(from))
            val shown = geometry.rests[index].width
            if (takesOver) return if (wider) null else SidePaneDividerStep(shown, takesOver = false)
            val next = geometry.rests.getOrNull(if (wider) index + 1 else index - 1)
            return when {
                next != null -> SidePaneDividerStep(next.width, takesOver = false)
                wider -> SidePaneDividerStep(shown, takesOver = true)
                else -> null
            }
        }
    }
}
