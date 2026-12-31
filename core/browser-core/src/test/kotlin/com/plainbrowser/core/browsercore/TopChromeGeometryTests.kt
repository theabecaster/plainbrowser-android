package com.plainbrowser.core.browsercore

import kotlin.math.abs
import org.junit.jupiter.api.Test

/**
 * The top bar's geometry from the root view's width, safe area and status corner. The device's
 * numbers come from the owner's screenshot of the Duo's inner screen (landscape, 951x669 pt): an
 * 81 pt top safe area with the clock and battery only in the top-trailing corner (x 828–928,
 * y 24–69). The simulator's status bar spans the width (24 pt). Decision: docs/decisions.md,
 * "Duo inner screen: the bar in the status row".
 */
class TopChromeGeometryTests {
    private val landscape = LayoutSize(width = 951.0, height = 669.0)
    private val portrait = LayoutSize(width = 669.0, height = 951.0)
    private val strip = 34.0
    /** The collapsed band with the status items hidden (Safari's 45 pt). */
    private val slim = 45.0
    /** The device's status items, as measured. */
    private val deviceCluster = LayoutRect(x = 828.0, y = 24.0, width = 100.0, height = 45.0)

    // MARK: Finding the corner

    @Test fun cornerAdaptedGuideFindsATrailingCorner() {
        // The horizontal guide is shorter than the safe area and reaches in from the trailing edge.
        val corner = need(StatusCorner.rect(
            width = 951.0, safeTop = 81.0, safeLeft = 0.0, safeRight = 0.0, adaptedTop = 0.0, adaptedLeft = 0.0, adaptedRight = 135.0
        ))
        expect(corner == LayoutRect(x = 816.0, y = 0.0, width = 135.0, height = 81.0))
        // Inset on both sides, the side it grew on more holds the corner.
        val both = need(StatusCorner.rect(
            width = 951.0, safeTop = 81.0, safeLeft = 10.0, safeRight = 10.0, adaptedTop = 20.0, adaptedLeft = 12.0, adaptedRight = 140.0
        ))
        expect(both.minX == 811.0 && both.maxX == 941.0 && both.minY == 20.0 && both.maxY == 81.0)
    }

    @Test fun cornerAdaptedGuideFindsALeadingCorner() {
        val corner = need(StatusCorner.rect(
            width = 669.0, safeTop = 70.0, safeLeft = 0.0, safeRight = 0.0, adaptedTop = 10.0, adaptedLeft = 120.0, adaptedRight = 0.0
        ))
        expect(corner == LayoutRect(x = 0.0, y = 10.0, width = 120.0, height = 60.0))
    }

    @Test fun cameraInTheSafeAreaGivesTheCornerWhenTheGuideDoesNot() {
        // The Duo's inner camera as UIKit reports it (simulator, landscape and portrait): the
        // device's battery ring wraps it, its safe area's top (81) clears it.
        val camera = LayoutRect(x = 884.67, y = 29.33, width = 37.0, height = 37.0)
        val corner = need(StatusCorner.rect(aroundOcclusions = listOf(camera), width = 951.0, safeTop = 81.0))
        expect(abs(corner.midY - camera.midY) < 0.001, "the row centers on the camera's row")
        expect(corner.maxX == 951.0)
        expect(abs(corner.minX - (camera.minX - 57.0)) < 0.001)
        val bar = TopChromeGeometry(width = 951.0, safeTop = 81.0, corner = corner, stripHeight = 0.0)
        // Row 25.8–69.8 around the camera's 47.8; it ends 8 pt before the clock's reach (819.7),
        // 12 pt left of the device's clock (831.7). Page at 73.8 pt.
        expect(abs(bar.rowTop - 25.83) < 0.01)
        expect(abs(bar.expandedInset - 73.83) < 0.01)
        expect(951.0 - bar.rowClearance.trailing < 828.0)
        val portrait = need(StatusCorner.rect(
            aroundOcclusions = listOf(
                LayoutRect(x = 266.0, y = 0.0, width = 200.0, height = 82.0),
                LayoutRect(x = 602.67, y = 29.33, width = 37.0, height = 37.0)
            ),
            width = 669.0, safeTop = 82.0
        ))
        expect(portrait.maxX == 669.0 && abs(portrait.midY - 47.83) < 0.01)
    }

    @Test fun occlusionsElsewhereGiveNoCorner() {
        // Below the safe area's top (the simulator's landscape window: 20 pt) the system has not
        // made room for it: the row stays under the status bar, and the lane avoids it when active.
        expect(StatusCorner.rect(
            aroundOcclusions = listOf(LayoutRect(x = 884.67, y = 29.33, width = 37.0, height = 37.0)), width = 951.0, safeTop = 20.0
        ) == null)
        // A region across the middle (the outer screen's island) is not a corner.
        expect(StatusCorner.rect(
            aroundOcclusions = listOf(LayoutRect(x = 266.0, y = 0.0, width = 200.0, height = 82.0)), width = 669.0, safeTop = 82.0
        ) == null)
        expect(StatusCorner.rect(aroundOcclusions = emptyList(), width = 951.0, safeTop = 81.0) == null)
    }

    @Test fun fullWidthStatusBarHasNoCorner() {
        // The guide equals the safe area: a phone, the simulator, a wide window.
        expect(StatusCorner.rect(
            width = 951.0, safeTop = 24.0, safeLeft = 0.0, safeRight = 0.0, adaptedTop = 24.0, adaptedLeft = 0.0, adaptedRight = 0.0
        ) == null)
        // Shorter but no wider at either side: still no corner to keep clear of.
        expect(StatusCorner.rect(
            width = 951.0, safeTop = 81.0, safeLeft = 0.0, safeRight = 0.0, adaptedTop = 24.0, adaptedLeft = 0.0, adaptedRight = 0.0
        ) == null)
        // Rounding is not a corner.
        expect(StatusCorner.rect(
            width = 951.0, safeTop = 24.3, safeLeft = 0.0, safeRight = 0.0, adaptedTop = 24.0, adaptedLeft = 0.0, adaptedRight = 0.3
        ) == null)
        // A corner as wide as the view is a band.
        expect(!TopChromeGeometry(width = 951.0, safeTop = 81.0, corner = LayoutRect(0.0, 0.0, 951.0, 81.0), stripHeight = 0.0)
            .isInStatusZone)
    }

    // MARK: The device: the row on the status row

    @Test fun deviceRowSitsOnTheStatusRowClearOfTheCorner() {
        val bar = device()
        expect(bar.isInStatusZone)
        // Centered on the clock and battery: 46.5 - 22.
        expect(bar.rowTop == 24.5)
        expect(bar.rowBottom == 68.5)
        expect(abs((bar.rowTop + bar.rowBottom) / 2.0 - deviceCluster.midY) < 0.001)
        // The trailing capsule stops 8 pt before the status items.
        expect(bar.rowClearance.leading == 0.0)
        expect(bar.rowClearance.trailing == 951.0 - 828.0 + 8.0)
        expect(951.0 - bar.rowClearance.trailing == 820.0)
    }

    @Test fun devicePageStartsUnderTheBand() {
        val bar = device()
        // Was 132 pt (81 pt band + 51 pt row), then 72.5 with the page under the controls.
        // Safari: 132 pt at rest with its strip, 45 pt collapsed (its status bar hidden).
        expect(bar.expandedInset == 73.0)
        expect(bar.expandedInset <= 84.0)
        // The strip starts under the status items (69), not beside them.
        val strip = device(strip = 34.0)
        expect(strip.stripTop == 79.0, "10 pt under the items")
        expect(strip.expandedInset == 117.0)
        for (either in listOf(bar, strip)) {
            expect(either.obscuredInset < either.maximumViewportInset, "WebKit wants the largest viewport inset strictly larger")
        }
        // 10.9% of the screen at rest, 17.5% with the strip, 10.9% while reading.
        expect(bar.chromeShare(landscape, collapsed = false) < 0.11)
        expect(strip.chromeShare(landscape, collapsed = false) < 0.18)
        expect(strip.chromeShare(landscape, collapsed = true) < 0.11)
    }

    @Test fun pageTopBoundaryIsTheCollapsedBandInEveryState() {
        // Owner, on the device: "now the top of pages goes under the text field … I like that
        // Safari leaves the URL text field there in a smaller version, with just the shrunken
        // base URL, and that sets a boundary there." The page's obscured top is the collapsed
        // glass band's bottom (the status row's, + 4), in every state, with or without the strip:
        // a fixed header rests under the band, a collapse or a reveal changes nothing in the page
        // (no jump), and whatever WebKit paints above such a header is behind the band's glass.
        val portrait = TopChromeGeometry(
            width = 669.0, safeTop = 81.0, corner = LayoutRect(x = 546.0, y = 24.0, width = 100.0, height = 45.0), stripHeight = 0.0
        )
        for (bar in listOf(device(), device(strip = strip), portrait)) {
            // The status items fade out with the collapse (owner, 2026-12-01), so the slim band
            // is Safari's 45 pt; with them showing it was the status row's, 69 + 4.
            expect(bar.obscuredInset == slim)
            expect(bar.statusRowBandBottom == 73.0, "the status items' bottom (69) + 4")
            expect(bar.obscuredInset == bar.collapsedBandBottom)
            expect(bar.expandedInset == bar.expandedBandBottom)
            expect(bar.expandedInset >= bar.obscuredInset)
            expect(bar.bandTranslation(progress = 1.0) == bar.collapsedBandBottom - bar.expandedBandBottom)
            expect(bar.bandTranslation(progress = 2.0) == bar.bandTranslation(progress = 1.0), "the band never goes")
        }
        // Without the strip the band's bottom rises from the status row's (73) to the slim
        // band's on the collapse's own progress, one motion.
        expect(device().bandTranslation(progress = 1.0) == slim - 73.0)
        expect(device().bandTranslation(progress = 0.5) == (slim - 73.0) / 2.0)
        // With the strip it rises 44 pt more: from under the strip (10 pt under the status items,
        // then the strip, then 4).
        expect(device(strip = strip).bandTranslation(progress = 1.0) == -(strip + 10.0) + slim - 73.0)
        // Under a full-width status bar the band is the host's row under it.
        val simulator = simulator()
        expect(simulator.obscuredInset == simulator.safeTop + 30.0)
        expect(simulator.obscuredInset < simulator.expandedInset)
        // There the row reaches below the collapsed band: the strip going mid-page (the bar
        // expanded) takes away only the strip's part, so the row stays on glass.
        val simulatorStrip = simulator(strip = strip)
        val midPage = simulatorStrip.expandedBandBottom + simulatorStrip.bandTranslation(reading = 0.0, strip = 1.0)
        expect(midPage >= simulatorStrip.rowBottom)
        expect(simulatorStrip.bandTranslation(reading = 1.0, strip = 1.0) == simulatorStrip.bandTranslation(progress = 1.0))
        expect(simulatorStrip.expandedBandBottom + simulatorStrip.bandTranslation(progress = 1.0) == simulatorStrip.collapsedBandBottom)
    }

    @Test fun deviceCollapseShrinksTheAddressIntoTheHostOnTheStatusRow() {
        val bar = device(strip = strip)
        val collapsed = bar.pillTransform(progress = 1.0)
        // The host rises into the slim band the hidden status items leave.
        expect(collapsed.translationY == bar.hostCenterY - (bar.rowTop + 44.0 / 2.0))
        expect(collapsed.scale == (13.0 / 17.0))
        expect(bar.hostCenterY == slim - 4.0 - 30.0 / 2.0)
        expect(bar.hostCenterY < bar.collapsedBandBottom, "the host is inside the band")
        // Past the pill nothing changes: under a top bar the chrome never hides.
        expect(bar.pillTransform(progress = 2.0) == collapsed)
        expect(bar.stripTranslation(progress = 1.0) < 0.0)
        // The buttons ride with the pill: the pill's center moves exactly as the pill does, a
        // button beside it keeps its gap to the pill's shrinking edge, and all are gone with it.
        val offset = LayoutPoint(x = -120.0, y = 4.0)
        for (p in listOf(0.1, 0.25, 0.4)) {
            val move = bar.pillTransform(progress = p)
            val t = bar.buttonsTransform(progress = p, pillOffset = offset)
            val center = t.of(offset)
            expect(abs(center.x - offset.x) < 0.0001 && abs(center.y - (offset.y + move.translationY)) < 0.0001)
            val edge = t.of(LayoutPoint(x = offset.x + 200.0, y = offset.y))
            expect(abs(edge.x - (offset.x + 200.0 * move.scale)) < 0.0001)
        }
        expect(TopChromeGeometry.buttonsAlpha(progress = 0.0) == 1.0 && TopChromeGeometry.buttonsAlpha(progress = 0.4) == 0.0)
        // The pill fades off a host already whole under it, gone by 40% as before.
        expect(TopChromeGeometry.pillAlpha(progress = 0.0) == 1.0 && TopChromeGeometry.pillAlpha(progress = 0.4) == 0.0)
        expect(TopChromeGeometry.hostAlpha(progress = 0.0) == 0.0 && TopChromeGeometry.hostAlpha(progress = 0.2) == 1.0)
        // A short fade at the end: the fading glass hides the host under it.
        expect(TopChromeGeometry.pillAlpha(progress = 0.39) == 1.0)
        expect(abs(TopChromeGeometry.pillAlpha(progress = 0.395) - 0.5) < 0.01)
        // One pill shrinking: the host's capsule starts at the pill's size and ends at its own,
        // the text at the pill's text size, and the two crossfade at the same place.
        val pill = LayoutSize(width = 560.0, height = 44.0)
        val host = LayoutSize(width = 150.0, height = 29.0)
        expect(hostShellSize(progress = 0.0, pill = pill, host = host) == pill)
        expect(hostShellSize(progress = 1.0, pill = pill, host = host) == host)
        // Until the pill is gone the capsule is exactly the pill's shell: the swap changes no shape.
        for (step in 0..40) {
            val p = step.toDouble() / 100.0
            val shell = hostShellSize(progress = p, pill = pill, host = host)
            val s = bar.pillTransform(progress = p).scale
            expect(abs(shell.width - pill.width * s) < 0.0001 && abs(shell.height - pill.height * s) < 0.0001)
        }
        // With a host font rounded off the pill's times the scale, the text still has the pill's size.
        val ratio: Double = 17.0 / 13.5
        expect(abs(TopChromeGeometry.hostScale(progress = 0.4, textRatio = ratio) * 13.5 - 17.0 * bar.pillTransform(progress = 0.4).scale) < 0.0001)
        for (step in 0..10) {
            val p = step.toDouble() / 10.0
            val pillTextScale = bar.pillTransform(progress = p).scale
            expect(abs(TopChromeGeometry.hostScale(progress = p) * (13.0 / 17.0) - pillTextScale) < 0.0001)
        }
        expect(TopChromeGeometry.hostScale(progress = 1.0) == 1.0)
        // The pill starts to fade only once the host under it is whole: the address is all there
        // at every step of the collapse and of the way back.
        for (step in 0..40) {
            val p = step.toDouble() / 100.0
            if (TopChromeGeometry.pillAlpha(progress = p) < 1.0) { expect(TopChromeGeometry.hostAlpha(progress = p) == 1.0, "at $p") }
        }
    }

    @Test fun stripShowsOnlyWhileThePageTopIsInView() {
        // Mid-page a fixed header rests at the slim band's bottom (73): the strip (79–113) would
        // cover it, so it follows the page's top in and out (design review, round 1).
        val bar = device(strip = strip)
        expect(bar.stripReveal(offset = -bar.expandedInset) == 1.0, "at the page's top")
        expect(bar.stripReveal(offset = -bar.stripRevealFloor) == 0.0, "scrolled the strip's height")
        expect(bar.stripReveal(offset = 900.0) == 0.0, "mid-page")
        expect(abs(bar.stripReveal(offset = -(bar.stripRevealFloor + bar.expandedInset) / 2.0) - 0.5) < 0.0001)
        // Measured from the scroll view's own rest: a page whose inset is not the bar's yet (a
        // fold, the strip coming) at its rest allows all of it.
        expect(bar.stripReveal(offset = -bar.stripRevealFloor, rest = -bar.stripRevealFloor) == 1.0, "at its own rest")
        expect(bar.stripReveal(offset = 0.0, rest = -bar.stripRevealFloor) == 0.0, "the strip's height past it")
        // Latched (the field collapsed mid-page), the band's bottom follows the page's top 1:1
        // over that travel as the bar comes back.
        val tuck = StripTuck()
        tuck.update(collapse = 1.0, reveal = 0.0)
        expect(tuck.isLatched)
        val offset = -100.0
        val q = tuck.update(collapse = 0.0, reveal = bar.stripReveal(offset = offset))
        expect(abs(bar.expandedBandBottom + bar.bandTranslation(reading = 0.0, strip = q) - (-offset)) < 0.0001)
        // Expanded mid-page, it stays tucked; at the page's top it is out and unlatched.
        expect(tuck.update(collapse = 0.0, reveal = 0.0) == 1.0)
        expect(tuck.update(collapse = 0.0, reveal = 1.0) == 0.0 && !tuck.isLatched)
        // Without a strip there is nothing to reveal.
        expect(device().stripReveal(offset = 900.0) == 1.0)
    }

    @Test fun bandShowsTheBaseDomain() {
        expect(TopBandHost.baseDomain("www.apple.com") == "apple.com")
        expect(TopBandHost.baseDomain("WWW.Apple.com.") == "apple.com")
        expect(TopBandHost.baseDomain("apple.com") == "apple.com")
        // The site, never the hosting service or a guessed registrable domain.
        expect(TopBandHost.baseDomain("alice.github.io") == "alice.github.io")
        expect(TopBandHost.baseDomain("developer.apple.com") == "developer.apple.com")
        expect(TopBandHost.baseDomain("news.bbc.co.uk") == "news.bbc.co.uk")
        expect(TopBandHost.baseDomain("127.0.0.1") == "127.0.0.1")
        expect(TopBandHost.baseDomain("localhost") == "localhost")
        expect(TopBandHost.baseDomain("www.") == "www")
    }

    @Test fun stripNeverRisesOverTheStatusCorner() {
        // The strip spans under the corner (72.5 > 69): on its way out it rises only to the
        // corner's bottom, at every step of the collapse.
        val bar = device(strip = strip)
        for (step in 0..20) {
            val progress = step.toDouble() / 10.0
            expect(bar.stripVisibleTop(reading = progress, strip = progress) >= deviceCluster.maxY)
        }
        // A guide corner down to the safe area (0–81): the strip starts under it (85), keeps the
        // row's gap from it and so does not rise.
        val corner = LayoutRect(x = 816.0, y = 0.0, width = 135.0, height = 81.0)
        val beside = TopChromeGeometry(width = 951.0, safeTop = 81.0, corner = corner, stripHeight = strip)
        expect(beside.stripTop == 85.0)
        expect(beside.stripVisibleTop(reading = 1.0, strip = 1.0) >= corner.maxY)
        expect(beside.stripVisibleFraction(reading = 1.0, strip = 1.0) == 0.0, "all of it under the line")
    }

    @Test fun cornerFromTheScreensTopStillBeatsSafari() {
        // If the guide's corner runs from the top edge to the safe area (0–81), the row centers on
        // that band (18.5–62.5), and the page never starts above the corner's bottom at rest: 81 pt.
        val corner = need(StatusCorner.rect(
            width = 951.0, safeTop = 81.0, safeLeft = 0.0, safeRight = 0.0, adaptedTop = 0.0, adaptedLeft = 0.0, adaptedRight = 135.0
        ))
        val bar = TopChromeGeometry(width = 951.0, safeTop = 81.0, corner = corner, stripHeight = 0.0)
        expect(bar.rowTop == 18.5)
        expect(bar.statusRowBandBottom == 85.0, "the band reaches under the corner")
        expect(bar.obscuredInset == slim, "collapsed, the status items are gone")
        expect(bar.expandedInset == 85.0)
        expect(951.0 - bar.rowClearance.trailing == 816.0 - 8.0)
        // The strip starts under that corner (85), never beside it, and so spans the lane: a strip
        // cut short where the status items begin read as broken on the device.
        val strip = TopChromeGeometry(width = 951.0, safeTop = 81.0, corner = corner, stripHeight = 34.0)
        expect(strip.stripTop == 85.0)
        expect(strip.stripFrame(lane = 0.0..951.0).maxX == 951.0 - 12.0)
        expect(strip.expandedInset == 123.0)
    }

    @Test fun rowNeverStartsAboveTheCorner() {
        // A short corner (a status bar's height): the row may run below it, never above.
        val bar = TopChromeGeometry(
            width = 951.0, safeTop = 30.0, corner = LayoutRect(x = 850.0, y = 6.0, width = 101.0, height = 24.0), stripHeight = 0.0
        )
        expect(bar.rowTop == 6.0)
        expect(bar.expandedInset == 54.0)
    }

    // MARK: The simulator and phones: under a full-width status bar

    @Test fun fullWidthStatusBarKeepsTheRowUnderIt() {
        val bar = simulator()
        expect(!bar.isInStatusZone)
        expect(bar.rowTop == 26.0)
        // 2 above the row, 44 row, 4 under, from the top edge (the page runs under the status bar).
        expect(bar.expandedInset == 74.0)
        expect(bar.rowClearance.leading == 0.0 && bar.rowClearance.trailing == 0.0)
        val strip = simulator(strip = 34.0)
        expect(strip.stripTop == 74.0)
        expect(strip.expandedInset == 112.0)
    }

    @Test fun fullWidthStatusBarTucksTheHostUnderIt() {
        val bar = simulator(strip = strip)
        val collapsed = bar.pillTransform(progress = 1.0)
        val center = bar.rowTop + 44.0 / 2.0 + collapsed.translationY
        expect(center == bar.hostCenterY)
        expect(bar.hostCenterY == 24.0 + 30.0 / 2.0, "in the host's row under the status bar")
        // The page's boundary is the slim band under the status bar in every state.
        expect(bar.obscuredInset == 54.0)
        expect(bar.obscuredInset < bar.expandedInset)
        expect(bar.bandTranslation(progress = 1.0) == 54.0 - bar.expandedInset)
    }

    @Test fun portraitUsesTheSameRules() {
        // A tall status bar across the width (the simulator's portrait window, ~80 pt).
        val band = TopChromeGeometry(width = 669.0, safeTop = 80.0, corner = null, stripHeight = 0.0)
        expect(band.expandedInset == 130.0)
        // A corner there: on its row, clear of it.
        val corner = TopChromeGeometry(
            width = 669.0, safeTop = 81.0, corner = LayoutRect(x = 546.0, y = 24.0, width = 100.0, height = 45.0), stripHeight = 0.0
        )
        expect(corner.rowTop == 24.5 && corner.expandedInset == 73.0)
        expect(669.0 - corner.rowClearance.trailing == 538.0)
        expect(corner.chromeShare(portrait, collapsed = false) < 0.08)
    }

    /**
     * Owner, 2026-12-02 (Duo inner upright): "the address bar is too tall make it way shorter
     * elegant to fit its content only". Before the status region arrives (the first layout pass
     * at launch, a rotation's passes while the regions are still the last orientation's, read in
     * its axes), the bar dropped its row under the 82 pt safe area: a 132 pt top area against
     * Safari's 84. The region is now assumed where the safe area is that tall, and it gives the
     * same row as the reported one, in both orientations; under a status bar across the width
     * (iPad) nothing is assumed.
     */
    @Test fun aTallSafeAreaWithoutARegionKeepsTheRowBesideTheStatusItems() {
        for ((width, reported) in listOf(669.0 to LayoutRect(525.0, 0.0, 144.0, 82.0), 951.0 to LayoutRect(807.0, 0.0, 144.0, 82.0))) {
            fun read(occlusions: List<LayoutRect>) =
                StatusCorner.read(
                    width = width, safeTop = 82.0, safeLeft = 0.0, safeRight = 0.0, adaptedTop = 82.0, adaptedLeft = 16.0, adaptedRight = 16.0,
                    occlusions = occlusions
                )
            val real = need(read(listOf(reported)))
            expect(real.source == StatusCorner.Source.StatusRegion)
            // Nothing yet, or the last orientation's region in these axes (Device Hub: 0,0 82x144).
            for (early in listOf(emptyList(), listOf(LayoutRect(x = 0.0, y = 0.0, width = 82.0, height = 144.0)))) {
                expect(read(early) != null, "a corner before the region arrives")
                val assumed = need(read(early))
                expect(assumed.source == StatusCorner.Source.Assumed)
                expect(assumed.rect == real.rect, "the same row before and after the region arrives")
            }
            val bar = TopChromeGeometry(width = width, safeTop = 82.0, corner = real.rect, stripHeight = 0.0)
            expect(bar.rowTop == 26.0 && bar.rowBottom == 70.0)
            // The whole top area, the screen's edge to the page: under Safari's 84 pt there.
            expect(bar.expandedInset == 74.0)
            expect(bar.expandedInset < 84.0)
        }
        // iPad: a status bar across the width is never taken for a corner.
        expect(StatusCorner.read(
            width = 1032.0, safeTop = 32.0, safeLeft = 0.0, safeRight = 0.0, adaptedTop = 32.0, adaptedLeft = 0.0, adaptedRight = 0.0,
            occlusions = emptyList<LayoutRect>()
        ) == null)
    }
}
