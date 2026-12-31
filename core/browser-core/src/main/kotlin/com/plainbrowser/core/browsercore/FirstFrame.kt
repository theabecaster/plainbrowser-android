package com.plainbrowser.core.browsercore

/**
 * One window's own first frame, and what waits for it (docs/plan/01, 2.2). Each window has one: a process that a push started draws none, and a second
 * window's comes long after the first one's. Main thread.
 */
class FirstFrame {
    private val waiting = ArrayDeque<() -> Unit>()

    var isDrawn = false
        private set

    /** Runs [act] once the frame is drawn, at once if it is. Those that wait run in the order they came. */
    fun after(act: () -> Unit) {
        if (isDrawn) act() else waiting += act
    }

    fun drawn() {
        isDrawn = true
        while (waiting.isNotEmpty()) waiting.removeFirst()()
    }
}
