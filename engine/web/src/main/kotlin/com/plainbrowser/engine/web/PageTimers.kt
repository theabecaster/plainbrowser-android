package com.plainbrowser.engine.web

/**
 * The timers of all pages of the process, for there is no such call for one page. They stop only when no window can be seen and no tab does what goes
 * on unseen, and start again before anything else happens. A window in picture-in-picture can be seen: Android stops it only when it is put away.
 */
internal class PageTimers(private val pause: (Boolean) -> Unit) {
    private var isPaused = false

    fun update(isSeen: Boolean, areNeeded: Boolean) {
        val shouldPause = !isSeen && !areNeeded
        if (shouldPause == isPaused) return
        isPaused = shouldPause
        pause(shouldPause)
    }
}
