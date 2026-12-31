package com.plainbrowser.core.browsercore

// Page appearance and its one suggestion (DarkPagesRules.swift). How websites look, separate from Plain's own Appearance (System, Light,
// Dark), which only ever colors Plain. The engine darkens; these say what each site gets and whether to ask.

/** How a website is shown. */
enum class PageAppearance {
    /** As the site made it: a site with a light and a dark design follows Plain's colors. Plain changes nothing. */
    Off,
    /** The site's own dark design where it has one, Plain's darkening where it doesn't. */
    Dark,
    /** The site's own light design where it has one, Plain's lightening where it doesn't. */
    Light,
}

/** The default for every site, and the sites with a choice of their own. A value: each change answers with a new one. */
class PageAppearanceChoices(
    /** The default for every site that has no choice of its own; null until the user first picks one (it then behaves as Off). */
    val defaultAppearance: PageAppearance? = null,
    sites: Map<String, PageAppearance> = emptyMap(),
) {
    /** Each site's own choice (an exception to the default). A copy of what came in. */
    val sites: Map<String, PageAppearance> = java.util.Map.copyOf(sites)

    /** What [site] gets: its own choice, else the default. */
    fun appearance(site: String): PageAppearance = sites[site] ?: defaultAppearance ?: PageAppearance.Off

    /** Whether [site] has a choice of its own (the control says "This Site"). */
    fun hasOwnChoice(site: String): Boolean = site in sites

    /** What a pick from the control did. */
    sealed interface Outcome {
        /** The first pick ever: it became the default for every site. */
        data class BecameDefault(val previous: PageAppearance?) : Outcome
        /** It applies to this site only. */
        data object ThisSite : Outcome
    }

    /** The choices after a pick, and what the pick did. */
    data class Pick(val choices: PageAppearanceChoices, val outcome: Outcome) {
        override fun toString() = "Pick"
    }

    /**
     * A pick from the control on a page of [site]. The first pick ever becomes the default for every site. After that a pick is for this site
     * only; picking what the default already is clears the site's own choice, so it follows the default again.
     */
    fun choose(appearance: PageAppearance, site: String): Pick =
        if (defaultAppearance == null) Pick(PageAppearanceChoices(appearance, sites - site), Outcome.BecameDefault(null))
        else Pick(withSite(site, appearance, defaultAppearance), Outcome.ThisSite)

    /** Undoes a first pick that became the default: the default is [previous] again and the pick stays for [site] ("This Site Only"). */
    fun keepForThisSiteOnly(appearance: PageAppearance, site: String, previous: PageAppearance?): PageAppearanceChoices =
        withSite(site, appearance, previous)

    /**
     * "Use for All Sites": what the site [from] shows becomes the default. Every other site's own choice stays, even one that now matches: it
     * was the user's answer for that site, and it must survive the next change of the default.
     */
    fun useForAllSites(from: String): PageAppearanceChoices = PageAppearanceChoices(appearance(from), sites - from)

    /** These choices with [default], and [appearance] as [site]'s own where it differs from that. */
    private fun withSite(site: String, appearance: PageAppearance, default: PageAppearance?) =
        PageAppearanceChoices(default, if (appearance == (default ?: PageAppearance.Off)) sites - site else sites + (site to appearance))

    override fun equals(other: Any?): Boolean =
        other is PageAppearanceChoices && other.defaultAppearance == defaultAppearance && other.sites == sites

    override fun hashCode(): Int = 31 * defaultAppearance.hashCode() + sites.hashCode()
    override fun toString(): String = "PageAppearanceChoices($defaultAppearance, ${sites.size} sites)"
}

/**
 * The one suggestion to choose a page appearance: shown on a page that could use it until the user answers it. One answer covers both
 * directions. Kept through Clear History and Data: it records an answer, not browsing.
 */
sealed interface DarkPagesSuggestion {
    data object NeverAsked : DarkPagesSuggestion

    /** Shown and not answered (it left by itself, or something replaced it), last on [site] in app session [session]. */
    data class Ignored(val site: String, val session: Int) : DarkPagesSuggestion {
        override fun toString() = "Ignored"
    }

    /** No Thanks. */
    data object Declined : DarkPagesSuggestion

    /** Use Dark or Use Light, a default chosen in Settings, or a page appearance picked by hand. */
    data object Accepted : DarkPagesSuggestion

    /** The answer so far allows it on a page of [site] now. After being ignored, it waits for another site in a later session. */
    fun mayShow(site: String, session: Int): Boolean = when (this) {
        NeverAsked -> true
        is Ignored -> this.site != site && session > this.session
        Declined, Accepted -> false
    }

    /** It showed on [site]: until answered, it counts as ignored. */
    fun shown(site: String, session: Int): DarkPagesSuggestion = if (isAnswered) this else Ignored(site, session)

    val isAnswered: Boolean get() = this == Declined || this == Accepted

    /** Everything the shell knows when the suggestion's moment comes. */
    data class Moment(
        /** The page on screen: only Available asks. */
        val page: DarkPagesPage,
        val isPrivate: Boolean,
        /** The saved settings were read, so an answer saves over what the user really has. */
        val settingsLoaded: Boolean,
        /** The bar shows whole (not collapsed or hidden), so the card has the pill to sit by. */
        val isBarShowing: Boolean,
        /** The keyboard, a sheet, the gallery, a menu, the reader, Find, Messages or another toast is up. */
        val isBusy: Boolean,
        /** The user already chose how websites look (a default page appearance): nothing to ask. */
        val hasDefault: Boolean = false,
    )

    /** Whether the suggestion shows now on a page of [site]. Never in a private tab (the answer is app-wide and remembered). */
    fun shouldShow(site: String, session: Int, at: Moment): Boolean =
        at.page == DarkPagesPage.Available && !at.hasDefault && !at.isPrivate && at.settingsLoaded && at.isBarShowing && !at.isBusy &&
            mayShow(site, session)
}

/**
 * The suggestion as it is remembered (`DarkPagesSuggestionStore` in Swift, over its user defaults). Here a value: the settings of
 * :core:storage write it down (docs/plan/04, D8).
 */
data class DarkPagesSuggestionRecord(
    val state: DarkPagesSuggestion = DarkPagesSuggestion.NeverAsked,
    /** The app session the suggestion counts in: one per launch and per return from the background, counted across launches. */
    val session: Int = 0,
) {
    fun beginSession(): DarkPagesSuggestionRecord = copy(session = session + 1)

    /** It showed on [site] in this session. */
    fun shown(site: String): DarkPagesSuggestionRecord = copy(state = state.shown(site, session))

    /** An answer is final: once answered, nothing moves it back. */
    fun answer(accepted: Boolean): DarkPagesSuggestionRecord =
        if (state.isAnswered) this else copy(state = if (accepted) DarkPagesSuggestion.Accepted else DarkPagesSuggestion.Declined)
}
