package com.plainbrowser.ui.shell

import com.plainbrowser.core.browsercore.DarkPagesPage
import com.plainbrowser.core.browsercore.DarkPagesSuggestion
import com.plainbrowser.core.browsercore.DarkPagesSuggestionRecord
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.TabID
import kotlin.time.Duration

/**
 * One suggestion, from the moment it shows. It ends exactly once, by whichever comes first: an answer, its time, or the loss of its page, its place or its window.
 * Whatever comes after that does nothing.
 *
 * @property theme Dark or Light, never Off
 * @param answered how it ended
 */
class PageAppearanceOffer(val theme: PageAppearance, private val answered: (PageAppearanceCard.Outcome) -> Unit) {
    var isOpen = true
        private set
    /** Of the view that shows it: it leaves the screen. */
    internal var left: ((PageAppearanceCard.Outcome) -> Unit)? = null

    fun end(how: PageAppearanceCard.Outcome) {
        if (!isOpen) return
        isOpen = false
        val leaves = left
        left = null
        leaves?.invoke(how)
        answered(how)
    }
}

/**
 * When the suggestion of a page appearance shows (`darkPagesPageChanged` and what follows it in the iPhone's shell). A page that could be converted gets its moment a little
 * after it is there; at that moment everything has to hold, else the page gets no other one. What covers the page holds the moment until it is in front again.
 */
class PageAppearanceMoment(private val host: Host) {
    /**
     * The page on the screen.
     *
     * @property tab the same address may stand in two tabs, and of two profiles
     * @property document names the page that the engine judged; null while nobody has
     * @property theme what would be offered: Dark on a light page in dark colors, Light on a dark page in light colors
     * @property showsPost a post stands for the page
     */
    data class Page(
        val address: String?, val site: String?, val document: String?, val state: DarkPagesPage, val theme: PageAppearance, val isLoading: Boolean = false, val isPrivate: Boolean = false,
        val showsPost: Boolean = false, val hasDefault: Boolean = false, val tab: TabID? = null, val profile: ProfileID? = null,
    ) {
        override fun toString() = "Page"
    }

    interface Host {
        /** The answer so far. Setting it writes it down. */
        var record: DarkPagesSuggestionRecord
        val areSettingsLoaded: Boolean
        val isBarShowing: Boolean
        /** The keyboard, a sheet, the tabs, the reader, Find or a toast is up, or the window is not in front. */
        val isBusy: Boolean
        /** Messages, a side pane or a post lies over the page. */
        val isPageCovered: Boolean
        val isMenuOpen: Boolean
        /** @return takes it back */
        fun after(time: Duration, run: () -> Unit): () -> Unit
        /** @return false: it has no room, and was not seen */
        fun show(offer: PageAppearanceOffer): Boolean
        /** Use Dark or Use Light. */
        fun makeDefault(theme: PageAppearance)
    }

    private var page: Page? = null
    /** The one on the screen. */
    private var offer: PageAppearanceOffer? = null
    /** Whose moment is pending or held. */
    private var awaited: Page? = null
    private var cancel: (() -> Unit)? = null
    private var waitsForMenu = false

    /** Another page, or something of it changed. Null: no page is on the screen. A reload and any new load count as another page from their start. */
    fun changed(to: Page?) {
        val old = page
        page = to
        val isSame = old != null && to != null && old.tab == to.tab && old.profile == to.profile && old.isPrivate == to.isPrivate && old.address == to.address && old.document == to.document && old.showsPost == to.showsPost && !(to.isLoading && !old.isLoading)
        if (!isSame || to.state != DarkPagesPage.Available) gone()
        // Answered elsewhere, or the phone's colors changed: what it offers is no longer wanted.
        else if (to.hasDefault || to.theme != offer?.theme) withdraw()
        if (to?.state != DarkPagesPage.Available || to.showsPost || to.document == null || isSame && old.state == DarkPagesPage.Available) return
        schedule(to)
    }

    /** Something took the page's place for the person: the card goes unanswered, and its page's moment with it. */
    fun gone() {
        drop()
        if (!host.isPageCovered) awaited = null
        withdraw()
    }

    private fun withdraw() { offer?.end(PageAppearanceCard.Outcome.Hidden) }

    /** What covers the page came or went. */
    fun coverChanged() {
        if (host.isPageCovered) {
            withdraw()
            if (awaited != null) drop()
            return
        }
        if (cancel == null && !waitsForMenu) again()
    }

    fun menuClosed() {
        if (waitsForMenu) again()
    }

    private fun ended(outcome: PageAppearanceCard.Outcome, theme: PageAppearance) {
        offer = null
        when (outcome) {
            PageAppearanceCard.Outcome.TurnOn -> {
                host.record = host.record.answer(accepted = true)
                host.makeDefault(theme)
            }
            PageAppearanceCard.Outcome.NoThanks -> host.record = host.record.answer(accepted = false)
            PageAppearanceCard.Outcome.TimedOut, PageAppearanceCard.Outcome.Hidden -> {}
        }
    }

    private fun schedule(of: Page) {
        val site = of.site
        if (of.isPrivate || site == null || !host.record.let { it.state.mayShow(site, it.session) }) return
        drop()
        awaited = of
        cancel = host.after(FixedChoices.darkPagesSuggestionDelay) {
            cancel = null
            arrive(of)
        }
    }

    /** The awaited page gets its whole moment once more, if it is still the one on the screen. */
    private fun again() {
        waitsForMenu = false
        val of = awaited ?: return
        awaited = null
        page?.takeIf { it.document == of.document && it.state == DarkPagesPage.Available }?.let(::schedule)
    }

    private fun arrive(of: Page) {
        val now = page?.takeIf { it.document == of.document && it.site == of.site && !it.showsPost } ?: return
        // Not counted: the page gets its whole moment once it is in front.
        if (host.isPageCovered) return
        // The card would show behind an open menu.
        if (host.isMenuOpen) {
            waitsForMenu = true
            return
        }
        awaited = null
        val site = now.site ?: return
        val moment = DarkPagesSuggestion.Moment(
            now.state, now.isPrivate, settingsLoaded = host.areSettingsLoaded, isBarShowing = host.isBarShowing, isBusy = host.isBusy || now.isLoading, hasDefault = now.hasDefault,
        )
        val record = host.record
        if (!record.state.shouldShow(site, record.session, moment)) return
        val next = PageAppearanceOffer(now.theme) { ended(it, now.theme) }
        offer = next
        if (!host.show(next)) return next.end(PageAppearanceCard.Outcome.Hidden)
        // Counted the moment it shows: unanswered is ignored, however it goes.
        host.record = record.shown(site)
    }

    private fun drop() {
        cancel?.invoke()
        cancel = null
        waitsForMenu = false
    }
}
