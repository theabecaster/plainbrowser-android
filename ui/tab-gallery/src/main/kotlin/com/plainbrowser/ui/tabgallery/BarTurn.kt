package com.plainbrowser.ui.tabgallery

import com.plainbrowser.ui.designsystem.BarTurnMotion
import kotlin.time.Duration

internal enum class BarPart { More, NewTab, Done }

/**
 * How the gallery's bar goes from the controls it has to the next ones (`animateRowChange`): what leaves fades where it stands, and as that is mostly done the glass takes the width of what it holds and
 * what comes fades in at its place. So the glass never closes on a glyph that still shows.
 *
 * @param after does something later, and returns what calls it off
 */
internal class BarTurn(private val row: Row, private val after: (Duration, () -> Unit) -> () -> Unit) {
    interface Row {
        /** What is not in [shown] begins to fade. */
        fun leaves()
        /** What is in [shown] comes, and the glass goes to its width. */
        fun arrives()
        /** Everything is as [shown] says, at once. */
        fun lands()
    }

    var shown: Set<BarPart> = BarPart.entries.toSet()
        private set
    private var callOff = {}

    /** @param mayMove asked now and as the second half begins: under a finger nothing moves, and all of it is there at once */
    fun to(next: Set<BarPart>, mayMove: () -> Boolean) {
        if (next == shown) return
        shown = next
        callOff()
        if (!mayMove()) return row.lands()
        row.leaves()
        callOff = after(BarTurnMotion.glideDelay) { if (mayMove()) row.arrives() else row.lands() }
    }

    /** Nothing waits any more. */
    fun end() {
        callOff()
        callOff = {}
        row.lands()
    }
}
