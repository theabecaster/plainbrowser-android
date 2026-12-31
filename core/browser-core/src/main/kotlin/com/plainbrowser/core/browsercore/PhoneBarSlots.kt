package com.plainbrowser.core.browsercore

import kotlin.math.roundToInt

/** The page's buttons in a bar, in their order from the leading end. The pill stands before [Messages]. */
enum class BarButtonKind {
    Back,
    Forward,
    Messages,
    More,
    ;

    val isLeading: Boolean get() = this == Back || this == Forward
}

/** A stretch of the bar's row, in dp from the window's leading edge. */
data class BarSpan(val start: Double, val width: Double) {
    val end: Double get() = start + width

    /** Each edge goes to its own nearest pixel, so what touches in dp touches on every display. */
    fun firstPixel(density: Float) = (start * density).roundToInt()
    fun lastPixel(density: Float) = (end * density).roundToInt()
}

/**
 * Where everything of the phone's bar stands in its row (BrowserViewController.swift: `layOut`, `updateSingleRowPillInsets`; ButtonBar.swift: `updateCapsules`,
 * `setBesidePill`). A button that is hidden gives up its slot. Back is always at the row's leading end and More at its trailing end, and neither ever moves.
 *
 * On a page: Back's capsule, the pill, the capsule of Messages and More. On the start screen ([isBesidePill]): the pill, then one capsule.
 *
 * @param lane what the window has left between the cutout, the system's bars and an active fold
 */
class PhoneBarSlots(lane: BarSpan, shown: Set<BarButtonKind>, val isBesidePill: Boolean) {
    /** In the lane's middle, and no wider than a hand's reach. */
    val row: BarSpan = swiftMax(0.0, swiftMin(MAX_WIDTH, lane.width - 2 * MARGIN)).let { BarSpan(lane.start + (lane.width - it) / 2, it) }

    private val before = if (isBesidePill) emptyList() else BarButtonKind.entries.filter { it.isLeading && it in shown }
    private val after = BarButtonKind.entries.filter { (isBesidePill || !it.isLeading) && it in shown }
    private val slot = if (isBesidePill) ChromeGeometry.barHeight else FixedChoices.topBarHeight

    /** Null when nothing is in it: no empty glass. */
    val leadingCapsule: BarSpan? = if (before.isEmpty()) null else BarSpan(row.start, before.size * slot)
    val trailingCapsule: BarSpan? = if (after.isEmpty()) null else (after.size * slot).let { BarSpan(row.end - it, it) }

    val pill: BarSpan = run {
        // The iPhone's rule: a capsule without a button keeps one slot free, so the pill does not jump for a moment without one.
        val start = if (isBesidePill) row.start else row.start + maxOf(1, before.size) * slot + ChromeGeometry.gap
        val end = row.end - maxOf(1, after.size) * slot - ChromeGeometry.gap
        BarSpan(start, swiftMax(0.0, end - start))
    }

    /** Null for a hidden one. */
    fun button(kind: BarButtonKind): BarSpan? {
        val at = before.indexOf(kind)
        if (at >= 0) return BarSpan(row.start + at * slot, slot)
        val behind = after.indexOf(kind)
        return if (behind < 0) null else BarSpan(row.end - (after.size - behind) * slot, slot)
    }

    /**
     * What a finger may take for [kind]: at least 48 dp, where the slot is drawn 44 dp wide as on the iPhone. A capsule reaches a little into the margin and into
     * the gap before the pill, and its buttons share that.
     */
    fun touch(kind: BarButtonKind): BarSpan? {
        val capsule = (if (kind in before) leadingCapsule else if (kind in after) trailingCapsule else null) ?: return null
        val group = if (kind in before) before else after
        val each = (capsule.width + 2 * REACH) / group.size
        return BarSpan(capsule.start - REACH + group.indexOf(kind) * each, each)
    }

    companion object {
        /** From the lane's ends to the row. */
        const val MARGIN = 12.0
        const val MAX_WIDTH = 640.0
        private const val REACH = 4.0
    }
}
