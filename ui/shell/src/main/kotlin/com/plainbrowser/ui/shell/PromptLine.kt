package com.plainbrowser.ui.shell

/** The questions over a window, one at a time and each in its turn (iOS: `PromptQueue`). Main thread. */
internal class PromptLine {
    private class Turn(val show: (over: () -> Unit) -> () -> Unit) {
        var close: (() -> Unit)? = null
        var hasBegun = false
    }

    private val line = ArrayDeque<Turn>()

    /**
     * @param show puts the question on the screen and returns what takes it off. It calls `over` once the question has left the screen, whatever took it off
     * @return takes the question off the screen, or out of the line
     */
    fun ask(show: (over: () -> Unit) -> () -> Unit): () -> Unit {
        val turn = Turn(show)
        line += turn
        next()
        return {
            // The next one comes once this one has left the screen.
            if (turn.hasBegun) turn.close?.invoke() else line -= turn
        }
    }

    private fun next() {
        val turn = line.firstOrNull()?.takeIf { !it.hasBegun } ?: return
        turn.hasBegun = true
        turn.close = turn.show { if (line.remove(turn)) next() }
    }
}
