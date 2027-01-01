package com.plainbrowser.engine.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PageProgressTests {
    private val said = mutableListOf<Double>()
    private val progress = PageProgress { said += it }

    @Test fun itGoesFromNothingToAll() {
        progress.asked()
        listOf(10, 40, 100).forEach(progress::told)
        assertEquals(listOf(0.0, 0.1, 0.4), said, "all of it is there when the load has ended, and the engine's 100 comes before that")
        progress.ended()
        assertEquals(listOf(0.0, 0.1, 0.4, 1.0), said)
    }

    @Test fun itNeverGoesBackWithinALoad() {
        progress.started()
        listOf(50, 30, 50, 60).forEach(progress::told)
        assertEquals(listOf(0.0, 0.5, 0.6), said)
    }

    /** A load of the page's own that was not shown on its way. */
    @Test fun aPageThatCameIsALoadFromThenOn() {
        progress.came()
        progress.told(60)
        progress.came()
        progress.ended()
        assertEquals(listOf(0.0, 0.6, 1.0), said)
    }

    @Test fun theNextLoadBeginsWithNothing() {
        progress.started()
        progress.told(70)
        progress.started()
        progress.told(20)
        assertEquals(listOf(0.0, 0.7, 0.0, 0.2), said)
    }

    /** The engine may count before it says that the load begins. */
    @Test fun aLoadThatWasAskedForBeginsOnce() {
        progress.asked()
        progress.told(10)
        progress.started()
        assertEquals(listOf(0.0, 0.1), said)
        progress.started()
        assertEquals(listOf(0.0, 0.1, 0.0), said, "that is another one")
    }

    @Test fun aPlaceInThePageThatIsComingTakesNothingBack() {
        progress.asked()
        progress.started()
        progress.told(60)
        progress.asked()
        assertEquals(listOf(0.0, 0.6), said)
        progress.started()
        assertEquals(listOf(0.0, 0.6, 0.0), said, "it was another page after all")
    }

    @Test fun aLoadThatNeverBeganIsNotTheNextOne() {
        progress.asked()
        progress.ended()
        progress.started()
        progress.told(30)
        progress.started()
        assertEquals(listOf(0.0, 1.0, 0.0, 0.3, 0.0), said)
    }

    @Test fun nothingCountsOutsideALoad() {
        progress.told(80)
        progress.ended()
        assertEquals(emptyList<Double>(), said)
        progress.asked()
        progress.ended()
        progress.told(80)
        progress.ended()
        assertEquals(listOf(0.0, 1.0), said)
    }
}
