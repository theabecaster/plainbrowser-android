package com.plainbrowser.core.browsercore

import kotlin.math.abs
import org.junit.jupiter.api.Test

/** The iPhone's SearchSheetGeometryTests. */
class SearchSheetGeometryTests {
    private val sheet = SearchSheetGeometry

    @Test fun sheetTopFollowsArcOnTheDuoOuterScreen() = expect(sheet.sheetTop(height = 678.0, safeTop = 20.0) == 127.0)

    @Test fun sheetTopKeepsClearOfTheSafeArea() {
        expect(sheet.sheetTop(height = 600.0, safeTop = 120.0) == 128.0)
        // A phone on its side: right under the safe area, so rows fit over the keyboard.
        expect(sheet.sheetTop(height = 402.0, safeTop = 0.0) == 8.0)
        expect(sheet.sheetTop(height = 440.0, safeTop = 20.0) == 28.0)
        // The first height that is not short.
        expect(sheet.sheetTop(height = 560.0, safeTop = 0.0) == 105.0)
    }

    @Test fun sheetTopOnPhones() {
        expect(sheet.sheetTop(height = 844.0, safeTop = 47.0) == 158.0)
        expect(sheet.sheetTop(height = 956.0, safeTop = 62.0) == 179.0)
    }

    @Test fun barIsGoneAThirdOfTheWayUp() {
        expect(sheet.barAlpha(0.0) == 1.0)
        expect(sheet.barAlpha(0.35) == 0.0)
        expect(sheet.barAlpha(1.0) == 0.0)
        expect(sheet.barAlpha(-0.2) == 1.0)
    }

    @Test fun dragFollowsTheFingerAndStopsAtTheEnds() {
        expect(sheet.progress(start = 1.0, translation = 215.0, travel = 430.0) == 0.5)
        expect(sheet.progress(start = 1.0, translation = -80.0, travel = 430.0) == 1.0)
        expect(sheet.progress(start = 1.0, translation = 900.0, travel = 430.0) == 0.0)
        // Taken mid-flight, it continues from there.
        expect(sheet.progress(start = 0.6, translation = 43.0, travel = 430.0) == 0.5)
        // The field does not move: the drag does nothing.
        expect(sheet.progress(start = 1.0, translation = 100.0, travel = 0.0) == 1.0)
    }

    @Test fun releaseCollapsesPastTheThresholdOrOnAFlick() {
        expect(sheet.collapses(progress = 0.6, velocity = 0.0))
        expect(!sheet.collapses(progress = 0.9, velocity = 0.0))
        expect(sheet.collapses(progress = 0.97, velocity = 900.0))
        expect(!sheet.collapses(progress = 0.3, velocity = -900.0))
        // At the marks themselves.
        expect(!sheet.collapses(progress = 0.72, velocity = 0.0))
        expect(sheet.collapses(progress = 1.0, velocity = 500.0))
        expect(!sheet.collapses(progress = 0.0, velocity = -500.0))
    }

    @Test fun theFieldGoesFromThePillsPlaceAndSizeToItsOwn() {
        expect(sheet.between(rest = 570.0, open = 143.0, progress = 0.0) == 570.0)
        expect(sheet.between(rest = 570.0, open = 143.0, progress = 1.0) == 143.0)
        expect(sheet.between(rest = 304.0, open = 358.0, progress = 0.5) == 331.0)
        // The spring never takes it past either end.
        expect(sheet.between(rest = 304.0, open = 358.0, progress = 1.2) == 358.0)
        expect(sheet.between(rest = 304.0, open = 358.0, progress = -0.1) == 304.0)
    }

    @Test fun whatTakesAnothersPlaceComesOnceItIsGone() {
        for (step in 0..100) {
            val p = step / 100.0
            for (at in listOf(p, p + 0.137)) {
                expect(sheet.hostAlpha(p) == 0.0 || sheet.fieldAlpha(at) == 0.0)
                expect(sheet.barAlpha(p) == 0.0 || sheet.cancelAlpha(at) == 0.0)
                expect(sheet.barHandleAlpha(p) == 0.0 || sheet.sheetHandleAlpha(at) == 0.0)
            }
        }
        for (comes in listOf(sheet::fieldAlpha, sheet::cancelAlpha, sheet::sheetHandleAlpha)) expect(comes(0.0) == 0.0 && abs(comes(1.0) - 1) < 1e-9)
        for (goes in listOf(sheet::hostAlpha, sheet::barAlpha, sheet::barHandleAlpha)) expect(goes(0.0) == 1.0 && goes(1.0) == 0.0)
    }
}
