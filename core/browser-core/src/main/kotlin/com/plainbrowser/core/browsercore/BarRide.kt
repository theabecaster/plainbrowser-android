package com.plainbrowser.core.browsercore

/**
 * The bar that goes with the page's scroll (ShellUI/BrowserViewController.swift, "Toolbar collapse" and the scroll view's delegate): from offsets, fingers and the
 * state to where the bar is and which size the page has. [ChromeCollapse] has the distances and [PageSizeMoment] the page's shorter sizes; this puts them in order.
 *
 * The page gets larger in the first frame in which the bar leaves something free, and then to the next rest. It gets shorter only for a bar that arrives by its
 * own motion, never while a finger holds the bar. All lengths are in dp, and a frame of a scroll makes no object.
 */
class BarRide(private val shell: Shell) {
    interface Shell {
        /** The bar stands at [progress]: 0 whole, 1 the small pill, 2 off the screen. */
        fun place(progress: Double)

        /** Brings it to [to], with [velocity] in progress a second, or the speed that it has (NaN). Tells [moved] in each frame and [rested] at the end. */
        fun snap(to: ChromeRest, velocity: Double)

        /** Ends the motion where it is, without a word of [rested]. */
        fun stopSnap(): Double

        /** The page gets the size that the bar leaves it at [rest]. */
        fun size(rest: ChromeRest)

        /** The page was at its end and got shorter: it scrolls on to its new end. */
        fun rise()
        fun revealed(reason: ChromeRevealReason) {}

        /**
         * The bar stands at [BarRide.rest], and the page has its size for it. Every way to a rest ends here: a motion, a finger that left the bar there, [stand], and a
         * shell without motion.
         */
        fun stands() {}
    }

    /** The page's height at each rest of the bar, and the window's. @property full to the window's lower edge, under the phone's line; [hidden] ends above it */
    data class Room(val whole: Double, val pill: Double, val hidden: Double, val window: Double, val full: Double = hidden)

    var room = Room(0.0, 0.0, 0.0, 0.0)

    /** The state lets the bar leave the screen ([ControlRules.chromeMayHide]). */
    var mayHide = false
        private set

    /** The page has nothing at its lower edge that the phone's line or the strip would cover. Until it says so it ends above them. */
    private var fills = false

    /** The last question about it. An older one is answered for nobody. */
    private var footAsk = 0

    /** A footer came while a finger was on the page: it gets shorter as the finger leaves. */
    private var isCovered = false

    /** A footer could still make the page shorter with the bar away ([footSaid]). */
    val fillsWindow: Boolean get() = fills && size == ChromeRest.Hidden

    fun height(rest: ChromeRest): Double = when (rest) {
        ChromeRest.Expanded -> room.whole
        ChromeRest.Pill -> room.pill
        ChromeRest.Hidden -> if (fills) room.full else room.hidden
    }

    /** The rest that the page has its size for. */
    var size = ChromeRest.Expanded
        private set

    val progress: Double get() = collapse.progress

    /** Where the bar rests, or is on its way to. */
    val rest: ChromeRest get() = heading ?: collapse.rest

    /** Neither a spring nor a finger has it on the way. */
    val isAtRest: Boolean get() = heading == null && collapse.progress == collapse.rest.progress

    private var collapse = ChromeCollapse()
    /** Where the page's scroll would have the bar while it stands still for something else. */
    private var unseen = ChromeCollapse()
    private var moment = PageSizeMoment()
    private var heading: ChromeRest? = null
    private var offset = 0.0
    private var content = 0.0
    private var isDragging = false
    private var isHeld = false
    private var mayMove = true
    private var isCoasting = false
    private var comesAtRelease = false

    /** Where the bar was as the page got shorter under it. Up to there nothing new is free. */
    private var coveredFrom = 0.0

    private val bottom: Double get() = content - height(size)

    /** A page with less to scroll leaves the bar alone. Judged by the page under the whole bar, or its own growth would change the answer. */
    private val isLongEnough: Boolean get() = content - room.whole > collapse.distance * 2
    private val allowsHiding: Boolean get() = mayHide && content >= room.window * 2

    /** From here on the bar is back: the page's end is at the lower edge. A pixel early, for the engine rounds its end. */
    private val pageEnd: Double get() = content - height(ChromeRest.Hidden) - 1

    private fun page() = PageSizeMoment.Page(offset, 0.0, bottom, isDragging)

    // --- The page ---

    /** A finger moves the page. */
    fun dragBegan() {
        isDragging = true
        isCoasting = false
        moment.fingerCame()
        // Going off and coming back to the whole bar from there finish, and the drag can still turn them round.
        val to = heading
        if (to != null && to != ChromeRest.Hidden && collapse.progress <= 1) {
            heading = null
            moment.barCaught()
            collapse.settle(shell.stopSnap())
        }
        collapse.resetTracking()
        unseen.resetTracking()
    }

    /**
     * The page is at [offset] of a height of [content].
     *
     * @param velocity the finger's, in dp a millisecond, positive down the page
     */
    fun scrolled(offset: Double, content: Double, velocity: Double = 0.0) {
        this.offset = offset
        this.content = content
        if (moment.waits) follow(moment.pageMoved(page()))
        // The page's own scroll, a place that comes back, the rise at the end.
        if (!isDragging && !isCoasting) {
            unseen.resetTracking()
            return collapse.resetTracking()
        }
        if (!mayMove) return counts()
        val isHidden = collapse.rest == ChromeRest.Hidden
        if (isHidden && !allowsHiding) return reveal(ChromeRevealReason.ShortPage)
        if (!isLongEnough) return
        val step = collapse.scrolled(
            offset, top = 0.0, bottom = bottom, pageEnd = pageEnd, tracking = isDragging, snapping = heading != null,
            velocity = if (isDragging && isHidden) velocity else 0.0, canHide = !isHidden && allowsHiding
        )
        when (step) {
            ChromeCollapse.Step.None -> {}
            ChromeCollapse.Step.Moved -> put()
            ChromeCollapse.Step.Hide -> snap(ChromeRest.Hidden)
            ChromeCollapse.Step.Reveal -> reveal(
                if (offset <= 0) ChromeRevealReason.PageTop else if (offset >= pageEnd) ChromeRevealReason.PageEnd else ChromeRevealReason.ScrollUp
            )
        }
    }

    /**
     * The finger lets the page go.
     *
     * @param velocity as in [scrolled]
     * @param coast how far the page goes on by itself, down the page ([Coast])
     */
    fun dragEnded(velocity: Double = 0.0, coast: Double = 0.0) {
        if (!isDragging) return
        isDragging = false
        isCoasting = coast != 0.0
        val comes = comesAtRelease
        comesAtRelease = false
        if (moment.fingerLeft(offset)) shell.rise()
        if (!mayMove) unseen.settle(target(unseen, comes, velocity, coast).progress)
        if (heading == ChromeRest.Expanded) return
        val to = if (mayMove) target(collapse, comes, velocity, coast) else ChromeRest.Expanded
        when {
            to == ChromeRest.Hidden -> if (collapse.rest != to) snap(to)
            to == ChromeRest.Expanded && collapse.rest == ChromeRest.Hidden -> reveal(ChromeRevealReason.ScrollUp)
            else -> snap(to, collapse.snapVelocity(velocity, to.progress))
        }
        if (!isHeld) makesRoom()
    }

    private fun target(of: ChromeCollapse, comes: Boolean, velocity: Double, coast: Double): ChromeRest {
        if (comes || !isLongEnough || ChromeCollapse.staysAtTop(offset, 0.0, offset + coast)) return ChromeRest.Expanded
        val nearEnd = pageEnd - of.distance
        return of.settleTarget(velocity, coast, allowsHiding, coastReachesEnd = offset + coast >= nearEnd, atEnd = offset >= nearEnd)
    }

    /** Goes on by the same rules, and moves nothing. */
    private fun counts() {
        if (!isLongEnough) return
        if (unseen.scrolled(offset, top = 0.0, bottom = bottom, pageEnd = pageEnd, tracking = isDragging) == ChromeCollapse.Step.Reveal) unseen.settle(0.0)
    }

    /** A finger is on the page, whether it moves it or not. */
    fun held(isHeld: Boolean) {
        this.isHeld = isHeld
        if (!isHeld) makesRoom()
    }

    /** For a footer that came under a finger. */
    private fun makesRoom() { if (isCovered && fillsWindow && rest == ChromeRest.Hidden) endsAbove() }

    fun coastEnded() { isCoasting = false }

    /** The page is asked what stands at its lower edge, and until it says so something does. With the bar away it keeps the size that it has. @return for [footSaid] */
    fun footAsked(): Int {
        if (size != ChromeRest.Hidden) fills = false
        return ++footAsk
    }

    /** What the page said or was asked is not the next one's. */
    fun pageLeaves() {
        isCovered = false
        val _ = footAsked()
    }

    /**
     * What stands at the page's lower edge. Before the bar leaves it chooses the page's size for then. With the bar away it can only make the page shorter, once: a footer
     * that came late, or one that did not make room for itself.
     *
     * @param ask of [footAsked]
     */
    fun footSaid(ask: Int, foot: PageFoot) {
        if (ask != footAsk) return
        if (size != ChromeRest.Hidden) {
            fills = foot != PageFoot.Stands
        } else if (fills && foot != PageFoot.None && foot != PageFoot.Clear) {
            if (isDragging || isHeld) isCovered = true else endsAbove()
        }
    }

    private fun endsAbove() {
        isCovered = false
        fills = false
        shell.size(size)
        shell.stands()
    }

    // --- What else moves the bar ---

    /** Brings the whole bar back. One that is there, or on its way, is left alone. */
    fun reveal(reason: ChromeRevealReason) {
        unseen.settle(0.0)
        if ((heading?.progress ?: collapse.progress) == 0.0) return
        shell.revealed(reason)
        snap(ChromeRest.Expanded)
    }

    /** Another page. A finger on the page keeps the bar until it lifts. */
    fun pageArrives() {
        comesAtRelease = isDragging
        if (isDragging) return
        unseen.settle(0.0)
        snap(ChromeRest.Expanded)
    }

    /** The whole bar, at once: another tab, a turn of the phone, the search. Whatever the page did before is forgotten. */
    fun stand() {
        isDragging = false
        isHeld = false
        isCoasting = false
        comesAtRelease = false
        pageLeaves()
        val _ = shell.stopSnap()
        // The page that is there now may be another one, or as long as the window before: it gets its size whatever this one knew, and nobody scrolls it.
        offset = 0.0
        content = 0.0
        moment = PageSizeMoment()
        unseen.settle(0.0)
        rested(ChromeRest.Expanded)
    }

    /**
     * @param assists an assistive technology is why it may not hide
     * @param mayMove false: something else stands in the bar's place, and the page ends above that. Afterwards the bar is where the scroll has it by then, at once.
     */
    fun rules(mayHide: Boolean, assists: Boolean = false, mayMove: Boolean = true) {
        this.mayHide = mayHide
        if (mayMove != this.mayMove) {
            this.mayMove = mayMove
            if (!mayMove) return reveal(ChromeRevealReason.Find)
            takesUnseen()
        }
        if (!mayHide && collapse.rest == ChromeRest.Hidden) reveal(if (assists) ChromeRevealReason.Accessibility else ChromeRevealReason.State)
    }

    private fun takesUnseen() {
        val _ = shell.stopSnap()
        heading = null
        collapse = unseen
        unseen = ChromeCollapse()
        if (isDragging) put() else rested(collapse.rest)
    }

    // --- The bar's own motion ---

    private fun snap(to: ChromeRest, velocity: Double = Double.NaN) {
        if (heading == to && velocity.isNaN()) return
        if (heading == null && collapse.progress == to.progress) return rested(to)
        heading = to
        collapse.head(to)
        moment.barHeading(to)
        shell.snap(to, velocity)
    }

    /** A frame of the motion. @param arrives the bar is about to be there ([PageSizeMoment.arrives]) */
    fun moved(progress: Double, arrives: Boolean) {
        collapse.place(progress)
        put()
        if (arrives) follow(moment.barArrives(page()))
    }

    /** The motion is over. */
    fun rested(at: ChromeRest) {
        heading = null
        collapse.settle(at.progress)
        put()
        follow(moment.barRested(at, page()))
        // Only a page that is pulled past its edge waits for its size.
        if (!moment.waits && size != at) give(at)
        coveredFrom = at.progress
        if (at == ChromeRest.Expanded) {
            fills = false
            isCovered = false
        }
        shell.stands()
    }

    private fun put() {
        val now = collapse.progress
        shell.place(now)
        if (now < coveredFrom) coveredFrom = now
        // A spring may go a little beyond the pill, which frees nothing that stays free.
        val free = if (now <= 0) ChromeRest.Expanded else if (now <= 1 || heading == ChromeRest.Pill) ChromeRest.Pill else ChromeRest.Hidden
        if (free <= size || now <= coveredFrom) return
        give(free)
        // The page is made for it from now on, so that the way back makes it shorter again.
        val _ = moment.barRested(free, page())
        heading?.let(moment::barHeading)
    }

    private fun follow(step: PageSizeMoment.Step) {
        if (step == PageSizeMoment.Step.None) return
        if (moment.rest != size) {
            coveredFrom = collapse.progress
            give(moment.rest)
        }
        if (step == PageSizeMoment.Step.SizeAndRise) shell.rise()
    }

    private fun give(rest: ChromeRest) {
        size = rest
        shell.size(rest)
    }
}
