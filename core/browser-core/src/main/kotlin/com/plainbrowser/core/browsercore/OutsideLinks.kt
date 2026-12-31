package com.plainbrowser.core.browsercore

import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** What becomes of a link in a page that leads out of Plain (docs/plan/02, WE-016): the iPhone's `NavigationRules` and `AppLinkRules`, but that Android opens an `intent:`. */
object OutsideLinks {
    enum class Kind {
        /** http and https. */
        Web,
        /** The page view's own: about, blob, data, a view of the source. */
        InPage,
        /** Mail, messages, phone: a tap opens it at once. Each only fills in what the person then sends or calls. */
        Direct,
        /** Android's own link to an app, which may name a web page for a phone without that app. */
        Intent,
        /** Plain's own. */
        Own,
        /** Any other app's. */
        Other,
    }

    sealed interface Action {
        data object Ignore : Action
        /** At once, with no question. */
        data object Open : Action
        /** @param fallback the page that loads if the person says no or no app takes it */
        data class Ask(val fallback: String?) : Action {
            override fun toString() = "Ask, ${if (fallback == null) "no page" else "with a page"}"
        }
        /** One of Plain's own links: the shell does what it says. */
        data object Own : Action
    }

    private val inPage = setOf("", "about", "blob", "data", "view-source")
    private val direct = setOf("mailto", "sms", "smsto", "tel")
    private const val OWN = "plainbrowser"

    fun kind(address: String): Kind {
        val scheme = address.substringBefore(':', "").lowercase()
        return when {
            scheme == "https" || scheme == "http" -> Kind.Web
            scheme in inPage -> Kind.InPage
            scheme in direct -> Kind.Direct
            scheme == "intent" -> Kind.Intent
            scheme == OWN || scheme.startsWith("$OWN.") -> Kind.Own
            else -> Kind.Other
        }
    }

    /**
     * @param isTapped the person started it, also by a service that reads the screen aloud
     * @param isRealTap a finger or a key was seen. Only that opens anything without a question, or loads a page in place of an app
     */
    fun action(address: String, isTapped: Boolean, isRealTap: Boolean, isMainFrame: Boolean): Action {
        // A frame in the page asks for nothing without a tap.
        val mayAsk = isTapped || isMainFrame
        return when (kind(address)) {
            Kind.Web, Kind.InPage -> Action.Ignore
            Kind.Own -> if (isRealTap) Action.Own else Action.Ignore
            Kind.Direct -> if (isRealTap) Action.Open else if (mayAsk) Action.Ask(null) else Action.Ignore
            Kind.Intent -> if (mayAsk) Action.Ask(if (isRealTap) fallback(address) else null) else Action.Ignore
            Kind.Other -> if (mayAsk) Action.Ask(null) else Action.Ignore
        }
    }

    /** The web page that an `intent:` names for a phone without the app: http or https, with a host. */
    fun fallback(intent: String): String? {
        val mark = intent.indexOf('#')
        if (mark < 0 || kind(intent) != Kind.Intent) return null
        val said = intent.substring(mark + 1).split(';').firstOrNull { it.startsWith(FALLBACK) } ?: return null
        val address = percentDecoded(said.removePrefix(FALLBACK)) ?: return null
        return address.takeIf { WebAddress.of(it)?.run { isWeb && !encodedHost.isNullOrEmpty() } == true }
    }

    private const val FALLBACK = "S.browser_fallback_url="
}

/** What one tab's pages may still ask of other apps. Main thread. */
class OutsideGate(private val clock: TimeSource) {
    private var tap: TimeMark? = null
    private var isDeclined = false
    private var hasToldFailure = false

    /** A finger went down and up in one place, or a key that opens a link. */
    fun tapped() { tap = clock.markNow() }

    val isRealTap get() = tap?.let { it.elapsedNow() <= FixedChoices.tapWindow } == true

    /** One tap opens one thing: a script cannot ride it to a second. */
    fun spend() { tap = null }

    /** The tap opened a window, and what comes first in that is what was tapped. Its time goes on. */
    fun handOn(to: OutsideGate) {
        to.tap = tap
        spend()
    }

    /** Counts the question if it may be asked: after a no only a tap may, and never more than a few at once. @param asked the tab's own count */
    fun mayAsk(isTapped: Boolean, asked: RateLimiter): Boolean {
        if (isDeclined && !isTapped) return false
        return asked.allows()
    }

    fun declined() { isDeclined = true }

    /** The person went somewhere: a tap or something in Plain, never a script. */
    fun wentOn() { isDeclined = false }

    /** Another page is there. */
    fun committed() { hasToldFailure = false }

    /** True once for a page: "Couldn't open this link". */
    fun tellsFailure() = !hasToldFailure.also { hasToldFailure = true }
}
