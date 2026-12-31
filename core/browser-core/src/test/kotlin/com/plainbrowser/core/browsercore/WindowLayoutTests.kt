package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/** Android's windows through the layout rule (docs/plan/03, 2.3 items 1 and 3): the widths where something changes, and folds of every kind. */
class WindowLayoutTests {
    /** What a window [width] wide, regular both ways, has. [chosen] is false where Left and Right show as the row above. */
    private class Row(
        val width: Double, val topBar: Boolean, val chosen: Boolean, val twoAbove: Boolean, val twoBeside: Boolean, val docks: Boolean = false,
        val covers: Boolean = false,
    )

    private val rows = listOf(
        Row(599.0, topBar = false, chosen = false, twoAbove = false, twoBeside = false),
        Row(600.0, topBar = false, chosen = false, twoAbove = false, twoBeside = false),
        Row(639.0, topBar = false, chosen = false, twoAbove = false, twoBeside = false),
        Row(640.0, topBar = true, chosen = false, twoAbove = false, twoBeside = false),
        Row(651.0, topBar = true, chosen = false, twoAbove = false, twoBeside = false),
        Row(652.0, topBar = true, chosen = true, twoAbove = false, twoBeside = false, covers = true),
        Row(779.0, topBar = true, chosen = true, twoAbove = true, twoBeside = false, covers = true),
        Row(780.0, topBar = true, chosen = true, twoAbove = true, twoBeside = false),
        Row(801.0, topBar = true, chosen = true, twoAbove = true, twoBeside = false),
        Row(802.0, topBar = true, chosen = true, twoAbove = true, twoBeside = true),
        Row(899.0, topBar = true, chosen = true, twoAbove = true, twoBeside = true),
        Row(900.0, topBar = true, chosen = true, twoAbove = true, twoBeside = true, docks = true)
    )

    private enum class Fold { Flat, Book, Laptop }

    private fun input(width: Double, height: Double, fold: Fold = Fold.Flat, tabLayout: TabLayout = TabLayout.Above): DuoLayoutInput {
        val flat = DuoLayoutInput(
            pageArea = LayoutRect(0.0, 0.0, width, height), isRegularWidth = WindowClass.isRegularWidth(width),
            isRegularHeight = WindowClass.isRegularHeight(height), tabLayout = tabLayout, requestedSidebar = SidebarState.Expanded
        )
        return when (fold) {
            Fold.Flat -> flat
            Fold.Book -> flat.withFolds(listOf(LayoutFold(LayoutRect(width / 2, 0.0, 0.0, height), isSeparating = true)))
            Fold.Laptop -> flat.withFolds(listOf(LayoutFold(LayoutRect(0.0, height / 2, width, 0.0), isSeparating = true)))
        }
    }

    @Test fun everyWidthHasItsBarItsTabListAndItsPages() {
        for (row in rows) for (chosen in TabLayout.entries) for (fold in Fold.entries) {
            val name = "${row.width} $chosen $fold"
            val layout = DuoLayout(input(row.width, 480.0, fold, chosen))
            val isBeside = row.chosen && chosen != TabLayout.Above
            expect(layout.chromeOnTop == row.topBar && layout.sidePaneAvailable == row.topBar, name)
            expect(layout.tabLayout == if (!row.topBar) null else if (row.chosen) chosen else TabLayout.Above, name)
            expect(layout.showsSidebar == isBeside && layout.showsStrip == (row.topBar && !isBeside), name)
            expect(layout.stripHeight == if (row.topBar && !isBeside) 34.0 else 0.0, name)
            expect(layout.splitAvailable == if (isBeside) row.twoBeside else row.twoAbove, name)
            // The fold divides only a book, and then the sidebar stays at the rail.
            val opens = isBeside && fold != Fold.Book
            expect(layout.sidebar == if (!isBeside) SidebarState.Hidden else if (opens) SidebarState.Expanded else SidebarState.Rail, name)
            expect(layout.sidebarFloats == (opens && !row.docks), name)
            expect(layout.sidebarDockWidth == if (!isBeside) 0.0 else if (opens && row.docks) 260.0 else 52.0, name)
            expect(layout.expandedSidebarCoversChrome == (isBeside && row.covers), name)
        }
    }

    @Test fun aLowWindowHasThePhoneBarWhateverItsWidth() {
        for (row in rows) for (chosen in TabLayout.entries) for (fold in Fold.entries) {
            val layout = DuoLayout(input(row.width, 479.0, fold, chosen).copy(paneCount = 2, sidePaneOpen = true))
            val name = "${row.width} $chosen $fold"
            expect(!layout.chromeOnTop && layout.tabLayout == null && !layout.showsSidebar && !layout.showsStrip, name)
            expect(!layout.splitAvailable && layout.sidePaneColumn == null && layout.paneFrames.size == 1, name)
        }
    }

    @Test fun aWindowIsRegularFrom600By480() {
        expect(WindowClass.isRegularWidth(600.0) && !WindowClass.isRegularWidth(599.0))
        expect(WindowClass.isRegularHeight(480.0) && !WindowClass.isRegularHeight(479.0))
    }

    /** The trap: such a window is regular both ways, and has the phone bar all the same. */
    @Test fun aRegularWindowUnder640HasThePhoneBar() {
        val regular = input(620.0, 900.0)
        expect(regular.isRegularWidth && regular.isRegularHeight)
        expect(!DuoLayout(regular).chromeOnTop)
    }

    @Test fun aBookPutsAPageOnEachSide() {
        val book = input(900.0, 700.0, Fold.Book).copy(paneCount = 2)
        val layout = DuoLayout(book)
        expect(layout.paneFrames == listOf(LayoutRect(0.0, 0.0, 450.0, 700.0), LayoutRect(450.0, 0.0, 450.0, 700.0)))
        expect(layout.chromeLane == 0.0..438.0, "12 off the fold: ${layout.chromeLane}")
        // A laptop's fold, and none at all, leave the bar over both.
        for (fold in listOf(Fold.Laptop, Fold.Flat)) expect(DuoLayout(input(900.0, 700.0, fold).copy(paneCount = 2)).chromeLane == 0.0..900.0)
    }

    /** With the side pane open: each on its side when both keep 250, and nothing to drag. */
    @Test fun aBookPutsPageAndPaneOnEachSide() {
        val open = DuoLayout(input(700.0, 700.0, Fold.Book).copy(sidePaneOpen = true))
        expect(open.sidePaneColumn == LayoutRect(350.0, 0.0, 350.0, 700.0) && open.paneFrames == listOf(LayoutRect(0.0, 0.0, 350.0, 700.0)))
        expect(open.sidePaneDivider == null)
        fun foldAt(x: Double) = DuoLayout(
            input(700.0, 700.0).copy(sidePaneOpen = true).withFolds(listOf(LayoutFold(LayoutRect(x, 0.0, 0.0, 700.0), isSeparating = true)))
        )
        expect(foldAt(450.0).sidePaneDivider == null && foldAt(450.0).sidePaneColumn?.width == 250.0)
        expect(foldAt(451.0).sidePaneDivider != null, "the pane would have 249")
        expect(foldAt(250.0).sidePaneDivider == null && foldAt(249.0).sidePaneDivider != null, "and the page")
    }

    /** The hinge of a phone with two screens takes 34 dp and separates in every position, flat too: nothing crosses it. */
    @Test fun aHingeIsAGutter() {
        val hinge = LayoutFold(LayoutRect(433.0, 0.0, 34.0, 700.0), isSeparating = true)
        val two = DuoLayout(input(900.0, 700.0).copy(paneCount = 2).withFolds(listOf(hinge)))
        expect(two.paneFrames == listOf(LayoutRect(0.0, 0.0, 433.0, 700.0), LayoutRect(467.0, 0.0, 433.0, 700.0)))
        val one = DuoLayout(input(900.0, 700.0).withFolds(listOf(hinge)))
        expect(one.chromeLane == 0.0..421.0 && one.stripLane == 0.0..421.0, "${one.chromeLane}")
    }

    /** A screen that bends may give its fold a width and call it occluding for that alone. Flat, only the line between two pages snaps to it. */
    @Test fun aFlatFoldWithAWidthHidesNothing() {
        val flat = LayoutFold(LayoutRect(433.0, 0.0, 34.0, 700.0), isSeparating = false)
        val one = DuoLayout(input(900.0, 700.0).withFolds(listOf(flat)))
        expect(one.chromeLane == 0.0..900.0 && one.stripLane == 0.0..900.0, "${one.chromeLane}")
        val two = DuoLayout(input(900.0, 700.0).copy(paneCount = 2).withFolds(listOf(flat)))
        expect(two.paneFrames.map { it.width } == listOf(450.0, 450.0) && two.chromeLane == 0.0..900.0)
        // Of two, the one that is flat is no gutter either.
        val beside = input(1100.0, 700.0).withFolds(listOf(LayoutFold(LayoutRect(500.0, 0.0, 0.0, 700.0), isSeparating = true), flat.copy(bounds = LayoutRect(900.0, 0.0, 34.0, 700.0))))
        expect(beside.gutters.isEmpty() && beside.isDivisionActive)
    }

    /** A screen that folds twice: the fold nearest the middle divides, and the bar keeps to one side of the other. */
    @Test fun ofSeveralFoldsTheOneNearestTheMiddleDivides() {
        fun fold(x: Double, isSeparating: Boolean = true) = LayoutFold(LayoutRect(x, 0.0, 0.0, 700.0), isSeparating)
        val folds = listOf(fold(400.0), fold(800.0))
        // The middle is at 550: the first fold is 150 away, the second 250.
        val two = DuoLayout(input(1100.0, 700.0).copy(paneCount = 2, focusedPane = 1).withFolds(folds))
        expect(two.paneFrames.map { it.width } == listOf(400.0, 700.0))
        expect(two.chromeLane == 412.0..788.0, "between the folds: ${two.chromeLane}")
        // Neither the first nor the last.
        val three = input(1100.0, 700.0).withFolds(listOf(fold(100.0), fold(600.0), fold(1000.0)))
        expect(three.division?.minX == 600.0 && three.gutters.map { it.minX } == listOf(100.0, 1000.0))
        // One that is flat hides nothing and is no gutter.
        val flat = input(1100.0, 700.0).withFolds(listOf(fold(400.0), fold(800.0, isSeparating = false)))
        expect(flat.gutters.isEmpty() && flat.division?.minX == 400.0 && flat.isDivisionActive)
        // A laptop's fold across the window is none.
        val across = input(1100.0, 700.0).withFolds(listOf(LayoutFold(LayoutRect(0.0, 350.0, 1100.0, 0.0), isSeparating = true)))
        expect(across.division == null && !across.isDivisionActive && across.gutters.isEmpty())
    }

    /** A desktop window's own buttons: the bar and the row keep clear of them on whichever side they are. */
    @Test fun theBarKeepsClearOfAWindowsButtons() {
        val input = input(1000.0, 700.0).copy(chromeBand = 2.0..46.0, stripBand = 50.0..84.0)
        val right = DuoLayout(input.copy(occlusions = listOf(LayoutRect(860.0, 0.0, 140.0, 40.0))))
        expect(right.chromeLane == 0.0..860.0 && right.stripLane == 0.0..1000.0)
        val left = DuoLayout(input.copy(occlusions = listOf(LayoutRect(0.0, 0.0, 140.0, 60.0))))
        expect(left.chromeLane == 140.0..1000.0 && left.stripLane == 140.0..1000.0)
        // A caption across the window leaves no side to keep to.
        expect(DuoLayout(input.copy(occlusions = listOf(LayoutRect(0.0, 0.0, 1000.0, 40.0)))).chromeLane == 0.0..1000.0)
    }

    /** Without tabs there is no row. The sidebar holds New Tab and stays, as on the iPhone. */
    @Test fun aWindowWithoutTabs() {
        expect(!DuoLayout(input(900.0, 700.0).copy(tabCount = 0)).showsStrip)
        expect(DuoLayout(input(900.0, 700.0).copy(tabCount = 1)).showsStrip)
        expect(DuoLayout(input(900.0, 700.0, tabLayout = TabLayout.Left).copy(tabCount = 0)).showsSidebar)
    }

    @Test fun rectanglesThatOnlyTouchDoNotMeet() {
        val rect = LayoutRect(10.0, 10.0, 10.0, 10.0)
        expect(rect.intersects(LayoutRect(19.0, 19.0, 5.0, 5.0)) && rect.intersects(rect))
        for (other in listOf(LayoutRect(20.0, 10.0, 5.0, 5.0), LayoutRect(10.0, 0.0, 10.0, 10.0), LayoutRect(0.0, 0.0, 5.0, 5.0))) {
            expect(!rect.intersects(other) && !other.intersects(rect), "$other")
        }
    }

    /** Swift rounds a half away from zero; Kotlin's own `round` takes it to the even number. */
    @Test fun aHalfRoundsUp() {
        expect(listOf(0.5, 1.5, 2.5, 2.4, -0.5, -2.5).map(::rounded) == listOf(1.0, 2.0, 3.0, 2.0, -1.0, -3.0))
    }
}
