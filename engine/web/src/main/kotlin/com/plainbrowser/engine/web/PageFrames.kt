package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.tabPictureFrames

/** Where a page is, in the pixels of its window. */
data class PageRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun meets(other: PageRect) = left < other.right && other.left < right && top < other.bottom && other.top < bottom
}

/** What the pixels of a window say of one of its pages. */
sealed interface PageShown {
    /** At [place] they are the page's, but for the lowest [softRows]: the soft edge of something of ours lies on those. */
    data class At(val place: PageRect, val softRows: Int = 0) : PageShown

    /** They are not to be used: something of ours lies over the page, or a part of it is not in the window. It can draw itself. */
    data object Apart : PageShown

    /** They may still be another page's of the same mode. */
    data object NotYet : PageShown
}

/**
 * Whether a window shows what stands in it: a copy of it is of the last frame, which after a change of tabs is another page. That keeps pictures apart and no secret: Android says
 * "drawn" also of a frame that it left out. Main thread.
 */
class PageFrames {
    private var hasChanged = true
    private var change = 0
    private var shown = 0

    /** For what stood there before the last change, until the next frame is drawn. */
    val isSettled get() = shown >= FixedChoices.tabPictureFrames

    /** The window has all that was told here, the last change too. */
    val hasAll get() = isSettled && !hasChanged

    /** From the next frame on the pages or their places are others. */
    fun changes() { hasChanged = true }

    /** The window's frames begin anew. */
    fun clear() {
        hasChanged = true
        change++
        shown = 0
    }

    /**
     * Directly before a frame is drawn. A word that never comes is asked for again with the next frame.
     *
     * @param note after a change alone: what stands there now
     * @param more another frame is needed
     * @return to be called when the frame is in the window. Null: nobody waits for it
     */
    fun draws(note: () -> Unit, more: () -> Unit): (() -> Unit)? {
        if (hasChanged) {
            clear()
            hasChanged = false
            note()
        }
        if (isSettled) return null
        val mine = change
        return {
            if (mine == change && !isSettled) {
                shown++
                if (!isSettled) more()
            }
        }
    }
}
