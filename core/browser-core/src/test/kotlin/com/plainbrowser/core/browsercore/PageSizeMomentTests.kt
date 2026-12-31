package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.PageSizeMoment.Page
import com.plainbrowser.core.browsercore.PageSizeMoment.Step
import org.junit.jupiter.api.Test

class PageSizeMomentTests {
    private val middle = Page(offset = 300.0, top = 0.0, bottom = 2000.0)
    private val end = middle.copy(offset = 2000.0)

    /** The bar is gone, and the page is made for that. */
    private fun gone() = PageSizeMoment().also { expect(it.barRested(ChromeRest.Hidden, middle) == Step.Size) }

    @Test fun thePageWaitsForTheBarToBeAboutToArriveAndChangesOnce() {
        val page = gone()
        page.barHeading(ChromeRest.Expanded)
        expect(page.pageMoved(middle) == Step.None, "a page that scrolls under the snap does not bring the change on")
        expect(page.rest == ChromeRest.Hidden)
        expect(page.barArrives(middle) == Step.Size)
        expect(page.rest == ChromeRest.Expanded)
        expect(page.barArrives(middle) == Step.None, "told again in the next frame")
        expect(page.barRested(ChromeRest.Expanded, middle) == Step.None)
    }

    @Test fun aBarThatRestsWithoutHavingBeenAboutToArriveChangesThePageThen() {
        val page = gone()
        page.barHeading(ChromeRest.Expanded)
        expect(page.barRested(ChromeRest.Expanded, middle) == Step.Size, "a long frame")
    }

    @Test fun aBarThatGoesAwayChangesNothingBeforeItsRest() {
        val page = PageSizeMoment()
        page.barHeading(ChromeRest.Pill)
        expect(page.barArrives(middle) == Step.None)
        expect(page.barRested(ChromeRest.Pill, middle) == Step.Size)
        expect(page.rest == ChromeRest.Pill)
    }

    @Test fun aFingerThatCatchesTheBarBetweenTheChangeAndItsArrivalLeavesTheSize() {
        val page = gone()
        page.barHeading(ChromeRest.Expanded)
        page.barArrives(middle)
        page.barCaught()
        expect(page.pageMoved(middle) == Step.None)
        expect(page.rest == ChromeRest.Expanded)
        page.barHeading(ChromeRest.Expanded)
        expect(page.barArrives(middle) == Step.None, "let go toward the same rest")
        expect(page.barRested(ChromeRest.Expanded, middle) == Step.None)
    }

    @Test fun caughtBeforeTheChangeThereIsNone() {
        val page = gone()
        page.barHeading(ChromeRest.Expanded)
        page.barCaught()
        expect(page.barArrives(middle) == Step.None)
        expect(page.rest == ChromeRest.Hidden)
    }

    @Test fun aSnapThatTurnsRoundAfterTheChangeGoesBackInOneStepAtTheRest() {
        val page = gone()
        page.barHeading(ChromeRest.Expanded)
        page.barArrives(middle)
        page.barHeading(ChromeRest.Hidden)
        expect(page.barArrives(middle) == Step.None)
        expect(page.rest == ChromeRest.Expanded)
        expect(page.barRested(ChromeRest.Hidden, middle) == Step.Size)
        expect(page.rest == ChromeRest.Hidden)
    }

    @Test fun aSnapThatTurnsRoundBeforeTheChangeNeverMakesIt() {
        val page = gone()
        page.barHeading(ChromeRest.Expanded)
        page.barHeading(ChromeRest.Hidden)
        expect(page.barArrives(middle) == Step.None)
        expect(page.barRested(ChromeRest.Hidden, middle) == Step.None)
    }

    @Test fun aPagePulledPastAnEdgeWaitsUntilItIsBack() {
        for (pulled in listOf(-40.0, 2040.0)) {
            val page = gone()
            page.barHeading(ChromeRest.Expanded)
            expect(page.barArrives(middle.copy(offset = pulled)) == Step.None)
            expect(page.barRested(ChromeRest.Expanded, middle.copy(offset = pulled)) == Step.None)
            expect(page.pageMoved(middle.copy(offset = pulled / 2 + if (pulled > 0) 1010 else 0)) == Step.None)
            expect(page.rest == ChromeRest.Hidden)
            expect(page.pageMoved(middle.copy(offset = if (pulled > 0) 2000.0 else 0.0)) != Step.None)
            expect(page.rest == ChromeRest.Expanded)
        }
    }

    @Test fun aChangeThatWaitsForThePageIsDroppedWhenAFingerTakesTheBar() {
        val page = gone()
        page.barHeading(ChromeRest.Expanded)
        page.barArrives(middle.copy(offset = 2040.0))
        page.barCaught()
        expect(page.pageMoved(end) == Step.None)
        expect(page.rest == ChromeRest.Hidden)
    }

    @Test fun aPageAtItsEndRisesWithTheBar() {
        val page = gone()
        page.barHeading(ChromeRest.Expanded)
        expect(page.barArrives(end.copy(offset = 1999.0)) == Step.SizeAndRise)
        val short = gone()
        short.barHeading(ChromeRest.Expanded)
        expect(short.barArrives(end.copy(offset = 1998.0)) == Step.Size, "not at its end")
        val pill = gone()
        pill.barHeading(ChromeRest.Pill)
        expect(pill.barArrives(end) == Step.Size, "only the whole bar lifts the page")
    }

    @Test fun underAFingerTheRiseWaitsForItToLeave() {
        fun held() = gone().also {
            it.barHeading(ChromeRest.Expanded)
            expect(it.barArrives(end.copy(isTracking = true)) == Step.Size)
        }
        val stays = held()
        expect(stays.fingerLeft(1999.5))
        expect(!stays.fingerLeft(1999.5), "once")
        expect(!held().fingerLeft(1700.0), "the finger took the page away from its end")
        val again = held()
        again.fingerCame()
        expect(!again.fingerLeft(2000.0), "a new finger has its own way")
    }

    @Test fun withoutAnimationsTheBarIsThereAtOnceAndThePageChangesOnce() {
        expect(PageSizeMoment.arrives(left = 0.0, frame = 1 / 120.0))
        val page = gone()
        page.barHeading(ChromeRest.Expanded)
        expect(page.barArrives(end) == Step.SizeAndRise)
        expect(page.barRested(ChromeRest.Expanded, end) == Step.None)
    }

    @Test fun aboutToArriveIsTwoFramesOfTheDisplay() {
        expect(PageSizeMoment.arrives(0.0166, 1 / 120.0) && !PageSizeMoment.arrives(0.0168, 1 / 120.0))
        expect(PageSizeMoment.arrives(0.033, 1 / 60.0) && !PageSizeMoment.arrives(0.034, 1 / 60.0))
    }
}
