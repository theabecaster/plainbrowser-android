package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** BrowserCoreTests/PageZoomTests.swift. */
class PageZoomTests {
    @Test fun stepsInAndOutOfActualSize() {
        assertEquals(1.15, PageZoom.zoomedIn(1.0))
        assertEquals(0.85, PageZoom.zoomedOut(1.0))
        assertEquals(null, PageZoom.zoomedIn(3.0))
        assertEquals(null, PageZoom.zoomedOut(0.5))
    }

    @Test fun offStepValuesMoveToTheNextStep() {
        assertEquals(1.15, PageZoom.zoomedIn(1.1))
        assertEquals(1.0, PageZoom.zoomedOut(1.1))
        assertEquals(1.15, PageZoom.nearestStep(1.18))
        assertEquals(1.25, PageZoom.nearestStep(1.22))
        assertEquals(3.0, PageZoom.nearestStep(9.0))
        assertEquals(0.5, PageZoom.nearestStep(-1.0))
    }

    /** What a file or an engine gives back may be off by the last places of a number. */
    @Test fun aHairBesideAStepIsThatStep() {
        assertEquals(1.25, PageZoom.zoomedIn(1.1499999))
        assertEquals(1.0, PageZoom.zoomedOut(1.1500001))
    }

    @Test fun percentIsWhole() {
        assertEquals(115, PageZoom.percent(1.15))
        assertEquals(85, PageZoom.percent(0.85))
        assertEquals(100, PageZoom.percent(1.0))
        assertEquals(113, PageZoom.percent(1.125))
    }

    @Test fun stepsAreSortedAndIncludeActualSize() {
        assertEquals(FixedChoices.pageZoomSteps.sorted(), FixedChoices.pageZoomSteps)
        expect(PageZoom.ACTUAL_SIZE in FixedChoices.pageZoomSteps)
    }
}
