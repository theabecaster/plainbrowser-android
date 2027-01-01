package com.plainbrowser.ui.tabgallery

import kotlin.math.abs
import kotlin.math.ln
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CardScrollTests {
    private val stage = TestStage()

    private fun path(end: ScrollEnd) = (0..300).map { end.offset(it / 120.0) }

    /** UIScrollView at a rate of 0.99 in a millisecond, let go at 1 dp in a millisecond: it ends 99.5 dp on and has gone 1 - 0.99^t of that after t. */
    @Test fun whereItWouldHaveEndedItIsTheIPhonesOwnSlowingDown() {
        val way = 1_000 / (-1_000 * ln(0.99))
        val end = ScrollEnd(0.0, way, speed = 1_000.0, room = 0.0)
        for (milliseconds in listOf(0, 16, 50, 100, 300)) {
            assertEquals("$milliseconds ms", way * (1 - Math.pow(0.99, milliseconds.toDouble())), end.offset(milliseconds / 1_000.0), 0.05)
        }
    }

    @Test fun itBeginsAtTheFingersSpeedAndNeverPassesACard() {
        for ((to, speed) in listOf(200.0 to 3_000.0, 200.0 to 200.0, 800.0 to 1_500.0, -300.0 to -4_000.0)) {
            val end = ScrollEnd(0.0, to, speed, room = 0.0)
            assertEquals(speed, end.speed(0.0), 1e-9)
            assertTrue("to $to at $speed", path(end).all { abs(it) <= abs(to) + 0.01 })
            assertTrue("it rests soon", end.isOver(1.2))
        }
    }

    @Test fun aFlickPastTheLastCardShootsOverItsRoomAndComesBack() {
        val path = path(ScrollEnd(0.0, 0.0, speed = 5_000.0, room = 40.0))
        assertEquals(40.0, path.max(), 1.0)
        assertEquals(0.0, path.last(), 0.25)
    }

    @Test fun theRubberBandGivesLessAndLessAndIsTakenUpWhereItStands() {
        assertEquals(50.0, RubberBand.shown(50.0, 100.0, 400.0), 0.0)
        val shown = listOf(150.0, 200.0, 400.0).map { RubberBand.shown(it, 100.0, 400.0) }
        assertTrue("$shown", shown[0] in 101.0..130.0 && shown[1] > shown[0] && shown[2] in shown[1]..500.0)
        for (wanted in listOf(-300.0, -20.0, 30.0, 140.0, 700.0)) {
            assertEquals(wanted, RubberBand.wanted(RubberBand.shown(wanted, 100.0, 400.0), 100.0, 400.0), 1e-6)
        }
    }

    @Test fun aScrollRestsExactlyOnItsTargetAndSaysSoOnce() {
        var told = 0
        val scroll = CardScroll {}
        scroll.stand(30.0)
        scroll.settle(200.0, speed = 900.0, room = 0.0, on = stage) { told++ }
        stage.frame()
        assertTrue(scroll.isRunning && scroll.offset > 30)
        stage.rest()
        assertEquals(200.0, scroll.offset, 0.0)
        assertEquals(1, told)
    }

    @Test fun aScrollPastTheNewEndComesToRestThereInstead() {
        var told = 0
        val scroll = CardScroll {}
        scroll.settle(600.0, speed = 3_000.0, room = 0.0, on = stage) { told++ }
        repeat(6) { stage.frame() }
        val at = scroll.offset
        scroll.keepWithin(700.0, stage)
        scroll.keepWithin(300.0, stage)
        assertTrue("$at", at in 50.0..250.0)
        assertEquals("no jump", at, scroll.offset, 0.0)
        val first = scroll.offset.also { stage.frame() }.let { scroll.offset - it }
        assertTrue("it keeps its speed: $first", first > 8)
        var most = scroll.offset
        while (stage.asksForFrames) {
            stage.frame()
            most = maxOf(most, scroll.offset)
        }
        assertEquals(300.0, scroll.offset, 0.0)
        assertEquals("it never shows what is not there", 300.0, most, 1.0)
        assertEquals(1, told)
    }

    @Test fun aFingerThatTakesHoldOfItKeepsItWhereItIs() {
        var told = 0
        val scroll = CardScroll {}
        scroll.settle(200.0, speed = 900.0, room = 0.0, on = stage) { told++ }
        repeat(5) { stage.frame() }
        val at = scroll.offset
        scroll.stop()
        stage.rest()
        assertEquals(at, scroll.offset, 0.0)
        assertEquals(0, told)
    }
}
