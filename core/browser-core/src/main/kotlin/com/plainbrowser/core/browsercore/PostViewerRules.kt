package com.plainbrowser.core.browsercore

import java.util.UUID
import kotlin.time.Duration

// The post viewer's rules (BrowserCore/PostViewer/PostViewerRules.swift): a card's tap opens its post in a viewer over the chat, not in a new tab.
// The viewer's page becomes a tab only when the user asks ("Open as Tab"), and then without a reload. A moment is the time since the phone started,
// its sleep counted.

/** Where the viewer sits (docs/state-rules.md, "The post viewer"). */
enum class PostViewerPlacement {
    /** Over Messages' full window: the viewer is the screen, and zooms from the card. */
    OverMessages,

    /** Messages is in the side pane: the viewer takes the page area beside it, and the chat stays. */
    PageArea;

    companion object {
        fun of(messagesInSidePane: Boolean): PostViewerPlacement = if (messagesInSidePane) PageArea else OverMessages
    }
}

/** The viewer's life. One viewer per window. */
enum class PostViewerPhase {
    Closed,

    /** The zoom from the card runs; the page loads under it. */
    Opening,
    Shown,

    /** The zoom back to the card runs (a button's, or a swipe down under the finger). */
    Closing,
}

/** One card's post, as the viewer knows it: the message it came from and its address. */
data class PostViewerKey(val message: UUID, val url: String) {
    override fun toString() = "PostViewerKey"
}

/** What an open does with the pages the viewer holds. */
sealed interface PostViewerOpen {
    /** The warm page is this post's: it shows again as it was, with no load. */
    data object ReuseWarm : PostViewerOpen

    /** A new page loads. [dropsWarm]: a warm page (another post's, or this one's past its time) goes first. */
    data class Load(val dropsWarm: Boolean) : PostViewerOpen

    /** A viewer is already opening or closing, or shows this very post: nothing happens. */
    data object Refused : PostViewerOpen

    /** Another post shows (the page area, beside the chat): its page goes and this one loads. */
    data object Replace : PostViewerOpen
}

/** The viewer's state on one window: its phase, the post it shows and the one kept warm after a close. At most one page shows and one more waits. */
class PostViewerState {
    var phase = PostViewerPhase.Closed
        private set

    /** The post on screen (opening, shown or closing). */
    var shown: PostViewerKey? = null
        private set

    /** The post closed last, its page kept alive and paused until [warmUntil]. */
    var warm: PostViewerKey? = null
        private set
    var warmUntil: Duration? = null
        private set

    /** A card was tapped. */
    fun open(key: PostViewerKey, now: Duration): PostViewerOpen {
        when (phase) {
            PostViewerPhase.Opening, PostViewerPhase.Closing -> return PostViewerOpen.Refused
            PostViewerPhase.Shown -> {
                if (shown == key) return PostViewerOpen.Refused
                shown = key
                phase = PostViewerPhase.Opening
                return PostViewerOpen.Replace
            }
            PostViewerPhase.Closed -> {
                // A warm page past its time whose end has not run yet is released by this open.
                val hadWarm = warm != null
                expire(now)
                val isWarm = warm == key
                dropWarm()
                shown = key
                phase = PostViewerPhase.Opening
                return if (isWarm) PostViewerOpen.ReuseWarm else PostViewerOpen.Load(dropsWarm = hadWarm)
            }
        }
    }

    /** The opening zoom [landed], or was turned back to the card: that closes it, and the page that had begun to load is not kept. */
    fun openEnded(landed: Boolean) {
        if (phase != PostViewerPhase.Opening) return
        phase = if (landed) PostViewerPhase.Shown else PostViewerPhase.Closed
        if (!landed) shown = null
    }

    /** Close was asked (the button, a swipe down's start). False when there is nothing to close. */
    fun beginClose(): Boolean {
        if (phase != PostViewerPhase.Shown) return false
        phase = PostViewerPhase.Closing
        return true
    }

    /**
     * The closing zoom ended: in the card ([closed]), where the page is kept warm for [FixedChoices.postViewerWarmSeconds]; or back on the viewer
     * (a swipe let go short).
     */
    fun closeEnded(closed: Boolean, now: Duration) {
        if (phase != PostViewerPhase.Closing) return
        if (!closed) {
            phase = PostViewerPhase.Shown
            return
        }
        phase = PostViewerPhase.Closed
        warm = shown
        warmUntil = now + FixedChoices.postViewerWarmSeconds
        shown = null
    }

    /** Whether "Open as Tab" acts now: only on a viewer at rest. */
    val mayPromote: Boolean get() = phase == PostViewerPhase.Shown

    /** "Open as Tab": the page is a tab's from here on and the viewer holds nothing of it. False when it cannot happen now. */
    fun promote(): Boolean {
        if (!mayPromote) return false
        dropShown()
        return true
    }

    /** The viewer's page went without a zoom (its page asked to close, an app took the link). */
    fun dropShown() {
        phase = PostViewerPhase.Closed
        shown = null
    }

    /** The warm page's time is up. True when the caller must release it. */
    fun expire(now: Duration): Boolean {
        val until = warmUntil ?: return false
        return now >= until && dropWarm()
    }

    /** Memory is short, or the window closes: the warm page goes now. True when there was one. */
    fun dropWarm(): Boolean {
        val hadWarm = warm != null
        warm = null
        warmUntil = null
        return hadWarm
    }
}

/** A swipe down on the viewer: how far it has closed, and whether letting go closes it. */
object PostViewerSwipe {
    /** The zoom's progress (0 the viewer, 1 the card) for a finger [translation] down a viewer [height] high. */
    fun progress(translation: Double, height: Double): Double =
        if (!(height > 0)) 0.0 else share(translation / (height * FixedChoices.postViewerSwipeTravel))

    /** Letting go at [progress] with [velocity] dp a second downward closes the viewer. */
    fun closes(progress: Double, velocity: Double): Boolean = !(velocity < -FixedChoices.postViewerSwipeFlickSpeed) &&
        (progress > FixedChoices.postViewerSwipeCommit || velocity > FixedChoices.postViewerSwipeFlickSpeed)
}
