package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

class ChromeCollapseTests {
    @Test fun followsTheScrollOneToOne() {
        val collapse = ChromeCollapse(distance = 50.0)
        collapse.scrolled(100.0, top = 0.0, bottom = 1000.0)
        expect(collapse.progress == 0.0)
        collapse.scrolled(125.0, top = 0.0, bottom = 1000.0)
        expect(collapse.progress == 0.5)
        collapse.scrolled(200.0, top = 0.0, bottom = 1000.0)
        expect(collapse.progress == 1.0)
        collapse.scrolled(175.0, top = 0.0, bottom = 1000.0)
        expect(collapse.progress == 0.5)
    }

    @Test fun atTheTopTheBarIsAlwaysOut() {
        val collapse = ChromeCollapse(distance = 50.0)
        collapse.settle(1.0)
        collapse.scrolled(-30.0, top = 0.0, bottom = 1000.0)
        expect(collapse.progress == 0.0)
    }

    @Test fun theBottomRubberBandDoesNotBringTheBarBack() {
        val collapse = ChromeCollapse(distance = 50.0)
        collapse.settle(1.0)
        collapse.scrolled(1040.0, top = 0.0, bottom = 1000.0)
        collapse.scrolled(1000.0, top = 0.0, bottom = 1000.0)
        collapse.scrolled(1020.0, top = 0.0, bottom = 1000.0)
        expect(collapse.progress == 1.0)
    }

    @Test fun aFreshDragDoesNotJumpFromTheLastOffset() {
        val collapse = ChromeCollapse(distance = 50.0)
        collapse.scrolled(100.0, top = 0.0, bottom = 1000.0)
        collapse.resetTracking()
        collapse.scrolled(600.0, top = 0.0, bottom = 1000.0)
        expect(collapse.progress == 0.0)
    }

    @Test fun aFlickReleasedAtTheTopCarriesTheBarOnlyWhenThePageCoastsOn() {
        // The whole flick came in one go: the page has not moved yet, and coasts down from its top.
        expect(!ChromeCollapse.staysAtTop(offset = -118.0, top = -118.0, coastEnd = 514.0))
        expect(ChromeCollapse.staysAtTop(offset = -118.0, top = -118.0, coastEnd = -118.0))
        expect(ChromeCollapse.staysAtTop(offset = -160.0, top = -118.0, coastEnd = 200.0))
        expect(!ChromeCollapse.staysAtTop(offset = -60.0, top = -118.0, coastEnd = -60.0))
    }

    @Test fun settlesAtTheNearerEndUnlessFlicked() {
        val collapse = ChromeCollapse(distance = 50.0)
        collapse.scrolled(100.0, top = 0.0, bottom = 1000.0)
        collapse.scrolled(120.0, top = 0.0, bottom = 1000.0)
        expect(collapse.isMidway)
        expect(collapse.settleTarget() == ChromeRest.Expanded)
        expect(collapse.settleTarget(velocity = 1.0) == ChromeRest.Pill)
        collapse.scrolled(140.0, top = 0.0, bottom = 1000.0)
        expect(collapse.settleTarget() == ChromeRest.Pill)
        expect(collapse.settleTarget(velocity = -1.0) == ChromeRest.Expanded)
    }
}
