package com.plainbrowser.engine.web

/**
 * How far a page view's load has come, from 0 to 1. The engine counts for the view and not for a load: it may go back, and it says 100 before the load has ended and
 * once more for one that was given up. So its number only ever moves this one forward, and 1 comes with the end.
 */
class PageProgress(private val changed: (Double) -> Unit) {
    private var part = 0.0
    private var isGoing = false

    /** Asked for, and the engine has not begun yet. */
    private var isAhead = false

    /** While another load is under way nothing changes yet: this one may turn out to be a place in the page that is coming. */
    fun asked() {
        if (isGoing) return
        began()
        isAhead = true
    }

    /** Another page's load begins, also in place of one that is under way. */
    fun started() {
        if (!isAhead) began()
        isAhead = false
    }

    /** A page is there, perhaps of a load that was not shown before. */
    fun came() { if (!isGoing) began() }

    private fun began() {
        isGoing = true
        put(0.0)
    }

    fun told(percent: Int) {
        if (isGoing && percent < 100 && percent / 100.0 > part) put(percent / 100.0)
    }

    /** It is all there, was stopped or came to nothing. */
    fun ended() {
        if (!isGoing) return
        isGoing = false
        isAhead = false
        put(1.0)
    }

    private fun put(value: Double) {
        part = value
        changed(value)
    }
}
