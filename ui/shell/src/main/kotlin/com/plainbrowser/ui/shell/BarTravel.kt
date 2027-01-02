package com.plainbrowser.ui.shell

import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import com.plainbrowser.core.browsercore.BarRide
import com.plainbrowser.core.browsercore.ChromeGeometry
import com.plainbrowser.core.browsercore.ChromeRest
import com.plainbrowser.core.browsercore.ChromeRevealReason
import com.plainbrowser.core.browsercore.Coast
import com.plainbrowser.core.browsercore.PageFoot
import com.plainbrowser.core.browsercore.PageSizeMoment
import com.plainbrowser.core.signposts.Interval
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.PageScrolls
import com.plainbrowser.ui.designsystem.CurveDriver
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.designsystem.SpringDriver
import com.plainbrowser.ui.designsystem.ViewStage
import com.plainbrowser.ui.designsystem.moveOrCrossfade
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Takes the bar along with the page's scroll. [BarRide] decides; this hears the finger and the page, runs the spring, and sets places and opacities, never a layout.
 *
 * Only what the page itself scrolls under a finger counts. A finger that scrolls a box inside the page, or nothing at all, is none to the bar: the engine is silent
 * then.
 */
internal class BarTravel(private val bar: PhoneBarView, private val pages: View, private val room: Room, private val puller: PagePuller) : BarRide.Shell, PageScrolls {
    interface Room {
        /** The page gets the height that goes with [rest], at once and without a layout of the window. */
        fun size(rest: ChromeRest)

        /** The bar stands somewhere else. */
        fun moved()

        /** And this is where it stays. */
        fun stands()

        /** Asks the page what it has fixed in the lowest [covered] pixels. */
        fun askFoot(covered: Int, then: (PageFoot) -> Unit)
    }

    private val density = pages.resources.displayMetrics.density
    private val ride = BarRide(this)
    private val stage = ViewStage(bar, bar.pill)
    private val spring = SpringDriver(Motion.toolbarSnap, restDistance = LEAST)
    private val rising = CurveDriver()
    private val slop = ViewConfiguration.get(pages.context).scaledTouchSlop

    var geometry = ChromeGeometry(0.0, 0.0, hasButtonBar = false)
        private set
    val size get() = ride.size
    val progress get() = ride.progress

    /** Where the bar rests, or is on its way to. */
    val rest get() = ride.rest
    val isWhole get() = ride.rest == ChromeRest.Expanded
    val isAtRest get() = ride.isAtRest

    fun height(rest: ChromeRest) = ride.height(rest)

    /**
     * @param top where the page begins, in dp
     * @param width the window's, in pixels. One of another size, or folded elsewhere, begins with the whole bar.
     * @param clear the part beside a fold
     */
    fun stand(geometry: ChromeGeometry, top: Double, width: Int, clear: Rect?) {
        val isAnother = geometry.viewHeight != this.geometry.viewHeight || width != this.width || clear != this.clear
        if (!isAnother && geometry == this.geometry && top == this.top) return
        this.width = width
        this.clear = clear
        this.geometry = geometry
        this.top = top
        ride.room = BarRide.Room(geometry.expandedTop - top, geometry.collapsedTop - top, geometry.hiddenTop - top, geometry.viewHeight, full = (if (endsAboveButtons) geometry.hiddenTop else geometry.viewHeight) - top)
        if (isAnother) stand() else bar.collapse(ride.progress, geometry)
    }
    private var top = Double.NaN
    private var width = 0
    private var clear: Rect? = null

    /** The phone's buttons keep a ground of their own, or nobody could read them. */
    private val endsAboveButtons get() = geometry.systemButtons > 0

    private fun askFoot() {
        if (endsAboveButtons || !ride.mayHide) return
        val ask = ride.footAsked()
        room.askFoot(((geometry.viewHeight - geometry.hiddenTop) * density).roundToInt()) { ride.footSaid(ask, it) }
    }

    /** A footer or a banner may have come since the bar left. Asked once the page stands, never while it scrolls. */
    private val whenItStands = object : Runnable {
        override fun run() {
            if (!isWatching) return
            if (!ride.fillsWindow) { isWatching = false; return }
            val left = scrolledAt + STANDS - SystemClock.uptimeMillis()
            if (left > 0 || tracker != null) return again(maxOf(left, STILL))
            isWatching = false
            askFoot()
        }
        fun again(after: Long) { val _ = pages.postDelayed(this, after) }
    }
    private var isWatching = false

    private fun watches() {
        if (isWatching || !ride.fillsWindow) return
        isWatching = true
        whenItStands.again(STANDS)
    }

    private fun watchesNoMore() {
        isWatching = false
        val _ = pages.removeCallbacks(whenItStands)
    }

    /** Another tab's page is on the screen, or none. */
    fun follows() {
        val _ = pages.removeCallbacks(loaded)
        puller.ends()
        scrolledAt = NEVER
        content = 0
        stand()
    }

    /**
     * The window is left, and the end of a finger on the page may never be told.
     *
     * @param isSeen the window is there still, without the keys
     */
    fun left(isSeen: Boolean) {
        puller.drop()
        endDrag(0.0)
        drops()
        ride.held(false)
        if (isSeen) return
        rising.complete()
        spring.complete()
        // A bar that has just come to its rest would look.
        watchesNoMore()
    }

    /** The window is seen again. */
    fun returns() = watches()

    /** The whole bar, at once: the search, another tab, a turn. */
    fun stand() {
        rising.stop()
        drops()
        watchesNoMore()
        ride.stand()
    }

    fun rules(mayHide: Boolean, assists: Boolean, mayMove: Boolean = true) = ride.rules(mayHide, assists, mayMove)
    fun reveal(reason: ChromeRevealReason) = ride.reveal(reason)
    fun pageArrives() = ride.pageArrives()

    // --- The finger ---

    private var tracker: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f

    /** It went further than a tap does. */
    private var isPast = false

    /** The page scrolls under it. */
    private var isDrag = false

    /** More than one finger: a zoom. What the page scrolls until all have left is not for the bar. */
    private var areMany = false

    /** A flick can be over before the page has moved: what it was, until the page's first step or for [LATE]. */
    private var flick = 0.0
    private var flickAt = NEVER

    /** Each event that the pages get, before they have it. */
    fun finger(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                rising.stop()
                drops()
                tracker = VelocityTracker.obtain().also { it.addMovement(event) }
                ride.held(true)
                downX = event.x
                downY = event.y
                // Before the page moves: the answer is there when the bar leaves. One that leaves already goes by the last one.
                if (ride.rest != ChromeRest.Hidden && ride.size != ChromeRest.Hidden) askFoot()
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                areMany = true
                endDrag(0.0)
            }
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(event)
                if (!isPast && hypot(event.x - downX, event.y - downY) > slop) isPast = true
            }
            MotionEvent.ACTION_UP -> lifts(event)
            MotionEvent.ACTION_CANCEL -> {
                endDrag(0.0)
                drops()
                ride.held(false)
            }
        }
    }

    private fun lifts(event: MotionEvent) {
        val speed = tracker?.run {
            addMovement(event)
            computeCurrentVelocity(1000)
            -yVelocity / density.toDouble()
        } ?: 0.0
        val wasDrag = isDrag
        val mayComeLate = isPast && !areMany && !wasDrag
        // A page that stood still under the finger's last moves does not coast either: its end, or a box that took them.
        endDrag(if (SystemClock.uptimeMillis() - scrolledAt < STILL) speed else 0.0)
        drops()
        ride.held(false)
        if (mayComeLate && Coast.of(speed) != 0.0) {
            flick = speed
            flickAt = event.eventTime
        }
    }

    private fun endDrag(speed: Double) {
        if (!isDrag) return
        isDrag = false
        ride.dragEnded(speed / 1000, Coast.of(speed))
    }

    private fun drops() {
        tracker?.recycle()
        tracker = null
        isPast = false
        isDrag = false
        areMany = false
        flickAt = NEVER
    }

    // --- The page ---

    private var content = 0
    private var scrolledAt = NEVER

    override fun scrolled(from: Int, offset: Int, height: Int, width: Int) {
        val step = Signposter.begin(Signposts.scrollStep)
        val now = SystemClock.uptimeMillis()
        // A coast has a step in each frame. What comes after a pause is the page's own.
        if (!isDrag && now - scrolledAt > STILL) ride.coastEnded()
        scrolledAt = now
        content = height
        if (!areMany) {
            val isLate = flickAt != NEVER && now - flickAt < LATE
            if ((isPast && !isDrag && tracker != null) || isLate) {
                isDrag = true
                ride.dragBegan()
                tell(from, 0.0)
            }
            if (isLate) endDrag(flick)
            flickAt = NEVER
            tell(offset, if (isDrag && ride.rest == ChromeRest.Hidden) speedNow() else 0.0)
        }
        watches()
        Signposter.end(Signposts.scrollStep, step)
    }

    override fun pulled(mayReload: Boolean?) = puller.pulled(mayReload)
    override fun pullAnswered(mayReload: Boolean) = puller.answered(mayReload)
    override fun pageLeaves() {
        puller.pageLeaves()
        ride.pageLeaves()
    }

    private val loaded = Runnable(puller::loaded)

    /** [EngineTab.state] does not say a load that is over before anybody looks. A reload ends the load before it: the next one has a moment to begin. */
    override fun loads(isOn: Boolean) {
        val _ = pages.removeCallbacks(loaded)
        if (isOn) pageArrives() else { val _ = pages.postDelayed(loaded, STILL) }
    }

    private fun tell(offset: Int, velocity: Double) = ride.scrolled(offset / density.toDouble(), content / density.toDouble(), velocity)

    /** In dp a millisecond, positive down the page. */
    private fun speedNow() = tracker?.run {
        computeCurrentVelocity(1)
        -yVelocity / density.toDouble()
    } ?: 0.0

    // --- What the ride asks for ---

    private var travel = Interval.None
    private var snap = Interval.None

    private enum class Snap { Settled, Grabbed }

    override fun place(progress: Double) {
        if (progress > 0 && travel == Interval.None) travel = Signposter.begin(Signposts.toolbarCollapse)
        bar.collapse(progress, geometry)
        room.moved()
    }

    override fun snap(to: ChromeRest, velocity: Double) {
        endSnap(Snap.Grabbed)
        snap = Signposter.begin(Signposts.toolbarSnap)
        if (to == ChromeRest.Hidden) Signposter.event(Signposts.toolbarHide)
        if (!spring.isRunning) spring.jump(ride.progress)
        val kind = if (to == ChromeRest.Hidden) Motion.toolbarHide else Motion.toolbarSnap
        val speed = if (velocity.isNaN()) spring.velocity else velocity
        val near = NEAR / (density * abs(geometry.pillTranslation(1.0)).coerceAtLeast(1.0))
        val way = to.progress - spring.value
        val begins = stage.clock.now()
        val arrival = arrival(way, near) { kind.value(way, speed, it) }
        val frame = 1.0 / (bar.display?.refreshRate ?: SLOWEST)
        bar.headsFor(to)
        // The small pill stands below the bar's own edge.
        bar.moveOrCrossfade(past = (bar.parent as View).height - bar.bottom, gone = room::stands) {
            spring.animate(to.progress, stage, velocity = speed, spring = kind, completion = { arrived(to) }) {
                ride.moved(it, PageSizeMoment.arrives(arrival - (stage.clock.now() - begins) / 1e9, frame))
            }
        }
    }

    private fun arrived(at: ChromeRest) {
        endSnap(Snap.Settled)
        ride.rested(at)
    }

    override fun stands() {
        bar.headsFor(ride.rest)
        if (ride.rest == ChromeRest.Expanded) {
            Signposter.end(Signposts.toolbarCollapse, travel)
            travel = Interval.None
        }
        // The page may have come to its end before the bar, and then no step of it asks for this.
        watches()
        room.stands()
    }

    private fun endSnap(with: Snap) {
        Signposter.end(Signposts.toolbarSnap, snap, with)
        snap = Interval.None
    }

    /** When it is within [near] of its end for good, in seconds. Looked at every 4 ms, once for each motion. */
    private inline fun arrival(way: Double, near: Double, value: (Double) -> Double): Double {
        var last = 0.0
        for (look in 0..LOOKS) (look * LOOK).let { if (abs(value(it) - way) > near) last = it }
        return last
    }

    override fun stopSnap(): Double {
        val wasRunning = spring.isRunning
        endSnap(Snap.Grabbed)
        spring.stop()
        return if (wasRunning) spring.value else ride.progress
    }

    override fun size(rest: ChromeRest) {
        Signposter.event(Signposts.pageInset, rest)
        room.size(rest)
    }

    override fun revealed(reason: ChromeRevealReason) = Signposter.event(Signposts.toolbarReveal, reason)

    /** To the end that its shorter size gives it. The engine lays out a little later than the view, and takes each step as far as it can by then. */
    override fun rise() {
        val page = (pages as PageArea).shownPage ?: return
        val from = page.scrollY
        val to = content - (height(size) * density).toInt()
        if (to <= from) return
        if (MotionPolicy.reduces) return page.scrollTo(page.scrollX, to)
        rising.run(Motion.crossfadeDuration, Motion.crossfade.curve, ViewStage(page)) { page.scrollTo(page.scrollX, from + ((to - from) * it).toInt()) }
    }

    private companion object {
        /** Of a progress: a tenth of a dp on its way. */
        const val LEAST = 0.002
        /** In pixels. */
        const val NEAR = 3.0
        const val LOOK = 0.004
        const val LOOKS = 250
        const val SLOWEST = 60f
        const val NEVER = Long.MIN_VALUE / 2
        /** Without a step of the page for so long, in ms, nothing coasts. */
        const val STILL = 100L
        const val LATE = 300L
        /** And for so long it stands. */
        const val STANDS = 200L
    }
}
