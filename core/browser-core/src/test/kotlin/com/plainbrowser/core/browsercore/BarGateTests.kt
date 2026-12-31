package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.time.Duration

/**
 * A bar changes only off a press and off an open menu (ShellUITests/BarItemGateTests.swift, BarTouchTracker). Not here, because Plain's menus say when they open and
 * close: a cancelled press's half second of grace, and the look for a menu every 0.3 s.
 */
class BarGateTests {
    private val turns = ArrayDeque<() -> Unit>()
    private val limits = ArrayList<Pair<Duration, () -> Unit>>()
    private var released = 0
    private val gate = BarGate(turns::add, { time, act -> limits += time to act }) { released += 1 }
    private val log = ArrayList<String>()

    private val back = BarChange.Button(BarButtonKind.Back)
    private val menu = BarChange.Button(BarButtonKind.More)

    private fun nextTurn() { while (turns.isNotEmpty()) turns.removeFirst()() }
    private fun change(kind: BarChange, name: String) = gate.apply(kind) { log += name }

    @Test fun offAPressAChangeRunsAtOnce() {
        change(back, "a")
        assertEquals(listOf("a"), log)
        assertEquals(0, gate.waitingCount)
    }

    @Test fun underAPressChangesWaitAndTheLastOfEachKindRunsOnceInOrder() {
        gate.touchBegan()
        change(back, "back off")
        change(menu, "menu")
        change(back, "back on")
        assertTrue(log.isEmpty())
        assertEquals(2, gate.waitingCount)
        gate.touchEnded()
        assertTrue(log.isEmpty(), "the pressed control has its lift first")
        nextTurn()
        assertEquals(listOf("back on", "menu"), log)
        assertFalse(gate.isHeld)
        assertEquals(1, released)
    }

    @Test fun aChangeSetOffByARelease() {
        gate.touchBegan()
        gate.apply(back) {
            log += "b"
            change(back, "c")
            change(BarChange.Shape, "shape")
        }
        change(menu, "menu")
        gate.touchEnded()
        nextTurn()
        assertEquals(listOf("b", "menu", "c", "shape"), log)
        assertFalse(gate.isHeld)
    }

    @Test fun aNewTouchBeforeTheReleaseKeepsTheHold() {
        gate.touchBegan()
        change(back, "a")
        gate.touchEnded()
        gate.touchBegan()
        nextTurn()
        assertTrue(log.isEmpty() && gate.isHeld)
        gate.touchEnded()
        nextTurn()
        assertEquals(listOf("a"), log)
        assertEquals(1, released)
    }

    @Test fun anOpenMenuKeepsTheHoldAfterTheFingerLiftsUntilItCloses() {
        gate.touchBegan()
        change(menu, "a")
        gate.menuOpened()
        gate.touchEnded()
        nextTurn()
        assertTrue(log.isEmpty() && gate.isHeld)
        gate.menuClosed()
        nextTurn()
        assertEquals(listOf("a"), log)
    }

    /** A menu from the keyboard or TalkBack comes without a finger. */
    @Test fun aMenuAloneHolds() {
        gate.menuOpened()
        change(menu, "a")
        assertTrue(log.isEmpty())
        gate.menuClosed()
        nextTurn()
        assertEquals(listOf("a"), log)
    }

    @Test fun aFingerThatStaysAfterTheMenuHolds() {
        gate.touchBegan()
        gate.menuOpened()
        change(back, "a")
        gate.menuClosed()
        nextTurn()
        assertTrue(log.isEmpty())
        gate.touchEnded()
        nextTurn()
        assertEquals(listOf("a"), log)
    }

    @Test fun leavingTheFrontLetsGoAtOnce() {
        gate.touchBegan()
        gate.menuOpened()
        change(back, "a")
        gate.leftFront()
        assertEquals(listOf("a"), log)
        assertFalse(gate.isHeld)
        // Neither the finger nor the menu from before counts any more.
        gate.touchBegan()
        change(back, "b")
        gate.touchEnded()
        nextTurn()
        assertEquals(listOf("a", "b"), log)
        // The ends that still come have nothing to end.
        gate.touchBegan()
        change(back, "c")
        gate.menuClosed()
        nextTurn()
        assertEquals(listOf("a", "b"), log)
    }

    @Test fun aMissedEndLetsGoAtTheLimit() {
        gate.touchBegan()
        change(back, "a")
        assertEquals(FixedChoices.barChangeHoldLimit, limits.single().first)
        limits.single().second()
        assertEquals(listOf("a"), log)
    }

    /** The limit of a hold that is over does not end the next one. */
    @Test fun anOldLimitDoesNothing() {
        gate.touchBegan()
        gate.touchEnded()
        nextTurn()
        gate.touchBegan()
        change(back, "a")
        limits.first().second()
        assertTrue(log.isEmpty() && gate.isHeld)
        limits.last().second()
        assertEquals(listOf("a"), log)
    }

    /** More touches do not push the limit out. */
    @Test fun theLimitCountsFromTheFirstTouch() {
        gate.touchBegan()
        gate.touchEnded()
        gate.touchBegan()
        assertEquals(1, limits.size)
    }
}
