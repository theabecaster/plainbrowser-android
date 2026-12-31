package com.plainbrowser.core.browsercore

import kotlin.math.abs

/** What each side of a window loses to the system's bars and to cutouts, in dp. */
data class WindowSides(val left: Double = 0.0, val top: Double = 0.0, val right: Double = 0.0, val bottom: Double = 0.0)

/**
 * What Android says of a window, in dp from its root view's corner: all that [DuoLayoutInput] takes from the system (docs/plan/01, 2.16). The keyboard has no
 * part in it: it covers a page, and must not take the top bar from a window.
 *
 * @property occlusions what controls must avoid: a cutout, the buttons of a desktop window
 * @property folds as the system last told them; which of them count, [input] and [clearPart] decide
 */
data class WindowFacts(
    val size: LayoutSize = LayoutSize(0.0, 0.0), val sides: WindowSides = WindowSides(), val occlusions: List<LayoutRect> = emptyList(),
    val folds: List<LayoutFold> = emptyList(),
) {
    /** The bar's bands, the tabs and the panes are the shell's to add. */
    fun input(): DuoLayoutInput = DuoLayoutInput(
        pageArea = LayoutRect(sides.left, sides.top, swiftMax(0.0, size.width - sides.left - sides.right), swiftMax(0.0, size.height - sides.top)),
        isRegularWidth = WindowClass.isRegularWidth(size.width), isRegularHeight = WindowClass.isRegularHeight(size.height), occlusions = occlusions
    ).withFolds(ownFolds())

    /** Where a sheet may stand beside the folds: on the side of the page's bar in a book, in the lower half of a laptop. Null: nothing divides the window. */
    fun clearPart(layout: DuoLayout): LayoutRect? {
        val parting = ownFolds().filter { it.isSeparating }
        if (parting.isEmpty()) return null
        val page = (layout.chromeLane.start + layout.chromeLane.endInclusive) / 2
        var left = 0.0
        var top = 0.0
        var right = size.width
        for ((fold) in parting) when {
            DuoLayout.verticalFold(fold) == null -> top = swiftMax(top, fold.maxY)
            fold.midX < page -> left = swiftMax(left, fold.maxX)
            else -> right = swiftMin(right, fold.minX)
        }
        return LayoutRect(left, top, right - left, size.height - top)
    }

    private fun ownFolds(): List<LayoutFold> = folds.mapNotNull { fold -> inside(fold.bounds)?.let { fold.copy(bounds = it) } }

    /**
     * The part of a fold that lies in this window. Null for one that runs along its edge or outside, as in split screen, and for one that is not as long as the
     * window: that is the fold of the window before a turn or a new size, and the system tells the new one later.
     */
    private fun inside(fold: LayoutRect): LayoutRect? {
        val isUpright = DuoLayout.verticalFold(fold) != null
        val isWhole = if (isUpright) isAt(fold.minY, 0.0) && isAt(fold.maxY, size.height) else isAt(fold.minX, 0.0) && isAt(fold.maxX, size.width)
        if (!isWhole) return null
        val end = if (isUpright) size.width else size.height
        val from = if (isUpright) fold.minX else fold.minY
        val to = if (isUpright) fold.maxX else fold.maxY
        if (to <= 0 || from >= end) return null
        val start = swiftMax(0.0, from)
        val deep = swiftMin(end, to) - start
        return if (isUpright) fold.copy(x = start, width = deep) else fold.copy(y = start, height = deep)
    }

    /** Less than a dp apart: pixels do not divide evenly. */
    private fun isAt(value: Double, other: Double) = abs(value - other) < 1
}

/**
 * What the root view heard of its window, in one place. News ask for one layout, and Android makes one of all that ask before it; the same said again asks for
 * none. Main thread.
 *
 * @param folds what was last known of this window, so that one made anew stands right at once
 */
class WindowInput(folds: List<LayoutFold> = emptyList(), private val ask: () -> Unit) {
    var facts = WindowFacts(folds = folds)
        private set

    /** Told as the layout begins, so it asks for none. */
    fun sized(size: LayoutSize) { facts = facts.copy(size = size) }
    fun covered(sides: WindowSides, occlusions: List<LayoutRect>) = take(facts.copy(sides = sides, occlusions = occlusions))
    fun folded(folds: List<LayoutFold>) = take(facts.copy(folds = folds))

    private fun take(next: WindowFacts) {
        if (next == facts) return
        facts = next
        ask()
    }
}
