package com.plainbrowser.ui.tabgallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The iPhone's own cases, with its screens and values (`TabGalleryLayoutTests.swift`). */
class CascadeCurveTests {
    @Test fun matchesTheMeasurements() {
        assertEquals(0.78, CascadeCurve.offset(1.0), 0.001)
        assertEquals(-0.21, CascadeCurve.offset(-1.0), 0.005)
        assertEquals(-0.06, CascadeCurve.offset(-2.0) - CascadeCurve.offset(-1.0), 0.005)
        assertEquals(0.95, CascadeCurve.scale(-1.0), 0.001)
        assertEquals(1.0, CascadeCurve.scale(0.5), 0.0)
    }

    @Test fun isSmoothThroughTheFocus() {
        val h = 0.0001
        assertEquals((CascadeCurve.offset(0.0) - CascadeCurve.offset(-h)) / h, (CascadeCurve.offset(h) - CascadeCurve.offset(0.0)) / h, 0.001)
    }

    @Test fun cardsKeepTheirOrderAndTheLeftStackBunchesUp() {
        var previous = CascadeCurve.offset(-6.0)
        var previousGap = 0.0
        for (step in -59..30) {
            val x = CascadeCurve.offset(step / 10.0)
            assertTrue("$step", x > previous)
            assertTrue("$step", x - previous >= previousGap - 0.0001)
            previousGap = x - previous
            previous = x
        }
        assertTrue(CascadeCurve.offset(-20.0) > -CascadeCurve.leftLimit - 0.0001)
    }

    @Test fun titlesShowOnlyWithRoom() {
        assertEquals(0.0, CardTitle.alpha(0.21), 0.0)
        assertEquals(1.0, CardTitle.alpha(0.78), 0.0)
    }
}
