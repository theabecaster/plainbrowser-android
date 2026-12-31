package com.plainbrowser.core.browsercore

import kotlin.time.Duration

/**
 * When a remembered page's picture gives way to the live page (the last tab after a launch, a post opened from Messages or from a proof):
 * never to a blank page. It leaves once the page has painted, when the load failed (its error page shows), when the load ended with no
 * paint seen, or when the person went somewhere else or touched it (a picture that never left froze the page under it); a load stopped
 * before it painted keeps the picture, eased, with Reload in the bar. A load that never begins is started once; if that brings nothing
 * either, the tab's error state shows. Past `FixedChoices.launchPictureMaxHold` the picture eases back so it reads as the remembered page
 * while the bar shows the load. Pure: the browser asks it every beat.
 */
object LaunchHoldRules {
    /** What the tab under the picture is doing, read at one beat. */
    data class State(
        /** Since the picture went up. */
        val held: Duration,
        /** Since the tab under the picture is the one on screen (a launch: since the saved session came back); null until then. */
        val restoredFor: Duration?,
        /**
         * A navigation of the tab began since it came under the picture (or is running): a web view made for it is not enough, its restore
         * may never start.
         */
        val hasBegun: Boolean,
        val isLoading: Boolean,
        /** The current navigation has painted something (first contentful paint, or its finish and two frames). */
        val hasPainted: Boolean,
        /** The load failed or waits for a resubmit: the error page is what shows. */
        val failed: Boolean = false,
        /**
         * The person stopped the load before the page painted: the picture stays, eased, with Reload in the bar (a stopped page that never
         * painted is white).
         */
        val stopped: Boolean = false,
        /** Since the hold asked the tab to load; null while it has not. */
        val askedFor: Duration? = null,
        /** Since the tab's load ended with no paint seen; null while it loads or before any load began. */
        val loadEndedFor: Duration? = null,
    ) {
        /** Nothing under the picture has begun: no navigation, no load, no paint. */
        internal val nothingBegun: Boolean get() = !hasBegun && !isLoading && !hasPainted
    }

    sealed interface Step {
        /** Keep the picture. */
        data object Hold : Step
        /** Keep it, and start the tab's load: nothing else did. */
        data object StartLoad : Step
        /** Let it go, for this reason (the handoff trace's). */
        data class Drop(val reason: Reason) : Step
    }

    /** [label] is the name in the trace, as on the iPhone. */
    enum class Reason(val label: String) {
        /** The live page has painted. */
        Painted("painted"),
        /** The load failed: its error page shows. */
        Failed("failed"),
        /** Nothing began even when asked (or the session never came back): the tab's error state with Reload shows. */
        NeverStarted("neverStarted"),
        /** The load ended and no paint was seen (`FixedChoices.launchHoldAfterLoad`): the page is what there is. */
        Loaded("loaded"),
        /** The person touched the picture: the page is theirs now, as it is. */
        Touched("touched"),
        /** The hold has a limit of its own (`FixedChoices.cardFaceMaxHold`) and it passed. */
        TooLong("tooLong"),
    }

    fun step(s: State): Step = when {
        s.failed -> Step.Drop(Reason.Failed)
        s.hasPainted -> Step.Drop(Reason.Painted)
        s.stopped -> Step.Hold
        // The session (or the tab) never arrived: nothing will start under the picture.
        s.restoredFor == null -> if (s.held >= FixedChoices.launchHoldNeverStarted) Step.Drop(Reason.NeverStarted) else Step.Hold
        !s.nothingBegun ->
            if (!s.isLoading && s.loadEndedFor != null && s.loadEndedFor >= FixedChoices.launchHoldAfterLoad) Step.Drop(Reason.Loaded)
            else Step.Hold
        s.askedFor != null -> if (s.askedFor >= FixedChoices.launchHoldNeverStarted) Step.Drop(Reason.NeverStarted) else Step.Hold
        else -> if (s.restoredFor >= FixedChoices.launchHoldStartAfter) Step.StartLoad else Step.Hold
    }

    /**
     * Past the first moments, or once the person stopped the load, the picture eases back (about half strength over the page's paper), so it
     * reads as the remembered page, not the live one.
     */
    fun isEased(s: State): Boolean = s.stopped || s.held >= FixedChoices.launchPictureMaxHold
}
