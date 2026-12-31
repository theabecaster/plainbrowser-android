package com.plainbrowser.core.browsercore

/**
 * Whether Android may take a picture of the window for its card in Recents (docs/plan/01, 2.3). Not while it shows a private screen, and not until the
 * ordinary one after it has been drawn: before that the private one is still what a picture would show. Main thread.
 *
 * @param allow tells Android
 * @param afterNextFrame runs what it is given on the main thread, once the window's next frame is on its way to the display
 */
class RecentsPicture(private val allow: (Boolean) -> Unit, private val afterNextFrame: (act: () -> Unit) -> Unit) {
    /** Null at first: Android keeps what the Activity before this one said. */
    private var isAllowed: Boolean? = null
    private var screen = 0

    /** The window gets another screen, and has not drawn it yet. */
    fun shows(isPrivate: Boolean) {
        screen += 1
        if (isPrivate) {
            isAllowed = false
            allow(false)
        } else if (isAllowed != true) {
            val mine = screen
            afterNextFrame { if (screen == mine) permit() }
        }
    }

    private fun permit() {
        isAllowed = true
        allow(true)
    }
}
