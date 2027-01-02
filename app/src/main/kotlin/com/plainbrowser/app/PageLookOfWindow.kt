package com.plainbrowser.app

import com.plainbrowser.core.browsercore.ChromeState
import com.plainbrowser.core.browsercore.DarkPagesPage
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.SiteKey
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.PageState
import com.plainbrowser.ui.designsystem.Haptics
import com.plainbrowser.ui.shell.BrowserScreen
import com.plainbrowser.ui.shell.PageAppearanceMoment
import com.plainbrowser.ui.shell.PageAppearanceOffer
import kotlin.time.Duration

/**
 * Page appearance in one window: the choices that the person makes there, the fade to the new look, and the one suggestion. One for each [screen], which a change into or out
 * of private browsing replaces. Main thread.
 *
 * @param shown the tabs of the panes, from the left
 * @param hasOther something of Plain's that [screen] does not know lies over the page, or the window is not in front
 */
internal class PageLookOfWindow(
    private val looks: PageLooks, private val screen: BrowserScreen, private val shown: () -> List<EngineTab?>, private val hasOther: () -> Boolean,
) : PageAppearanceMoment.Host {
    private val moment = PageAppearanceMoment(this)
    private var page: PageAppearanceMoment.Page? = null

    /** What the bars show of it. */
    fun ChromeState.withLook(of: PageState?, address: String?): ChromeState {
        val look = looks.of(hostOf(address), isPrivate)
        return copy(darkPages = of?.shade?.page ?: DarkPagesPage.None, pageAppearance = look.current, pageAppearanceIsOwn = look.isOwn)
    }

    /** At each change of the bars. Null: no page is on the screen. */
    fun changed(tab: EngineTab?, profile: ProfileID?) {
        val state = tab?.state?.value
        val now = state?.let {
            PageAppearanceMoment.Page(
                it.address, SiteKey.site(hostOf(it.address)), it.shade.document, it.shade.page, it.shade.toward, it.isLoading, tab.isPrivate,
                hasDefault = looks.of(hostOf(it.address), tab.isPrivate).hasDefault, tab = tab.id, profile = profile,
            )
        }
        val old = page
        if (now == old) return
        page = now
        // A document that says for the first time what it is has not replaced another one.
        val isElsewhere = old?.tab != now?.tab || old?.address != now?.address || old?.document != null && old.document != now?.document || old?.isLoading == false && now?.isLoading == true
        if (isElsewhere) screen.pageFade.drop()
        moment.changed(now)
    }

    /** The window lost the keys for good, its screen goes, or the person chose by themselves. */
    fun gone() = moment.gone()
    fun close() {
        gone()
        screen.pageFade.drop()
    }

    fun coversChanged() { if (!screen.isMenuOpen) moment.menuClosed() }

    // --- Choices ---

    private fun hostOf(address: String?) = address?.let { PageOrigin.of(it).host }

    /** Each pane that shows [host]'s site. */
    private fun fade(host: String?) = LookChange { change ->
        val site = SiteKey.site(host)
        screen.pageFade.begin(shown().withIndex().filter { (_, tab) -> site != null && SiteKey.site(hostOf(tab?.state?.value?.address)) == site }.map { it.index }, change)
    }

    fun choose(pick: PageAppearance, host: String?, isPrivate: Boolean) {
        Signposter.event(Signposts.darkPagesToggle, pick)
        gone()
        looks.choose(pick, host, isPrivate, fade(host))
    }

    /** @return the new default */
    fun useForAllSites(host: String?): PageAppearance? {
        gone()
        return looks.useForAllSites(host, fade(host))?.also { Signposter.event(Signposts.darkPagesToggle, it) }
    }

    // --- The suggestion ---

    override var record by looks::record
    override val areSettingsLoaded get() = looks.areLoaded
    override val isBarShowing get() = screen.hasRoomForSuggestion
    override val isBusy get() = hasOther()
    /** With Messages and Post View, which are not there yet. */
    override val isPageCovered get() = false
    override val isMenuOpen get() = screen.isMenuOpen

    override fun after(time: Duration, run: () -> Unit): () -> Unit {
        val later = Runnable(run)
        screen.postDelayed(later, time.inWholeMilliseconds)
        return { screen.removeCallbacks(later) }
    }

    override fun show(offer: PageAppearanceOffer) = screen.suggest(offer)

    override fun makeDefault(theme: PageAppearance) {
        Signposter.event(Signposts.darkPagesSwitch, theme)
        Haptics.play(HapticKind.Selection)
        looks.makeDefault(theme, fade(hostOf(page?.address)))
    }
}
