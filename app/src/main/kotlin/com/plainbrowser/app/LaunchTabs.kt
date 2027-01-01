package com.plainbrowser.app

import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.WindowID

/** The ordinary tab of the window's profile that was on the screen last: what a start shows when its stored tabs have none there (`showTabAfterRestore`). */
internal fun TabStore.seenLast(window: WindowID): TabID? = tabs(window).maxByOrNull { it.lastActiveAt }?.id

/**
 * The tab for an address that was entered: the one on the screen, and after a launch's search a new one, so that the page under it stays (`tabForSubmittedAddress`).
 * The page is its opener, and Back leads there, also when the stored tabs bring it only later.
 */
internal fun TabStore.tabForEntered(window: WindowID, isPrivate: Boolean, isFreshSearch: Boolean, isEmpty: (TabID) -> Boolean): TabID {
    val shown = selectedTabID(window)
    return if (shown != null && (!isFreshSearch || isEmpty(shown))) shown else {
        open(window = window, opener = shown, isPrivate = isPrivate).also { if (shown == null && isFreshSearch) markOverStoredPage(it) }
    }
}

/** Where something was entered: the tab that was in front then, if there was one, and the window's mode. */
internal class EnteredPlace(val window: WindowID, val tab: TabID?, val isPrivate: Boolean, val isFreshSearch: Boolean)

/**
 * The tab for what was entered in [place] and comes only now: with another tab or the other mode in front it stays with its own. Null: that one is gone, or keeps its page.
 *
 * @param isPrivate the window's mode now
 */
internal fun TabStore.tabForEntered(place: EnteredPlace, isPrivate: Boolean, isEmpty: (TabID) -> Boolean): TabID? {
    val shown = selectedTabID(place.window)
    // A page that came into an empty window meanwhile, like the stored one, stays too.
    if (isPrivate == place.isPrivate && (place.tab == null || place.tab == shown)) return tabForEntered(place.window, isPrivate, place.isFreshSearch || place.tab != shown, isEmpty)
    return place.tab?.takeIf { tabs[it]?.isPrivate == place.isPrivate && (!place.isFreshSearch || isEmpty(it)) }
}
