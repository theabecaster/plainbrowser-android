package com.plainbrowser.spike.engine

/**
 * The page's one change on a way into frameless and back (docs/plan/02, 2.15): where its view's upper edge goes, and how far its scroll place has to go along, so that no line moves on the glass.
 *
 * [clock]: how far the system's status bar reaches in. Near the page's start there is less to scroll back than that: the view then goes up only as far as the page has scrolled.
 */
class TopChange private constructor(val top: Int, val scroll: Int) {
    companion object {
        fun entering(clock: Int, scrolled: Int): TopChange {
            require(clock >= 0) { "the clock reaches in by $clock" }
            val up = minOf(clock, maxOf(0, scrolled))
            return TopChange(clock - up, -up)
        }

        /** [top]: where the view's upper edge is now. A page too short to scroll on by that much is moved down by the engine's own end, and nothing here can hold it. */
        fun leaving(clock: Int, top: Int): TopChange {
            require(top in 0..clock) { "the page's edge is at $top, and the clock reaches to $clock" }
            return TopChange(clock, clock - top)
        }
    }
}
