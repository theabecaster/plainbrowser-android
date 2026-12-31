package com.plainbrowser.core.browsercore

import kotlin.time.Duration

/** What changes in a bar. */
sealed interface BarChange {
    data class Button(val kind: BarButtonKind) : BarChange
    /** Which buttons have a slot, and with it the pill's width. */
    data object Shape : BarChange
}

/**
 * The one door for every change of a bar's items and shape (ShellUI/BarItemGate.swift and BarTouchTracker.swift; SH-059, SH-320). While a finger or a pointer's
 * button is on the bar, or a menu of the bar is open, changes wait, the last one of each kind. They run once it is over, in the main thread's next turn, after the
 * pressed control has had its lift. So nothing changes its place or its meaning under a finger. Main thread.
 *
 * iOS cannot be told when a menu opens and closes, so there the gate looks for it from time to time. Plain's own menus say it ([menuOpened], [menuClosed]).
 *
 * @param nextTurn runs what it is given in the main thread's next turn
 * @param after runs it after a time
 * @param released held changes have run: a layout that depends on them is worked out again
 */
class BarGate(private val nextTurn: (() -> Unit) -> Unit, private val after: (Duration, () -> Unit) -> Unit, private val released: () -> Unit = {}) {
    private val waiting = LinkedHashMap<BarChange, () -> Unit>()
    private var isTouched = false
    private var openMenus = 0
    /** Goes up with every touch and menu: an end that was asked for before a newer one does nothing. */
    private var generation = 0
    /** Goes up as a hold begins: its limit counts from there, however many touches come. */
    private var hold = 0

    var isHeld = false
        private set
    val waitingCount: Int get() = waiting.size

    /** Runs [change] now, or keeps it until the hold ends, in place of an older one of its [kind]. */
    fun apply(kind: BarChange, change: () -> Unit) {
        if (isHeld) waiting[kind] = change else change()
    }

    /** The first finger came down on the bar. */
    fun touchBegan() {
        isTouched = true
        hold()
    }

    /** The last one was lifted, or the system took it away. */
    fun touchEnded() {
        if (!isTouched) return
        isTouched = false
        endSoon()
    }

    fun menuOpened() {
        openMenus += 1
        hold()
    }

    fun menuClosed() {
        if (openMenus == 0) return
        openMenus -= 1
        endSoon()
    }

    /** The window is no longer in front, or the bar has left it: nothing is on the bar any more. */
    fun leftFront() {
        isTouched = false
        openMenus = 0
        generation += 1
        release()
    }

    private fun hold() {
        generation += 1
        if (isHeld) return
        isHeld = true
        hold += 1
        val begun = hold
        // Whatever end is missed, the bar is not stale for good.
        after(FixedChoices.barChangeHoldLimit) { if (isHeld && hold == begun) leftFront() }
    }

    private fun endSoon() {
        if (isTouched || openMenus > 0) return
        val asked = generation
        nextTurn { if (generation == asked) release() }
    }

    /** Still held while they run: a change that brings a newer one puts it behind the others. */
    private fun release() {
        if (!isHeld) return
        val had = waiting.isNotEmpty()
        while (waiting.isNotEmpty()) {
            val first = waiting.entries.first()
            waiting.remove(first.key)
            first.value()
        }
        isHeld = false
        if (had) released()
    }
}
