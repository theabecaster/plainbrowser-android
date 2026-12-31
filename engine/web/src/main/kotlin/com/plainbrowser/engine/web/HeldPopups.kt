package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FaviconRules
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PagePopups
import com.plainbrowser.core.browsercore.popupsOpenedPerTab
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.engine.web.scripts.FrameDocument
import com.plainbrowser.engine.web.scripts.HeldPopup
import kotlin.time.TimeSource

/** The sites that may open pop-ups by themselves, as the tab has them. A site is a host in small letters without `www.` in front. */
interface PopupSites {
    operator fun contains(site: String): Boolean
    fun set(site: String, isAllowed: Boolean)
}

/** What a tab remembers of pop-ups for as long as it lives: a view that is made anew begins no new count. */
internal class TabPopups(/** A page opened this tab without a tap, or one that was opened so did. It never opens one by itself in turn. */ val isByItself: Boolean = false) {
    /** So many did its pages open by themselves. */
    var opened = 0
        private set
    val mayOpen get() = !isByItself && opened < FixedChoices.popupsOpenedPerTab

    fun opens() { opened++ }
}

/** What the shell says about a pop-up that was held back. It speaks for that one alone, also when others come later. Main thread. */
interface PopupNotice {
    /** For its words: `PagePopups.notice`. */
    val count: Int
    val site: String

    /** The site is not allowed yet. */
    val offersAllow: Boolean

    /** @return false: its page is gone, or was left, and nothing opens */
    fun open(): Boolean

    /** Remembers the site too. */
    fun allow(): Boolean
}

/**
 * The pop-ups that one view's pages wanted to open without a tap (docs/plan/02, 2.17). The engine has refused them all; what opens is a new tab that Plain loads.
 * So only one of the main frame can be opened, since nobody knows what a frame may do, and no `blob:`, which lives in its page. Main thread.
 *
 * @param tab null for a view that has none
 * @param shows puts the notice on the screen. Null: it has no place there. Otherwise what takes it away again, and only this one: the new notice is there before the
 *   old one is told to leave
 */
internal class HeldPopups(
    clock: TimeSource, private val tab: () -> TabPopups?, private val sites: () -> PopupSites, private val isShown: () -> Boolean,
    private val shows: (PopupNotice) -> (() -> Unit)?, private val opens: (address: String, isByItself: Boolean) -> Unit,
) {
    private class Page(val document: FrameDocument) {
        val site = FaviconRules.siteKey(document.origin)
        val popups = PagePopups()
    }

    private inner class Notice(override val count: Int, override val site: String, private val address: String) : PopupNotice {
        var takeAway = {}
        override val offersAllow = site !in sites()

        override fun open(): Boolean {
            if (notice !== this) return false
            notice = null
            Signposter.event(Signposts.popupOpen)
            opens(address, false)
            return true
        }

        override fun allow(): Boolean {
            if (notice !== this) return false
            sites().set(site, true)
            return open()
        }
    }

    private enum class Did { Open, Tell, NotShow, Hold }

    private val start = clock.markNow()
    private var page: Page? = null
    private var notice: Notice? = null

    /** So many did the page that is there want, frames and all. */
    val held get() = page?.popups?.held ?: 0

    fun heldBack(document: FrameDocument, popup: HeldPopup) {
        val page = page ?: return
        val site = page.site ?: return
        if (document.isMainFrame && document !== page.document) return
        val canOpen = document.isMainFrame && !popup.url.startsWith("blob:", ignoreCase = true)
        // Plain asks for the address itself, and another site would take that for the person's own wish. So there it takes the person.
        val isAllowed = canOpen && isShown() && tab()?.mayOpen == true && site in sites() && FaviconRules.siteKey(popup.url) == site
        when (val outcome = page.popups.refused(isAllowed, start.elapsedNow())) {
            PagePopups.Outcome.Open -> {
                tab()?.opens()
                Signposter.event(Signposts.popupHeld, Did.Open)
                opens(popup.url, true)
            }
            is PagePopups.Outcome.Tell -> {
                val isTold = canOpen && isShown() && tell(page, Notice(outcome.count, site, popup.url))
                Signposter.event(Signposts.popupHeld, if (isTold) Did.Tell else Did.NotShow)
            }
            is PagePopups.Outcome.Hold -> Signposter.event(Signposts.popupHeld, Did.Hold)
            PagePopups.Outcome.Drop -> Unit
        }
    }

    private fun tell(page: Page, new: Notice): Boolean {
        val takeAway = shows(new) ?: return false
        drop()
        new.takeAway = takeAway
        notice = new
        page.popups.didTell()
        return true
    }

    /** A finger or a key in the page. */
    fun tapped() { page?.popups?.userTapped(start.elapsedNow()) }

    /** A document is there. A move inside the page brings none. */
    fun began(document: FrameDocument) {
        if (!document.isMainFrame) return
        drop()
        page = Page(document)
    }

    fun ended(document: FrameDocument) { if (document === page?.document) pageHasGone() }

    /** Its process ended, or its view goes. */
    fun pageHasGone() {
        drop()
        page = null
    }

    /** The person sees the page no more. What it held is not brought back when they do. */
    fun disappeared() = drop()

    private fun drop() {
        val old = notice ?: return
        notice = null
        old.takeAway()
    }
}
