package com.plainbrowser.core.browsercore

import kotlin.math.abs
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * The Duo's inner screen as the system reports it, both orientations. Device Hub's iPhone Duo
 * simulator, unfolded, landscape (951x669, safe area top 82): one active occlusion region for
 * the status items, x 807–951, y 0–82; the items themselves drawn at x 831–924, y 27–69 (time,
 * indicators, battery ring), as on the owner's device screenshot (time at 831.7, ring 883–924).
 * The region's margins were not read (UI scripting was unavailable on the test Macs), so both
 * readings are checked: margins of zero (the frame is the rect) and margins that hug the items.
 * Portrait (669x951) is taken as the same region at the same distance from the trailing edge.
 * Owner: "the tabs are getting cut. The tabs should go all the way to under the status bar
 * icons. The tabs, share and options buttons can go all the way to the right as much as they
 * can, spaced properly next to the status bar Wi-Fi and all the other indicators."
 */
class DuoInnerStatusRowTests {
    /**
     * @property region the status items' occlusion region (frame, with its margins)
     * @property items the status items' extent: time, indicators and battery ring
     * @property hugging the region's margins hug the items (its reserved rect is `items`), else they are zero
     */
    private data class Screen(val size: LayoutSize, val safeTop: Double, val region: LayoutRect, val items: LayoutRect, val hugging: Boolean = false)

    private val landscape = Screen(
        size = LayoutSize(width = 951.0, height = 669.0), safeTop = 82.0,
        region = LayoutRect(x = 807.0, y = 0.0, width = 144.0, height = 82.0),
        items = LayoutRect(x = 831.0, y = 27.0, width = 93.0, height = 42.0)
    )
    private val portrait = Screen(
        size = LayoutSize(width = 669.0, height = 951.0), safeTop = 82.0,
        region = LayoutRect(x = 525.0, y = 0.0, width = 144.0, height = 82.0),
        items = LayoutRect(x = 549.0, y = 27.0, width = 93.0, height = 42.0)
    )
    private val screens = mapOf(
        "landscape" to landscape, "portrait" to portrait,
        "landscape, margins hug the items" to landscape.copy(hugging = true), "portrait, margins hug the items" to portrait.copy(hugging = true)
    )
    private val strip = 34.0
    /**
     * Back, Forward, Messages and Tabs; New Tab and More (`ButtonBar.splitReserves` with the pair
     * by the pill).
     */
    private val leadingCapsule = 176.0
    private val trailingCapsule = 88.0

    /**
     * The corner as `readStatusCorner` finds it: the guide equal to the safe area (no corner of
     * its own, as the simulator reports), the status items' region in the occlusions.
     */
    private fun geometry(screen: Screen, strip: Double = 34.0): TopChromeGeometry {
        val region = StatusCorner.Region(frame = screen.region, reserved = if (screen.hugging) screen.items else null)
        val found = need(StatusCorner.read(
            width = screen.size.width, safeTop = screen.safeTop, safeLeft = 0.0, safeRight = 0.0,
            adaptedTop = screen.safeTop, adaptedLeft = 16.0, adaptedRight = 16.0, occlusions = listOf(region)
        ))
        expect(found.source == StatusCorner.Source.StatusRegion)
        return TopChromeGeometry(width = screen.size.width, safeTop = screen.safeTop, corner = found.rect, stripHeight = strip)
    }

    /** The layout with the region active, as the shell passes it (`layoutInput`). */
    private fun layout(screen: Screen, geometry: TopChromeGeometry): DuoLayout =
        DuoLayout(DuoLayoutInput(
            pageArea = LayoutRect(x = 0.0, y = screen.safeTop, width = screen.size.width, height = screen.size.height - screen.safeTop),
            isRegularWidth = true, isRegularHeight = true, tabLayout = TabLayout.Above, tabCount = 3,
            division = LayoutRect(x = screen.size.width / 2.0 - 20.0, y = 0.0, width = 40.0, height = screen.size.height),
            occlusions = listOf(screen.region), chromeBand = geometry.rowTop..geometry.rowBottom,
            stripBand = geometry.stripTop..(geometry.stripTop + strip), statusCorner = geometry.corner
        ))

    @ParameterizedTest
    @ValueSource(strings = ["landscape", "portrait", "landscape, margins hug the items", "portrait, margins hug the items"])
    fun stripSpansTheFullWidthUnderTheStatusItems(name: String) {
        val screen = need(screens[name])
        val bar = geometry(screen)
        val layout = layout(screen, geometry = bar)
        expect(layout.showsStrip)
        // The status region cuts neither lane: the bar keeps clear of the corner itself.
        expect(layout.chromeLane == 0.0..screen.size.width)
        expect(layout.stripLane == 0.0..screen.size.width)
        val strip = bar.stripFrame(lane = layout.stripLane)
        expect(strip.maxX == screen.size.width - 12.0, "to the screen's trailing margin")
        expect(strip.minX == 12.0)
        expect(strip.minY > screen.items.maxY, "under the status icons, never beside them")
        // On its way out it never rises over them either.
        for (step in 0..20) {
            val p = step.toDouble() / 10.0
            expect(bar.stripVisibleFraction(reading = p, strip = p) == 0.0 ||
                bar.stripVisibleTop(reading = p, strip = p) > screen.items.maxY)
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["landscape", "portrait", "landscape, margins hug the items", "portrait, margins hug the items"])
    fun trailingCapsuleSitsSnugBesideTheStatusItems(name: String) {
        val screen = need(screens[name])
        val bar = geometry(screen)
        val layout = layout(screen, geometry = bar)
        val row = bar.rowFrames(lane = layout.chromeLane, leadingCapsule = leadingCapsule, trailingCapsule = trailingCapsule)
        val corner = need(bar.corner)
        // Its end: the status items' left edge less the gap.
        expect(row.trailingCapsule.maxX == corner.minX - 8.0)
        val spacing = screen.items.minX - row.trailingCapsule.maxX
        expect(spacing >= 8.0 && spacing <= 12.0, "spaced like the bar's own gaps: $spacing")
        // Nothing in the row overlaps the status items.
        for (piece in listOf(row.leadingCapsule, row.pill, row.trailingCapsule)) {
            expect(!piece.intersects(screen.items))
        }
        // The address stands in the middle of the screen, 6 pt from New Tab.
        expect(abs(row.pill.midX - screen.size.width / 2.0) < 0.01)
        expect(abs(row.pill.maxX - (row.trailingCapsule.minX - 6.0)) < 0.01)
        expect(row.pill.minX >= row.leadingCapsule.maxX + 6.0)
        expect(row.pill.width <= 560.0)
    }

    @Test fun landscapeNumbers() {
        // No margins: the items' edge 20 pt inside the region (827); the capsule ends at 819,
        // 12 pt before the time (was 731: the region read as a camera, 64 + 12 pt past it).
        val bar = geometry(landscape)
        val row = bar.rowFrames(lane = 0.0..951.0, leadingCapsule = leadingCapsule, trailingCapsule = trailingCapsule)
        expect(row.trailingCapsule.maxX == 819.0)
        expect(bar.rowTop == 26.0, "centered on the items (27–69), 12 pt above the region's bottom")
        expect(abs(row.trailingCapsule.midY - landscape.items.midY) <= 0.5)
        // The address in the middle (226–725), its end 6 pt before the capsule.
        expect(row.pill.width == 499.0 && row.pill.minX == 226.0)
        // The strip from 12 at 80, 10 pt under the items' row; the page's first line at 118.
        expect(bar.stripTop == 80.0)
        expect(bar.expandedInset == 118.0)
        // Margins that hug the items: the capsule at 823 (8 pt), the row on the items' row.
        val hugging = geometry(landscape.copy(hugging = true))
        val tight = hugging.rowFrames(lane = 0.0..951.0, leadingCapsule = leadingCapsule, trailingCapsule = trailingCapsule)
        expect(tight.trailingCapsule.maxX == 823.0)
        expect(hugging.rowTop == 26.0 && hugging.stripTop == 80.0 && hugging.expandedInset == 118.0)
    }

    @Test fun portraitNumbers() {
        val bar = geometry(portrait)
        val row = bar.rowFrames(lane = 0.0..669.0, leadingCapsule = leadingCapsule, trailingCapsule = trailingCapsule)
        // The capsule 449–537; the address in the middle (226–443).
        expect(row.trailingCapsule.maxX == 537.0)
        expect(row.pill.minX == 226.0 && row.pill.maxX == 443.0)
        expect(bar.stripFrame(lane = 0.0..669.0).maxX == 657.0)
    }

    /**
     * Owner, on the device: "The tabs bar should be below the status indicators; right now
     * it's slightly under them."
     */
    @ParameterizedTest
    @ValueSource(strings = ["landscape", "portrait", "landscape, margins hug the items", "portrait, margins hug the items"])
    fun theStripStartsBelowTheStatusItemsWithAGap(name: String) {
        val screen = need(screens[name])
        val bar = geometry(screen)
        val gap = 10.0
        expect(bar.stripTop >= screen.items.maxY + gap, "the clock, the indicators and the battery ring end at 69")
        expect(bar.stripTop >= bar.rowBottom + 4.0, "and under the row")
        expect(bar.stripTop + strip <= screen.safeTop + strip, "no lower than a strip under the whole status zone")
        // Leaving with the bar, it keeps the row's gap from them.
        for (step in 0..20) {
            val p = step.toDouble() / 10.0
            val top = bar.stripVisibleTop(reading = p, strip = p)
            expect(top >= screen.items.maxY + 4.0)
        }
    }

    /**
     * The tab row spans its lane less the band's side insets, whatever the number of tabs: the
     * tabs share it (docs/research/tab-model-2026-11-30.md, 1.3.3).
     */
    @ParameterizedTest
    @ValueSource(strings = ["landscape", "portrait", "landscape, margins hug the items", "portrait, margins hug the items"])
    fun theTabRowSpansItsLane(name: String) {
        val screen = need(screens[name])
        val bar = geometry(screen)
        val margin = 12.0
        val row = bar.stripFrame(lane = 0.0..screen.size.width)
        expect(row.minX == margin && row.maxX == screen.size.width - margin)
        expect(row.minY == bar.stripTop && row.height == bar.stripHeight)
        val cut = bar.stripFrame(lane = 100.0..700.0)
        expect(cut.minX == 100.0 + margin && cut.maxX == 700.0 - margin, "a side pane or a fold cuts it")
    }

    /**
     * Tabs on the band moved no geometry (lane `strip-on-band`, 1.6 step 4): the band's expanded
     * bottom, the clip line the row tucks under and the row's top are the values the strip had on
     * its own glass (docs/state-rules.md: the band reaches 117 pt under the strip on the device),
     * on the Duo's inner screen (device and simulator) and on iPad.
     */
    @Test fun tabsOnTheBandKeepTheBandAndClipLines() {
        val cases = listOf(
            device(strip = strip) to Triple(117.0, 73.0, 79.0),
            simulator(strip = strip) to Triple(112.0, 74.0, 74.0),
            TopChromeGeometry(width = 1376.0, safeTop = 24.0, stripHeight = strip) to Triple(112.0, 74.0, 74.0)
        )
        for ((bar, lines) in cases) {
            val (band, clip, row) = lines
            expect(bar.expandedBandBottom == band)
            expect(bar.stripClipTop == clip)
            expect(bar.stripTop == row)
        }
    }

    @Test fun aCameraStillGivesTheCornerWhereNoStatusRegionIs() {
        // The simulator's resizable window reports only the camera (37 pt, clear of the edge):
        // the items reach `statusItemsReach` past it, the row centers on it.
        val camera = LayoutRect(x = 884.67, y = 29.33, width = 37.0, height = 37.0)
        val found = need(StatusCorner.read(
            width = 951.0, safeTop = 81.0, safeLeft = 0.0, safeRight = 0.0, adaptedTop = 81.0, adaptedLeft = 0.0, adaptedRight = 0.0,
            occlusions = listOf(camera)
        ))
        expect(found.source == StatusCorner.Source.Camera)
        val bar = TopChromeGeometry(width = 951.0, safeTop = 81.0, corner = found.rect, stripHeight = strip)
        expect(abs(951.0 - bar.rowClearance.trailing - 819.67) < 0.01, "12 pt before the time at 831.7")
        expect(abs(bar.stripTop - 79.83) < 0.01)
        // With the status region too, the region wins.
        val both = need(StatusCorner.read(
            width = 951.0, safeTop = 82.0, safeLeft = 0.0, safeRight = 0.0, adaptedTop = 82.0, adaptedLeft = 0.0, adaptedRight = 0.0,
            occlusions = listOf(camera, landscape.region)
        ))
        expect(both.source == StatusCorner.Source.StatusRegion && both.rect.minX == 827.0)
    }

    @Test fun guideAndCameraTogether() {
        // A guide that reaches in from the trailing edge, down from the top edge (0–81), and the
        // camera: across from the guide, up and down from the camera.
        val camera = LayoutRect(x = 884.67, y = 29.33, width = 37.0, height = 37.0)
        val found = need(StatusCorner.read(
            width = 951.0, safeTop = 81.0, safeLeft = 0.0, safeRight = 0.0, adaptedTop = 0.0, adaptedLeft = 0.0, adaptedRight = 120.0,
            occlusions = listOf(camera)
        ))
        expect(found.source == StatusCorner.Source.GuideAndCamera)
        expect(found.rect.minX == 831.0 && found.rect.maxX == 951.0)
        expect(abs(found.rect.midY - camera.midY) < 0.001)
        // The guide alone: its band.
        val guide = need(StatusCorner.read(
            width = 951.0, safeTop = 81.0, safeLeft = 0.0, safeRight = 0.0, adaptedTop = 0.0, adaptedLeft = 0.0, adaptedRight = 120.0,
            occlusions = emptyList<LayoutRect>()
        ))
        expect(guide.source == StatusCorner.Source.Guide && guide.rect == LayoutRect(x = 831.0, y = 0.0, width = 120.0, height = 81.0))
        // A camera on the other side from the guide's corner is not combined.
        val apart = need(StatusCorner.read(
            width = 951.0, safeTop = 81.0, safeLeft = 0.0, safeRight = 0.0, adaptedTop = 0.0, adaptedLeft = 0.0, adaptedRight = 120.0,
            occlusions = listOf(LayoutRect(x = 30.0, y = 29.0, width = 37.0, height = 37.0))
        ))
        expect(apart.source == StatusCorner.Source.Guide)
    }

    @Test fun aSafeAreaAPointShortOfTheRegionStillFindsIt() {
        // The device's safe area may read 81 against the region's 82: still the status region,
        // and still not in the lanes' way.
        val found = need(StatusCorner.read(
            width = 951.0, safeTop = 81.0, safeLeft = 0.0, safeRight = 0.0, adaptedTop = 81.0, adaptedLeft = 0.0, adaptedRight = 0.0,
            occlusions = listOf(landscape.region)
        ))
        expect(found.source == StatusCorner.Source.StatusRegion && found.rect.minX == 827.0)
        val layout = DuoLayout(DuoLayoutInput(
            pageArea = LayoutRect(x = 0.0, y = 81.0, width = 951.0, height = 588.0), isRegularWidth = true, isRegularHeight = true,
            tabLayout = TabLayout.Above, tabCount = 3, occlusions = listOf(landscape.region),
            chromeBand = 19.0..63.0, stripBand = 86.0..120.0, statusCorner = found.rect
        ))
        expect(layout.chromeLane == 0.0..951.0 && layout.stripLane == 0.0..951.0)
    }

    @Test fun otherOcclusionsStillCutTheLane() {
        // Only regions inside the status corner are the top bar's to clear; anything else in the
        // row's band still moves the lane, as before.
        val layout = DuoLayout(DuoLayoutInput(
            pageArea = LayoutRect(x = 0.0, y = 82.0, width = 951.0, height = 587.0), isRegularWidth = true, isRegularHeight = true,
            tabLayout = TabLayout.Above, tabCount = 3, occlusions = listOf(LayoutRect(x = 0.0, y = 0.0, width = 60.0, height = 82.0)),
            chromeBand = 19.0..63.0, stripBand = 86.0..120.0, statusCorner = LayoutRect(x = 827.0, y = 0.0, width = 124.0, height = 82.0)
        ))
        expect(layout.chromeLane == 60.0..951.0)
        // The strip, under that region (86 > 82), is not in its way.
        expect(layout.stripLane == 0.0..951.0)
        // A region that meets the corner but reaches below the status zone into the strip's
        // band still cuts the strip's lane (Codex review, round 1).
        val below = DuoLayout(DuoLayoutInput(
            pageArea = LayoutRect(x = 0.0, y = 82.0, width = 951.0, height = 587.0), isRegularWidth = true, isRegularHeight = true,
            tabLayout = TabLayout.Above, tabCount = 3, occlusions = listOf(LayoutRect(x = 800.0, y = 60.0, width = 151.0, height = 64.0)),
            chromeBand = 19.0..63.0, stripBand = 86.0..120.0, statusCorner = LayoutRect(x = 827.0, y = 0.0, width = 124.0, height = 82.0)
        ))
        expect(below.stripLane == 0.0..800.0)
        expect(below.chromeLane == 0.0..800.0)
    }

    /**
     * An iPad window that does not fill its screen (iPad mini, 756 x 705 pt, from the log): the
     * status bar reported across the whole width over the bar's row, the window controls at a side.
     */
    private fun floatingWindow(width: Double = 756.0, occlusions: List<LayoutRect>): DuoLayout =
        DuoLayout(DuoLayoutInput(
            pageArea = LayoutRect(x = 0.0, y = 10.0, width = width, height = 695.0), isRegularWidth = true, isRegularHeight = true,
            tabLayout = TabLayout.Above, tabCount = 3, occlusions = occlusions, chromeBand = 12.0..56.0, stripBand = 60.0..94.0
        ))

    @Test fun aRegionAcrossTheWholeWindowLeavesTheBarItsWidth() {
        val across = LayoutRect(x = 0.0, y = 0.0, width = 756.0, height = 32.0)
        val leading = LayoutRect(x = 21.0, y = 21.0, width = 41.0, height = 22.0)
        val trailing = LayoutRect(x = 694.0, y = 21.0, width = 41.0, height = 22.0)
        expect(floatingWindow(occlusions = listOf(across)).chromeLane == 0.0..756.0)
        expect(floatingWindow(occlusions = listOf(leading)).chromeLane == 62.0..756.0)
        expect(floatingWindow(occlusions = listOf(trailing)).chromeLane == 0.0..694.0)
        // Both, as reported: clear of the window controls, to the far edge.
        expect(floatingWindow(occlusions = listOf(across, leading)).chromeLane == 62.0..756.0)
        expect(floatingWindow(occlusions = listOf(across, trailing)).chromeLane == 0.0..694.0)
        expect(floatingWindow(occlusions = listOf(across, leading, trailing)).chromeLane == 62.0..694.0)
        expect(floatingWindow(occlusions = listOf(across, leading)).stripLane == 0.0..756.0)
        // Mid-drag the region still has the width the window is leaving or going to.
        expect(floatingWindow(width = 700.0, occlusions = listOf(across, leading)).chromeLane == 62.0..700.0)
    }

    /**
     * Down, the row clears a status bar by the safe area: 32 pt in a window at the screen's top
     * (the bar is over it), 10 pt in one lower down (reported all the same, but not over it).
     */
    @Test fun theRowClearsAStatusBarOverTheWindowByItsSafeArea() {
        expect(TopChromeGeometry(width = 690.0, safeTop = 32.0, corner = null, stripHeight = 34.0).rowTop >= 32.0)
        expect(TopChromeGeometry(width = 756.0, safeTop = 10.0, corner = null, stripHeight = 34.0).rowTop == 12.0)
    }

    @Test fun aStatusRegionWidenedForACallIsStillTheCorner() {
        val padding = 20.0
        val restingRegion = LayoutRect(x = 525.0, y = 0.0, width = 144.0, height = 82.0)
        val widenedRegion = LayoutRect(x = 470.0, y = 0.0, width = 199.0, height = 82.0)

        // 1. Portrait resting region: unchanged from the quarter rule.
        val resting = need(StatusCorner.read(
            width = 669.0, safeTop = 82.0, safeLeft = 0.0, safeRight = 0.0, adaptedTop = 82.0, adaptedLeft = 0.0, adaptedRight = 0.0,
            occlusions = listOf(restingRegion)
        ))
        expect(resting.source == StatusCorner.Source.StatusRegion)
        expect(resting.rect.minX == 525.0 + 20.0)

        // 2. Portrait widened for an incoming call or Live Activity (470 < 0.75 * 669 = 501.75).
        val widened = need(StatusCorner.read(
            width = 669.0, safeTop = 82.0, safeLeft = 0.0, safeRight = 0.0, adaptedTop = 82.0, adaptedLeft = 0.0, adaptedRight = 0.0,
            occlusions = listOf(widenedRegion)
        ))
        expect(widened.source == StatusCorner.Source.StatusRegion)
        expect(widened.rect.minX == 470.0 + padding)

        // 3. The call ends: back to the resting region (the reading follows both ways).
        val back = need(StatusCorner.read(
            width = 669.0, safeTop = 82.0, safeLeft = 0.0, safeRight = 0.0, adaptedTop = 82.0, adaptedLeft = 0.0, adaptedRight = 0.0,
            occlusions = listOf(restingRegion)
        ))
        expect(back.source == resting.source && back.rect == resting.rect)

        // 4. Landscape widened region (width 951, safeTop 82).
        val landscapeWidened = need(StatusCorner.read(
            width = 951.0, safeTop = 82.0, safeLeft = 0.0, safeRight = 0.0, adaptedTop = 82.0, adaptedLeft = 0.0, adaptedRight = 0.0,
            occlusions = listOf(LayoutRect(x = 752.0, y = 0.0, width = 199.0, height = 82.0))
        ))
        expect(landscapeWidened.source == StatusCorner.Source.StatusRegion)
        expect(landscapeWidened.rect.minX == 752.0 + padding)
    }

    @Test fun aSensorNearTheMiddleIsNotTheCamera() {
        val sensor = LayoutRect(x = 400.0, y = 29.0, width = 37.0, height = 37.0)
        expect(StatusCorner.rect(aroundOcclusions = listOf(sensor), width = 669.0, safeTop = 82.0) == null)
    }
}
