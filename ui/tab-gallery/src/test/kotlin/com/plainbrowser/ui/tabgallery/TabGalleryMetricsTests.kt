package com.plainbrowser.ui.tabgallery

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.LayoutRect
import com.plainbrowser.core.browsercore.galleryGridHeight
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The iPhone's own cases, with its screens and values (`TabGalleryLayoutTests.swift`). */
class TabGalleryMetricsTests {
    private val phone = TabGalleryMetrics(402.0, 874.0, safeTop = 62.0, safeBottom = 34.0, isCompactWidth = true, titleLineHeight = 20.0, bottomChrome = 68.0)
    /** A small folding phone's outer screen, with a bar at its side. */
    private val outer = TabGalleryMetrics(466.0, 678.0, safeTop = 24.0, safeLeft = 84.0, safeBottom = 20.0, isCompactWidth = true, titleLineHeight = 20.0, bottomChrome = 68.0)
    private val landscape = TabGalleryMetrics(951.0, 669.0, safeTop = 24.0, safeBottom = 20.0, isCompactWidth = false, titleLineHeight = 18.0, bottomChrome = 68.0)
    private val portrait = TabGalleryMetrics(669.0, 951.0, safeTop = 24.0, safeBottom = 20.0, isCompactWidth = false, titleLineHeight = 18.0, bottomChrome = 68.0)

    @Test fun aNarrowWidthIsTheCascadeOfCardsShapedLikeThePage() {
        for (it in listOf(phone, outer)) {
            assertTrue(it.isCascade)
            assertTrue(it.cardWidth <= floor(it.contentWidth * TabGalleryMetrics.cascadeWidthFraction))
            assertEquals((it.height - it.safeTop) / (it.width - it.safeLeft - it.safeRight), it.thumbnailHeight / it.cardWidth, 0.01)
            assertTrue(it.cardHeight <= it.contentHeight)
            assertTrue(it.focusPoint.y - it.thumbnailHeight / 2 - it.headerHeight >= it.contentMinY)
            assertTrue(it.focusPoint.y + it.thumbnailHeight / 2 <= it.contentMinY + it.contentHeight)
        }
        assertEquals(floor(phone.contentWidth * 0.66), phone.cardWidth, 0.0)
    }

    @Test fun aLowWindowIsTheCascadeHoweverWide() {
        for ((name, size) in mapOf(
            "a phone" to (411 to 923), "on its side" to (923 to 411), "one of 420" to (912 to 420), "a low half of a split window" to (1_280 to 380), "a fold's outer screen" to (466 to 678),
        )) assertTrue(name, TabGalleryMetrics.isCompact(size.first.toDouble(), size.second.toDouble()))
        for ((name, size) in mapOf("a large phone on its side" to (956 to 440), "an open fold" to (951 to 669), "turned" to (669 to 951), "a tablet" to (1_280 to 800))) {
            assertFalse(name, TabGalleryMetrics.isCompact(size.first.toDouble(), size.second.toDouble()))
        }
        val side = TabGalleryMetrics(923.0, 411.0, safeTop = 24.0, safeBottom = 24.0, isCompactWidth = true, titleLineHeight = 20.0, bottomChrome = 68.0)
        assertTrue("a whole card stands over the bar", side.cardHeight <= side.contentHeight && side.cardWidth > side.thumbnailHeight)
    }

    @Test fun aCardOnItsSideHasThePagesWholeShape() {
        fun card(width: Double, height: Double, top: Double, left: Double, right: Double, bottom: Double, chrome: Double) = TabGalleryMetrics(
            width, height, safeTop = top, safeLeft = left, safeBottom = bottom, safeRight = right, isCompactWidth = true, titleLineHeight = 20.0, bottomChrome = chrome,
            pageTopInset = TabGalleryMetrics.cascadeTopInset(width, height, top),
        )
        // 923 by 411 with the camera in one short side and a status bar of 52: the page has 869 by 359.
        for ((left, right) in listOf(54.0 to 0.0, 0.0 to 54.0)) {
            val side = card(923.0, 411.0, 52.0, left, right, bottom = 24.0, chrome = 60.0)
            assertEquals(520.0 to 215.0, side.cardWidth to side.thumbnailHeight)
            assertEquals(359.0 / 869, side.thumbnailAspect, 0.001)
            assertEquals("between the sides", left + 869.0 / 2, side.focusPoint.x, 0.5)
        }
        val upright = card(411.0, 923.0, 52.0, 0.0, 0.0, bottom = 24.0, chrome = 60.0)
        assertEquals("upright the status bar counts twice", (923.0 - 104) / 411, upright.thumbnailAspect, 0.001)
    }

    @Test fun theSiteColumnIsWhatShowsOfTheNextCard() {
        for (it in listOf(phone, outer)) {
            val shown = (it.width - it.safeRight - (it.placement(1.0, 0.0).center.x - it.cardWidth / 2)) / it.cardWidth
            assertTrue("the screen's edge cuts the next card", shown < 1)
            assertEquals(max(shown, TabGalleryMetrics.siteColumnMinShare), it.siteColumnShare, 0.001)
        }
        for (it in listOf(landscape, portrait)) assertEquals(1.0, it.siteColumnShare, 0.0)
    }

    @Test fun theFocusedCardRestsInTheMiddleOfTheSafeArea() {
        val focused = outer.placement(3.0, outer.restingOffset(3))
        assertEquals(outer.safeLeft + outer.contentWidth / 2, focused.center.x, 0.0)
        assertEquals(1.0, focused.scale, 0.0)
        val left = outer.placement(2.0, outer.restingOffset(3))
        assertTrue(left.center.x < focused.center.x && left.scale < 1)
    }

    @Test fun scrollingOneStepBringsTheNextCardToTheFocus() {
        assertEquals(phone.focusPoint.x + phone.cardWidth * CascadeCurve.rightOffset, phone.placement(4.0, phone.restingOffset(3)).center.x, 0.5)
        assertEquals(phone.focusPoint.x, phone.placement(4.0, phone.restingOffset(4)).center.x, 0.01)
    }

    @Test fun aWideWidthIsPagesOfAnEvenGrid() {
        for (it in listOf(landscape, portrait)) {
            assertFalse(it.isCascade)
            assertEquals(listOf(2, 2), listOf(it.columns, it.rows))
            assertTrue(it.cardWidth >= 300)
            assertTrue(it.gridPoint(it.cardsPerPage - 1).y + it.thumbnailHeight / 2 <= it.contentMinY + it.contentHeight)
            assertEquals("the next page starts one screen over", it.contentWidth, it.gridPoint(it.cardsPerPage).x - it.gridPoint(0).x, 0.0)
        }
    }

    @Test fun theMiddleGapSitsOnTheFold() {
        for (it in listOf(landscape, portrait)) assertEquals(it.width / 2, (it.gridPoint(it.columns / 2 - 1).x + it.gridPoint(it.columns / 2).x) / 2, 1.0)
    }

    private fun TabGalleryMetrics.middleOf(card: GalleryPoint) = card.y - thumbnailHeight / 2 - headerHeight + cardHeight / 2

    @Test fun aLoneCardSitsCentred() {
        for (it in listOf(landscape, portrait).map { it.copy(centeredRow = 1) }) {
            assertEquals(it.width / 2, it.gridPoint(0).x, 1.0)
            assertEquals(it.contentMinY + it.contentHeight / 2, it.middleOf(it.gridPoint(0)), 1.0)
        }
        assertEquals("the cascade has its focus", phone.focusPoint, phone.copy(centeredRow = 1).placement(0.0, 0.0).center)
    }

    @Test fun aSparseWideGridShowsLargerCentredCards() {
        val full = TabGalleryMetrics(1366.0, 1024.0, safeTop = 24.0, safeBottom = 20.0, isCompactWidth = false, titleLineHeight = 18.0, bottomChrome = 68.0, tabCount = 9)
        assertFalse(full.isSparse)
        assertEquals(4, full.columns)
        val sparse = full.copy(tabCount = 3)
        assertTrue(sparse.isSparse)
        assertEquals(2, sparse.columns)
        assertTrue(sparse.cardWidth > full.cardWidth && sparse.cardWidth <= 390)
        val (left, right, below) = List(3, sparse::gridPoint)
        assertEquals(sparse.width / 2, (left.x + right.x) / 2, 1.0)
        assertEquals(left.x, below.x, 0.0)
        val middle = sparse.contentMinY + sparse.contentHeight / 2
        assertEquals(middle, (left.y - sparse.thumbnailHeight / 2 - sparse.headerHeight + below.y + sparse.thumbnailHeight / 2) / 2, 1.0)
        val one = sparse.copy(tabCount = 2)
        assertEquals(middle, one.middleOf(one.gridPoint(0)), 1.0)
        assertEquals(1, sparse.copy(tabCount = 4).stopCount(4))
        val inner = landscape.copy(tabCount = 2)
        assertFalse("it has two columns either way", inner.isSparse)
        assertEquals(landscape.gridPoint(0), inner.gridPoint(0))
        assertEquals(listOf(landscape.cardWidth, landscape.cardHeight), listOf(inner.cardWidth, inner.cardHeight))
    }

    @Test fun theCascadeStartsUnderACameraBelowTheSafeArea() {
        val covered = outer.copy(occludedTop = outer.safeTop + 30)
        assertEquals(outer.contentMinY + 30, covered.contentMinY, 0.0)
        assertTrue(covered.focusPoint.y > outer.focusPoint.y)
        assertEquals("the card keeps the page's shape", outer.pageAspect, covered.pageAspect, 0.0)
        assertEquals(outer.contentMinY, outer.copy(occludedTop = outer.safeTop - 10).contentMinY, 0.0)
        assertEquals(landscape.contentMinY, landscape.copy(occludedTop = landscape.safeTop + 30).contentMinY, 0.0)
    }

    /** In every height from the lowest window that has a grid, half of a split screen too: under each status bar, over a gesture line or three buttons, with usual and large text. */
    @Test fun aGridAlwaysHasTwoRowsAboveTheBar() {
        val lowest = (1..1_400).first { !TabGalleryMetrics.isCompact(900.0, it.toDouble()) }
        assertEquals(FixedChoices.galleryGridHeight, lowest.toDouble(), 0.0)
        for (safeTop in listOf(0.0, 24.0, 64 / 2.625, 52.0)) for (safeBottom in listOf(0.0, 24.0, 48.0)) for (line in listOf(20.0, 40.0)) for (width in listOf(600.0, 744.0, 900.0, 1_280.0)) {
            for (height in lowest..1_400) {
                val grid = TabGalleryMetrics(width, height.toDouble(), safeTop, safeBottom = safeBottom, isCompactWidth = false, titleLineHeight = line, bottomChrome = 60.0, tabCount = 40)
                val window = "$width by $height, $safeTop above and $safeBottom below, text $line"
                assertTrue("$window: ${grid.rows}", grid.rows >= 2)
                val end = grid.gridPoint(grid.cardsPerPage - 1).y + grid.thumbnailHeight / 2
                assertTrue("$window: its last row ends at $end", end <= height - safeBottom - 60 - TabGalleryMetrics.margin + 1)
            }
        }
    }

    @Test fun onlyACameraAtTheTopLowersTheCascade() {
        fun top(width: Double, height: Double, vararg cameras: LayoutRect) = TabGalleryMetrics.occludedTop(cameras.toList(), 0.0, width, height)
        val strip = LayoutRect(0.0, 0.0, 54.0, 402.0)
        assertEquals("a strip down the left side", 0.0, top(874.0, 402.0, strip), 0.0)
        assertEquals("down the right side", 0.0, top(874.0, 402.0, strip.copy(x = 820.0)), 0.0)
        assertEquals("along the top", 54.0, top(402.0, 874.0, LayoutRect(0.0, 0.0, 402.0, 54.0)), 0.0)
        val camera = LayoutRect(399.7, 29.3, 37.0, 37.0)
        val column = LayoutRect(382.0, 0.0, 84.0, 174.0)
        assertEquals("below the safe area", 66.3, top(466.0, 678.0, camera), 0.001)
        assertEquals("the deeper one counts, and a fifth at most", 678.0 / 5, top(466.0, 678.0, column, camera), 0.001)
        assertEquals("beside the cards", 0.0, top(382.0, 678.0, camera, column), 0.0)
        assertEquals("low down", 0.0, top(466.0, 678.0, LayoutRect(0.0, 500.0, 84.0, 100.0)), 0.0)
        assertEquals("under the top quarter, and over the middle", 0.0, top(466.0, 678.0, LayoutRect(200.0, 180.0, 37.0, 37.0)), 0.0)
        assertEquals("none", 0.0, top(466.0, 678.0), 0.0)
    }

    /** As Android gives them: a box from the window's edge to the far side of the hole. */
    @Test fun aCameraAtTheSideOfAPhoneOnItsSideLowersNothing() {
        fun top(camera: LayoutRect, left: Double, right: Double) = TabGalleryMetrics.occludedTop(listOf(camera), left, right, 411.0)
        assertEquals("in the middle of the left side", 0.0, top(LayoutRect(0.0, 180.0, 54.0, 51.0), 54.0, 923.0), 0.0)
        assertEquals("of the right side", 0.0, top(LayoutRect(869.0, 180.0, 54.0, 51.0), 0.0, 869.0), 0.0)
        assertEquals("in a corner, beside the cards", 0.0, top(LayoutRect(0.0, 10.0, 54.0, 40.0), 54.0, 923.0), 0.0)
        assertEquals("at the top of an upright one", 52.0, TabGalleryMetrics.occludedTop(listOf(LayoutRect(180.0, 0.0, 51.0, 52.0)), 0.0, 411.0, 923.0), 0.0)
    }

    /**
     * In every window a card is as high as its width and the page's shape make it, but where that is a part of a dp too high for the two rows its width was chosen for.
     */
    private fun twoRowsShowWhereverTheWidthWasChosenForThem(tabCount: Int, safeBottom: Double, titleLineHeight: Double) {
        var lacksRows = 0
        var underTheBar = 0
        var changed = 0
        var cut = 0
        for (width in 320..1_400) for (height in 320..1_400) {
            val it = TabGalleryMetrics(
                width.toDouble(), height.toDouble(), safeTop = 24.0, safeBottom = safeBottom, isCompactWidth = false, titleLineHeight = titleLineHeight, bottomChrome = 68.0, tabCount = tabCount,
            )
            val natural = rounded(it.cardWidth * it.thumbnailAspect)
            val room = (it.contentHeight - TabGalleryMetrics.spacing) / 2 - it.headerHeight
            val isPromised = room >= it.thumbnailAspect
            val isCut = isPromised && natural > room
            if (isCut) cut++
            if (it.thumbnailHeight != if (isCut) natural - 1 else natural) changed++
            if (!isPromised) continue
            if (it.rows < 2) lacksRows++
            if (!isCut) continue
            val end = it.gridPoint((it.centeredRows - 1) * it.columns).y + it.thumbnailHeight / 2
            // The rows' middle is a whole dp: half a dp of the margin over the bar at most.
            if (end > height - safeBottom - it.bottomChrome - TabGalleryMetrics.margin + 0.5) underTheBar++
        }
        assertEquals("windows without a second row", 0, lacksRows)
        assertEquals("with a row under the bar", 0, underTheBar)
        assertEquals("of another size than the page's shape gives", 0, changed)
        assertTrue("the sizes this is about are among them", cut > 0)
    }

    @Test fun twoRowsShowWithAFullGrid() = twoRowsShowWhereverTheWidthWasChosenForThem(0, 20.0, 18.0)
    @Test fun twoRowsShowWithAFewTabs() = twoRowsShowWhereverTheWidthWasChosenForThem(3, 20.0, 18.0)
    @Test fun twoRowsShowWithLargeTextAndHalfADpBelow() = twoRowsShowWhereverTheWidthWasChosenForThem(0, 20.5, 44.0)
    @Test fun twoRowsShowWithAFewTabsAndPartsOfADp() = twoRowsShowWhereverTheWidthWasChosenForThem(3, 21 + 1.0 / 3, 30.4)

    @Test fun aWindowWithoutRoomForTwoRowsStillHasACard() {
        // At 217.5 two rows leave a preview three quarters of a dp.
        for (height in listOf(200.0, 217.5)) {
            val low = TabGalleryMetrics(900.0, height, safeTop = 24.0, safeBottom = 20.0, isCompactWidth = false, titleLineHeight = 18.0, bottomChrome = 68.0)
            assertTrue("$height high: ${low.cardWidth} by ${low.thumbnailHeight}", low.cardWidth >= 1 && low.thumbnailHeight >= 1)
        }
    }

    @Test fun gridCardsTakeThePagesShapeWithinBounds() {
        assertEquals((669.0 - 24) / 951, landscape.thumbnailAspect, 0.001)
        assertEquals(1.1, portrait.thumbnailAspect, 0.0)
    }

    @Test fun theTitleRowGrowsWithTheText() {
        assertEquals(28.0, phone.headerHeight, 0.0)
        val large = TabGalleryMetrics(402.0, 874.0, isCompactWidth = true, titleLineHeight = 53.0)
        assertEquals(61.0, large.headerHeight, 0.0)
        assertEquals(large.thumbnailHeight + 61, large.cardHeight, 0.0)
    }

    @Test fun aFlickMovesOneCardAtLeast() {
        val step = phone.cascadeStep
        fun rest(projected: Double, current: Double, velocity: Double) = phone.snappedOffset(projected, current, velocity, 10)
        assertEquals("a slow one rests on the nearest", step * 2, rest(step * 2.4, step * 2, 0.1), 0.0)
        assertEquals("a short quick one", step * 3, rest(step * 2.2, step * 2, 0.8), 0.0)
        assertEquals(step, rest(step * 1.9, step * 2, -0.8), 0.0)
        assertEquals("a long one goes far", step * 7, rest(step * 7.3, step * 2, 4.0), 0.0)
        assertEquals("and stops at the ends", step * 9, rest(step * 40, step * 2, 9.0), 0.0)
        assertEquals(0.0, rest(-500.0, step, -5.0), 0.0)
    }

    @Test fun pagesOfTheGridMoveOneAtATime() {
        val page = landscape.contentWidth
        assertEquals(page, landscape.snappedOffset(page * 4, 0.0, 6.0, 100), 0.0)
        assertEquals(3, landscape.stopCount(9))
        assertEquals(page * 2, landscape.maxOffset(9), 0.0)
    }

    @Test fun onlyCardsNearTheFocusAreCandidates() {
        assertEquals(45..53, phone.candidates(phone.restingOffset(50), 100))
        assertTrue(phone.candidates(0.0, 0).isEmpty())
        assertEquals(0..2, phone.candidates(0.0, 3))
        assertTrue("pulled far past the end", abs(phone.candidates(phone.maxOffset(3) + 5000, 3).count()) == 0)
    }

    @Test fun aCardBetweenTwoPlacesOfTheGridIsBetweenThem() {
        val (from, to) = landscape.gridPoint(1) to landscape.gridPoint(2)
        assertEquals(GalleryPoint((from.x + to.x) / 2, (from.y + to.y) / 2), landscape.placement(1.5, 0.0).center)
        assertEquals(landscape.gridPoint(0).x - (landscape.cardWidth + 16) / 2, landscape.placement(-0.5, 0.0).center.x, 0.0)
    }
}
