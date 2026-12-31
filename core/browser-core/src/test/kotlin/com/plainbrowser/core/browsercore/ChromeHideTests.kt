package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

class ChromeHideTests {
    /** A collapse that has reached the pill, on a 5000 pt page. */
    private fun atThePill(): ChromeCollapse {
        val collapse = ChromeCollapse(distance = 50.0, hideDistance = 100.0)
        collapse.scrolled(100.0, top = 0.0, bottom = 5000.0, canHide = true)
        collapse.scrolled(150.0, top = 0.0, bottom = 5000.0, canHide = true)
        expect(collapse.progress == 1.0)
        return collapse
    }

    @Test fun keepScrollingPastThePillHides() {
        val collapse = atThePill()
        expect(collapse.scrolled(200.0, top = 0.0, bottom = 5000.0, canHide = true) == ChromeCollapse.Step.None)
        expect(collapse.scrolled(250.0, top = 0.0, bottom = 5000.0, canHide = true) == ChromeCollapse.Step.Hide)
    }

    @Test fun hidingAddsUpOverSeveralDrags() {
        val collapse = atThePill()
        collapse.settle(1.0)
        collapse.scrolled(150.0, top = 0.0, bottom = 5000.0, canHide = true)
        expect(collapse.scrolled(220.0, top = 0.0, bottom = 5000.0, canHide = true) == ChromeCollapse.Step.None)
        collapse.resetTracking()
        collapse.scrolled(220.0, top = 0.0, bottom = 5000.0, canHide = true)
        expect(collapse.scrolled(260.0, top = 0.0, bottom = 5000.0, canHide = true) == ChromeCollapse.Step.Hide)
    }

    @Test fun neverHidesWhenTheStateOrPageSaysNo() {
        val collapse = atThePill()
        expect(collapse.scrolled(600.0, top = 0.0, bottom = 5000.0, canHide = false) == ChromeCollapse.Step.None)
        expect(collapse.progress == 1.0)
    }

    @Test fun aCoastAtThePillHidesToo() {
        val collapse = atThePill()
        collapse.head(ChromeRest.Pill)
        collapse.scrolled(200.0, top = 0.0, bottom = 5000.0, tracking = false, snapping = true, canHide = true)
        expect(collapse.scrolled(260.0, top = 0.0, bottom = 5000.0, tracking = false, canHide = true) == ChromeCollapse.Step.Hide)
    }

    @Test fun aDeliberateMoveUpBringsAHiddenBarBackAndJitterDoesNot() {
        val collapse = atThePill()
        collapse.settle(2.0)
        expect(collapse.rest == ChromeRest.Hidden)
        collapse.scrolled(1000.0, top = 0.0, bottom = 5000.0)
        expect(collapse.scrolled(990.0, top = 0.0, bottom = 5000.0) == ChromeCollapse.Step.None)
        expect(collapse.scrolled(995.0, top = 0.0, bottom = 5000.0) == ChromeCollapse.Step.None)
        // The move down at 995 started the count again: 15, then 20 pt up is not enough.
        expect(collapse.scrolled(980.0, top = 0.0, bottom = 5000.0) == ChromeCollapse.Step.None)
        expect(collapse.scrolled(975.0, top = 0.0, bottom = 5000.0) == ChromeCollapse.Step.None)
        expect(collapse.scrolled(970.0, top = 0.0, bottom = 5000.0) == ChromeCollapse.Step.Reveal)
        expect(collapse.progress == 2.0)
    }

    @Test fun aFastMoveUpBringsItBackSooner() {
        val collapse = atThePill()
        collapse.settle(2.0)
        collapse.scrolled(1000.0, top = 0.0, bottom = 5000.0)
        expect(collapse.scrolled(995.0, top = 0.0, bottom = 5000.0, velocity = -1.0) == ChromeCollapse.Step.None)
        expect(collapse.scrolled(990.0, top = 0.0, bottom = 5000.0, velocity = -1.0) == ChromeCollapse.Step.Reveal)
    }

    @Test fun aHiddenBarStaysHiddenWhileCoasting() {
        val collapse = atThePill()
        collapse.settle(2.0)
        collapse.scrolled(1000.0, top = 0.0, bottom = 5000.0, tracking = false)
        expect(collapse.scrolled(900.0, top = 0.0, bottom = 5000.0, tracking = false) == ChromeCollapse.Step.None)
    }

    @Test fun theTopAndThePageEndBringItBack() {
        val collapse = atThePill()
        collapse.settle(2.0)
        collapse.scrolled(30.0, top = 0.0, bottom = 5000.0, tracking = false)
        expect(collapse.scrolled(0.0, top = 0.0, bottom = 5000.0, tracking = false) == ChromeCollapse.Step.Reveal)

        val atEnd = atThePill()
        atEnd.settle(2.0)
        atEnd.scrolled(4800.0, top = 0.0, bottom = 5000.0, pageEnd = 4966.0, tracking = false)
        expect(atEnd.scrolled(4970.0, top = 0.0, bottom = 5000.0, pageEnd = 4966.0, tracking = false) == ChromeCollapse.Step.Reveal)
    }

    @Test fun nearThePageEndTheBarNeitherCollapsesNorHides() {
        val collapse = ChromeCollapse(distance = 50.0, hideDistance = 100.0)
        collapse.scrolled(4900.0, top = 0.0, bottom = 5000.0, pageEnd = 4930.0, canHide = true)
        expect(collapse.scrolled(4920.0, top = 0.0, bottom = 5000.0, pageEnd = 4930.0, canHide = true) == ChromeCollapse.Step.None)
        expect(collapse.progress == 0.0)
        // The expanded bar arriving at the end stays as it is.
        expect(collapse.scrolled(4940.0, top = 0.0, bottom = 5000.0, pageEnd = 4930.0, canHide = true) == ChromeCollapse.Step.None)
    }

    @Test fun aRevealEndsTheHideTravel() {
        val collapse = atThePill()
        collapse.scrolled(230.0, top = 0.0, bottom = 5000.0, canHide = true)
        collapse.head(ChromeRest.Expanded)
        expect(collapse.downTravel == 0.0)
    }

    @Test fun aFlickPastTheHideTravelGoesStraightToHidden() {
        val collapse = ChromeCollapse(distance = 50.0, hideDistance = 100.0)
        collapse.scrolled(100.0, top = 0.0, bottom = 5000.0)
        collapse.scrolled(130.0, top = 0.0, bottom = 5000.0)
        expect(collapse.settleTarget(velocity = 2.0, coast = 400.0, canHide = true) == ChromeRest.Hidden)
        expect(collapse.settleTarget(velocity = 2.0, coast = 400.0, canHide = false) == ChromeRest.Pill)
        expect(collapse.settleTarget(velocity = 2.0, coast = 400.0, canHide = true, coastReachesEnd = true) == ChromeRest.Pill)
        // A flick against the end, where the bar is out, keeps it out.
        expect(collapse.settleTarget(velocity = 2.0, coast = 0.0, canHide = true, coastReachesEnd = true, atEnd = true) == ChromeRest.Expanded)
        expect(collapse.settleTarget(velocity = 0.5, coast = 60.0, canHide = true) == ChromeRest.Pill)
    }

    @Test fun aReleaseWhileHiddenStaysHiddenUnlessFlickedUp() {
        val collapse = atThePill()
        collapse.settle(2.0)
        expect(collapse.settleTarget(velocity = 0.0) == ChromeRest.Hidden)
        expect(collapse.settleTarget(velocity = 1.0) == ChromeRest.Hidden)
        expect(collapse.settleTarget(velocity = -1.0) == ChromeRest.Expanded)
    }

    @Test fun restsFromProgress() {
        expect(ChromeRest.at(progress = 0.0) == ChromeRest.Expanded)
        expect(ChromeRest.at(progress = 0.7) == ChromeRest.Expanded)
        expect(ChromeRest.at(progress = 1.0) == ChromeRest.Pill)
        expect(ChromeRest.at(progress = 2.0) == ChromeRest.Hidden)
    }
}
