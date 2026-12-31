package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.ProgressCreep
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The progress bar's rules (DesignSystemTests/ProgressBarTests.swift, ShellUITests/ProgressBarIdleTests.swift) and the fade at its end. */
class LoadLineTests {
    private val stage = TestStage()
    private val later = TestLater(stage)

    private inner class Bar(hasTrack: Boolean = false, creep: ProgressCreep? = null) : LoadLineFace {
        var share = 0f; private set
        var ink = 0f; private set
        val shares = mutableListOf<Float>()
        val rules = LoadLine(this, stage, later, hasTrack, creep)
        override fun setShare(share: Float) { this.share = share; shares += share }
        override fun setInk(ink: Float) { this.ink = ink }
    }

    private val page = FixedChoices.progressCreep
    private fun rest() = later.pass(500.milliseconds)

    @Test fun aTrackShowsEmptyFromTheStart() {
        val bar = Bar(hasTrack = true)
        assertEquals("nothing before a transfer begins", 0f, bar.ink, 0f)
        bar.rules.begin()
        assertEquals(1f, bar.ink, 0f)
        assertEquals(0f, bar.share, 0f)
    }

    @Test fun withoutATrackItWaitsForTheFirstProgress() {
        val bar = Bar()
        bar.rules.begin()
        assertEquals(0f, bar.ink, 0f)
        bar.rules.setProgress(0.1)
        assertEquals(1f, bar.ink, 0f)
        assertEquals("the first report shows the bar at once", 0.1f, bar.share, 0f)
        assertFalse(stage.asksForFrames)
    }

    @Test fun itNeverGoesBack() {
        val bar = Bar(hasTrack = true)
        bar.rules.begin()
        bar.rules.setProgress(0.6)
        bar.rules.setProgress(0.2)
        assertEquals(0.6, bar.rules.progress, 0.0)
        rest()
        assertEquals(0.6f, bar.share, 0f)
        bar.rules.setProgress(Double.NaN)
        assertEquals(0.6, bar.rules.progress, 0.0)
        bar.rules.setProgress(7.0)
        assertEquals(1.0, bar.rules.progress, 0.0)
    }

    @Test fun aMoveIsASpringThatRestsAndAsksForNothingMore() {
        val bar = Bar()
        bar.rules.setProgress(0.1)
        bar.rules.setProgress(0.5)
        assertEquals("not at once", 0.1f, bar.share, 0f)
        later.pass(50.milliseconds)
        assertTrue(bar.share in 0.12f..0.49f)
        rest()
        assertEquals(0.5f, bar.share, 0f)
        assertFalse(stage.asksForFrames)
        assertEquals(0, stage.running)
    }

    @Test fun aRowThatComesBackStandsWhereItWas() {
        val bar = Bar(hasTrack = true)
        bar.rules.begin()
        bar.rules.setProgress(0.3)
        bar.rules.setProgress(0.7, animated = false)
        assertEquals("put there, not run there", 0.7f, bar.share, 0f)
        assertEquals(0, stage.running)
    }

    @Test fun aNewLoadEndsTheMoveAtOnce() {
        val bar = Bar()
        bar.rules.setProgress(0.1)
        bar.rules.setProgress(0.5)
        later.pass(30.milliseconds)
        bar.rules.begin()
        assertEquals(0.0, bar.rules.progress, 0.0)
        assertEquals(0f, bar.ink, 0f)
        assertEquals(0f, bar.share, 0f)
        assertEquals(0, stage.running)
        rest()
        assertEquals(0f, bar.ink, 0f)
    }

    /** Ten seconds at most: a fade that never begins is a failure, not a test without an end. */
    private fun beginsToFade(bar: Bar) {
        repeat(600) { if (bar.ink == 1f) stage.frame(hz(60)) }
        assertTrue("it begins to fade", bar.ink < 1f)
    }

    @Test fun finishingFillsTheBarThenFadesIt() {
        val bar = Bar(creep = page)
        bar.rules.setProgress(0.1)
        bar.rules.finish()
        assertEquals(1.0, bar.rules.progress, 0.0)
        beginsToFade(bar)
        assertEquals("full before it fades", 1f, bar.share, 0f)
        assertTrue("the spring goes past its end, the bar never", bar.shares.all { it in 0f..1f })
        later.pass(100.milliseconds)
        assertTrue(bar.ink in 0.2f..0.9f)
        assertEquals("it stays full", 1f, bar.share, 0f)
        rest()
        assertEquals(0f, bar.ink, 0f)
        assertEquals("ready for the next", 0.0, bar.rules.progress, 0.0)
        assertEquals(0, later.waiting)
        assertFalse(stage.asksForFrames)
    }

    @Test fun aBarThatNeverShowedHasNothingToFinish() {
        val bar = Bar()
        bar.rules.begin()
        bar.rules.finish()
        assertEquals(0.0, bar.rules.progress, 0.0)
        assertEquals(0f, bar.ink, 0f)
        assertFalse(stage.asksForFrames)
    }

    /** The fade of the last load cannot hide this one. */
    @Test fun aLoadThatBeginsInTheFadeIsWhole() {
        val bar = Bar()
        bar.rules.setProgress(0.5)
        bar.rules.finish()
        beginsToFade(bar)
        bar.rules.begin()
        bar.rules.setProgress(0.2)
        rest()
        assertEquals(1f, bar.ink, 0f)
        assertEquals(0.2f, bar.share, 0f)
    }

    @Test fun onlyABarWithACreepMovesByItself() {
        val still = Bar(hasTrack = true)
        val creeping = Bar(creep = page)
        for (bar in listOf(still, creeping)) {
            bar.rules.begin()
            bar.rules.setProgress(0.1)
        }
        assertEquals("the other has no clock at all", 1, later.waiting)
        later.pass(400.milliseconds)
        assertEquals("it was heard of just now", 0.1, creeping.rules.progress, 0.0)
        later.pass(100.milliseconds)
        assertEquals(0.1 + 0.25 * page.step, creeping.rules.progress, 1e-9)
        assertEquals(0.1, still.rules.progress, 0.0)
    }

    /** It eases toward its ceiling, never reaches it, and then its clock stops. */
    @Test fun theCreepEndsShortOfItsCeiling() {
        val bar = Bar(creep = page)
        bar.rules.setProgress(0.1)
        later.pass(60.seconds)
        assertTrue(bar.rules.progress in page.ceiling - 0.01..page.ceiling)
        assertEquals("nothing runs for a page that never answers", 0, later.waiting)
        assertFalse(stage.asksForFrames)
        assertTrue("never back", bar.shares.zipWithNext().all { (a, b) -> b >= a - 0.01f })
    }

    @Test fun aReportHoldsTheCreepAndOnePastTheCeilingNeedsNone() {
        val bar = Bar(creep = page)
        bar.rules.setProgress(0.1)
        repeat(8) {
            later.pass(250.milliseconds)
            bar.rules.setProgress(0.11 + it * 0.01)
        }
        assertEquals(0.18, bar.rules.progress, 1e-9)
        bar.rules.setProgress(0.6)
        later.pass(2.seconds)
        assertEquals(0.6, bar.rules.progress, 0.0)
        assertEquals(0, later.waiting)
        val quick = Bar(creep = page)
        quick.rules.setProgress(0.5)
        assertEquals("it began past it", 0, later.waiting)
    }

    @Test fun aNewLoadStopsTheCreep() {
        val bar = Bar(creep = page)
        bar.rules.setProgress(0.1)
        bar.rules.begin()
        assertEquals(0, later.waiting)
        bar.rules.setProgress(0.1)
        bar.rules.setProgress(0.2)
        assertEquals("one clock, however often it is told", 1, later.waiting)
        bar.rules.finish()
        assertEquals(0, later.waiting)
    }

    /** The bar tells how far something is: with less movement it goes there at once. */
    @Test fun withLessMovementItStepsAndStillFades() {
        stage.reducesMotion = true
        val bar = Bar()
        bar.rules.setProgress(0.1)
        bar.rules.setProgress(0.5)
        assertEquals(0.5f, bar.share, 0f)
        bar.rules.finish()
        assertEquals(1f, bar.share, 0f)
        later.pass(100.milliseconds)
        assertTrue(bar.ink in 0.2f..0.8f)
        rest()
        assertEquals(0f, bar.ink, 0f)
    }

    @Test fun outOfSightItEnds() {
        val bar = Bar()
        bar.rules.setProgress(0.1)
        bar.rules.finish()
        stage.isShown = false
        stage.frame(hz(60))
        assertEquals(0f, bar.ink, 0f)
        assertFalse(stage.asksForFrames)
    }

    /** The view left its window in the middle of a load: no clock holds it. Back in one, an unfinished load goes on. */
    @Test fun outOfItsWindowItDoesNotCreep() {
        val bar = Bar(creep = page)
        bar.rules.isAttached = false
        bar.rules.setProgress(0.1)
        assertEquals(0, later.waiting)
        bar.rules.isAttached = true
        assertEquals(1, later.waiting)
        bar.rules.isAttached = false
        assertEquals("nothing holds it", 0, later.waiting)
        later.pass(5.seconds)
        assertEquals(0.1, bar.rules.progress, 0.0)
        bar.rules.isAttached = true
        later.pass(5.seconds)
        assertTrue(bar.rules.progress > 0.1)
        bar.rules.isAttached = false
        bar.rules.finish()
        bar.rules.isAttached = true
        assertEquals("a load that has ended does not", 0, later.waiting)
        bar.rules.reset()
        bar.rules.isAttached = false
        bar.rules.isAttached = true
        assertEquals("nor one that has not begun", 0, later.waiting)
    }
}
