package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.TabID

/** One window, from its Activity's beginning to its end, as [EnginePool] sees it. It owns no page and decides none away. Main thread. */
class WindowEngines internal constructor(private val pool: EnginePool, internal val parent: PageParent, private val later: Later) {
    private val covers = HashMap<EngineTab, Covered>()
    internal var panes: List<EngineTab?> = emptyList()
        private set
    internal var isGone = false
        private set

    /** A finger is on the window, wherever, and also one that does not move. From its going down until it is up or Android takes it away. */
    var hasFinger = false

    /** The window draws a frame. */
    fun draws() = pool.draws()

    /** Somebody waits for a page here, or for its picture under a cover. */
    internal val isAwaited get() = panes.any { it?.state?.value?.isLoading == true } || covers.values.any { it.cover.isLoading }

    /** Between `onStart` and `onStop`. A window in picture-in-picture is. */
    var isSeen = false
        set(value) {
            if (field && !value) pool.goes()
            if (!field && value) pool.drawOn(this)
            field = value
            if (!value) hasFinger = false
            // A page that is drawn at once takes its cover out.
            covers.values.toList().forEach { it.cover.isSeen = value }
            pool.comeAgain()
        }

    /** The tabs beside the ones on screen, which a swipe reaches. */
    var neighbours: Set<TabID> = emptySet()
        set(value) {
            if (field == value) return
            field = value
            pool.settle()
        }

    /** That of the first page. */
    private var isPrivate: Boolean? = null

    /** What each pane shows. A tab that is closed shows nothing, and one of the other mode than the window's first page never does. All panes at once: two that trade places never leave the screen. A tab that another window shows comes here from there. */
    fun show(tabs: List<EngineTab?>) {
        check(!isGone) { "a window that is gone shows nothing" }
        val mode = isPrivate ?: tabs.firstNotNullOfOrNull { it?.isPrivate }.also { isPrivate = it }
        val open = tabs.map { tab -> tab?.takeUnless { it.isClosed || it.isPrivate != mode } }
        val shown = open.filterNotNull()
        require(shown.distinct().size == shown.size) { "a tab is in one pane only" }
        val new = shown - panes.filterNotNull().toSet()
        val isFirst = panes.isEmpty()
        panes = open
        pool.shown(this, new, isFirst)
    }

    /** A key is about to go out, or the next holder has the keys. Without this call the page that left hands them on after the frame. */
    fun releaseKeyHolders() = pool.releaseKeys(this)

    /** The pictures of the tabs that it shows, which stay or go with the screen: all tabs are about to be shown, or another screen comes in the place of this one. While their pages are still there, so before [leave]. */
    fun takePictures() = pool.takePictures(this)

    /**
     * The person leaves the window, and Android may end Plain unseen: the next start shows the cards as they are now. Before [isSeen] is false. Only of pages that may have changed since their last
     * picture, and never in a window that has shown a private one. Nobody waits for them, and one that comes to nothing leaves the one before.
     */
    fun leaves() = takeChanged(PictureMoment.WindowStops)

    /** As [leaves], while the window still has its surface, so that the picture is a copy. It comes often, in a split and under each dialog of Android's: a page that has not changed costs nothing. */
    fun pauses() = takeChanged(PictureMoment.WindowPauses)

    private fun takeChanged(moment: PictureMoment) { if (!parent.mayHoldPrivate) pool.takeChangedPictures(this, moment) }

    /**
     * The Activity is destroyed, or makes its screen anew. The pages live on, without a window; the next one gets a [WindowEngines] of its own.
     *
     * @param isForGood no other comes. Else what the pages ask waits for it
     */
    fun leave(isForGood: Boolean = false) {
        if (isGone) return
        isGone = true
        if (isSeen) pool.goes()
        panes = emptyList()
        pool.left(this, isForGood)
    }

    internal fun take(tab: EngineTab) { panes = panes.map { shown -> shown.takeIf { it !== tab } } }

    /** [page] came into the window. Its cover belongs to its tab, not to the pane: the page that leaves the pane at the same moment has one of its own. */
    internal fun cover(pane: Int, page: EngineView, tab: EngineTab) = cover(pane, page, tab, isEmpty = false, isLoading = true)

    /** [page] has drawn nothing yet. @param isLoading somebody waits for it */
    internal fun coverUndrawn(pane: Int, page: EngineView, tab: EngineTab, isLoading: Boolean) {
        val covered = covers[tab] ?: return cover(pane, page, tab, isEmpty = true, isLoading)
        if (isLoading) covered.cover.loads()
    }

    private fun cover(pane: Int, page: EngineView, tab: EngineTab, isEmpty: Boolean, isLoading: Boolean) {
        uncover(tab)
        parent.cover(pane, tab, comes = isLoading, isDrawn = !isEmpty)
        val covered = Covered(pane, PageCover(later), isDrawn = !isEmpty)
        covers[tab] = covered
        covered.cover.isSeen = isSeen
        covered.cover.up(page, putBack = { putBack(covered, page) }, isEmpty, isLoading) { how ->
            covers -= tab
            if (how.isShown) pool.drawn(tab)
            if (how != PageCover.End.Lost) parent.uncover(tab)
        }
    }

    /** The page of [tab] has not been drawn yet, and its cover lies over it. */
    internal fun hidesPage(tab: EngineTab) = tab in covers

    /** The page went to another pane, and its cover goes with it. */
    internal fun moved(tab: EngineTab, pane: Int) {
        val covered = covers[tab] ?: return
        covered.pane = pane
        parent.cover(pane, tab, comes = covered.cover.isLoading, isDrawn = covered.isDrawn)
    }

    /** Something is on its way for [tab]: whoever waits for a page waits for its cover. */
    internal fun loads(tab: EngineTab) { covers[tab]?.cover?.loads() }

    /** The view of [tab] has a page, and [isLoading] says whether more of it is on its way. */
    internal fun came(tab: EngineTab, isLoading: Boolean) { covers[tab]?.cover?.came(isLoading) }

    /** Another document is in the view of [tab]. */
    internal fun another(tab: EngineTab) { covers[tab]?.cover?.another() }

    /** What lies under the cover of [tab] is nothing to see any more: the cover of an undrawn page takes its place. Nobody is told, for who waits still waits for the load's end. */
    internal fun lost(tab: EngineTab, page: EngineView) {
        val covered = covers[tab] ?: return
        val isLoading = covered.cover.isLoading
        covered.cover.end(PageCover.End.Lost)
        cover(covered.pane, page, tab, isEmpty = true, isLoading)
    }

    /** Its load is over, and the view has no page. Whoever waited for its cover to go hears that, and the view gets the next one in the same turn. */
    internal fun cameToNothing(tab: EngineTab, page: EngineView) {
        val covered = covers[tab]?.takeIf { it.cover.isLoading } ?: return
        covered.cover.end(PageCover.End.NoPage)
        cover(covered.pane, page, tab, isEmpty = true, isLoading = false)
    }

    internal fun uncover(tab: EngineTab) { covers[tab]?.cover?.end() }

    /** A finger or a key reached [pane], also on its cover: the person wants the page there. The shell says so. */
    fun touched(pane: Int) { pool.touched(panes.getOrNull(pane) ?: return) }

    /** The person came here from another window. Not when this one is only made anew. */
    fun isWanted() = panes.filterNotNull().forEach(pool::wanted)

    /** The same page in the same place. The pool has nothing to change. */
    private fun putBack(covered: Covered, page: EngineView): Boolean {
        if (page.holdsKeys) return false
        parent.remove(page)
        parent.add(page, covered.pane, below = false)
        return true
    }

    private class Covered(var pane: Int, val cover: PageCover, val isDrawn: Boolean)
}
