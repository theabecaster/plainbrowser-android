package com.plainbrowser.ui.designsystem

import com.plainbrowser.ui.designsystem.PaperTurn.Said
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A figure from its making to its end with a clock of our own, and what the caller hears of it. */
class PaperTurnTests {
    private val log = mutableListOf<String>()
    private var failsAt: String? = null
    /** What somebody who leaves does while this step runs. */
    private var during: Pair<String, () -> Unit>? = null
    private fun did(what: String) {
        if (what == failsAt) throw PaperError(what, 0)
        log += what
        during?.let { (step, leaves) -> if (step == what) leaves() }
    }

    private inner class Screen(val goOn: () -> Unit) : PaperScreen {
        override fun show() = did("show")
        override fun settle() = did("settle")
        override fun release() { log += "release" }
    }

    private fun turn() = PaperTurn(0.5, { did("open"); Screen(it) }, { did("make"); it.goOn(); did("texture"); PaperFigure { t -> did("draw $t") } }, { log += "says $it" })
    private fun ms(at: Int) = 7_000_000_000 + at * 1_000_000L
    private fun ready() = turn().apply { prepare(); log.clear() }
    private fun heard() = log.toList().also { log.clear() }

    @Test fun `it is ready once its resting picture is there`() {
        turn().prepare()
        assertEquals(listOf("open", "make", "texture", "draw 0.0", "show", "settle", "says Ready"), log)
    }

    @Test fun `the resting picture comes once more and the clock starts after it`() {
        val turn = ready()
        assertTrue(turn.frame(ms(0)))
        assertEquals(listOf("draw 0.0", "show"), heard())
        // A late first frame: 40 ms are gone, and no step of the motion.
        assertTrue(turn.frame(ms(40)))
        assertTrue(turn.frame(ms(48)))
        assertEquals(listOf("draw 0.0", "show", "draw 0.008", "show"), heard())
    }

    @Test fun `with a time to begin it rests until then`() {
        val turn = ready().apply { startsAt = ms(100) }
        for (at in listOf(0, 50, 99)) assertTrue(turn.frame(ms(at)))
        assertEquals("the resting picture once", listOf("draw 0.0", "show"), heard())
        // It is where the clock is, however late the frame.
        for (at in listOf(108, 300)) turn.frame(ms(at))
        assertEquals(listOf("draw 0.008", "show", "draw 0.2", "show"), heard())
        assertFalse(turn.frame(ms(600)))
    }

    @Test fun `it ends without another picture`() {
        val turn = ready()
        for (at in listOf(0, 8, 508 - 1)) assertTrue(turn.frame(ms(at)))
        assertEquals("draw 0.499", heard().dropLast(1).last())
        assertFalse(turn.frame(ms(508)))
        assertEquals(listOf("release", "says Played"), heard())
        assertFalse(turn.frame(ms(516)))
        turn.stop()
        turn.prepare()
        assertEquals(emptyList<String>(), heard())
    }

    @Test fun `whatever fails lets everything go and is told once`() {
        for (step in listOf("open", "make", "texture", "draw 0.0", "show", "settle")) {
            failsAt = step
            val turn = turn()
            turn.prepare()
            assertEquals(step, (if (step == "open") listOf() else listOf("release")) + "says Lost", heard().takeLast(if (step == "open") 1 else 2))
            assertFalse(turn.frame(ms(0)))
            turn.stop()
            assertEquals(step, emptyList<String>(), heard())
        }
    }

    @Test fun `a loss midway ends it`() {
        val turn = ready()
        for (at in listOf(0, 8)) turn.frame(ms(at))
        log.clear()
        failsAt = "show"
        assertFalse(turn.frame(ms(16)))
        assertEquals(listOf("draw 0.008", "release", "says Lost"), heard())
    }

    @Test fun `stopped twice it ends once, before it is ready too`() {
        for (turn in listOf(turn(), ready(), ready().apply { frame(ms(0)); log.clear() })) {
            val had = heard()
            turn.stop()
            turn.stop()
            assertEquals("says Lost", heard().last())
            assertEquals(emptyList<String>(), had)
            turn.prepare()
            assertEquals(emptyList<String>(), heard())
        }
    }

    /** The first picture is one step, up to its end on the screen. */
    @Test fun `left while it gets ready it ends before the next step`() {
        for (done in listOf(listOf("open"), listOf("open", "make"), listOf("open", "make", "texture"), listOf("open", "make", "texture", "draw 0.0", "show", "settle"))) {
            val turn = turn()
            during = done.last() to { turn.halt(); turn.halt() }
            turn.prepare()
            assertEquals(done + listOf("release", "says Lost"), heard())
            // What the layer sends after it, and a frame that was on its way.
            turn.stop()
            assertFalse(turn.frame(ms(0)))
            assertEquals(emptyList<String>(), heard())
        }
    }

    @Test fun `left before it began it opens nothing`() {
        turn().apply { halt(); prepare(); stop() }
        assertEquals(listOf("says Lost"), heard())
    }

    private val ends = mutableListOf<Boolean>()
    private var readies = 0
    private val stage = PaperStage({ readies++ }) { ends += it }

    @Test fun `a touch before it is ready plays without it, and the next one with it`() {
        assertEquals(PaperAnswer.Late, stage.play())
        stage.ready()
        assertEquals(1, readies)
        assertEquals(emptyList<Boolean>(), ends)
        assertTrue(stage.isReady)
        assertEquals(PaperAnswer.Plays, stage.play())
        assertFalse(stage.isReady)
        assertEquals("twice", PaperAnswer.Failed, stage.play())
        stage.end(true)
        stage.end(false)
        assertEquals(listOf(true), ends)
    }

    @Test fun `one that is over never plays`() {
        stage.end(false)
        stage.ready()
        assertFalse(stage.isReady)
        assertEquals(0, readies)
        assertEquals(PaperAnswer.Failed, stage.play())
        assertTrue(stage.isOver)
        assertEquals(listOf(false), ends)
    }

    @Test fun `what two have is freed once, with the last`() {
        var freed = 0
        val shared = SharedByTwo { freed++ }
        shared.letGo()
        assertEquals(0, freed)
        shared.letGo()
        assertEquals(1, freed)
    }
}
