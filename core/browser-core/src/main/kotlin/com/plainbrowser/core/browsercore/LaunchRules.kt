package com.plainbrowser.core.browsercore

import kotlin.time.Instant

/**
 * What a window showed when the app last left the front, kept for the next launch so its first frame can show the same page before the
 * database and the web view are back. Small: it is read before the first frame.
 */
data class LaunchHint(
    /** The tab on screen. Launch shows its picture only if the restored session selects it. */
    val tabID: TabID,
    /** The window that showed it. */
    val windowID: WindowID,
    /** The page's picture, a file beside the thumbnails. A new name for each save, so a hint always names the picture written for it. */
    val picture: String = "",
    val url: String,
    /** When the app left the front. */
    val leftAt: Instant,
    /** The bar as it rested over the page, so the first frame's buttons are the ones the restored page gets and nothing in it moves. */
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    /** Open page tabs besides this one (the rules' `others`). */
    val others: Int = 0,
    /** The page was not secure (http, or a certificate the user bypassed). */
    val notSecure: Boolean = false,
) {
    override fun toString() = "LaunchHint"

    /** The bar over the page, until the stored tabs are read. */
    val chromeState get() = ChromeState(hasTab = true, hasPage = true, canGoBack = canGoBack, canGoForward = canGoForward, others = others, listCount = others + 1)
}

/** What the screen opens to (docs/state-rules.md, "Launch and return"). [label] is the name in the launch trace, as on the iPhone. */
enum class OpeningScreen(val label: String) {
    /** Search first, keyboard up: there is no tab to go back to. */
    Search("search"),
    /** The last tab, exactly as it was: bar resting, no keyboard. */
    LastTab("lastTab"),
    /**
     * A fresh search, keyboard up, over the last tab, which shows behind it under frosted paper; swipe down or tap outside to get back to it.
     */
    SearchOverLastTab("searchOverLastTab"),
}

/** When Plain opens to the last tab and when to a fresh search over it. */
object LaunchRules {
    /**
     * A cold launch. [hint] is what the window showed when the app left; [now] the launch time. A link from another app is opened by the
     * caller instead and never asks.
     */
    fun opening(hint: LaunchHint?, now: Instant): OpeningScreen = when {
        hint == null -> OpeningScreen.Search
        isLongAway(hint.leftAt, now) -> OpeningScreen.SearchOverLastTab
        else -> OpeningScreen.LastTab
    }

    /**
     * A return from the background with the app still running. Short absences change nothing; a long one opens a fresh search over the page
     * on screen, unless the user is in the middle of something (the gallery, a sheet, the search field) or the page is busy (media,
     * fullscreen, a download).
     */
    fun onReturn(awayFrom: Instant, now: Instant, showsPage: Boolean, isOccupied: Boolean): OpeningScreen? = when {
        isOccupied || !isLongAway(awayFrom, now) -> null
        showsPage -> OpeningScreen.SearchOverLastTab
        else -> OpeningScreen.Search
    }

    /** Away for at least `FixedChoices.freshSearchAfter`. A clock that went backwards counts as a short absence. */
    fun isLongAway(since: Instant, now: Instant): Boolean = now - since >= FixedChoices.freshSearchAfter
}
