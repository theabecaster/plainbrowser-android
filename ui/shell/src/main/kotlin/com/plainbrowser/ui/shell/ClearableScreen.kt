package com.plainbrowser.ui.shell

/** What each screen of a window owes to a command from outside, which waits until nothing lies over it. Main thread. */
interface ClearableScreen {
    /** Closes what lies over it, leaves its field, and runs [then] once that is gone: at once if there is nothing. */
    fun clear(then: () -> Unit)

    /** Another screen has taken its place. What it was closing may never be gone, so whoever waits for that is answered now. */
    fun replaced()
}

/** Those who wait. A screen answers them when what lay over it is gone, and when it is [ClearableScreen.replaced]. */
class WhenClear {
    private val waiting = ArrayList<() -> Unit>()
    fun add(then: () -> Unit) { waiting += then }
    fun answer() = waiting.toList().also { waiting.clear() }.forEach { it() }
}
