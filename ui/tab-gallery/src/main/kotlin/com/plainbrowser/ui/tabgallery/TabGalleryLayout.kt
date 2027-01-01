package com.plainbrowser.ui.tabgallery

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.LayoutRect
import com.plainbrowser.core.browsercore.WindowClass
import com.plainbrowser.core.browsercore.galleryGridHeight
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Halves go away from zero, as on the iPhone; Kotlin's own `round` takes the even one. */
internal fun rounded(value: Double): Double = if (value < 0) ceil(value - 0.5) else floor(value + 0.5)

/**
 * Where a card sits in the app switcher's cascade, by its place relative to the focused card (`r` = index minus scroll position, in cards). Distances are in card widths.
 *
 * Later tabs lie on top. Cards to the left bunch up and shrink a little: the first shows about 0.21 of a card, the second a sliver more. The card to the right sits 0.78 of a card over and covers
 * the focused card's right edge. One curve joins the two sides, with the same slope at 0, so that no card changes its speed at once as it passes the middle.
 */
internal object CascadeCurve {
    /** How far the left stack reaches at most. */
    const val leftLimit = 0.294
    /** How fast it bunches up: each step shows about 29% of the step before. */
    const val leftDecay = 1.252
    const val rightOffset = 0.78
    /** The first card to the left is this much smaller; deeper ones a little more, to 0.93. */
    const val firstStepShrink = 0.05
    const val slope = leftLimit * leftDecay
    private const val rightBend = rightOffset - slope
    private val firstDepth = depth(-1.0)

    /** From the focus point to the card's centre. */
    fun offset(r: Double): Double = if (r >= 0) slope * r + rightBend * r * r else -leftLimit * (1 - exp(leftDecay * r))
    fun scale(r: Double): Double = 1 - firstStepShrink * depth(r) / firstDepth
    /** How deep in the stack: 0 (the focus, or right of it) to 1 (far left). */
    fun depth(r: Double): Double = if (r >= 0) 0.0 else 1 - exp(leftDecay * r)

    /** Beyond these a card is hidden under its neighbours or off the screen. */
    const val farthestLeft = -4.5
    const val farthestRight = 3.0
}

internal data class GalleryPoint(val x: Double, val y: Double)

/**
 * Where a card shows.
 *
 * @property center of its preview
 * @property depth in the cascade's left stack, 0 to 1
 * @property r its place relative to the focus, in cards (cascade only)
 */
internal data class CardPlacement(val center: GalleryPoint, val scale: Double, val depth: Double, val r: Double)

/**
 * The gallery's geometry as plain values, in dp. A narrow window shows the app switcher's cascade, one row of cards shaped like the page; a wide one shows pages of a grid with an even number of
 * columns. Both scroll sideways, so that a swipe up closes a card everywhere. Every size comes from the gallery's bounds: scrolling measures nothing.
 *
 * @property bottomChrome room for the bar, above the safe area's lower edge
 * @property topChrome room for a control over the cards, under the safe area
 * @property centeredRow in the grid, this many slots (a lone card) sit in one centred row; 0 fills the grid from its top left
 * @property pageTopInset the page's top that a bar covers, which its picture leaves out
 * @property occludedTop the lower edge of a camera over the cards' top: the cascade starts under it
 * @property tabCount a wide grid with a few tabs shows them larger and centred ([isSparse]); 0 leaves it as it is
 */
internal data class TabGalleryMetrics(
    val width: Double,
    val height: Double,
    val safeTop: Double = 0.0,
    val safeLeft: Double = 0.0,
    val safeBottom: Double = 0.0,
    val safeRight: Double = 0.0,
    val isCompactWidth: Boolean,
    val titleLineHeight: Double,
    val bottomChrome: Double = 0.0,
    val topChrome: Double = 0.0,
    val centeredRow: Int = 0,
    val pageTopInset: Double = 0.0,
    val occludedTop: Double = 0.0,
    val tabCount: Int = 0,
) {
    val isCascade get() = isCompactWidth

    // --- The room for the cards: in the safe area, above the bar ---

    val contentMinX = safeLeft
    val contentWidth = max(1.0, width - safeLeft - safeRight)
    val contentMinY = max(safeTop, if (isCascade) occludedTop else 0.0) + topChrome + margin
    val contentHeight = max(1.0, height - safeBottom - bottomChrome - margin - contentMinY)

    /** The row above a card, with its icon and title. */
    val headerHeight = ceil(max(faviconSize, titleLineHeight) + headerGap)

    /** The page's own shape, from under the status bar to the lower edge. A page's picture has it too, so a card of this shape shows the whole picture. */
    val pageAspect = if (width > 0) max(1.0, height - safeTop - pageTopInset) / contentWidth else 1.0

    /** The preview's height over its width. In the cascade a card is the whole page, so the zoom into it is one scale. */
    val thumbnailAspect = when {
        width <= 0 -> 1.0
        isCascade -> pageAspect
        else -> pageAspect.coerceIn(FixedChoices.tabGalleryGridAspect.min, FixedChoices.tabGalleryGridAspect.max)
    }

    private val wideCount = if (contentWidth < FixedChoices.tabGalleryWideWidth) FixedChoices.tabGalleryColumns.narrow else FixedChoices.tabGalleryColumns.wide
    private val isWideCountReadable = wideCount > FixedChoices.tabGalleryColumns.narrow && gridCardWidth(wideCount) >= FixedChoices.tabGalleryMinGridCardWidth

    /** A wide grid with a few tabs: larger cards in the middle instead of small ones in the corner of a large screen. */
    val isSparse = !isCascade && tabCount in 1..FixedChoices.tabGallerySparseCount && isWideCountReadable

    /** Even, so that the middle gap stays on the fold. Fewer and wider where the wide count would leave titles unreadable. */
    val columns = if (isWideCountReadable && !isSparse) wideCount else FixedChoices.tabGalleryColumns.narrow

    /** What two rows leave each preview of the grid. */
    private val roomForTwoRows = (contentHeight - spacing) / 2 - headerHeight

    val cardWidth: Double = if (isCascade) {
        max(1.0, floor(min(contentWidth * cascadeWidthFraction, (contentHeight - headerHeight) / thumbnailAspect)))
    } else {
        // No wider than leaves room for two rows: a page of the grid always shows four tabs at least.
        val forTwoRows = max(1.0, floor(roomForTwoRows / thumbnailAspect))
        min(min(gridCardWidth(columns), forTwoRows), if (isSparse) FixedChoices.tabGallerySparseCardWidth else Double.MAX_VALUE)
    }
    /** Rounded down where up would take the second row from a card whose width was chosen for two. */
    val thumbnailHeight = rounded(cardWidth * thumbnailAspect).let { if (!isCascade && it > roomForTwoRows && roomForTwoRows >= 1) floor(roomForTwoRows) else it }

    /** With its title row. */
    val cardHeight = headerHeight + thumbnailHeight

    /** The way the next card goes to the focus, so that the focused card follows the finger. */
    val cascadeStep = max(1.0, rounded(CascadeCurve.rightOffset * cardWidth))

    /** The centre of the focused card's preview. */
    val focusPoint = GalleryPoint(rounded(contentMinX + contentWidth / 2), contentMinY + rounded((contentHeight - cardHeight) / 2) + headerHeight + thumbnailHeight / 2)

    /** How much of its width a card shows while it rests beside the focus: a card without a picture keeps its words in this column. */
    val siteColumnShare: Double = if (!isCascade || cardWidth <= 1) 1.0 else {
        val left = focusPoint.x + (CascadeCurve.rightOffset - 0.5) * cardWidth
        ((width - safeRight - left) / cardWidth).coerceIn(siteColumnMinShare, 1.0)
    }

    // --- The grid ---

    private fun gridCardWidth(columns: Int) = max(1.0, floor((contentWidth - margin * 2 - spacing * (columns - 1)) / columns))

    val rows = floor((contentHeight + spacing) / (cardHeight + spacing)).toInt().coerceIn(1, maxGridRows)
    val cardsPerPage = columns * rows

    /** The rows that a page centres: all of a full page, or only those that a sparse grid has. */
    val centeredRows = if (isSparse) min(rows, (tabCount + columns - 1) / columns) else rows
    val sideInset = centredInset(columns)

    private fun centredInset(count: Int) = floor((contentWidth - cardWidth * count - spacing * (count - 1)) / 2)

    /** The centre of a card's preview, before any scrolling. */
    fun gridPoint(index: Int): GalleryPoint {
        if (centeredRow in 1..columns && index in 0..<centeredRow) {
            val top = contentMinY + rounded((contentHeight - cardHeight) / 2)
            return GalleryPoint(contentMinX + centredInset(centeredRow) + index * (cardWidth + spacing) + cardWidth / 2, top + headerHeight + thumbnailHeight / 2)
        }
        val within = index % cardsPerPage
        val block = centeredRows * cardHeight + (centeredRows - 1) * spacing
        val top = contentMinY + rounded((contentHeight - block) / 2)
        return GalleryPoint(
            index / cardsPerPage * contentWidth + contentMinX + sideInset + within % columns * (cardWidth + spacing) + cardWidth / 2,
            top + within / columns * (cardHeight + spacing) + headerHeight + thumbnailHeight / 2,
        )
    }

    // --- Scrolling ---

    /** From one resting place to the next: a card, or a page of the grid. */
    val snapUnit = if (isCascade) cascadeStep else contentWidth

    fun stopCount(count: Int) = when {
        count <= 0 -> 1
        isCascade -> count
        else -> (count + cardsPerPage - 1) / cardsPerPage
    }

    fun maxOffset(count: Int) = (stopCount(count) - 1) * snapUnit

    /** Shows a card: in the focus, or on its page. */
    fun restingOffset(index: Int) = if (isCascade) index * cascadeStep else index / cardsPerPage * contentWidth

    /** @param slot a card's place; a fraction is one that moves between two places */
    fun placement(slot: Double, offset: Double): CardPlacement {
        if (isCascade) {
            val r = slot - offset / cascadeStep
            return CardPlacement(GalleryPoint(focusPoint.x + CascadeCurve.offset(r) * cardWidth, focusPoint.y), CascadeCurve.scale(r), CascadeCurve.depth(r), r)
        }
        val lower = max(0, floor(slot).toInt())
        val fraction = slot - lower
        val from = gridPoint(lower)
        val at = when {
            fraction > 0.0001 -> gridPoint(lower + 1).let { GalleryPoint(from.x + (it.x - from.x) * fraction, from.y + (it.y - from.y) * fraction) }
            // Before the first place: on along the first row.
            slot < 0 -> from.copy(x = from.x + slot * (cardWidth + spacing))
            else -> from
        }
        return CardPlacement(at.copy(x = at.x - offset), 1.0, 0.0, 0.0)
    }

    /** The cards that may be on the screen, before any of them moves. */
    fun candidates(offset: Double, count: Int): IntRange {
        if (count <= 0) return IntRange.EMPTY
        val (low, high) = if (isCascade) {
            val at = offset / cascadeStep
            floor(at + CascadeCurve.farthestLeft).toInt() to ceil(at + CascadeCurve.farthestRight).toInt()
        } else {
            (floor(offset / contentWidth).toInt() - 1) * cardsPerPage to (floor((offset + width) / contentWidth).toInt() + 1) * cardsPerPage - 1
        }
        return max(0, low)..min(count - 1, high)
    }

    /**
     * Where a scroll that a finger let go of rests: where it would end, on the nearest card or page. A clear flick moves one at least.
     *
     * @param velocity dp in a millisecond
     */
    fun snappedOffset(projected: Double, current: Double, velocity: Double, count: Int): Double {
        val start = rounded(current / snapUnit)
        var stop = rounded(projected / snapUnit)
        if (stop == start && abs(velocity) > minimumFlick) stop += if (velocity > 0) 1 else -1
        // A page of the grid is a screen to read: one at a time.
        if (!isCascade) stop = stop.coerceIn(start - 1, start + 1)
        return stop.coerceIn(0.0, stopCount(count) - 1.0) * snapUnit
    }

    companion object {
        /** Whether a window of this size shows the cascade: a narrow one, and a wide one that is low. */
        fun isCompact(width: Double, height: Double) = !WindowClass.isRegularWidth(width) || height < FixedChoices.galleryGridHeight

        /**
         * What a cascade card leaves out of its page's top, under the status bar. In an upright window that bar counts once more, as on the iPhone: the card ends above the page's last lines. In one
         * that is wider than high the page is low, and the card has its whole shape.
         */
        fun cascadeTopInset(width: Double, height: Double, safeTop: Double) = if (width > height) 0.0 else safeTop

        /**
         * The lower edge of the cameras over the top of the cards, which stand between [left] and [right] in a gallery [height] high. One that reaches past the middle is at a side, and
         * none takes more than a fifth of the height from the cards.
         */
        fun occludedTop(cameras: List<LayoutRect>, left: Double, right: Double, height: Double): Double {
            val atTheTop = cameras.filter { it.maxX > left && it.minX < right && it.minY < height / 4 && it.maxY <= height / 2 }
            return min(atTheTop.maxOfOrNull { it.maxY } ?: 0.0, height / 5)
        }

        const val margin = 16.0
        const val spacing = 16.0
        /** A cascade card's share of the width. */
        const val cascadeWidthFraction = 0.66
        /** The site's icon over a card, and the icon inside it: a one-tone mark needs room for its plate. */
        const val faviconSize = 20.0
        const val faviconGlyphSide = 16.0
        const val headerGap = 8.0

        // --- A card without a picture: the site's icon over its title and host, on paper ---

        const val siteIconSide = 32.0
        const val siteIconGlyphSide = 26.0
        /** The title's size as a share of the card's width, and its bounds. */
        const val siteTitleWidthShare = 0.072
        const val siteTitleMin = 13.0
        const val siteTitleMax = 21.0
        const val siteTitleLines = 3
        /** The host's size, as a share of the title's. */
        const val siteHostScale = 0.72
        const val siteInsetWidthShare = 0.09
        const val siteInsetMin = 12.0
        const val siteInsetMax = 24.0
        /** The icon's distance from the card's top as a share of its height, between one and two insets. */
        const val siteTopHeightShare = 0.12
        const val siteColumnMinShare = 0.45

        // --- The × ---

        const val closePlateSide = 24.0
        const val closeInset = 2.0
        /** A card has its × while this much of it is uncovered: the next card lies over the last 22% of the focused one. */
        const val closeMinimumShownFraction = 0.5
        const val maxGridRows = 3
        /** Faster than this, in dp in a millisecond, is a flick. */
        const val minimumFlick = 0.3
    }
}

/** A title needs most of the card's width to say anything: a covered card shows only its icon. */
internal object CardTitle {
    const val hidden = 0.55
    const val shown = 0.7
    fun alpha(visibleFraction: Double) = ((visibleFraction - hidden) / (shown - hidden)).coerceIn(0.0, 1.0)
}
