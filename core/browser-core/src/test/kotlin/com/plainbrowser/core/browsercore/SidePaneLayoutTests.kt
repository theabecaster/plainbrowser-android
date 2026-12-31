package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/**
 * The side pane (Reader, Find, History next to the page) on the layout model: where it can show,
 * its column, what it does to the pages, a split and a partly folded crease.
 */
class SidePaneLayoutTests {
    private val statusBar = 24.0
    private val landscape = LayoutRect(x = 0.0, y = statusBar, width = 951.0, height = 669.0 - statusBar)
    private val portrait = LayoutRect(x = 0.0, y = statusBar, width = 669.0, height = 951.0 - statusBar)
    private val fold = LayoutRect(x = 455.5, y = 0.0, width = 40.0, height = 669.0)

    private fun layout(
        open: Boolean = true, area: LayoutRect = landscape, tabLayout: TabLayout = TabLayout.Above, sidebar: SidebarState = SidebarState.Rail,
        panes: Int = 1, focused: Int = 0, active: Boolean = false, regular: Boolean = true
    ): DuoLayout =
        DuoLayout(DuoLayoutInput(
            pageArea = area, isRegularWidth = regular, isRegularHeight = true, tabLayout = tabLayout,
            requestedSidebar = sidebar, paneCount = panes, tabCount = 3, focusedPane = focused, division = fold,
            isDivisionActive = active, sidePaneOpen = open
        ))

    @Test fun onlyWhereTheTopBarIs() {
        expect(layout().sidePaneAvailable)
        expect(layout(area = portrait).sidePaneAvailable)
        val outer = layout(area = LayoutRect(x = 0.0, y = 24.0, width = 382.0, height = 654.0), regular = false)
        expect(!outer.sidePaneAvailable)
        expect(outer.sidePaneColumn == null, "the outer screen keeps Reader, Find and History full screen")
        expect(outer.paneFrames == listOf(LayoutRect(x = 0.0, y = 24.0, width = 382.0, height = 654.0)))
    }

    @Test fun closedChangesNothing() {
        val closed = layout(open = false)
        expect(closed.sidePaneColumn == null)
        expect(closed.sidePaneDockWidth == 0.0)
        expect(closed.paneFrames == listOf(landscape))
    }

    @Test fun landscapeTakesThirtyPercentBesideThePage() {
        val open = layout()
        expect(open.sidePaneColumn == LayoutRect(x = 666.0, y = statusBar, width = 285.0, height = landscape.height))
        expect(open.sidePaneDockWidth == 285.0)
        expect(open.paneFrames == listOf(LayoutRect(x = 0.0, y = statusBar, width = 666.0, height = landscape.height)))
        expect(open.chromeLane == 0.0..666.0, "the top bar acts on the page and stays over it")
    }

    @Test fun portraitTakesTheMinimumWidth() {
        val open = layout(area = portrait)
        expect(open.sidePaneColumn?.width == 250.0)
        expect(open.paneFrames[0].width == 419.0, "wider than the outer screen's page")
    }

    @Test fun aSidebarStaysARailAndThePaneSitsInsideARightOne() {
        val left = layout(tabLayout = TabLayout.Left, sidebar = SidebarState.Expanded)
        expect(left.sidebar == SidebarState.Rail, "the pane and the page share what the rail leaves")
        expect(left.sidePaneColumn?.maxX == 951.0)
        expect(left.sidePaneColumn?.width == 270.0, "30% of 899, rounded")
        expect(left.paneFrames[0].minX == 52.0)
        val right = layout(tabLayout = TabLayout.Right)
        expect(right.sidePaneColumn?.maxX == 951.0 - 52.0, "between the page and the sidebar")
        expect(right.paneFrames[0].minX == 0.0)
    }

    @Test fun aSplitGivesTheSecondPanesPlace() {
        val split = layout(panes = 2, focused = 1)
        expect(split.splitShown)
        expect(split.sidePaneCoversSecondPane)
        expect(split.sidePaneDockWidth == 0.0, "the panes keep their frames: no page relayouts")
        expect(split.sidePaneColumn == split.paneFrames[1])
        expect(split.focusedPaneFrame == split.paneFrames[0], "the first pane is the page the pane serves")
        expect(split.chromeLane == split.paneFrames[0].minX..split.paneFrames[0].maxX)
    }

    @Test fun bookPoseGivesEachSideOfTheFold() {
        val book = layout(active = true)
        expect(book.paneFrames == listOf(LayoutRect(x = 0.0, y = statusBar, width = fold.minX, height = landscape.height)))
        expect(book.sidePaneColumn == LayoutRect(x = fold.maxX, y = statusBar, width = 951.0 - fold.maxX, height = landscape.height))
        expect(book.chromeLane.endInclusive <= fold.minX, "no chrome on the crease")
        // Flat, the crease is only a position: the 30% column.
        expect(layout(active = false).sidePaneColumn?.minX == 666.0)
    }
}
