package com.plainbrowser.engine.contentblocking

import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.SiteOverlay

/** The sites where a person switched something of the blocker, stored and private. One for the process. Any thread. */
class BlockingChoices(
    /** The sites where nothing is blocked. */
    val blockingOff: SiteOverlay,
    /** The sites where cookie banners are left alone. */
    val cookieBannersOff: SiteOverlay,
    /** The sites whose blocked page was opened anyway. */
    val openedPages: SiteOverlay,
) {
    /** Whether the person chose something for any site. */
    fun hasAny(isPrivate: Boolean) = blockingOff.hasAny(isPrivate) || cookieBannersOff.hasAny(isPrivate) || openedPages.hasAny(isPrivate)

    /** What holds on [page]. A page that nobody knows has no exception. */
    fun on(page: PageOrigin, isPrivate: Boolean) = SiteChoices(
        blocksContent = !blockingOff.contains(page.host, isPrivate),
        blocksCookieBanners = !cookieBannersOff.contains(page.host, isPrivate),
        opensAnyway = openedPages.contains(page.host, isPrivate),
    )

    /** At the end of the private session, and with Clear History and Data. */
    fun forgetPrivate() = listOf(blockingOff, cookieBannersOff, openedPages).forEach { it.forgetPrivate() }
}
