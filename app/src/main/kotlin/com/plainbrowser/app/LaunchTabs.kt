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
