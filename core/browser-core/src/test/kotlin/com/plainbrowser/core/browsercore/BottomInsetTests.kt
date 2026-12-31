package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Android only: docs/plan/03, 2.9.1, "Where the bar lies". */
class BottomInsetTests {
    private fun restBottom(inset: BottomInset) = ChromeGeometry(1000.0, inset.safeBottom, hasButtonBar = false).restBottom

    /** What the Pixel tells (docs/research/feel-2026-12-29.md). */
    @Test fun aboveTheStripWhereASwipeIsTheSystems() =
        assertEquals(1000 - 32.0, restBottom(BottomInset(mandatoryGestures = 32.0, tappable = 0.0, navigationBar = 24.0, sideGestures = 30.0)))

    @Test fun aboveThreeButtonsAlsoWhereThePhoneNamesNoGestures() {
        assertEquals(1000 - 48.0, restBottom(BottomInset(48.0, 48.0, 48.0, 0.0)))
        assertEquals(1000 - 48.0, restBottom(BottomInset(0.0, 48.0, 48.0, 0.0)))
    }

    /** Three buttons at a side of a phone on its side: nothing is at the bottom. */
    @Test fun withNothingThereAsAnIPhoneWithoutAHomeIndicator() = assertEquals(1000 - 8.0, restBottom(BottomInset(0.0, 0.0, 0.0, 0.0)))

    @Test fun aHiddenGestureLineStillHasItsRoom() {
        assertEquals(1000 - 16.0, restBottom(BottomInset(0.0, 0.0, 0.0, 30.0)))
        assertEquals(1000 - 16.0, restBottom(BottomInset(10.0, 0.0, 0.0, 30.0)))
        assertEquals(1000 - 20.0, restBottom(BottomInset(20.0, 0.0, 0.0, 30.0)))
    }
}
