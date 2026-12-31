package com.plainbrowser.core.browsercore

import kotlin.math.abs

// The one layout rule (ShellUI/DuoLayout.swift; docs/plan/03, 2.3 item 1), as plain values: which bar, which tab list, which panes, and where
// they stand. The shell feeds it the window's area and folds, never the device or the screen, and applies what it returns. The answers are never
// stored: a change of size or fold asks again.

/** What the layout is decided from. All places are in the root view's coordinates. */
data class DuoLayoutInput(
    /** The area pages may use: the window less the system's side insets, down to the bottom edge (the chrome floats over it). */
    val pageArea: LayoutRect,
    /** The window is regular both ways: [WindowClass]. */
    val isRegularWidth: Boolean,
    val isRegularHeight: Boolean,
    val tabLayout: TabLayout = FixedChoices.defaultTabLayout,
    /** The sidebar state the user left it in. */
    val requestedSidebar: SidebarState = SidebarState.Rail,
    /** Panes in the window ([TabStore]): one, or two for a split. */
    val paneCount: Int = 1,
    /** Page tabs in the window (regular and private). */
    val tabCount: Int = 2,
    val focusedPane: Int = 0,
    /** The fold: its place even when the screen is flat. [withFolds] picks it where there are several. */
    val division: LayoutRect? = null,
    /** Nothing may lie across the fold: [LayoutFold.isSeparating]. */
    val isDivisionActive: Boolean = false,
    /** Every other fold that nothing may lie across (a screen that folds twice): the bar and the tab row keep to one side of each. */
    val gutters: List<LayoutRect> = emptyList(),
    /** Regions controls must avoid: a camera, the buttons of a desktop window. */
    val occlusions: List<LayoutRect> = emptyList(),
    /** The band the bar's row stands in, from top to bottom, to test against the occlusions. */
    val chromeBand: Lane = 0.0..0.0,
    /** The band the tab row stands in under a top bar; null to use [chromeBand]. */
    val stripBand: Lane? = null,
    /**
     * The status items' corner under a top bar ([StatusCorner]). The top bar keeps clear of it itself ([TopChromeGeometry.rowClearance]),
     * so the occlusions inside it cut neither lane. Always null on Android, whose status bar spans the width.
     */
    val statusCorner: LayoutRect? = null,
    /** The user opened the side pane (Reader, Find, History, Messages next to the page) in this window. */
    val sidePaneOpen: Boolean = false,
    /** The width the user left the pane's divider at, and whether the pane has the whole width (the page out of sight). */
    val sidePaneWidth: SidePaneWidth = SidePaneWidth.Narrow,
    val sidePaneTakesOver: Boolean = false,
) {
    /**
     * The same window with its [folds]. The one that stands upright nearest the middle of the pages divides them; every other upright one that
     * nothing may lie across is a gutter. A fold across the window (a laptop's) changes nothing.
     */
    fun withFolds(folds: List<LayoutFold>): DuoLayoutInput {
        val upright = folds.filter { DuoLayout.verticalFold(it.bounds) != null }
        val dividing = upright.minByOrNull { abs(it.bounds.midX - pageArea.midX) }
        return copy(
            division = dividing?.bounds, isDivisionActive = dividing?.isSeparating == true,
            gutters = upright.filter { it !== dividing && it.isSeparating }.map { it.bounds }
        )
    }
}

/**
 * One fold of the screen, as Jetpack WindowManager's `FoldingFeature` tells it.
 *
 * @property isSeparating nothing may lie across it: the screen is partly folded there, or it is the hinge between two screens. The library's word alone:
 *   a width says nothing, a bending screen that lies flat may have one too
 */
data class LayoutFold(val bounds: LayoutRect, val isSeparating: Boolean = false)

/** Which windows are wide and high enough for the top bar, the twin of iOS's regular size classes (docs/plan/03, 2.3 item 1). */
object WindowClass {
    fun isRegularWidth(windowWidth: Double): Boolean = windowWidth >= FixedChoices.regularWindowWidth

    fun isRegularHeight(windowHeight: Double): Boolean = windowHeight >= FixedChoices.regularWindowHeight
}

/** Where everything goes for one [DuoLayoutInput]. */
data class DuoLayout(
    /**
     * Tab Layout applies here: regular both ways and a page area at least [FixedChoices.sideTabsMinimumPageWidth] wide. Elsewhere the switcher is
     * the only tab list, and Settings has no row for it.
     */
    val tabLayoutAvailable: Boolean,
    /**
     * The layout in effect: the setting, or Above where even the sidebar's rail would leave the page too narrow; null where Tab Layout does not
     * apply.
     */
    val tabLayout: TabLayout?,
    /** The sidebar is in effect (Left or Right, from the first tab); it may rest Hidden. */
    val showsSidebar: Boolean,
    /** The tab row is on screen under the top bar's controls. */
    val showsStrip: Boolean,
    /** The state the sidebar rests in now (the request, limited by split, fold and side pane). */
    val sidebar: SidebarState,
    /** The widest state the sidebar may take now. */
    val widestSidebar: SidebarState,
    /** How far the sidebar pushes the pages: its width when docked, the rail's when Expanded floats over the page. */
    val sidebarDockWidth: Double,
    /** Expanded floats over the page: docked, it would leave the page under the minimum width. */
    val sidebarFloats: Boolean,
    /**
     * Expanded, the sidebar opens over the top bar's leading end too: beside it the bar would have less than [FixedChoices.topBarMinimumLane].
     * True whatever state the sidebar is in now, so the shell can raise it before it widens.
     */
    val expandedSidebarCoversChrome: Boolean,
    /** A split can show here (regular both ways, each pane at least the minimum width). */
    val splitAvailable: Boolean,
    /** Both panes are on screen. A window with two panes where the split can't show shows only the focused one. */
    val splitShown: Boolean,
    /** The panes' frames: one, or two side by side (first, then second). */
    val paneFrames: List<LayoutRect>,
    /** The focused pane's frame. */
    val focusedPaneFrame: LayoutRect,
    /**
     * The lane for the pill, the search field and toasts: the focused pane (all the pages under a top bar, which acts on the focused one), moved
     * off a floating sidebar, a fold nothing may lie across and the occlusions.
     */
    val chromeLane: Lane,
    /** The tab row's lane: [chromeLane], except that only occlusions in the row's own band cut it. */
    val stripLane: Lane,
    /**
     * The column the side pane takes, null while it is closed or can't show. Beside the page at the trailing end of the pages; in a split, the
     * second pane's place; partly folded, the half after the fold.
     */
    val sidePaneColumn: LayoutRect?,
    /** How far the side pane pushes the pages' trailing edge in (0 when it covers a split's second pane). */
    val sidePaneDockWidth: Double,
    /** The side pane is over the split's second pane, which keeps its page but is out of sight. */
    val sidePaneCoversSecondPane: Boolean,
    /** Where the divider between the page and the pane can rest, null where it can't be dragged. */
    val sidePaneDivider: SidePaneDividerGeometry?,
    /** The pane has the whole width: the pages keep their frames out of sight, so giving the width back lays out nothing. */
    val sidePaneTakesOver: Boolean,
) {
    /** The chrome is a top bar: wherever Tab Layout applies. Elsewhere it is the bar at the bottom. */
    val chromeOnTop: Boolean get() = tabLayoutAvailable

    /** The sidebar is on the trailing side (Right). */
    val sidebarOnRight: Boolean get() = tabLayout == TabLayout.Right

    /** The tab row's height. It floats under the top bar, over the pages, and hides with the bar. */
    val stripHeight: Double get() = if (showsStrip) FixedChoices.tabStripHeight else 0.0

    /** The side pane can open here: wherever the top bar is. Elsewhere Reader, Find, History and Messages fill the window. */
    val sidePaneAvailable: Boolean get() = chromeOnTop

    companion object {
        operator fun invoke(input: DuoLayoutInput): DuoLayout {
            val area = input.pageArea
            val regular = input.isRegularWidth && input.isRegularHeight
            val rail = SidebarState.Rail.width
            val onTop = regular && area.width >= FixedChoices.sideTabsMinimumPageWidth
            val tabLayout = when {
                !onTop -> null
                !(area.width - rail >= FixedChoices.sidebarRailMinimumPageWidth) -> TabLayout.Above
                else -> input.tabLayout
            }
            val isSidebar = tabLayout == TabLayout.Left || tabLayout == TabLayout.Right
            val onRight = tabLayout == TabLayout.Right
            val listsTabs = input.tabCount > 1
            // The sidebar holds New Tab, so it shows from the first tab.
            val showsSidebar = isSidebar && (FixedChoices.sidebarShowsWithOneTab || listsTabs)
            // The row is part of the bar and shows with one tab too. With no tabs it has nothing to list.
            val showsStrip = tabLayout == TabLayout.Above && input.tabCount > 0 && (FixedChoices.tabRowShowsWithOneTab || listsTabs)

            val vertical = input.division?.let(::verticalFold)
            val minimumPane = FixedChoices.splitMinimumPaneWidth
            // A split needs two panes of the minimum width beside the narrowest docked sidebar.
            val splitAvailable = regular && area.width - (if (isSidebar) rail else 0.0) >= 2 * minimumPane
            val splitShown = splitAvailable && input.paneCount > 1

            val expandedWidth = SidebarState.Expanded.width
            var widest = SidebarState.Hidden
            var sidebar = SidebarState.Hidden
            var floats = false
            var dockWidth = 0.0
            var coversChrome = false
            if (showsSidebar) {
                widest = if (splitShown || input.isDivisionActive || input.sidePaneOpen) SidebarState.Rail else SidebarState.Expanded
                sidebar = minOf(input.requestedSidebar, widest)
                val expandedLeavesRoom = area.width - expandedWidth >= FixedChoices.sideTabsMinimumPageWidth
                floats = sidebar == SidebarState.Expanded && !expandedLeavesRoom
                dockWidth = if (floats) rail else sidebar.width
                // Floating, it takes its width from the bar's lane; where that leaves the bar too little it opens over the bar instead.
                coversChrome = !expandedLeavesRoom && area.width - expandedWidth < FixedChoices.topBarMinimumLane
            }

            // The tab row floats with the top bar; only a docked sidebar and the side pane move the pages.
            val allPanes = LayoutRect(area.minX + (if (onRight) 0.0 else dockWidth), area.minY, swiftMax(0.0, area.width - dockWidth), area.height)
            val span = allPanes.minX..allPanes.maxX
            val coversSecondPane = onTop && input.sidePaneOpen && splitShown
            var panes = allPanes
            var divider: SidePaneDividerGeometry? = null
            var column: LayoutRect? = null
            var sidePaneDock = 0.0
            if (onTop && input.sidePaneOpen && !splitShown) {
                // Partly folded, the page and the pane each take one side of the fold, where both keep the pane's minimum: no divider.
                val minimum = FixedChoices.sidePaneMinimumWidth
                val fold = vertical?.takeIf {
                    input.isDivisionActive && it.minX - allPanes.minX >= minimum && allPanes.maxX - it.maxX >= minimum
                }
                val pageEnd: Double
                if (fold != null) {
                    pageEnd = fold.minX
                    column = LayoutRect(fold.maxX, allPanes.minY, allPanes.maxX - fold.maxX, allPanes.height)
                } else {
                    divider = SidePaneDividerGeometry(span)
                    val width = divider.rest(input.sidePaneWidth).paneWidth
                    pageEnd = allPanes.maxX - width
                    column = LayoutRect(pageEnd, allPanes.minY, width, allPanes.height)
                }
                panes = panes.copy(width = swiftMax(0.0, pageEnd - allPanes.minX))
                sidePaneDock = allPanes.maxX - pageEnd
            }

            val paneFrames: List<LayoutRect>
            var focused: LayoutRect
            if (splitShown) {
                // Flat: on the crease when it leaves both panes their minimum, else halves. Partly folded: one pane each side of the fold.
                var splitX = panes.midX
                var gap = 0.0
                if (vertical != null && vertical.midX - panes.minX >= minimumPane && panes.maxX - vertical.midX >= minimumPane) {
                    splitX = vertical.midX
                    if (input.isDivisionActive) gap = vertical.width
                }
                val first = LayoutRect(panes.minX, panes.minY, splitX - gap / 2 - panes.minX, panes.height)
                val second = LayoutRect(splitX + gap / 2, panes.minY, panes.maxX - splitX - gap / 2, panes.height)
                paneFrames = listOf(first, second)
                focused = if (input.focusedPane == 1) second else first
                if (coversSecondPane) {
                    // The pane takes the second pane's place; the first one is the page it serves. Its divider rests on the split line only.
                    column = second
                    focused = first
                    if (!input.isDivisionActive) divider = SidePaneDividerGeometry(span, onlyRest = allPanes.maxX - second.minX)
                }
            } else {
                paneFrames = listOf(panes)
                focused = panes
            }

            // The pane with the whole width covers the pages, which keep their frames out of sight, and the top bar spans it.
            val takesOver = divider != null && input.sidePaneTakesOver
            if (takesOver) column = allPanes

            // A top bar spans the pages: a pane of a split is too narrow for a bar of its own. Partly folded, the panes sit either side of the
            // fold and the bar keeps to the focused one.
            val spansPanes = onTop && !(splitShown && input.isDivisionActive) && !coversSecondPane
            var lane: Lane = when {
                takesOver -> span
                spansPanes -> panes.minX..panes.maxX
                else -> focused.minX..focused.maxX
            }
            if (floats && !coversChrome) {
                lane = lane(lane, avoiding = if (onRight) (area.maxX - expandedWidth)..area.maxX else area.minX..(area.minX + expandedWidth))
            }
            // The pill and toasts keep off a fold that nothing may lie across.
            if (input.isDivisionActive && vertical != null) lane = lane(lane, clearing = vertical)
            for (gutter in input.gutters) lane = lane(lane, clearing = gutter)

            var strip = lane
            val corner = if (onTop) input.statusCorner else null
            // Only regions within the status zone that meet the corner are the bar's own to clear; anything reaching below it still moves the lanes.
            val statusZoneBottom = area.minY + FixedChoices.statusZoneRounding
            val stripBand = input.stripBand ?: input.chromeBand
            for (region in input.occlusions) {
                // A region as wide as the pages leaves no side to keep to, so it moves no lane.
                if (region.minX <= area.minX + 0.5 && region.maxX >= area.maxX - 0.5) continue
                if (corner != null && region.maxY <= statusZoneBottom && region.intersects(corner)) continue
                val covered = region.minX..region.maxX
                if (region.meets(input.chromeBand)) lane = lane(lane, avoiding = covered)
                if (region.meets(stripBand)) strip = lane(strip, avoiding = covered)
            }

            return DuoLayout(
                tabLayoutAvailable = onTop, tabLayout = tabLayout, showsSidebar = showsSidebar, showsStrip = showsStrip, sidebar = sidebar,
                widestSidebar = widest, sidebarDockWidth = dockWidth, sidebarFloats = floats, expandedSidebarCoversChrome = coversChrome,
                splitAvailable = splitAvailable, splitShown = splitShown, paneFrames = paneFrames, focusedPaneFrame = focused, chromeLane = lane,
                stripLane = strip, sidePaneColumn = column, sidePaneDockWidth = sidePaneDock, sidePaneCoversSecondPane = coversSecondPane,
                sidePaneDivider = divider, sidePaneTakesOver = takesOver
            )
        }

        private fun LayoutRect.meets(band: Lane): Boolean = minY < band.endInclusive && maxY > band.start

        /** The [division] as an upright crease (a book), or null for one across the window (a laptop), which needs no layout of its own. */
        fun verticalFold(division: LayoutRect): LayoutRect? = division.takeIf { it.height > it.width }

        /**
         * [lane] off a fold, with [FixedChoices.chromeCreaseClearance] more room on the side that faces it, so the pill and toasts keep clearly
         * to their half. A lane that doesn't reach the fold is left as it is.
         */
        fun lane(lane: Lane, clearing: LayoutRect): Lane {
            val off = lane(lane, avoiding = clearing.minX..clearing.maxX)
            var lower = off.start
            var upper = off.endInclusive
            // The end that meets the fold, whether the fold cut the lane there or a pane already ended at it.
            if (abs(upper - clearing.minX) <= 0.5) upper = swiftMax(lower, upper - FixedChoices.chromeCreaseClearance)
            if (abs(lower - clearing.maxX) <= 0.5) lower = swiftMin(upper, lower + FixedChoices.chromeCreaseClearance)
            return lower..upper
        }

        /** [lane] without the obstacle [avoiding]: the larger side left, or [lane] when they don't meet. */
        fun lane(lane: Lane, avoiding: Lane): Lane {
            if (!(avoiding.start < lane.endInclusive && avoiding.endInclusive > lane.start)) return lane
            val leading = lane.start..swiftMax(lane.start, avoiding.start)
            val trailing = swiftMin(lane.endInclusive, avoiding.endInclusive)..lane.endInclusive
            return if (leading.width >= trailing.width) leading else trailing
        }
    }
}
