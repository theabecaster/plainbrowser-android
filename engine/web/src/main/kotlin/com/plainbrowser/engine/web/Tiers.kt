package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.TabID

enum class Tier {
    /** On screen. */
    Live,

    /** It has its view and is not on screen. */
    Hidden,

    /** No view. What brings it back is kept. */
    Discarded,
}

/** Where a view with a tab stands in the tree of its window. */
enum class Stand {
    Shown,

    /** Out of sight, awake: it is heard. */
    Heard,

    /** Out of sight, resting, still drawn: it is back at once. */
    Kept,

    /** In no window. */
    Apart,
}

/** Which tabs keep their view, and where it stands. Counted over all windows. */
object Tiers {
    data class Page(
        val id: TabID,
        val isShown: Boolean,
        /** Shown, or given a view: the higher the later. */
        val lastUse: Long,
        /** As [lastUse], for the screen alone. 0: never there. */
        val lastShown: Long = 0,
        /** [PageUse.isBusy], or a command of the person's waits for it. */
        val isBusy: Boolean = false,
        val goesOnUnseen: Boolean = false,
        /** Its window is still there, so it can stand in it. */
        val hasWindow: Boolean = true,
        /** Beside a tab on screen in the strip, so a swipe reaches it. */
        val isNeighbour: Boolean = false,
    )

    /** The tabs that lose their view: the ones used longest ago, once there are more than [most]. Shown and busy ones never do, and they count. */
    fun discarded(pages: Collection<Page>, most: Int): List<TabID> {
        var kept = pages.count { it.isShown }
        return pages.filter { !it.isShown }.sortedByDescending { it.lastUse }.filterNot { page ->
            (kept < most || page.isBusy).also { if (it) kept++ }
        }.map { it.id }
    }

    /** [pages] are those that stay. Of the ones out of sight at most [mostKept] stay drawn: the tab shown last, then the neighbours, then nobody. */
    fun stands(pages: Collection<Page>, mostKept: Int): Map<TabID, Stand> {
        val quiet = pages.filter { !it.isShown && !it.goesOnUnseen && it.hasWindow }.sortedByDescending { it.lastShown }
        val kept = (quiet.filter { it.lastShown > 0 }.take(1) + quiet.filter { it.isNeighbour }).distinct().take(mostKept).toSet()
        return pages.associate { page ->
            page.id to when {
                page.isShown -> Stand.Shown
                page.goesOnUnseen && page.hasWindow -> Stand.Heard
                page in kept -> Stand.Kept
                else -> Stand.Apart
            }
        }
    }
}
