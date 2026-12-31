package com.plainbrowser.core.browsercore

import java.util.UUID
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Where a link that Plain is asked to open came from (the iPhone's `LinkSource`). It decides whether the link's app is asked first. */
sealed interface LinkSource {
    /** Another app or a notification. */
    data object OtherApp : LinkSource

    /** A widget, a shortcut, the search of the phone: the person asked for Plain. */
    data object System : LinkSource

    /** A bubble in Messages. The two say where Back returns to; the caller keeps them. */
    data class Chat(val conversation: String, val message: String) : LinkSource {
        override fun toString() = "Chat"
    }

    /** Site Comments. */
    data object Comments : LinkSource

    /** A carrier's page, from Packages. */
    data object Packages : LinkSource

    /** Open in App on a post's card. A tap on the card opens Plain's own frame and does not come here. */
    data object Card : LinkSource

    /** A tapped link that leaves a post's frame, in the frame's own tab. */
    data class FrameExit(val tab: UUID) : LinkSource
}

/** Web links that belong to an app (docs/plan/02, WE-041): the iPhone's `AppLinkRules`. What leads out of the web altogether is in [OutsideLinks]. */
object AppLinkRules {
    /** Whether Android is asked for the link's app before a tab is made. */
    fun asksFirst(source: LinkSource, link: String, searchEngine: SearchEngine?): Boolean = source != LinkSource.System && mayBelongToAnApp(link, searchEngine)

    /**
     * Whether Android is asked before a page's own navigation goes on. On the iPhone WebKit decides this, by the same rule: the person started it, and it leads to
     * another host. A private page's link counts too.
     *
     * @param page the address of the page that is there, null in a new window
     * @param isPersons the engine saw a gesture, and Plain a finger or a key
     */
    fun asksForTapped(link: String, page: String?, isPersons: Boolean, searchEngine: SearchEngine?): Boolean =
        isPersons && (page == null || host(page) != host(link)) && mayBelongToAnApp(link, searchEngine)

    /** Whether the redirects of a load that Plain starts for this link are offered to apps. In a private tab never. */
    fun offersRedirects(source: LinkSource, isPrivate: Boolean): Boolean = source != LinkSource.System && source != LinkSource.Card && !isPrivate

    /** Not Plain's own site, and not what the person looks for in the search engine: Google's app claims google.com, and a search stays in Plain. */
    private fun mayBelongToAnApp(link: String, searchEngine: SearchEngine?): Boolean {
        val host = host(link) ?: return false
        return !isPlainHost(host) && !(searchEngine != null && isSearchPage(link, searchEngine))
    }

    fun isPlainHost(host: String): Boolean = host.lowercase().removeSuffix(".").let { it == PLAIN || it.endsWith(".$PLAIN") }

    /** The page of results, or the home page: the host of the template, `www.` aside, with no path. */
    fun isSearchPage(address: String, engine: SearchEngine): Boolean {
        if (engine.queryInResults(address) != null) return true
        val home = host(engine.template.replace(SearchEngine.PLACEHOLDER, "q")) ?: return false
        val page = WebAddress.of(address) ?: return false
        return host(address)?.removePrefix("www.") == home.removePrefix("www.") && (page.path.isEmpty() || page.path == "/")
    }

    /** Null for what is no web page. */
    internal fun host(address: String): String? = PageOrigin.of(address).host?.lowercase()

    private val PLAIN = FixedChoices.messagesProdWebHost
}

/**
 * The redirects of one load that Plain started for a link from outside. Each new address is offered to apps once, at most [FixedChoices.appLinkRedirectChecks] of them,
 * until the page is there, the load fails or is stopped, the person touches the page, another load starts or a hop is no GET.
 *
 * @param first where the load starts: its app was asked before the tab was made
 * @param closesTab the tab was made for this link and goes when an app takes a hop. A post's frame stays
 */
class AppLinkRedirects(first: String, val closesTab: Boolean) {
    enum class Hop {
        /** The navigation waits until the app has answered. */
        Ask,
        /** Asked already: it goes on. */
        Pass,
        /** Over: it goes on, and nothing after it is asked about. */
        End,
    }

    private val asked = hashSetOf(first)
    var isOpen = true
        private set

    /** @param isSameLoad a redirect of the load that this was made for, not a script's or a person's next one */
    fun hop(address: String, method: String?, isSameLoad: Boolean): Hop {
        // A form is never sent again as an address, and what follows it is its answer.
        if (!isOpen || !isSameLoad || !(method ?: "GET").equals("GET", ignoreCase = true)) return over()
        if (address in asked) return Hop.Pass
        // The first is in there too.
        if (asked.size > FixedChoices.appLinkRedirectChecks) return over()
        asked += address
        return Hop.Ask
    }

    fun end() { isOpen = false }

    private fun over(): Hop {
        end()
        return Hop.End
    }
}

/**
 * The hosts that an app took in the last [FixedChoices.appLinkReturnWindow], in memory alone. A link from another app to one of them loads in Plain: there the person
 * chose the browser. By host, because an app changes the rest of the address on its way back. Main thread.
 */
class AppLinkReturns(private val clock: TimeSource) {
    private val taken = HashMap<String, TimeMark>()

    fun took(link: String) {
        val host = AppLinkRules.host(link) ?: return
        taken.values.removeAll { !isFresh(it) }
        taken[host] = clock.markNow()
    }

    operator fun contains(link: String): Boolean = taken[AppLinkRules.host(link)]?.let(::isFresh) == true

    private fun isFresh(mark: TimeMark) = mark.elapsedNow() < FixedChoices.appLinkReturnWindow
}
