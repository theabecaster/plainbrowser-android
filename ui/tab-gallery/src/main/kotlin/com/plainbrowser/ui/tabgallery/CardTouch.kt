package com.plainbrowser.ui.tabgallery

import com.plainbrowser.core.browsercore.TabID
import kotlin.math.hypot

/**
 * One touch on the cards, from the first finger down to the last one up: which finger counts, what it does, and the card it may lift (LiftGestureRecognizer.swift). Places are in pixels.
 *
 * It knows the card by its tab: the view may be another tab's meanwhile.
 *
 * @param slop how far a finger goes before it means something
 */
internal class CardTouch(private val slop: Float) {
    /** [Holds]: it stopped the cards, and may still scroll or lift one. [Over]: it has done what it came for, and the fingers that are left do nothing. */
    enum class Turn { Undecided, Holds, Scrolls, Lifts, Over }

    var turn = Turn.Undecided
        private set
    var isDown = false
        private set
    /** The finger that counts. */
    var pointer = 0
        private set
    /** The card under the finger while nothing is decided, and then the one it holds. */
    private var card: TabID? = null
    /** The finger came down beside every card. */
    var isBeside = false
    private var downX = 0f
    private var downY = 0f
    var x = 0f
        private set
    private var y = 0f

    val holdsScroll get() = turn == Turn.Holds || turn == Turn.Scrolls
    private val isOpen get() = turn == Turn.Undecided || turn == Turn.Holds
    /** The card that is lifted. */
    val held get() = card.takeIf { turn == Turn.Lifts }
    fun mayLift(id: TabID) = isOpen && card == id
    /** How far down the finger has gone. */
    val way get() = y - downY

    /** @param holds it came down on moving cards, and they stand still now */
    fun begin(pointer: Int, x: Float, y: Float, card: TabID?, holds: Boolean) {
        this.pointer = pointer
        this.card = card
        turn = if (holds) Turn.Holds else Turn.Undecided
        isDown = true
        isBeside = false
        downX = x
        downY = y
        this.x = x
        this.y = y
    }

    /** Before anything is decided, a second finger makes it no lift, whichever of them leaves first. A card that is lifted stays with its own finger. */
    fun secondFinger() { if (isOpen) card = null }

    /** @return the finger has gone far enough now, and [turn] says for what */
    fun move(x: Float, y: Float): Boolean {
        this.x = x
        this.y = y
        if (!isOpen || hypot(x - downX, y - downY) <= slop) return false
        turn = if (CardSwipe.isLift((x - downX).toDouble(), (y - downY).toDouble())) Turn.Lifts else Turn.Scrolls
        return true
    }

    /** The finger that is left goes on from where it is, as if it had come the other's way. */
    fun goOn(pointer: Int, x: Float, y: Float) {
        this.pointer = pointer
        downX += x - this.x
        downY += y - this.y
        this.x = x
        this.y = y
    }

    /** The tab is not there any more: a finger that holds its card holds nothing. */
    fun tabGone(id: TabID) { if (held == id) finish() }

    /** What the finger does from here on is nobody's. */
    fun finish() { turn = Turn.Over }

    fun end() {
        turn = Turn.Undecided
        isDown = false
        isBeside = false
        card = null
    }
}
