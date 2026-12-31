package com.plainbrowser.app

import android.app.Activity
import android.content.Intent
import androidx.core.net.toUri
import com.plainbrowser.core.browsercore.AppLinkReturns
import com.plainbrowser.core.browsercore.AppLinkRules
import com.plainbrowser.core.browsercore.LinkSource
import com.plainbrowser.core.browsercore.SearchEngine
import com.plainbrowser.core.browsercore.TabID
import kotlin.time.TimeSource

/**
 * Links of the web that belong to an app of the phone (docs/plan/02, WE-041): the app opens them, as the phone does it by default. Main thread.
 *
 * @param start asks Android from this window. False: no app owns the link
 */
class AppLinks(clock: TimeSource, private val searchEngine: () -> SearchEngine?, private val start: (window: OpenWindow, link: String) -> Boolean = ::startApp) {
    private val returns = AppLinkReturns(clock)

    /** Tabs that were made for a link of another app and have no page yet, with the one that was in front before. */
    private val made = HashMap<TabID, TabID?>()

    enum class Arrival { App, Page, PageWithRedirects }

    /** A link that Plain is asked to open. The app gets it as it was sent. */
    fun arrives(link: String, source: LinkSource, isPrivate: Boolean, window: OpenWindow): Arrival = when {
        !AppLinkRules.asksFirst(source, link, searchEngine()) -> Arrival.Page
        // An app that Plain gave it to sends it back: the person wants it here.
        source == LinkSource.OtherApp && link in returns -> Arrival.Page
        opens(link, window) -> Arrival.App
        AppLinkRules.offersRedirects(source, isPrivate) -> Arrival.PageWithRedirects
        else -> Arrival.Page
    }

    fun opens(link: String, window: OpenWindow): Boolean = start(window, link).also { if (it) returns.took(link) }

    fun madeFor(tab: TabID, before: TabID?) { made[tab] = before }

    /** Asked once, as its page is made. */
    fun offersRedirects(tab: TabID) = tab in made

    /** The tab goes, or has a page of its own. @return the one that was in front before it */
    fun done(tab: TabID): TabID? = made.remove(tab)
}

/** Android's own way: no other browser takes the link, and of the apps that may have it Android takes one, as the person set it. */
private fun startApp(window: OpenWindow, link: String): Boolean = try {
    (window as Activity).startActivity(appIntent(link))
    true
    // No app: ActivityNotFoundException. An app that is closed to others, or gone since: SecurityException. A link too long to carry: a bare RuntimeException.
} catch (_: RuntimeException) { false }

internal fun appIntent(link: String): Intent =
    Intent(Intent.ACTION_VIEW, link.toUri().normalizeScheme()).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER)
