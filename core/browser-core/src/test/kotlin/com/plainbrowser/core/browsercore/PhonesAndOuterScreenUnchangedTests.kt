package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/**
 * Phones and the Duo's outer screen keep the bottom pill: nothing of the inner screen's status
 * row reaches them (owner: "ensure the experience is just as good on all other screens and
 * devices we support"). Their numbers are pinned as they were before the status row change.
 */
class PhonesAndOuterScreenUnchangedTests {
    @Test fun phonesAndTheOuterScreenHaveNoTopBarCornerOrStripLane() {
        // iPhone SE (3rd generation), iPhone 17 Pro Max, the Duo's outer screen (vertical bar).
        val areas = listOf(
            LayoutRect(x = 0.0, y = 20.0, width = 375.0, height = 647.0),
            LayoutRect(x = 0.0, y = 62.0, width = 440.0, height = 894.0),
            LayoutRect(x = 0.0, y = 24.0, width = 466.0 - 84.0, height = 654.0)
        )
        for (area in areas) {
            val layout = DuoLayout(DuoLayoutInput(
                pageArea = area, isRegularWidth = false, isRegularHeight = true, tabLayout = TabLayout.Above, tabCount = 3
            ))
            expect(!layout.chromeOnTop)
            expect(!layout.showsStrip)
            expect(layout.chromeLane == area.minX..area.maxX)
            expect(layout.stripLane == layout.chromeLane)
        }
        // The Dynamic Island (a band across the middle) and the outer screen's sensor region are
        // never a status corner; with no occlusion and a full-width status bar there is none.
        expect(StatusCorner.read(
            width = 440.0, safeTop = 62.0, safeLeft = 0.0, safeRight = 0.0, adaptedTop = 62.0, adaptedLeft = 0.0, adaptedRight = 0.0,
            occlusions = listOf(LayoutRect(x = 157.0, y = 11.0, width = 126.0, height = 37.0))
        ) == null)
        expect(StatusCorner.read(
            width = 466.0, safeTop = 62.0, safeLeft = 0.0, safeRight = 0.0, adaptedTop = 62.0, adaptedLeft = 0.0, adaptedRight = 0.0,
            occlusions = listOf(LayoutRect(x = 133.0, y = 0.0, width = 200.0, height = 62.0))
        ) == null)
        expect(StatusCorner.read(
            width = 375.0, safeTop = 20.0, safeLeft = 0.0, safeRight = 0.0, adaptedTop = 20.0, adaptedLeft = 0.0, adaptedRight = 0.0,
            occlusions = emptyList<LayoutRect>()
        ) == null)
    }

    @Test fun bottomPillNumbersArePinned() {
        // iPhone SE: no home indicator, the button bar under the pill.
        val se = ChromeGeometry(viewHeight = 667.0, safeBottom = 0.0, hasButtonBar = true)
        expect(se.restBottom == 659.0 && se.pillRestBottom == 605.0 && se.expandedTop == 557.0 && se.collapsedBottom == 659.0)
        // iPhone 17 Pro Max.
        val max = ChromeGeometry(viewHeight = 956.0, safeBottom = 34.0, hasButtonBar = true)
        expect(max.restBottom == 922.0 && max.pillRestBottom == 868.0 && max.expandedTop == 820.0 && max.collapsedBottom == 938.0)
        expect(max.expandedInset(pageBottom = 956.0) == 136.0)
        // The Duo's outer screen: the vertical bar holds the buttons, the pill alone at the bottom.
        val outer = ChromeGeometry(viewHeight = 678.0, safeBottom = 20.0, hasButtonBar = false)
        expect(outer.restBottom == 658.0 && outer.pillRestBottom == 658.0 && outer.expandedTop == 610.0)
    }
}
