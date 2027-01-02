package com.plainbrowser.ui.shell

/** The words of the last search, for when Find opens again on the same page. In private nothing outlives the bar. */
internal class LastFound(private val isPrivate: Boolean) {
    private class Kept(val page: String, val words: String)

    private var kept: Kept? = null

    fun keep(words: String, address: String?) { kept = address.takeIf { !isPrivate }?.let { Kept(whole(it), words) } }
    fun on(address: String?) = kept?.takeIf { address != null && whole(address) == it.page }?.words.orEmpty()

    /** A step inside the page stays on it. */
    private fun whole(address: String) = address.substringBefore('#')
}

/**
 * How much of the keyboard the pages make room for while Find is open: what was found is then over it. Each height lays the whole page out anew, so there is one for
 * each way, and the page never ends over ground that the keyboard has not reached yet or has left already.
 */
internal class RoomForKeyboard {
    /** In pixels. */
    var height = 0
        private set
    private var next = 0

    /** @return whether the room changed */
    fun told(keyboard: Int, isRising: Boolean): Boolean {
        next = keyboard
        return if (isRising && keyboard > height) false else rests()
    }

    /** The keyboard has arrived. */
    fun rests(): Boolean = (next != height).also { height = next }

    fun end() {
        next = 0
        height = 0
    }
}

/** What has room between the bar's beginning and its buttons, in pixels: the words keep [least], and the count gives way before they do. */
internal class FindRoom(room: Int, count: Int, gap: Int, least: Int) {
    val showsCount = count > 0 && room - count - gap >= least
    val words = maxOf(0, if (showsCount) room - count - gap else room)
}
