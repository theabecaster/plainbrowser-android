package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

class PageInsetStateTests {
    @Test fun startsExpandedAndFollowsEachRest() {
        val inset = PageInsetState()
        expect(inset.rest == ChromeRest.Expanded)
        inset.barRested(ChromeRest.Pill)
        expect(inset.applyIfSettled(offset = 300.0, top = 0.0, bottom = 2000.0))
        expect(inset.rest == ChromeRest.Pill)
        inset.barRested(ChromeRest.Pill)
        expect(inset.pending == null)
        expect(!inset.applyIfSettled(offset = 300.0, top = 0.0, bottom = 2000.0))
    }

    @Test fun waitsWhileThePageBouncesPastAnEdge() {
        val inset = PageInsetState()
        inset.barRested(ChromeRest.Pill)
        expect(!inset.applyIfSettled(offset = -40.0, top = 0.0, bottom = 2000.0))
        expect(!inset.applyIfSettled(offset = 2030.0, top = 0.0, bottom = 2000.0))
        expect(inset.rest == ChromeRest.Expanded)
        expect(inset.applyIfSettled(offset = 0.0, top = 0.0, bottom = 2000.0))
        expect(inset.rest == ChromeRest.Pill)
    }

    @Test fun aNewMoveDropsAChangeThatWaitedForABounce() {
        val inset = PageInsetState()
        inset.barRested(ChromeRest.Pill)
        expect(!inset.applyIfSettled(offset = 2030.0, top = 0.0, bottom = 2000.0))
        inset.barMoved()
        expect(!inset.applyIfSettled(offset = 1990.0, top = 0.0, bottom = 2000.0))
        expect(inset.rest == ChromeRest.Expanded)
    }

    @Test fun followsTheHiddenRestToo() {
        val inset = PageInsetState()
        inset.barRested(ChromeRest.Hidden)
        expect(inset.applyIfSettled(offset = 300.0, top = 0.0, bottom = 2000.0))
        expect(inset.rest == ChromeRest.Hidden)
        inset.barRested(ChromeRest.Expanded)
        expect(inset.applyIfSettled(offset = 300.0, top = 0.0, bottom = 2000.0))
        expect(inset.rest == ChromeRest.Expanded)
    }

    @Test fun aShortPageRestsAtItsTop() {
        val inset = PageInsetState()
        inset.barRested(ChromeRest.Pill)
        expect(inset.applyIfSettled(offset = 0.0, top = 0.0, bottom = -300.0))
    }

    /**
     * A reveal moves the inset as the bar starts back, so a fixed footer rises with the bar; a
     * hide waits for the bar to rest.
     */
    @Test fun aRevealMovesTheInsetAtItsStartAHideAtItsEnd() {
        val inset = PageInsetState()
        inset.barHeading(ChromeRest.Hidden)
        expect(inset.pending == null, "a hide waits for the rest")
        inset.barRested(ChromeRest.Hidden)
        expect(inset.applyIfSettled(offset = 300.0, top = 0.0, bottom = 2000.0))
        inset.barHeading(ChromeRest.Expanded)
        expect(inset.pending == ChromeRest.Expanded, "a reveal applies now")
        expect(inset.applyIfSettled(offset = 300.0, top = 0.0, bottom = 2000.0))
        expect(inset.rest == ChromeRest.Expanded)
        inset.barRested(ChromeRest.Expanded)
        expect(inset.pending == null, "nothing left for the rest")
        // The pill back to expanded is a reveal too; hidden to the pill grows the inset as well.
        inset.barRested(ChromeRest.Pill)
        inset.applyIfSettled(offset = 300.0, top = 0.0, bottom = 2000.0)
        inset.barHeading(ChromeRest.Expanded)
        expect(inset.pending == ChromeRest.Expanded)
    }

    @Test fun aRevealStillWaitsForABounce() {
        val inset = PageInsetState()
        inset.barRested(ChromeRest.Hidden)
        inset.applyIfSettled(offset = 300.0, top = 0.0, bottom = 2000.0)
        inset.barHeading(ChromeRest.Expanded)
        expect(!inset.applyIfSettled(offset = 2040.0, top = 0.0, bottom = 2000.0))
        expect(inset.rest == ChromeRest.Hidden)
        expect(inset.applyIfSettled(offset = 1990.0, top = 0.0, bottom = 2000.0))
        expect(inset.rest == ChromeRest.Expanded)
    }

    @Test fun aHideThatTurnsAroundDropsAWaitingReveal() {
        val inset = PageInsetState()
        inset.barRested(ChromeRest.Hidden)
        inset.applyIfSettled(offset = 300.0, top = 0.0, bottom = 2000.0)
        inset.barHeading(ChromeRest.Expanded)
        expect(!inset.applyIfSettled(offset = -30.0, top = 0.0, bottom = 2000.0))
        inset.barHeading(ChromeRest.Hidden)
        expect(inset.pending == null)
        expect(!inset.applyIfSettled(offset = 0.0, top = 0.0, bottom = 2000.0))
        expect(inset.rest == ChromeRest.Hidden)
    }

    @Test fun aRestBackToTheShownStateCancelsTheWait() {
        val inset = PageInsetState()
        inset.barRested(ChromeRest.Pill)
        expect(!inset.applyIfSettled(offset = -40.0, top = 0.0, bottom = 2000.0))
        inset.barRested(ChromeRest.Expanded)
        expect(inset.pending == null)
        expect(!inset.applyIfSettled(offset = 0.0, top = 0.0, bottom = 2000.0))
        expect(inset.rest == ChromeRest.Expanded)
    }
}
