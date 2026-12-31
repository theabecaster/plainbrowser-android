package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/**
 * Every Duo state from docs/plan.md, section 6, on the layout model. Geometry is the real Duo's:
 * outer 466x678 portrait with the system's vertical bar (about 84 pt) on the trailing edge, inner
 * 951x669 landscape with the crease at the center. On the inner screen Plain turns the vertical
 * bar off and shows a top bar, as Safari does, so the page area is the full width under the
 * status bar.
 */
class DuoLayoutTests {
    private val bar = 84.0
    private val statusBar = 24.0
    private val rail = 52.0
    /** Inner landscape: the full width under the status bar. */
    private val innerLandscape = LayoutRect(x = 0.0, y = statusBar, width = 951.0, height = 669.0 - statusBar)
    /** Inner portrait. */
    private val innerPortrait = LayoutRect(x = 0.0, y = statusBar, width = 669.0, height = 951.0 - statusBar)
    /** Inner landscape with the vertical bar left on (as before the top bar): 867 pt of page. */
    private val besideBar = LayoutRect(x = 0.0, y = 0.0, width = 951.0 - bar, height = 669.0)
    /**
     * The crease of the inner screen as the simulator reports it (`.includeInactive`), the same
     * rect flat (inactive) and partly folded (active).
     */
    private val flatFold = LayoutRect(x = 455.5, y = 0.0, width = 40.0, height = 669.0)
    private val bookFold = flatFold

    private fun inner(
        layout: TabLayout = TabLayout.Above, sidebar: SidebarState = SidebarState.Rail, panes: Int = 1, tabs: Int = 3, focused: Int = 0,
        fold: LayoutRect? = flatFold, active: Boolean = false, area: LayoutRect = innerLandscape
    ): DuoLayout =
        DuoLayout(DuoLayoutInput(
            pageArea = area, isRegularWidth = true, isRegularHeight = true, tabLayout = layout,
            requestedSidebar = sidebar, paneCount = panes, tabCount = tabs, focusedPane = focused, division = fold,
            isDivisionActive = active
        ))

    @Test fun outerScreenShowsOnePaneAndNoSideTabs() {
        val outer = DuoLayout(DuoLayoutInput(
            pageArea = LayoutRect(x = 0.0, y = 24.0, width = 466.0 - bar, height = 654.0), isRegularWidth = false, isRegularHeight = true,
            tabLayout = TabLayout.Left, paneCount = 2, focusedPane = 1
        ))
        expect(!outer.tabLayoutAvailable)
        expect(!outer.chromeOnTop, "the outer screen keeps the bottom pill and the vertical bar")
        expect(outer.tabLayout == null, "the app switcher is the only tab list")
        expect(!outer.showsStrip)
        expect(!outer.showsSidebar)
        expect(!outer.splitAvailable)
        expect(!outer.splitShown)
        expect(outer.paneFrames.size == 1)
        expect(outer.chromeLane == 0.0..(466.0 - bar))
    }

    @Test fun innerScreenHasATopBarInBothOrientations() {
        expect(inner().chromeOnTop)
        expect(inner(area = innerPortrait).chromeOnTop)
        // The page keeps the full width and height: the bar and the strip float over it.
        val above = inner(layout = TabLayout.Above)
        expect(above.paneFrames == listOf(innerLandscape))
    }

    @Test fun innerPortraitKeepsTheSidebarAsARail() {
        // 669 pt wide: the rail leaves a 617 pt page, so Left and Right stay what they are in
        // landscape (the owner: "in portrait the sidebar disappears"). Two panes would be 334 pt
        // each, so no split.
        for ((setting, onRight) in listOf(TabLayout.Left to false, TabLayout.Right to true)) {
            val portrait = inner(layout = setting, panes = 2, area = innerPortrait)
            expect(portrait.tabLayoutAvailable)
            expect(portrait.tabLayout == setting)
            expect(portrait.showsSidebar && !portrait.showsStrip)
            expect(portrait.sidebarOnRight == onRight)
            expect(portrait.sidebar == SidebarState.Rail)
            expect(portrait.sidebarDockWidth == rail)
            expect(portrait.paneFrames == listOf(LayoutRect(
                x = if (onRight) 0.0 else rail, y = statusBar, width = 669.0 - rail, height = 951.0 - statusBar
            )))
            expect(portrait.paneFrames[0].width >= 600.0)
            expect(!portrait.splitAvailable)
        }
        val above = inner(layout = TabLayout.Above, panes = 2, area = innerPortrait)
        expect(above.tabLayout == TabLayout.Above)
        expect(above.showsStrip && !above.showsSidebar)
        expect(above.paneFrames.size == 1)
    }

    @Test fun portraitExpandedOpensOverThePageAndTheBar() {
        // 669 - 260 = 409 pt: no page fits beside Expanded and no bar either, so it floats over
        // both; the page keeps the rail's width and the bar its lane.
        for ((setting, onRight) in listOf(TabLayout.Left to false, TabLayout.Right to true)) {
            val rail = inner(layout = setting, sidebar = SidebarState.Rail, area = innerPortrait)
            expect(rail.widestSidebar == SidebarState.Expanded)
            expect(!rail.sidebarFloats)
            expect(rail.expandedSidebarCoversChrome, "known before it widens, so the host can raise it first")
            val expanded = inner(layout = setting, sidebar = SidebarState.Expanded, area = innerPortrait)
            expect(expanded.sidebar == SidebarState.Expanded)
            expect(expanded.sidebarFloats)
            expect(expanded.expandedSidebarCoversChrome)
            expect(expanded.sidebarDockWidth == 52.0)
            expect(expanded.paneFrames == rail.paneFrames, "the page never resizes for the drawer")
            expect(expanded.chromeLane == rail.chromeLane, "the bar keeps its lane under the drawer")
            expect(expanded.chromeLane == (if (onRight) 0.0..617.0 else 52.0..669.0))
        }
        // Landscape docks Expanded: nothing is covered.
        expect(!inner(layout = TabLayout.Left, sidebar = SidebarState.Expanded).expandedSidebarCoversChrome)
        expect(!inner(layout = TabLayout.Above, area = innerPortrait).expandedSidebarCoversChrome)
    }

    @Test fun aWindowTooNarrowForTheRailShowsTheStrip() {
        // 640 pt: Tab Layout applies, but the rail would leave 588 pt.
        val narrow = inner(layout = TabLayout.Left, area = LayoutRect(x = 0.0, y = 24.0, width = 640.0, height = 900.0))
        expect(narrow.tabLayoutAvailable)
        expect(narrow.tabLayout == TabLayout.Above)
        expect(narrow.showsStrip && !narrow.showsSidebar)
    }

    /**
     * D7 A (owner, 2026-11-30): the tab row is part of the bar, so it shows with one tab too,
     * and nothing under the bar moves when the second tab opens.
     */
    @Test fun theTabRowShowsWithOneTab() {
        val one = inner(layout = TabLayout.Above, tabs = 1)
        expect(one.tabLayout == TabLayout.Above)
        expect(one.showsStrip)
        val two = inner(layout = TabLayout.Above, tabs = 2)
        expect(two.showsStrip)
        expect(two.stripHeight == 34.0)
        expect(one.stripHeight == two.stripHeight)
        expect(one.paneFrames == two.paneFrames && one.stripLane == two.stripLane)
    }

    /** With no tabs the row has nothing to list and leaves no empty band (owner, 2026-12-22). */
    @Test fun theTabRowGoesWithTheLastTab() {
        val none = inner(layout = TabLayout.Above, tabs = 0)
        expect(none.chromeOnTop && !none.showsStrip)
        expect(none.stripHeight == 0.0)
    }

    /**
     * The sidebar holds New Tab and the tab controls the skinny bar gave up (owner, 2026-12-01),
     * so it shows from the first tab and nothing moves when the second opens
     * (`FixedChoices.sidebarShowsWithOneTab`).
     */
    @Test fun theSidebarShowsFromTheFirstTab() {
        for (side in listOf(TabLayout.Left, TabLayout.Right)) {
            for (area in listOf(innerLandscape, innerPortrait)) {
                val one = inner(layout = side, sidebar = SidebarState.Rail, tabs = 1, area = area)
                val two = inner(layout = side, sidebar = SidebarState.Rail, tabs = 2, area = area)
                expect(one.tabLayout == side)
                expect(one.showsSidebar)
                expect(two.showsSidebar)
                expect(one.paneFrames == two.paneFrames, "the second tab moves nothing")
                expect(one.chromeLane == two.chromeLane)
                expect(two.paneFrames[0].width == area.width - 52.0)
                // Hidden by its toggle: the page has the whole width.
                val hidden = inner(layout = side, sidebar = SidebarState.Hidden, tabs = 1, area = area)
                expect(hidden.showsSidebar)
                expect(hidden.sidebar == SidebarState.Hidden && hidden.sidebarDockWidth == 0.0)
                expect(hidden.paneFrames == listOf(area))
            }
        }
    }

    @Test fun aSplitCountsTheRailTheSecondTabBrings() {
        // Wide enough for two panes alone, not beside the rail: with one tab the rail is not on
        // screen, but the split's second page would bring it, so the split is not offered.
        val width = 2.0 * 375.0 + rail - 10.0
        val area = LayoutRect(x = 0.0, y = 24.0, width = width, height = 900.0)
        val one = inner(layout = TabLayout.Left, tabs = 1, area = area)
        expect(one.showsSidebar)
        expect(!one.splitAvailable)
        expect(one.splitAvailable == inner(layout = TabLayout.Left, tabs = 2, area = area).splitAvailable)
        expect(inner(layout = TabLayout.Above, tabs = 1, area = area).splitAvailable)
    }

    @Test fun compactHeightIsNeverWideEnough() {
        // A Pro Max in landscape: regular width, compact height.
        val phone = DuoLayout(DuoLayoutInput(
            pageArea = LayoutRect(x = 59.0, y = 0.0, width = 838.0, height = 440.0), isRegularWidth = true, isRegularHeight = false,
            tabLayout = TabLayout.Left, paneCount = 2
        ))
        expect(!phone.tabLayoutAvailable)
        expect(!phone.chromeOnTop)
        expect(!phone.splitShown)
    }

    @Test fun innerLandscapeSplitsOnTheCrease() {
        val split = inner(panes = 2, focused = 1)
        expect(split.splitShown)
        expect(split.paneFrames.size == 2)
        expect(split.paneFrames[0].maxX == 475.5)
        expect(split.paneFrames[1].minX == 475.5)
        expect(split.paneFrames[1].maxX == innerLandscape.maxX)
        // The top bar spans both panes and acts on the focused one.
        expect(split.chromeLane == innerLandscape.minX..innerLandscape.maxX)
    }

    @Test fun bookPosePutsOnePaneEachSideOfTheFold() {
        val book = inner(panes = 2, focused = 0, fold = bookFold, active = true)
        expect(book.paneFrames[0].maxX == bookFold.minX)
        expect(book.paneFrames[1].minX == bookFold.maxX)
        // Partly folded, the bar keeps to the focused pane, off the fold, with the crease's extra
        // room on the side that faces it.
        val clearance = 12.0
        expect(book.chromeLane == 0.0..(bookFold.minX - clearance))
        val other = inner(panes = 2, focused = 1, fold = bookFold, active = true)
        expect(other.chromeLane == (bookFold.maxX + clearance)..innerLandscape.maxX)
    }

    @Test fun splitFallsBackToHalvesWhenTheCreaseLeavesAPaneTooNarrow() {
        val off = LayoutRect(x = 820.0, y = 0.0, width = 0.0, height = 669.0)
        val split = inner(panes = 2, fold = off)
        expect(split.paneFrames[0].width == split.paneFrames[1].width)
    }

    @Test fun leftRailDocksAndExpandedDocksBesideAFullWidthPage() {
        val rail = inner(layout = TabLayout.Left, sidebar = SidebarState.Rail)
        expect(rail.tabLayoutAvailable)
        expect(!rail.sidebarOnRight)
        expect(rail.showsSidebar)
        expect(rail.sidebar == SidebarState.Rail)
        expect(rail.sidebarDockWidth == 52.0)
        expect(rail.paneFrames[0].minX == 52.0)
        expect(rail.paneFrames[0].width >= 640.0)
        // The top bar sits over the pages, beside the sidebar.
        expect(rail.chromeLane == 52.0..951.0)

        // 951 - 260 = 691 pt of page: Expanded docks.
        val expanded = inner(layout = TabLayout.Left, sidebar = SidebarState.Expanded)
        expect(expanded.sidebar == SidebarState.Expanded)
        expect(!expanded.sidebarFloats)
        expect(expanded.sidebarDockWidth == 260.0)
    }

    @Test fun expandedFloatsWhereThePageWouldBeTooNarrow() {
        // 867 - 260 = 607 pt of page: Expanded floats over it, the page keeps the rail's width.
        val expanded = inner(layout = TabLayout.Left, sidebar = SidebarState.Expanded, area = besideBar)
        expect(expanded.sidebarFloats)
        expect(expanded.sidebarDockWidth == rail)
        expect(expanded.chromeLane == 260.0..besideBar.maxX, "the bar stays clear of the floating sidebar")

        val right = inner(layout = TabLayout.Right, sidebar = SidebarState.Expanded, area = besideBar)
        expect(right.sidebarFloats)
        expect(right.chromeLane == besideBar.minX..(besideBar.maxX - 260.0))
    }

    @Test fun splitAndFoldForceTheRail() {
        val split = inner(layout = TabLayout.Left, sidebar = SidebarState.Expanded, panes = 2)
        expect(split.sidebar == SidebarState.Rail)
        expect(split.widestSidebar == SidebarState.Rail)
        expect(split.splitShown)
        expect(split.paneFrames.all { it.width >= 375.0 })

        val book = inner(layout = TabLayout.Left, sidebar = SidebarState.Expanded, fold = bookFold, active = true)
        expect(book.sidebar == SidebarState.Rail)

        val hidden = inner(layout = TabLayout.Left, sidebar = SidebarState.Hidden, panes = 2)
        expect(hidden.sidebar == SidebarState.Hidden)
        expect(hidden.sidebarDockWidth == 0.0)
    }

    @Test fun aboveFloatsTheStripOverThePages() {
        val above = inner(layout = TabLayout.Above, sidebar = SidebarState.Expanded, panes = 2)
        expect(above.showsStrip)
        expect(!above.showsSidebar)
        expect(above.sidebarDockWidth == 0.0)
        expect(above.stripHeight == 34.0)
        expect(above.paneFrames.all { it.minY == innerLandscape.minY }, "the strip floats, the pages keep their height")
        expect(above.paneFrames[0].maxX == 475.5, "the split stays on the crease")
    }

    @Test fun rightDocksTheSidebarOnTheTrailingSide() {
        val rail = inner(layout = TabLayout.Right, sidebar = SidebarState.Rail)
        expect(rail.sidebarOnRight)
        expect(rail.paneFrames[0].minX == innerLandscape.minX)
        expect(rail.paneFrames[0].maxX == 899.0)
        expect(rail.chromeLane == 0.0..899.0)
    }

    @Test fun bookPoseMovesTheBarOffTheFold() {
        val book = inner(fold = bookFold, active = true)
        expect(book.chromeLane.endInclusive <= bookFold.minX || book.chromeLane.start >= bookFold.maxX)
        // Flat, the crease is only a position and the bar spans the page.
        val flat = inner()
        expect(flat.chromeLane == innerLandscape.minX..innerLandscape.maxX)
    }

    @Test fun tabletopFoldNeedsNoLayout() {
        val tabletop = LayoutRect(x = 0.0, y = 470.0, width = 669.0, height = 30.0)
        val layout = DuoLayout(DuoLayoutInput(
            pageArea = innerPortrait, isRegularWidth = true, isRegularHeight = true,
            division = tabletop, isDivisionActive = true
        ))
        expect(layout.chromeLane == 0.0..669.0)
    }

    @Test fun barAvoidsTheCameraOnlyWhereItSits() {
        val camera = LayoutRect(x = 400.0, y = 30.0, width = 60.0, height = 30.0)
        val input = DuoLayoutInput(
            pageArea = innerLandscape, isRegularWidth = true, isRegularHeight = true, tabLayout = TabLayout.Above, occlusions = listOf(camera),
            chromeBand = 24.0..70.0
        )
        expect(DuoLayout(input).chromeLane == 460.0..innerLandscape.maxX)
        expect(DuoLayout(input.copy(chromeBand = 600.0..669.0)).chromeLane == innerLandscape.minX..innerLandscape.maxX)
    }

    /**
     * Shifted off the crease, the pill's end facing it keeps a wider margin than a phone-width
     * lane's: the lane ends `chromeCreaseClearance` short of the fold on that side only, and its
     * outer end stays at the screen's edge.
     */
    @Test fun bookPoseGivesTheCreaseSideAWiderMargin() {
        val clearance = 12.0
        val book = inner(fold = bookFold, active = true)
        val lane = book.chromeLane
        if (lane.endInclusive <= bookFold.minX) {
            expect(lane.endInclusive == bookFold.minX - clearance)
            expect(lane.start == innerLandscape.minX)
        } else {
            expect(lane.start == bookFold.maxX + clearance)
            expect(lane.endInclusive == innerLandscape.maxX)
        }
        // A lane the fold doesn't cut keeps its ends.
        expect(DuoLayout.lane(0.0..300.0, clearing = bookFold) == 0.0..300.0)
        expect(DuoLayout.lane(0.0..951.0, clearing = bookFold) == 0.0..(bookFold.minX - clearance))
        expect(DuoLayout.lane(500.0..951.0, clearing = bookFold) == 500.0..951.0)
        expect(DuoLayout.lane(400.0..951.0, clearing = bookFold) == (bookFold.maxX + clearance)..951.0)
        // Flat, nothing changes.
        expect(inner().chromeLane == innerLandscape.minX..innerLandscape.maxX)
    }

    @Test fun laneAvoidanceKeepsTheLargerSide() {
        expect(DuoLayout.lane(0.0..100.0, avoiding = 40.0..50.0) == 50.0..100.0)
        expect(DuoLayout.lane(0.0..100.0, avoiding = 60.0..70.0) == 0.0..60.0)
        expect(DuoLayout.lane(0.0..100.0, avoiding = 200.0..210.0) == 0.0..100.0)
    }
}
