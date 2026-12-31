package com.plainbrowser.core.browsercore

import kotlin.math.abs
import kotlin.time.Duration

// Frameless mode's rules as plain values (BrowserCore/FramelessRules.swift; docs/plan/03, 2.9.2): the page alone on screen, with nothing of Plain's
// around it. The shell describes the state it is in and applies the answer; every "may it show, may it stay" is decided here. A moment is the time
// since the phone started, its sleep counted (`SystemClock.elapsedRealtimeNanos`), as iOS's continuous clock does.

/**
 * The site a page is on, for a question that names none and for a push under way.
 *
 * With no address on screen, another site must never pass for the one that asks, so this is the full origin. Only two differences are forgiven, since
 * sites make them between their own pages: a leading `www.`, and the move from http to https.
 */
@ConsistentCopyVisibility
data class FramelessOrigin private constructor(private val isSecure: Boolean, private val host: String, private val port: Int) {
    override fun toString() = "FramelessOrigin"

    /** Whether [url] is still the site this origin was noted on. */
    fun covers(url: String?): Boolean {
        val other = of(url) ?: return false
        if (other.host != host) return false
        if (other.isSecure == isSecure) return other.port == port
        // The upgrade, between the schemes' own ports only.
        return !isSecure && port == HTTP_PORT && other.port == HTTPS_PORT
    }

    companion object {
        private const val HTTP_PORT = 80
        private const val HTTPS_PORT = 443
        private const val LAST_PORT = 65535

        /** Null for anything that is not a web page with a host. */
        fun of(url: String?): FramelessOrigin? {
            val address = addressWithHost(url ?: return null)?.takeIf { it.isWeb } ?: return null
            val isSecure = address.hasScheme("https")
            val name = (address.host ?: return null).lowercase()
            val host = if (name.length > 4) name.removePrefix("www.") else name
            return FramelessOrigin(isSecure, host, address.port?.toInt() ?: if (isSecure) HTTPS_PORT else HTTP_PORT)
        }

        /** Null for an address without a host, or with a port that is none. A backslash is a slash, as the web engines read it. */
        internal fun addressWithHost(url: String): WebAddress? {
            val address = WebAddress.of(url.replace('\\', '/')) ?: return null
            val scheme = address.scheme ?: return null
            val host = address.encodedHost
            if (host.isNullOrEmpty()) return null
            val port = address.origin().substring("$scheme://$host".length).trim(':', '/')
            return address.takeIf { port.isEmpty() || (address.port ?: return null) <= LAST_PORT }
        }
    }
}

/** Why frameless ended (the `frameless.leave` signpost): the person's doing, all of them. The page never ends it. */
enum class FramelessEnd(val signpost: String) {
    /** The person tapped the bottom edge. */
    Edge("edge"),

    /** Escape on a keyboard. */
    Escape("escape"),

    /** TalkBack or Switch Access turned on. */
    Accessibility("accessibility"),
}

/** What needs the bars for a while and then is over: they go again by themselves, on whatever page is there by then. */
enum class FramelessPause(val signpost: String) {
    /** A question of the page's that needs the address. */
    Question("question"),

    /** Typing in the page: the address says for whom. */
    Field("field"),

    /** The reader, whose way out is in the bar. */
    Reader("reader"),

    /** No web page to be alone with: Start, one that failed or crashed, or one that asks to send a form again. */
    Page("page"),

    /** One of Plain's screens is there, or was asked for. */
    Screen("screen"),

    /** A split or the side pane. */
    Panes("panes"),
}

/** What becomes of frameless in the state the window is in. */
sealed interface FramelessOutcome {
    data object Stay : FramelessOutcome

    data class Pause(val cause: FramelessPause) : FramelessOutcome

    data class End(val end: FramelessEnd) : FramelessOutcome
}

/** The window as frameless sees it. */
data class FramelessState(
    /** The page's address: the committed one, or the one a load is about to show. */
    val url: String? = null,
    val condition: PageCondition = PageCondition.Loaded,
    /** The page has drawn something, whatever of it still loads. */
    val hasDrawn: Boolean = true,
    /** The keyboard is on screen for the page. */
    val isKeyboardUp: Boolean = false,
    /** The person is in a field of the page. A page that only put the focus there itself has nobody typing. */
    val isInPageField: Boolean = false,
    /**
     * Plain has something of its own over or instead of the page: the address field, item picking, the switcher, Messages, the post viewer, Post
     * View.
     */
    val isCovered: Boolean = false,
    /** Find on Page, which has a bar of its own. */
    val isFindOpen: Boolean = false,
    val isReaderOpen: Boolean = false,
    /** A question that needs the address waits for its answer. */
    val hasOpenQuestion: Boolean = false,
    /** Two things are on screen: a split, or the side pane. */
    val hasOtherPane: Boolean = false,
    /** TalkBack or Switch Access, which need the bar's buttons. */
    val usesAssistiveTech: Boolean = false,
    /** The window is active, and no other window of Plain's lies over it (the private lock, an update intro). */
    val isInFront: Boolean = true,
) {
    override fun toString() = "FramelessState"

    internal val isWebPage: Boolean get() = FramelessOrigin.of(url) != null
}

/** A page a question comes from, or the one on screen. */
data class FramelessPage(val tab: TabID, val origin: FramelessOrigin?) {
    override fun toString() = "FramelessPage"
}

object FramelessRules {
    /**
     * Whether the person may go frameless, by whichever way: any web page on screen with nothing in the way, short or long, loading or not, and
     * wherever the bar is. Asking for it says more than a field with the focus and no keyboard up.
     */
    fun mayHide(state: FramelessState): Boolean =
        state.isInFront && !state.isFindOpen && state.isWebPage && outcome(state, state.isKeyboardUp) == FramelessOutcome.Stay

    /** Whether the bars may go again by themselves: there is something to see once they are gone. */
    fun mayReturn(state: FramelessState): Boolean =
        mayHide(state) && outcome(state) == FramelessOutcome.Stay && (state.condition == PageCondition.Loaded || state.hasDrawn)

    /**
     * What becomes of frameless. Another site, another tab, a load and Find are no reason for anything, and where the bar is does not matter:
     * frameless holds it away.
     */
    fun outcome(state: FramelessState): FramelessOutcome = outcome(state, isTyping = state.isKeyboardUp || state.isInPageField)

    private fun outcome(state: FramelessState, isTyping: Boolean): FramelessOutcome {
        // A link's new tab has no address before its first page is there.
        val hasPage = state.condition == PageCondition.Loading || state.condition == PageCondition.Loaded && state.isWebPage
        return when {
            state.usesAssistiveTech -> FramelessOutcome.End(FramelessEnd.Accessibility)
            !hasPage -> FramelessOutcome.Pause(FramelessPause.Page)
            state.isCovered -> FramelessOutcome.Pause(FramelessPause.Screen)
            state.hasOtherPane -> FramelessOutcome.Pause(FramelessPause.Panes)
            state.hasOpenQuestion -> FramelessOutcome.Pause(FramelessPause.Question)
            isTyping -> FramelessOutcome.Pause(FramelessPause.Field)
            state.isReaderOpen -> FramelessOutcome.Pause(FramelessPause.Reader)
            else -> FramelessOutcome.Stay
        }
    }

    /** Whether a question asked in the name of [site] says whose it is: its host can be read. */
    fun namesItsSite(site: String): Boolean = FramelessOrigin.addressWithHost(site) != null

    /**
     * Whether a question that names no site may be asked over the page on screen, whose address then says whose it is. Where the bars are away:
     * only the page's own, with no sheet over it. With the bars here it is asked, as it always was.
     */
    fun mayAsk(from: FramelessPage, over: FramelessPage?, barsAreAway: Boolean, isUnderSheet: Boolean): Boolean =
        !barsAreAway || mayWarn(from.tab, over?.tab, barsAreAway = true, isUnderSheet = isUnderSheet) && from.origin == over?.origin

    /**
     * Whether the certificate warning may be asked. It names its own host, where the load was going, so the address on screen is not compared.
     * Where the bars are away: only in the tab on screen, with no sheet over it, or the bars that come back would show another page's address under
     * it.
     */
    fun mayWarn(of: TabID, over: TabID?, barsAreAway: Boolean, isUnderSheet: Boolean): Boolean = !barsAreAway || of == over && !isUnderSheet

    /** Whether a push begun on the origin [from] is still one: the same site, and controls that may go. */
    fun pushGoesOn(state: FramelessState, from: FramelessOrigin): Boolean = from.covers(state.url) && mayHide(state)
}

/** Whether a page is quiet enough to be alone again: two good looks in a row, with the page where it was. */
class FramelessQuiet {
    private var last: Double? = null

    /** [offset]: where the page is scrolled to; null while something is still going on. */
    fun look(offset: Double?): Boolean {
        val isQuiet = offset != null && offset == last
        last = offset
        return isQuiet
    }
}

/**
 * Whether the person used the bars while they are here for a while, which means that they stay. The input that closes the reader is no use of them,
 * and it is the newest there is.
 */
class FramelessControlUse {
    var happened = false
        private set
    private var beforeNewest = false
    private var newest: Long? = null

    /** A touch on them; the event's time [at] tells one touch from the next, which several watchers report. */
    fun touched(at: Long) {
        if (at == newest) return
        newest = at
        beforeNewest = happened
        happened = true
    }

    fun keyPressed() {
        beforeNewest = happened
    }

    fun forgiveNewest() {
        happened = beforeNewest
    }

    companion object {
        /**
         * Whether a touch on the bars counts while they are here for [cause] (null: the page is quiet and they are about to go). Only where the
         * page could be alone (`frameless(sawControlTouch:)` in the iPhone's shell).
         */
        fun counts(cause: FramelessPause?): Boolean = when (cause) {
            null, FramelessPause.Field, FramelessPause.Question, FramelessPause.Reader -> true
            FramelessPause.Page, FramelessPause.Screen, FramelessPause.Panes -> false
        }
    }
}

/**
 * A push of the address off its own edge: from where the bar was, and back there if it is given up.
 *
 * @property start where the bar was as the finger took it: how collapsed at the bottom, or how much of a top bar was away
 * @property end where it is off the screen
 * @property length the travel that moves it by 1
 * @property distance from this travel on, letting go hides the controls
 */
@ConsistentCopyVisibility
data class FramelessPush private constructor(val start: Double, val end: Double, val length: Double, val distance: Double) {
    /** The bar under a finger that went [travel] toward the edge. */
    fun place(travel: Double): Double = swiftMin(end, start + swiftMax(0.0, travel) / length)

    /** Whether the address, pushed [travel] and let go at [speed] that way, goes on into frameless. */
    fun enters(travel: Double, speed: Double): Boolean =
        if (abs(speed) >= FixedChoices.framelessPushFlick) speed > 0 && travel > 0 else travel >= distance

    companion object {
        /**
         * @param room for the small pill and the slim band, the way from where the finger landed to the edge; on Android to the system's own strip
         * there,
         *   which takes the finger's touches. Null for the whole bar, which always has enough.
         */
        operator fun invoke(from: Double, to: Double, length: Double, room: Double? = null): FramelessPush {
            val share = (room ?: Double.POSITIVE_INFINITY) * FixedChoices.framelessPushRoomShare
            val distance = swiftMin(FixedChoices.framelessPushDistance, swiftMax(FixedChoices.framelessPushLeast, share))
            return FramelessPush(start = from, end = to, length = swiftMax(1.0, length), distance = distance)
        }

        /** With less [room] than the shortest push needs none begins: it could never be let go past its line. */
        fun mayBegin(room: Double?): Boolean = room == null || room >= FixedChoices.framelessPushLeast
    }
}

/** How often one page brought the bars back lately. */
class FramelessPauses {
    private var times = emptyList<Duration>()

    /** One more, at [now]. Where it is one too many, the bars stay at least until the moment this answers. */
    fun another(now: Duration): Duration? {
        val window = FixedChoices.framelessPauseWindow
        times = times.filter { it + window > now } + now
        if (times.size < FixedChoices.framelessPauseLimit) return null
        return times[times.size - FixedChoices.framelessPauseLimit] + window
    }
}

/**
 * Whether the hint about the way back is done for good: it shows on each entry until the person has come back by the bottom edge once, in an entry
 * where the hint was on screen long enough to be read. A tap on the edge before that may be an accident. Its × closes it for that time only.
 *
 * A value that the storage of this device keeps; iOS reads and writes its defaults here.
 */
data class FramelessHintRecord(val isLearned: Boolean = false) {
    val mayShow: Boolean get() = !isLearned

    /** The bars are back, by [end]. [wasRead]: the hint was up in this entry, for its reading time. */
    fun cameBack(end: FramelessEnd, wasRead: Boolean): FramelessHintRecord =
        if (end == FramelessEnd.Edge && wasRead) FramelessHintRecord(isLearned = true) else this

    companion object {
        /** Whether a hint that was up for [shownFor] could be read; null: it never showed in this entry. */
        fun wasRead(shownFor: Duration?): Boolean = shownFor != null && shownFor >= FixedChoices.framelessHintRead
    }
}
