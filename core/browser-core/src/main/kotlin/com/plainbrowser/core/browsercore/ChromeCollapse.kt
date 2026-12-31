package com.plainbrowser.core.browsercore


/**
 * Tracks the bar from the page's scroll (ShellUI/ChromeModel.swift; docs/state-rules.md, "Chrome while reading"): expanded to the pill 1:1 with the
 * finger, hidden once the reader keeps going, and back on a clear move up. Fed on every scroll frame, so it makes no garbage.
 *
 * @property distance the scroll distance that takes the bar from expanded to the pill
 * @property hideDistance further downward travel past the pill, in one drag or over several, before the bar hides
 */
class ChromeCollapse(
    val distance: Double = FixedChoices.chromeCollapseDistance, val hideDistance: Double = FixedChoices.chromeHideDistance,
) {
    /** What a scroll sample asks of the bar. */
    enum class Step {
        /** Nothing changed. */
        None,

        /** [progress] moved with the finger (between expanded and the pill). */
        Moved,

        /** Hide the bar: spring to [ChromeRest.Hidden]. */
        Hide,

        /** Bring the whole bar back: spring to [ChromeRest.Expanded]. */
        Reveal,
    }

    /** 0 expanded, 1 the pill, 2 hidden ([ChromeRest.progress]). */
    var progress = 0.0
        private set

    /** Where the bar rests, or where the snap running now takes it. */
    var rest = ChromeRest.Expanded
        private set

    /** Downward page travel since the bar was last expanded; moves up take it back. */
    var downTravel = 0.0
        private set

    /** Upward travel in the current drag while the bar is hidden. */
    private var upTravel = 0.0

    private var hasOffset = false
    private var lastOffset = 0.0

    /** The downward travel since the bar was expanded at which it hides. */
    val hideTravel: Double get() = distance + hideDistance

    /** True while the bar is between expanded and the pill. */
    val isMidway: Boolean get() = progress > 0 && progress < 1

    /**
     * Feeds a new content [offset] and returns what the bar should do.
     *
     * @param top the offset at the page's top; [bottom] the largest offset at rest
     * @param pageEnd the offset where the page's end reaches the screen's bottom edge. Arriving there brings the bar back, and the bar does not
     *   collapse in the last [distance] before it: the reader is done, the bar is next.
     * @param tracking the finger is on the page. Coasting never moves the bar 1:1.
     * @param snapping a snap or a hide is moving the bar; only hide and reveal decisions apply
     * @param velocity the finger's speed in dp a millisecond, positive down the page
     * @param canHide the state and the page allow the hidden bar
     */
    fun scrolled(
        offset: Double, top: Double, bottom: Double, pageEnd: Double = Double.MAX_VALUE, tracking: Boolean = true, snapping: Boolean = false,
        velocity: Double = 0.0, canHide: Boolean = false,
    ): Step {
        val hadOffset = hasOffset
        val last = lastOffset
        hasOffset = true
        lastOffset = offset
        if (offset <= top) {
            // At the top (or pulling past it) the bar is always out.
            if (rest != ChromeRest.Expanded && (snapping || !tracking || progress > 1)) return Step.Reveal
            if (!tracking || snapping || progress == 0.0) return Step.None
            progress = 0.0
            downTravel = 0.0
            return Step.Moved
        }
        if (!hadOffset) return Step.None
        val delta = offset - last
        // Arriving at the page's end brings the bar back.
        if (last < pageEnd && offset >= pageEnd && (rest != ChromeRest.Expanded || progress > 0)) return Step.Reveal
        // The bottom's rubber band must not move the bar.
        if (!(offset < bottom)) return Step.None

        if (rest == ChromeRest.Hidden) {
            if (!tracking) return Step.None
            upTravel = if (delta < 0) upTravel - delta else 0.0
            val fast = -velocity >= FixedChoices.chromeRevealVelocity && upTravel >= FixedChoices.chromeRevealMinimumTravel
            return if (upTravel >= FixedChoices.chromeRevealDistance || fast) Step.Reveal else Step.None
        }

        // Close to the end the bar stays as it is: collapsing there would only bring it back.
        val nearEnd = offset >= pageEnd - distance
        if ((delta < 0 || !nearEnd) && (tracking || rest == ChromeRest.Pill)) downTravel = swiftMax(0.0, downTravel + delta)
        if (canHide && !nearEnd && delta > 0 && downTravel >= hideTravel) return Step.Hide
        if (!tracking || snapping || !(delta < 0 || !nearEnd)) return Step.None
        val before = progress
        progress = share(progress + delta / distance)
        if (progress == 0.0) downTravel = 0.0
        return if (progress != before) Step.Moved else Step.None
    }

    /** Forgets the last offset, so the next scroll starts fresh (a new drag, a finished snap). */
    fun resetTracking() {
        hasOffset = false
        upTravel = 0.0
    }

    /** A snap or a hide starts toward [rest]: hide and reveal decisions follow it from now. */
    fun head(rest: ChromeRest) {
        this.rest = rest
        upTravel = 0.0
        if (rest == ChromeRest.Expanded) downTravel = 0.0
    }

    /** The [value] on screen in a snap's frame. The scroll tracking is left alone. */
    fun place(value: Double) {
        progress = swiftMin(swiftMax(value, 0.0), 2.0)
    }

    /**
     * Sets the progress outright (a snap's end, a drag taking over mid-snap, or expanding for a new page). The next scroll starts fresh from it.
     */
    fun settle(value: Double) {
        place(value)
        rest = ChromeRest.at(progress)
        if (progress == 0.0) downTravel = 0.0
        resetTracking()
    }

    /**
     * Where the bar should settle when the finger lifts.
     *
     * @param velocity the release velocity in dp a millisecond, positive down the page
     * @param coast how far down the page will still travel after the release. A flick that carries the reader past the hide travel goes straight to
     *   hidden, in one motion.
     * @param canHide as in [scrolled]
     * @param coastReachesEnd the coast ends near the page's end, where the bar comes back anyway
     * @param atEnd the finger lifts near the end already, where the bar is out
     */
    fun settleTarget(
        velocity: Double = 0.0, coast: Double = 0.0, canHide: Boolean = false, coastReachesEnd: Boolean = false, atEnd: Boolean = false,
    ): ChromeRest {
        val clear = FixedChoices.chromeSnapClearVelocity
        return when {
            atEnd -> ChromeRest.Expanded
            rest == ChromeRest.Hidden -> if (velocity < -clear) ChromeRest.Expanded else ChromeRest.Hidden
            canHide && !coastReachesEnd && velocity > 0 && downTravel + swiftMax(coast, 0.0) >= hideTravel -> ChromeRest.Hidden
            velocity > clear -> ChromeRest.Pill
            velocity < -clear -> ChromeRest.Expanded
            else -> if (progress >= 0.5) ChromeRest.Pill else ChromeRest.Expanded
        }
    }

    /**
     * The snap's starting velocity in progress a second, from the scroll's release velocity (dp a millisecond, positive down the page): the bar keeps
     * the speed it had under the finger. Only velocity toward the target carries over.
     */
    fun snapVelocity(scrollVelocity: Double, toward: Double): Double {
        val perSecond = scrollVelocity * 1000 / distance
        val towardTarget = if ((toward - progress) * perSecond >= 0) perSecond else 0.0
        return swiftMin(swiftMax(towardTarget, -FixedChoices.chromeSnapMaxVelocity), FixedChoices.chromeSnapMaxVelocity)
    }

    companion object {
        /**
         * A release at the page's top keeps the bar out, unless the flick carries the page on from there: a quick flick on a busy main thread comes
         * in one go, its release before the page has moved. A page pulled past its top bounces back first, and the bar stays for that.
         */
        fun staysAtTop(offset: Double, top: Double, coastEnd: Double): Boolean = offset < top - 0.5 || (offset <= top && coastEnd <= top)
    }
}

/**
 * When the page's bottom inset may follow the bar's resting state (ShellUI/ChromeModel.swift).
 *
 * The inset changes once per motion, never per frame. A bar that comes back moves it as the motion starts, so a fixed page footer rises with the bar;
 * a bar that goes away moves it when the bar rests, so the footer never sits under a bar still on screen. While the page is pulled past its top or
 * bottom the change waits, or the bounce would jump.
 */
class PageInsetState {
    /** The resting state the page's inset shows. The bar starts out. */
    var rest = ChromeRest.Expanded
        private set

    /** A resting state waiting for the bounce to end. */
    var pending: ChromeRest? = null
        private set

    /** The bar came to rest. */
    fun barRested(rest: ChromeRest) {
        pending = rest.takeIf { it != this.rest }
    }

    /** The bar is on the move again: a change still waiting for a bounce is stale. */
    fun barMoved() {
        pending = null
    }

    /** A snap starts toward [rest]. Coming back, the inset follows now; going away, it waits for the bar to rest ([barRested]). */
    fun barHeading(rest: ChromeRest) {
        pending = rest.takeIf { it < this.rest }
    }

    /**
     * Applies a waiting change when the page is within its scroll range: [offset] is the content offset, [top] and [bottom] the smallest and largest
     * offsets at rest. True when the inset should change now.
     */
    fun applyIfSettled(offset: Double, top: Double, bottom: Double): Boolean {
        val waiting = pending ?: return false
        // A page shorter than the screen rests at its top.
        if (offset < top - 0.5 || offset > swiftMax(bottom, top) + 0.5) return false
        rest = waiting
        pending = null
        return true
    }
}

/**
 * Pull to refresh's threshold: it arms at [FixedChoices.pullToRefreshThreshold], and disarms only [FixedChoices.hapticThresholdHysteresis] back under
 * it, so a finger resting on the line never chatters between the two haptics.
 */
class PullToRefreshTracker {
    enum class Change { Armed, Disarmed }

    var isArmed = false
        private set

    /** Feeds how far past the top the page is pulled. Returns the arm state's change, if any. */
    fun pulled(distance: Double): Change? {
        if (!isArmed && distance >= FixedChoices.pullToRefreshThreshold) {
            isArmed = true
            return Change.Armed
        }
        if (isArmed && distance < FixedChoices.pullToRefreshThreshold - FixedChoices.hapticThresholdHysteresis) {
            isArmed = false
            return Change.Disarmed
        }
        return null
    }

    /** The finger lifted. True when the page should reload. */
    fun released(): Boolean = isArmed.also { isArmed = false }
}

/** What brought a collapsed or hidden bar back, for the `toolbar.reveal` signpost. */
enum class ChromeRevealReason(val signpost: String) {
    ScrollUp("scroll up"),
    PageTop("page top"),
    PageEnd("page end"),
    EdgeTap("edge tap"),

    /** A tap on the collapsed top band. */
    BandTap("band tap"),

    /** The pointer moved onto the collapsed top band. */
    Pointer("pointer"),

    /** A drag (a tab, a link) arrived at the collapsed top band: the tab row comes out to take it. */
    Drag("drag"),
    StatusBar("status bar"),
    Keyboard("keyboard"),
    Find("find"),
    Alert("alert"),
    NewTab("new tab"),
    ShortPage("short page"),
    State("state"),
    Accessibility("accessibility"),

    /** A post shows in the page area beside Messages, under the whole bar. */
    PostViewer("post viewer"),
}
