package com.plainbrowser.core.browsercore

import kotlin.math.abs
import kotlin.math.max
import org.junit.jupiter.api.Test

/**
 * The side pane's header against the top bar's row and the status items (owner, 2026-12-09, the
 * Duo's inner screen in landscape: "the side pane top bar wastes too much space; it should be on
 * the same line as the address bar on top"). The device's numbers: the status items' region
 * x 807–951 (landscape) or 525–669 (portrait), y 0–82, as Device Hub's simulator reports it.
 */
class SidePaneHeaderPlacementTests {
    private fun bar(width: Double): TopChromeGeometry {
        val region = StatusCorner.Region(frame = LayoutRect(x = width - 144.0, y = 0.0, width = 144.0, height = 82.0))
        val corner = need(StatusCorner.statusRegion(listOf(region), width = width, safeTop = 82.0))
        return TopChromeGeometry(width = width, safeTop = 82.0, corner = corner, stripHeight = 0.0)
    }

    /**
     * What `SidePaneController.headerRoom` gives with four sections and a 20 pt glyph: the margin (16), four glyph slots of 44 and the
     * track's insets (182) less the picker's overlap (4), and the two buttons of 44 less theirs (8). More than the 249 of the narrowest pane.
     */
    private val header = 274.0
    private val gap = 16.0

    private fun place(
        bar: TopChromeGeometry, column: LayoutRect, barOver: Boolean = false, rightToLeft: Boolean = false, holdsBelow: Boolean = false
    ): SidePaneHeaderPlacement =
        SidePaneHeaderPlacement.make(
            geometry = bar, shown = column, barOverColumn = barOver, rightToLeft = rightToLeft, headerWidth = header,
            holdsBelow = holdsBelow
        )

    @Test fun halfInLandscapeSharesTheStatusItemsRow() {
        val bar = bar(951.0)
        val half = LayoutRect(x = 475.5, y = 0.0, width = 475.5, height = 669.0)
        val placement = place(bar, column = half)
        expect(placement.arrangement == SidePaneHeaderPlacement.Arrangement.StatusLine)
        expect(placement.top == bar.rowTop, "level with the address bar's row")
        // The header ends the pane's gap before the status items, wider than the bar's own.
        val corner = need(bar.corner)
        val headerEnd = half.maxX - placement.trailingClearance
        expect(abs(corner.minX - headerEnd - gap) < 0.01)
        expect(gap > 8.0)
        expect(half.width - placement.trailingClearance >= header, "the picker's glyphs and both buttons fit")
    }

    @Test fun narrowAndUprightKeepTheWholeHeaderUnderTheItems() {
        // Landscape Narrow (30%, 285 pt) and upright (250 pt): no room for the whole header
        // beside the items, so all of it goes under them, one row, as before.
        for ((width, paneWidth) in listOf(951.0 to 285.5, 669.0 to 250.0)) {
            val bar = bar(width)
            val corner = need(bar.corner)
            val column = LayoutRect(x = width - paneWidth, y = 0.0, width = paneWidth, height = 600.0)
            val placement = place(bar, column = column)
            expect(placement.arrangement == SidePaneHeaderPlacement.Arrangement.UnderStatusItems, "$width")
            expect(placement.top == max(bar.rowBottom, corner.maxY) + 4.0, "$width")
            expect(placement.trailingClearance == 0.0, "$width: the header to the column's edge")
        }
    }

    @Test fun theThresholdIsTheHeadersRoom() {
        val bar = bar(951.0)
        val corner = need(bar.corner)
        val clearance = 951.0 - corner.minX + gap
        val fits = LayoutRect(x = 951.0 - clearance - header, y = 0.0, width = clearance + header, height = 600.0)
        expect(place(bar, column = fits).arrangement == SidePaneHeaderPlacement.Arrangement.StatusLine)
        val short = LayoutRect(x = fits.minX + 1.0, y = 0.0, width = fits.width - 1.0, height = 600.0)
        expect(place(bar, column = short).arrangement == SidePaneHeaderPlacement.Arrangement.UnderStatusItems)
    }

    @Test fun aMovingDividerHoldsTheHeaderUnderTheItemsUntilTheRest() {
        // Widening past the line while the divider moves keeps the header under the items; the
        // rest brings it up. Narrowing takes it down as soon as it no longer fits.
        val bar = bar(951.0)
        val half = LayoutRect(x = 475.5, y = 0.0, width = 475.5, height = 669.0)
        expect(place(bar, column = half, holdsBelow = true).arrangement == SidePaneHeaderPlacement.Arrangement.UnderStatusItems)
        expect(place(bar, column = half, holdsBelow = false).arrangement == SidePaneHeaderPlacement.Arrangement.StatusLine)
        val narrow = LayoutRect(x = 665.5, y = 0.0, width = 285.5, height = 669.0)
        expect(place(bar, column = narrow).arrangement == SidePaneHeaderPlacement.Arrangement.UnderStatusItems)
    }

    @Test fun nothingOverTheColumnKeepsTheBarsRow() {
        // Right-to-left the pane sits at the left edge, away from the items at the right.
        val bar = bar(951.0)
        val left = LayoutRect(x = 0.0, y = 0.0, width = 475.5, height = 669.0)
        val placement = place(bar, column = left, rightToLeft = true)
        expect(placement.arrangement == SidePaneHeaderPlacement.Arrangement.BarRow)
        expect(placement.top == bar.rowTop)
        expect(placement.trailingClearance == 0.0)
        // A status bar across the width (an iPad): no corner, the bar's row.
        val iPad = TopChromeGeometry(width = 1376.0, safeTop = 24.0, corner = null, stripHeight = 0.0)
        val column = LayoutRect(x = 963.0, y = 0.0, width = 413.0, height = 1000.0)
        expect(place(iPad, column = column).arrangement == SidePaneHeaderPlacement.Arrangement.BarRow)
        expect(place(iPad, column = column).top == iPad.rowTop)
    }

    @Test fun underTheBarWhereItSpansTheColumn() {
        val bar = bar(951.0)
        val full = LayoutRect(x = 0.0, y = 0.0, width = 951.0, height = 669.0)
        val placement = place(bar, column = full, barOver = true)
        expect(placement.arrangement == SidePaneHeaderPlacement.Arrangement.UnderBar)
        expect(placement.top == bar.rowBottom + 4.0)
    }

    @Test fun itemsAtTheColumnsLeadingEndDropTheHeaderUnderThem() {
        // Right-to-left with the items over the column's leading end (the seam side): nothing
        // on the line would read as the pane's, so the header goes under them.
        val bar = bar(951.0)
        val column = LayoutRect(x = 600.0, y = 0.0, width = 351.0, height = 669.0)
        expect(place(bar, column = column, rightToLeft = true).arrangement == SidePaneHeaderPlacement.Arrangement.UnderStatusItems)
    }
}
