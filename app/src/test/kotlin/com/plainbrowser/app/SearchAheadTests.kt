package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchAheadTests {
    private class Hand : SearchAhead.Line {
        var now = Duration.ZERO
        var isIdle = true
        private var waits: Pair<Duration, () -> Unit>? = null
        private val idle = ArrayDeque<() -> Unit>()

        override fun later(after: Duration, act: () -> Unit) { waits = now + after to act }
        override fun idle(act: () -> Unit) { idle += act; turn() }
        override fun cancel() { waits = null }
        val holds get() = waits != null

        fun turn() { while (isIdle) (idle.removeFirstOrNull() ?: return)() }

        fun pass(time: Duration) {
            val end = now + time
            while (true) {
                val (at, act) = waits?.takeIf { it.first <= end } ?: break
                waits = null
                now = at
                act()
            }
            now = end
        }
    }

    private val hand = Hand()
    private val drawn = ArrayList<Pair<Int, Duration>>()
    private var isBusy = false
    private var made = 0
    private var answer: ((Boolean) -> Unit)? = null
    private var answersAtOnce = true
    private val ahead = SearchAhead(hand, 3, { isBusy }, { piece, done ->
        drawn += piece to hand.now
        if (answersAtOnce) done(true) else answer = done
    }, { made += 1 })
    private val quiet = FixedChoices.searchAheadQuiet
    private val pause = FixedChoices.searchAheadPause
    private val step = 1.milliseconds

    @Test fun aQuietWindowGetsOnePieceAfterTheOther() {
        ahead.disturbed()
        hand.pass(quiet - step)
        assertEquals(emptyList<Any>(), drawn)
        hand.pass(quiet)
        assertEquals(listOf(0 to quiet, 1 to quiet + pause, 2 to quiet + pause * 2), drawn)
        assertEquals(1, made)
        ahead.disturbed()
        hand.pass(quiet * 3)
        assertEquals("nothing twice", 3, drawn.size)
    }

    @Test fun aTouchStopsItBeforeTheNextPiece() {
        ahead.disturbed()
        hand.pass(quiet)
        assertEquals(1, drawn.size)
        ahead.disturbed()
        hand.pass(quiet - step)
        assertEquals("the next piece waits for quiet", 1, drawn.size)
        hand.pass(step)
        assertEquals("and goes on where it was", listOf(0, 1), drawn.map { it.first })
    }

    @Test fun aTouchWhileAPieceIsDrawnBeginsTheQuietTimeAnew() {
        answersAtOnce = false
        ahead.disturbed()
        hand.pass(quiet)
        ahead.disturbed()
        answer!!(true)
        hand.pass(quiet - step)
        assertEquals(1, drawn.size)
        hand.pass(step)
        assertEquals(listOf(0, 1), drawn.map { it.first })
    }

    @Test fun nothingIsDrawnWhileAPageLoads() {
        ahead.disturbed()
        ahead.loads(true)
        ahead.disturbed()
        hand.pass(quiet * 5)
        assertEquals(emptyList<Any>(), drawn)
        ahead.loads(false)
        val end = hand.now
        hand.pass(quiet)
        assertEquals(listOf(0 to end + quiet), drawn)
    }

    @Test fun aWindowThatNobodySeesDrawsNothing() {
        ahead.disturbed()
        assertTrue("the control: it waits", hand.holds)
        ahead.seen(false)
        assertFalse("nothing holds a window that is left", hand.holds)
        hand.pass(quiet * 5)
        assertEquals(emptyList<Any>(), drawn)
        ahead.seen(true)
        hand.pass(quiet)
        assertEquals(1, drawn.size)
    }

    @Test fun aTouchBeforeTheThreadIsIdleCountsToo() {
        hand.isIdle = false
        ahead.disturbed()
        hand.pass(quiet)
        ahead.disturbed()
        hand.isIdle = true
        hand.turn()
        assertEquals(emptyList<Any>(), drawn)
        hand.pass(quiet)
        assertEquals(1, drawn.size)
    }

    @Test fun aBusyWindowIsAskedAgainLater() {
        isBusy = true
        ahead.disturbed()
        hand.pass(quiet)
        assertEquals(emptyList<Any>(), drawn)
        isBusy = false
        hand.pass(quiet)
        assertEquals(1, drawn.size)
    }

    @Test fun aPieceThatWasNotDrawnEndsItAndNothingCountsAsMade() {
        answersAtOnce = false
        ahead.disturbed()
        hand.pass(quiet)
        answer!!(false)
        ahead.disturbed()
        hand.pass(quiet * 3)
        assertEquals(1, drawn.size)
        assertEquals(0, made)
    }

    @Test fun aPieceThatTakesLongIsWaitedFor() {
        answersAtOnce = false
        ahead.disturbed()
        hand.pass(quiet)
        ahead.disturbed()
        hand.pass(quiet * 3)
        assertEquals("one at a time", 1, drawn.size)
        answer!!(true)
        hand.pass(quiet)
        assertEquals(listOf(0, 1), drawn.map { it.first })
    }

    @Test fun aTouchDuringAPieceThatFailsBringsNoOther() {
        answersAtOnce = false
        ahead.disturbed()
        hand.pass(quiet)
        ahead.disturbed()
        answer!!(false)
        hand.pass(quiet * 3)
        assertEquals(1, drawn.size)
    }

    @Test fun aTouchDuringTheLastPieceBringsNoOther() {
        answersAtOnce = false
        ahead.disturbed()
        hand.pass(quiet)
        answer!!(true)
        hand.pass(pause)
        answer!!(true)
        hand.pass(pause)
        ahead.disturbed()
        answer!!(true)
        hand.pass(quiet * 3)
        assertEquals(listOf(0, 1, 2), drawn.map { it.first })
        assertEquals(1, made)
    }
}
