package com.plainbrowser.core.browsercore


/**
 * Where the top bar and the tab row under it sit, expanded and collapsed (ShellUI/TopChrome.swift), in the root view's coordinates. The pages start
 * at the root view's top edge under a top bar, so the insets are measured from there too.
 *
 * The pill and the bare buttons sit on a band of glass across the top, which shrinks to a slim band with the host while reading. The bar moves by
 * transform and alpha only, and the page's obscured top follows the band's visible bottom frame by frame ([pageObscuredTop]), so a fixed header
 * always sits just under the bar. What a frame asks gives one number and makes no garbage; Swift returns pairs there.
 *
 * @property width the root view's width
 * @property safeTop the safe area's top: under every status item
 * @property corner the corner the status items keep to ([StatusCorner]), null under a status bar across the width
 * @property stripHeight the tab row's height under the bar, 0 when it does not show
 */
@ConsistentCopyVisibility
data class TopChromeGeometry private constructor(val width: Double, val safeTop: Double, val corner: LayoutRect?, val stripHeight: Double) {
    /** The row sits in the status zone, beside the status items, rather than under it. */
    val isInStatusZone: Boolean get() = corner != null

    /** The row's top (the pill's and the buttons'). In the status zone: centered on the corner's middle, never above the corner's top. */
    val rowTop: Double get() = if (corner == null) safeTop + topGap else swiftMax(corner.midY - rowHeight / 2, corner.minY)

    val rowBottom: Double get() = rowTop + rowHeight

    /** How far the row keeps from the leading and trailing edges of the root view: past the corner and [cornerGap], or 0. */
    val rowClearance: RowClearance
        get() = when {
            corner == null -> RowClearance(0.0, 0.0)
            corner.midX > width / 2 -> RowClearance(leading = 0.0, trailing = width - corner.minX + cornerGap)
            else -> RowClearance(leading = corner.maxX + cornerGap, trailing = 0.0)
        }

    data class RowClearance(val leading: Double, val trailing: Double)

    data class RowFrames(val leadingCapsule: LayoutRect, val pill: LayoutRect, val trailingCapsule: LayoutRect)

    /**
     * Where the row's pieces land in [lane] (`DuoLayout.chromeLane`): the button bar from the lane's margin to the status corner's clearance, its two
     * capsules ([leadingCapsule] and [trailingCapsule] wide) at its ends; the address pill as wide as the room between them allows, up to
     * [FixedChoices.topBarPillMaxWidth], then as near the lane's center as that leaves it. Beside a status corner the center comes first.
     */
    fun rowFrames(lane: Lane, leadingCapsule: Double, trailingCapsule: Double): RowFrames {
        val clearance = rowClearance
        val gap = ChromeGeometry.gap
        val barStart = swiftMax(lane.start + edgeMargin, clearance.leading)
        val barEnd = swiftMin(lane.endInclusive - edgeMargin, width - clearance.trailing)
        val pillStart = swiftMax(barStart, barStart + leadingCapsule + gap)
        val pillEnd = swiftMin(barEnd, barEnd - trailingCapsule - gap)
        val middle = (lane.start + lane.endInclusive) / 2
        var room = pillEnd - pillStart
        // Beside a status corner the middle comes first, down to the least width.
        if (corner != null) {
            val even = 2 * swiftMin(middle - pillStart, pillEnd - middle)
            room = swiftMax(even, swiftMin(room, FixedChoices.topBarPillCenteredMinWidth))
        }
        val pillWidth = swiftMax(0.0, swiftMin(FixedChoices.topBarPillMaxWidth, room))
        val pillX = swiftMin(swiftMax(middle - pillWidth / 2, pillStart), pillEnd - pillWidth)
        return RowFrames(
            leadingCapsule = LayoutRect(barStart, rowTop, leadingCapsule, rowHeight), pill = LayoutRect(pillX, rowTop, pillWidth, rowHeight),
            trailingCapsule = LayoutRect(barEnd - trailingCapsule, rowTop, trailingCapsule, rowHeight)
        )
    }

    /** The tab row's frame in [lane] (`DuoLayout.stripLane`), under the controls: the lane's whole width less its margins. */
    fun stripFrame(lane: Lane): LayoutRect =
        LayoutRect(lane.start + edgeMargin, stripTop, swiftMax(0.0, lane.endInclusive - lane.start - 2 * edgeMargin), stripHeight)

    /**
     * The tab row's top: under the bar's row, and in the status zone under the status items too, so it always spans its lane. Under the status items
     * it keeps [FixedChoices.tabStripStatusGap] from their bottom, more than the gap under the row: their backing reaches below the region the system
     * reports. A corner that already runs down to the safe area's top needs only the row's gap under it.
     */
    val stripTop: Double
        get() {
            if (corner == null) return rowBottom + gap
            val underItems = swiftMin(corner.maxY + FixedChoices.tabStripStatusGap, swiftMax(corner.maxY, safeTop) + gap)
            return swiftMax(rowBottom + gap, underItems)
        }

    /** The bottom of the expanded bar: its row, or the tab row under it. */
    val expandedBottom: Double get() = (if (stripHeight > 0) stripTop + stripHeight else rowBottom) + gap

    /**
     * The collapsed band's bottom: the page's top boundary while reading. In the status zone the status items fade out as the bar collapses, so the
     * band is slim with the host alone; under a status bar across the width it is the host's row under it.
     */
    val collapsedBandBottom: Double get() = if (hidesStatusItemsWhileReading) FixedChoices.topBandCollapsedWithoutStatus else statusRowBandBottom

    /** The status items fade out while reading: they keep to a corner of the bar's own row. */
    val hidesStatusItemsWhileReading: Boolean get() = isInStatusZone && FixedChoices.topBarHidesStatusItemsWhileReading

    /** The band's bottom with the status items showing: under their row; under a status bar across the width, the host's row under it. */
    val statusRowBandBottom: Double
        get() = if (corner == null) safeTop + FixedChoices.topBandHostRow else swiftMax(rowBottom, corner.maxY) + gap

    /** The expanded band's bottom: the glass behind the row, and the tab row under it when it shows. Never above the row band's. */
    val expandedBandBottom: Double get() = swiftMax(expandedBottom, rowBandBottom)

    /** The host's vertical center in the collapsed band. */
    val hostCenterY: Double
        get() = when {
            hidesStatusItemsWhileReading -> collapsedBandBottom - gap - FixedChoices.topBandHostRow / 2
            isInStatusZone -> rowTop + rowHeight / 2
            else -> safeTop + FixedChoices.topBandHostRow / 2
        }

    /**
     * The band's vertical translation at collapse [progress]: its bottom edge rises from the expanded bar's bottom to the collapsed band's. Past 1
     * the band stays: a top bar never hides.
     */
    fun bandTranslation(progress: Double): Double = bandTranslation(reading = progress, strip = progress)

    /** The band's bottom without the tab row: under the bar's row, never above the collapsed band's. */
    val rowBandBottom: Double get() = swiftMax(rowBottom + gap, statusRowBandBottom)

    /** Where the tab row's reveal ends ([stripReveal]): the page's obscured top, or the status row's band where the status items go with the bar. */
    val stripRevealFloor: Double get() = if (hidesStatusItemsWhileReading) statusRowBandBottom else obscuredInset

    /**
     * The band's vertical translation for the bar's collapse ([reading]) and the tab row's progress toward gone ([strip]) apart: the tab row going (a
     * page scrolled past its top) takes away only its own part, so an expanded bar mid-page keeps its row on glass.
     */
    fun bandTranslation(reading: Double, strip: Double): Double {
        val r = share(reading)
        val s = swiftMax(share(strip), r)
        return -(expandedBandBottom - rowBandBottom) * s - (rowBandBottom - collapsedBandBottom) * r
    }

    /**
     * How far the band's bottom comes down over the page as the bar goes from collapse [from] to [to] (the row's part only): 0 when it rises. Without
     * a push of the page the growing band would cover the lines the reader was on.
     */
    fun bandGrowth(from: Double, to: Double): Double = swiftMax(0.0, share(from) - share(to)) * (rowBandBottom - collapsedBandBottom)

    /** The same for the tab row's part of the band, as its share goes from [from] to [to] (1 tucked). 0 when it goes under. */
    fun stripGrowth(from: Double, to: Double): Double =
        if (!(stripHeight > 0)) 0.0 else swiftMax(0.0, share(from) - share(to)) * (expandedBandBottom - rowBandBottom)

    /**
     * The tab row's progress (1 tucked) that puts the band's visible bottom at [forBandBottom] with the collapse at [reading], never further out than
     * all the way, never further under than the field. A finger moving up mid-page brings the tab row out by this, so the band never covers the lines
     * the finger brings down.
     */
    fun strip(forBandBottom: Double, reading: Double): Double {
        val part = expandedBandBottom - rowBandBottom
        val r = share(reading)
        if (!(stripHeight > 0 && part > 0)) return r
        val s = (expandedBandBottom - (rowBandBottom - collapsedBandBottom) * r - forBandBottom) / part
        return swiftMin(swiftMax(s, r), 1.0)
    }

    /**
     * How much of the tab row a page scrolled to [offset] allows: 1 while the page's top is in view (it starts under the tab row, at
     * [expandedInset]), 0 once it has scrolled the tab row's height, in between in step with the page. 1 without a tab row.
     *
     * @param rest where that page rests at its top; minus [expandedInset] once the bar's inset is applied
     */
    fun stripReveal(offset: Double, rest: Double = -expandedInset): Double {
        val travel = expandedInset - stripRevealFloor
        if (!(stripHeight > 0 && travel > 0)) return 1.0
        return share(1 - (offset - rest) / travel)
    }

    /**
     * The pill's vertical translation at collapse [progress], for a transform about its center with [pillScale]: its text shrinks to the host's size
     * and moves to the host's row while the pill fades, so the address reads as one text growing small.
     */
    fun pillTranslation(progress: Double): Double = (hostCenterY - (rowTop + rowHeight / 2)) * share(progress)

    /**
     * The buttons' vertical translation at [progress], for a transform about their own center with [pillScale]: they ride with the pill, so the row
     * reads as one bar shrinking.
     *
     * @param offsetY the pill's center from the buttons' center, both untransformed
     */
    fun buttonsTranslationY(progress: Double, offsetY: Double): Double = offsetY * (1 - pillScale(progress)) + pillTranslation(progress)

    /** The line the tab row tucks under while the bar collapses: a clip there cuts it, so it goes under the row's band rather than fading. */
    val stripClipTop: Double get() = rowBandBottom

    /** The tab row's rise: the band's own translation, so it rides on the band's bottom edge and no page shows between them. */
    fun stripTranslation(reading: Double, strip: Double): Double = if (!(stripHeight > 0)) 0.0 else bandTranslation(reading, strip)

    /** The same with the bar and the tab row at one progress (the tab row following the field, unlatched). */
    fun stripTranslation(progress: Double): Double = stripTranslation(reading = progress, strip = progress)

    /** The tab row's top as drawn: where it is, or the clip line once it has passed it. */
    fun stripVisibleTop(reading: Double, strip: Double): Double = swiftMax(stripTop + stripTranslation(reading, strip), stripClipTop)

    /** The share of the tab row's height still below the clip line (0: it is hidden, so its glass draws nothing). 1 without a tab row. */
    fun stripVisibleFraction(reading: Double, strip: Double): Double {
        if (!(stripHeight > 0)) return 1.0
        val bottom = stripTop + stripHeight + stripTranslation(reading, strip)
        return share((bottom - stripVisibleTop(reading, strip)) / stripHeight)
    }

    /** The page's least obscured top inset: the collapsed band's bottom (CSS `svh`'s viewport). */
    val obscuredInset: Double get() = collapsedBandBottom

    /**
     * The page's obscured top for the band as drawn, every frame of a collapse, a regrow and a held finger: a fixed or sticky header always sits just
     * under the visible bar. Never above the collapsed band, never below the expanded one.
     */
    fun pageObscuredTop(reading: Double, strip: Double): Double =
        swiftMin(swiftMax(expandedBandBottom + bandTranslation(reading, strip), obscuredInset), expandedBandBottom)

    /** The expanded bar's height over the page: where the page's first line rests. In the status zone never above the corner's bottom. */
    val expandedInset: Double get() = swiftMax(expandedBandBottom, corner?.maxY ?: 0.0)

    /** The largest viewport inset: the expanded bar, and strictly larger than the obscured inset. */
    val maximumViewportInset: Double get() = swiftMax(expandedInset, obscuredInset + 1)

    /** The share of the [screen] the bar covers at rest, or while reading ([collapsed]). */
    fun chromeShare(screen: LayoutSize, collapsed: Boolean): Double =
        if (!(screen.width > 0 && screen.height > 0)) 0.0 else (if (collapsed) obscuredInset else expandedInset) / screen.height

    companion object {
        operator fun invoke(width: Double, safeTop: Double, corner: LayoutRect? = null, stripHeight: Double): TopChromeGeometry {
            // A corner too thin to hold the row's controls beside it is a status bar across the width.
            val holds = corner != null && corner.width > 0 && corner.height > 0 && (corner.minX > 0 || corner.maxX < width)
            return TopChromeGeometry(width, safeTop, corner.takeIf { holds }, stripHeight)
        }

        /** The bar's row: one control high. */
        val rowHeight: Double get() = FixedChoices.topBarHeight

        /** Between a status bar across the width and the row. */
        const val topGap = 2.0

        /** Between the row and the tab row, and under the lowest of them. */
        const val gap = 4.0

        /** Between the lane's edges and the capsules, the pill and the tab row. */
        const val edgeMargin = 12.0

        /** Between the row's end and the status items' left edge. */
        val cornerGap: Double get() = FixedChoices.statusItemsGap

        /** The collapsed pill's size relative to the expanded one. */
        val compactScale: Double get() = FixedChoices.topBarCollapsedScale

        /** Where the handoff is over: the pill gone. */
        val handoffEnd: Double = FixedChoices.addressHandoffPillFade.endInclusive

        // A range's ends are objects, and these are asked for on every frame.
        private val pillFadeStart: Double = FixedChoices.addressHandoffPillFade.start
        private val stripFadeStart: Double = FixedChoices.stripTuckFade.start
        private val stripFadeEnd: Double = FixedChoices.stripTuckFade.endInclusive

        /**
         * Where a page at [offset] goes as the band grows by [growth] over it: down by as much, so its first visible line stays just under the band,
         * never past its top ([start], its rest under the expanded bar). A page at its top is already clear of the band.
         */
        fun pushedOffset(offset: Double, start: Double, growth: Double): Double =
            if (!(growth > 0 && offset > start)) offset else swiftMax(start, offset - growth)

        /** The pill's scale at collapse [progress] (0 expanded, 1 collapsed). Past 1 nothing changes. */
        fun pillScale(progress: Double): Double = 1 - (1 - compactScale) * share(progress)

        /**
         * The pill's opacity: whole until [FixedChoices.addressHandoffPillFade] begins, gone at its end. Under it the host is already whole
         * ([hostAlpha]) and exactly where the pill's shell and text are, so the handoff reads as one pill shrinking.
         */
        fun pillAlpha(progress: Double): Double = 1 - smoothstep(pillFadeStart, handoffEnd, progress)

        /** The host's opacity in the band: whole by [FixedChoices.addressHandoffHostWhole] of the collapse, before the pill above it fades. */
        fun hostAlpha(progress: Double): Double = smoothstep(0.0, FixedChoices.addressHandoffHostWhole, progress)

        /** The host capsule's width on screen at [progress]: exactly the pill's shell until the pill is gone, then on to its own by 1. */
        fun hostShellWidth(progress: Double, pillWidth: Double, hostWidth: Double): Double = shell(progress, pillWidth, hostWidth)

        /** Its height, the same way. */
        fun hostShellHeight(progress: Double, pillHeight: Double, hostHeight: Double): Double = shell(progress, pillHeight, hostHeight)

        private fun shell(progress: Double, pill: Double, host: Double): Double {
            val settled = hostSettle(share(progress))
            return pill * pillScale(progress) * (1 - settled) + host * settled
        }

        /** How far the host has gone from the pill's place and shape to its own: 0 until the pill is gone, 1 at the end of the collapse. */
        fun hostSettle(progress: Double): Double = share((progress - handoffEnd) / (1 - handoffEnd))

        /**
         * The host's scale at [progress], relative to its own (collapsed) size: the pill's text size at that moment.
         *
         * @param textRatio the pill's font size over the host's. The host's font is rounded to a whole size, so the views pass their own.
         */
        fun hostScale(progress: Double, textRatio: Double = 1 / compactScale): Double = pillScale(progress) * textRatio

        /** The buttons' horizontal translation, with [buttonsTranslationY]. */
        fun buttonsTranslationX(progress: Double, offsetX: Double): Double = offsetX * (1 - pillScale(progress))

        /** The buttons' opacity: gone when the pill hands the address to the band's host. */
        fun buttonsAlpha(progress: Double): Double = 1 - share(progress / handoffEnd)

        /**
         * The tab row's opacity for the share of it still below the clip line: whole while most of it shows, then softening to nothing before the
         * last of it goes under, so a tab cut by the line never shows as a fragment under the pill.
         */
        fun stripAlpha(visible: Double): Double = smoothstep(stripFadeStart, stripFadeEnd, visible)

        private fun smoothstep(from: Double, to: Double, value: Double): Double {
            val t = share((value - from) / (to - from))
            return t * t * (3 - 2 * t)
        }
    }
}

/** What the collapsed top band says: the page's site, nothing else. */
object TopBandHost {
    /**
     * [host] as the band shows it while reading: without "www." and a trailing dot. Never cut to the registrable domain: without the public suffix
     * list that makes "alice.github.io" read "github.io", the hosting service instead of the site.
     */
    fun baseDomain(host: String): String {
        val name = host.lowercase().removeSuffix(".")
        return if (name.length > 4) name.removePrefix("www.") else name
    }
}
