package com.plainbrowser.ui.designsystem

/** Where something high that was held stands while its menu is open, in pixels: it stays if the menu fits under or over it, else it goes up until the menu fits under it, and gets smaller where the window is too low for both. */
internal class HeldPlace {
    /** From its own place. */
    var down = 0f; private set
    /** About its middle. */
    var scale = 1f; private set

    /**
     * @param high of the whole menu
     * @param areaTop to [areaBottom]: the window without what the system covers
     * @param apart from the menu, in dp
     */
    fun place(top: Float, bottom: Float, high: Float, areaTop: Float, areaBottom: Float, density: Float, apart: Float) {
        down = 0f
        scale = 1f
        val edge = EDGE * density
        val needs = high + apart * density
        if (bottom + needs <= areaBottom - edge || top - needs >= areaTop + edge) return
        val own = bottom - top
        scale = ((areaBottom - areaTop - edge * 2 - needs) / own).coerceIn(LEAST_SCALE, 1f)
        val shown = own * scale
        // Not a hair short of what the menu needs: that would put it on the other side.
        val goesTo = (areaBottom - edge - needs - shown).coerceAtLeast(areaTop + edge)
        down = goesTo + shown / 2 - (top + bottom) / 2
    }

    private companion object {
        /** In dp, from the window's edges: the menu's own. */
        const val EDGE = 8f
        /** Smaller it is no page any more; then the menu scrolls. */
        const val LEAST_SCALE = 0.5f
    }
}
