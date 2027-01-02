package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.HapticCue
import com.plainbrowser.core.browsercore.SplashStarts
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A splash from its window's making to each of its ends, on a clock of our own. Times in the log are milliseconds since the first frame. */
class SplashRunTests {
    private val began = 5.seconds
    private var now = began
    private val waiting = mutableListOf<Pair<Duration, () -> Unit>>()
    private val later = Later { time, run -> (now + time to run).let { item -> waiting += item; { waiting.removeAll { it === item } } } }
    private val log = mutableListOf<String>()
    private var answer = PaperAnswer.Plays
    private fun ms(time: Duration = now) = (time - began).inWholeMilliseconds

    private val scene = object : SplashScene {
        override fun leaveOutApp() { log += "the app is left out" }
        override fun drawApp() { log += "${ms()} the app is drawn" }
        override fun layerShows() { log += "${ms()} layer shows" }
        override fun layerPlays(at: Duration) = answer.also { log += "${ms()} layer $it ${ms(at)}" }
        override fun viewsPlay(at: Duration) { log += "${ms()} views ${ms(at)}" }
        override fun fade(length: Duration, curve: Curve) { log += "${ms()} fade $length${if (curve == Curve.EaseInOut) " in and out" else ""}" }
        override fun feel(cue: HapticCue, at: Duration) { log += "${ms()} feel ${cue.name} ${ms(at)}" }
        override fun feelNoMore() { log += "${ms()} still" }
        override fun growApp() { log += "${ms()} grow" }
        override fun settleApp() { log += "${ms()} settle" }
        override fun restApp() { log += "${ms()} rest" }
        override fun open() { log += "${ms()} open" }
        override fun gone(how: SplashEnding) { log += "${ms()} gone $how" }
    }

    private fun undecided() = SplashRun({ now }, later, scene)
    private fun run(starts: SplashStarts = SplashStarts.of(0.3, rises = true, folds = true), isStill: Boolean = false, length: Double = PaperPieces(rises = true, folds = true).length) = undecided().apply {
        assertTrue(decide(shows = true))
        // The first frame has not got to draw it, and the next one has.
        assertEquals(listOf("the app is left out"), heard())
        play(starts, length.seconds, isStill, began)
        assertEquals("${ms()} the app is drawn", log.removeAt(0))
    }

    private fun until(ms: Int) {
        val end = began + ms.milliseconds
        while (true) {
            val next = waiting.filter { it.first <= end }.minByOrNull { it.first } ?: break
            waiting.remove(next)
            now = maxOf(now, next.first)
            next.second()
        }
        now = end
    }

    private fun heard() = log.toList().also { log.clear() }

    @Test fun `it presses, folds and dives on one clock`() {
        val run = run()
        assertEquals(listOf("0 feel SplashPress 200", "0 feel SplashBurst 200", "0 feel SplashFold 1000", "0 feel SplashDive 1460"), heard())
        until(2000)
        assertEquals(listOf("160 layer Plays 200", "160 layer shows", "1460 grow", "1560 settle", "1910 open"), heard())
        assertTrue(run.isOn)
        until(2120)
        run.layerEnded(hasPlayed = true)
        assertEquals(listOf("2120 gone metal"), heard())
        assertFalse(run.isOn || run.skip())
        assertTrue(waiting.isEmpty())
    }

    @Test fun `without the layer the views play it all`() {
        for (why in listOf(PaperAnswer.Late, PaperAnswer.Failed, PaperAnswer.None)) {
            now = began
            answer = why
            val run = run()
            until(2000)
            assertEquals(listOf("160 layer $why 200", "160 views 200", "1460 grow", "1560 settle", "1910 open"), heard().drop(4))
            assertEquals(why, run.answer)
            // It is taken out, and says so.
            run.layerEnded(hasPlayed = false)
            assertEquals(emptyList<String>(), heard())
            run.viewsEnded()
            assertEquals(listOf("2000 gone iris"), heard())
        }
    }

    @Test fun `a layer that fails before it is asked is not missed`() {
        val run = run()
        run.layerEnded(hasPlayed = false)
        assertTrue(run.isOn)
    }

    @Test fun `a layer that is lost midway leaves the app, and nothing more is felt`() {
        val run = run()
        until(1500)
        log.clear()
        run.layerEnded(hasPlayed = false)
        assertEquals(listOf("1500 still", "1500 rest", "1500 open", "1500 gone skipped"), heard())
        until(5000)
        assertEquals("the app does not grow again", emptyList<String>(), heard())
    }

    /** The movement is over 2120 ms after the first frame. */
    @Test fun `who never reports back does not keep the cover`() {
        for ((why, ending) in listOf(PaperAnswer.Plays to "metal", PaperAnswer.Late to "iris")) {
            now = began
            answer = why
            val _ = run()
            until(2619)
            log.clear()
            until(2620)
            assertEquals(listOf("2620 gone $ending"), heard())
            assertTrue(waiting.isEmpty())
        }
    }

    /** Whoever asks for the keyboard does so after the touch. */
    @Test fun `a touch ends it with a short fade, at any time`() {
        for (who in listOf(PaperAnswer.Plays, PaperAnswer.Late)) for (at in listOf(0, 180, 400, 1100, 1700, 2000)) {
            now = began
            answer = who
            val run = run()
            until(at)
            log.clear()
            assertTrue(run.skip())
            assertFalse("the next touch is the app's", run.skip())
            assertFalse(run.isOn)
            assertEquals(listOf("$at still", "$at rest", "$at fade 120ms"), heard())
            until(at + 119)
            assertEquals(if (at < 1910) listOf("$at open") else emptyList(), heard())
            // It may come to its own end meanwhile.
            run.layerEnded(hasPlayed = true)
            run.viewsEnded()
            assertEquals(emptyList<String>(), heard())
            until(at + 120)
            assertEquals(listOf("still", "rest", "gone skipped").map { "${at + 120} $it" }, heard())
            assertTrue(waiting.isEmpty())
        }
    }

    @Test fun `a link that comes before the first frame has none`() {
        val run = undecided()
        assertTrue(run.isUndecided)
        assertFalse("a touch goes to the app", run.isOn)
        assertTrue(run.skip())
        assertEquals(listOf("0 still", "0 rest", "0 open", "0 gone skipped"), heard())
        assertFalse(run.decide(shows = true))
        run.play(SplashStarts.of(0.3, rises = true, folds = true), 2.seconds, isStill = false, began)
        until(5000)
        assertEquals(emptyList<String>(), heard())
    }

    /** Between the drawing of the first frame and its time. */
    @Test fun `a touch on the first frame never lets it begin`() {
        val run = undecided()
        assertTrue(run.decide(shows = true))
        assertTrue(run.isOn && run.skip())
        run.play(SplashStarts.of(0.3, rises = true, folds = true), 2.seconds, isStill = false, began)
        until(5000)
        assertEquals(listOf("the app is left out", "0 still", "0 rest", "0 the app is drawn", "0 fade 120ms", "0 open", "120 still", "120 rest", "120 gone skipped"), heard())
    }

    @Test fun `a window that goes before its first frame is seen has its app back`() {
        val run = undecided()
        assertTrue(run.decide(shows = true))
        run.leave()
        assertEquals(listOf("the app is left out", "0 the app is drawn", "0 still", "0 rest", "0 open", "0 gone left"), heard())
    }

    @Test fun `a first frame that never comes does not leave it standing`() {
        val run = undecided()
        assertTrue(run.decide(shows = true))
        until(2400)
        assertTrue(run.isOn)
        until(2500)
        assertEquals(listOf("the app is left out", "the app is drawn", "still", "rest", "open", "gone missed"), heard().map { it.substringAfter("2420 ") })
        run.play(SplashStarts.of(0.3, rises = true, folds = true), 2.seconds, isStill = false, now)
        until(6000)
        assertEquals(emptyList<String>(), heard())
    }

    @Test fun `without its pictures there is none`() {
        val run = undecided()
        assertFalse(run.decide(shows = false))
        assertEquals(listOf("0 still", "0 rest", "0 open", "0 gone missed"), heard())
        assertFalse(run.isOn || run.isUndecided)
    }

    @Test fun `a window out of sight has none`() {
        val run = run()
        until(900)
        log.clear()
        run.leave()
        run.leave()
        assertEquals(listOf("900 still", "900 rest", "900 open", "900 gone left"), heard())
        until(3000)
        assertEquals(emptyList<String>(), heard())
    }

    @Test fun `without animations it stands and fades, and nothing is felt`() {
        val _ = run(SplashStarts.of(0.1, rises = false, folds = false), isStill = true)
        until(3000)
        assertEquals(listOf("450 open", "450 fade 200ms in and out", "650 still", "650 rest", "650 gone crossfade"), heard())
    }

    @Test fun `a phone that saves its battery does not press`() {
        val _ = run(SplashStarts.of(0.3, rises = false, folds = true))
        until(300)
        assertEquals(listOf("0 feel SplashFold 200", "0 feel SplashDive 660", "160 layer Plays 200", "160 layer shows"), heard())
    }
}
