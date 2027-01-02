package com.plainbrowser.ui.designsystem

import android.graphics.RectF

/** What was held, where it shows by itself over the dimmed window while its menu is open and makes room for it: a tab's card. Places are of the window, in pixels. Main thread. */
interface HeldThing {
    /** In dp, as it is drawn now. */
    val corner: Float
    /** It lies in a grid of a large window: wider gaps. */
    val isSpacious: Boolean
    /** Its menu is a tablet's. */
    val hasNarrowMenu: Boolean
    /** Its own place once nothing moves, without what it does for the menu. False: it is gone, and so the menu goes. */
    fun rests(at: RectF): Boolean
    /** Where it is drawn now. False: nowhere. */
    fun shows(at: RectF): Boolean
    /** It goes there, with its own motion: [across] and [down] in pixels, [scale] about its middle. 0 and 1 are its own place. */
    fun moves(across: Float, down: Float, scale: Float)
}
