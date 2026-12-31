package com.plainbrowser.core.browsercore

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

// The lesson that the address can be pushed off its edge (BrowserCore/FramelessTip.swift; docs/ui-motion.md, "The dip"): how often it comes, when,
// and the way the address goes. The shell shows it.

/**
 * How often it has shown on this device, and whether it is done for good: three times in all, and never again once a push has hidden the controls.
 * A value that the storage of this device keeps; iOS reads and writes its defaults here.
 */
@ConsistentCopyVisibility
data class FramelessTipRecord private constructor(val shows: Int, val isRetired: Boolean) {
    /** It was up long enough to be read. One learned meanwhile, in this window or another, stays as it is. */
    fun didShow(): FramelessTipRecord = if (isRetired) this else invoke(shows + 1, isRetired = false)

    fun pushed(): FramelessTipRecord = invoke(shows, isRetired = true)

    companion object {
        operator fun invoke(shows: Int = 0, isRetired: Boolean = false): FramelessTipRecord =
            FramelessTipRecord(shows, isRetired || shows >= FixedChoices.framelessTipShows)
    }
}

/** What this launch still has of it, for all windows: one showing that was read or closed, and a few tries at it. */
class FramelessTipLaunch {
    private var tries = 0
    private var isShowing = false
    private var isUsed = false

    val mayShow: Boolean get() = !isShowing && !isUsed && tries < FixedChoices.framelessTipTries

    fun begin() {
        tries += 1
        isShowing = true
    }

    /** It is gone after this time. True: it could be read, and counts. */
    fun ended(after: Duration): Boolean {
        isShowing = false
        if (after < FixedChoices.framelessTipRead) return false
        isUsed = true
        return true
    }

    /** Its × was tapped: not again in this launch, however short it was up. */
    fun closed() {
        isUsed = true
    }
}

/** The screen as the lesson needs it. */
data class FramelessTipMoment(
    /** Nothing is in the way of hiding the controls ([FramelessRules.mayHide]), nor over the bar. */
    val mayHide: Boolean = true,
    val isCovered: Boolean = false,
    /** The whole bar, at rest. */
    val hasWholeBar: Boolean = true,
    /** A finger, a scroll, a resize. */
    val isMoving: Boolean = false,
    /** A push has hidden the controls, in this window or another: nothing is left to teach. */
    val isLearned: Boolean = false,
    /** The taught swipe up goes first, waiting or playing. */
    val hasOtherLesson: Boolean = false,
    /** How far the page scrolls, in screens. */
    val screensToScroll: Double = 1.0,
) {
    /** Whether it may stand there: the page scrolls far enough to be alone with, and nothing else goes on. */
    val isRight: Boolean
        get() = mayHide && !isCovered && hasWholeBar && !isLearned && !hasOtherLesson && screensToScroll > FixedChoices.framelessTipPage

    val isStill: Boolean get() = isRight && !isMoving
}

/** Whether the screen has been still long enough on one page. A moment is the time since the phone started, its sleep counted. */
class FramelessTipWait<Page : Any> {
    private var since: Duration? = null
    private var page: Page? = null

    /** The still second runs. Until it is over the screen is looked at often. */
    val isRunning: Boolean get() = since != null

    /** Something happened between two looks, a finger's tap: the second starts over. */
    fun interrupt() {
        since = null
        page = null
    }

    /** [page]: the page on a still screen; null while anything goes on. */
    fun look(page: Page?, now: Duration): Boolean {
        if (page == null || page != this.page) since = if (page == null) null else now
        this.page = page
        val start = since ?: return false
        return now - start >= FixedChoices.framelessTipRest
    }
}

/** The address dips toward its edge and springs back, twice: a push let go early, with no finger. */
object FramelessDip {
    /** One dip's time in seconds, its way back and a pause included. */
    private const val ROUND = 0.95
    private const val DOWN = 0.32

    val duration: Duration = (ROUND * 2).seconds

    /** How far it is on its way at a time in seconds, 0 to 1: off its rest and back into it with no speed, so nothing jumps. */
    fun share(at: Double): Double {
        if (!(at > 0 && at < ROUND * 2)) return 0.0
        val time = at % ROUND
        if (time < DOWN) return (1 - cos(PI * time / DOWN)) / 2
        // A spring let go at the bottom.
        val way = (time - DOWN) * 14
        return (1 + way) * exp(-way)
    }
}
