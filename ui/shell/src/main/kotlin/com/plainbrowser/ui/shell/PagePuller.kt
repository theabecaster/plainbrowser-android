package com.plainbrowser.ui.shell

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.MotionEvent
import android.view.View
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.core.browsercore.PagePull
import com.plainbrowser.core.browsercore.PullConsent
import com.plainbrowser.core.browsercore.PullToRefreshTracker
import com.plainbrowser.core.browsercore.pullAnswerLongest
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.ui.designsystem.Haptics
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.SpringDriver
import com.plainbrowser.ui.designsystem.ViewStage

/**
 * Takes the page down with a finger that goes on past its top, and loads it again when it is let go far enough down. The page itself is told of a finger that rests
 * there, so on the way back up it scrolls on without a jump.
 */
internal class PagePuller(private val pages: PageArea, private val arrow: PullArrow, private val room: Room) {
    interface Room {
        /** Whether the page on the screen can be loaded again by a pull. */
        val mayReload: Boolean

        /** What is seen in the gap. */
        val ground: Int

        fun reload()
    }

    private val density = pages.resources.displayMetrics.density
    // It stands there always: a view that gets or loses its ground is laid out.
    private val gap = ColorDrawable(Color.TRANSPARENT).also { pages.background = it }
    private val back = SpringDriver(Motion.content, restDistance = 0.5)
    private val tracker = PullToRefreshTracker()
    private val consent = PullConsent()
    private val waited = Runnable { does(consent.waited()) }

    private var page: View? = null
    private var pull = PagePull(0.0)
    private var isDown = false
    private var isPulled = false

    /** What the page is told, less where the finger is, once a second finger came or the page said no: nothing moves the page any more then. */
    private var held = Float.NaN
    private var y = 0f

    /** Of this finger's pull alone. */
    private var way = 0.0

    /** The event for the page: this one, or another that the caller recycles. */
    fun told(event: MotionEvent): MotionEvent {
        y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> goesDown()
            MotionEvent.ACTION_POINTER_DOWN -> if (isPulled && held.isNaN()) lets() else isDown = false
            MotionEvent.ACTION_MOVE -> if (isPulled && held.isNaN()) goes()
        }
        val page = page
        val by = when {
            !isPulled || page == null -> 0f
            held.isNaN() -> (pull.told(y.toDouble()) - y).toFloat() + page.translationY
            else -> held + page.translationY
        }
        val ends = event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL
        // What came between two frames would take the page back up for a moment.
        val told = if (by == 0f) event else MotionEvent.obtainNoHistory(event).apply { offsetLocation(0f, by) }
        if (ends) {
            if (isPulled && held.isNaN()) letGo(isArmed = event.actionMasked == MotionEvent.ACTION_UP && (tracker.isArmed || consent.isAwaited && way >= FixedChoices.pullToRefreshThreshold))
            isDown = false
            isPulled = false
        }
        return told
    }

    private fun goesDown() {
        isDown = true
        isPulled = false
        held = Float.NaN
        way = 0.0
        // On its way back it is caught where it stands. Not one that takes no pull, and not the view of a page that broke off.
        if (known == false || page?.run { parent === pages && translationY > 0 } != true) return
        back.stop()
        isPulled = true
        pull.ended()
        pull.caught(y.toDouble(), back.value)
        // The view of a page that has gone is caught, and asks nobody.
        if (isOfPage) begins()
        goes()
    }

    /** The page has nothing left above, and this step of the finger is for nobody in it. @param mayReload null: the page is asked, and [answered] says it. */
    fun pulled(mayReload: Boolean?) {
        known = mayReload
        isOfPage = true
        if (!isDown || mayReload == false) return
        if (!isPulled) {
            val page = pages.shownPage ?: return
            isPulled = true
            this.page = page
            pull = PagePull(page.height.toDouble())
            gap.color = room.ground
            begins()
        }
        pull.began(y.toDouble())
    }

    /** What the page on the screen has said. */
    private var known: Boolean? = null

    /** The page that is there has told of a pull itself. */
    private var isOfPage = false

    private fun begins() {
        if (consent.began(known)) pages.postDelayed(waited, FixedChoices.pullAnswerLongest.inWholeMilliseconds)
    }

    /** What the page says of its edge, when it was not known as the pull began. */
    fun answered(mayReload: Boolean) {
        known = mayReload
        does(consent.answered(mayReload))
        if (!mayReload && isPulled && held.isNaN()) lets()
    }

    private fun goes() {
        val to = pull.way(y.toDouble())
        page?.translationY = to.toFloat()
        way = to / density
        tracks()
    }

    private fun tracks() {
        if (arrow.isTurning || !consent.isGiven || !room.mayReload) return
        arrow.follow(way)
        when (tracker.pulled(way)) {
            PullToRefreshTracker.Change.Armed -> {
                Haptics.play(HapticKind.Threshold)
                Signposter.event(Signposts.pullToRefreshArm)
                arrow.arm(true)
            }
            PullToRefreshTracker.Change.Disarmed -> {
                Haptics.play(HapticKind.Selection)
                arrow.arm(false)
            }
            null -> Unit
        }
    }

    /** The page goes back to its place under the finger that is still there. */
    private fun lets() {
        held = (pull.told(y.toDouble()) - y).toFloat()
        letGo(isArmed = false)
    }

    private fun letGo(isArmed: Boolean) {
        val _ = tracker.released()
        // One that turns already loads the page.
        does(consent.lifted(isArmed && !arrow.isTurning && room.mayReload))
        val page = page ?: return
        back.jump(page.translationY.toDouble())
        back.animate(0.0, ViewStage(page), completion = {
            gap.color = Color.TRANSPARENT
            // It may be closed while this window stays.
            if (!isPulled) this.page = null
        }) { page.translationY = it.toFloat() }
    }

    private fun does(act: PullConsent.Act) {
        if (!consent.isAwaited) pages.removeCallbacks(waited)
        when (act) {
            PullConsent.Act.None -> if (isPulled && held.isNaN()) tracks()
            PullConsent.Act.Leave -> {
                val _ = tracker.released()
                arrow.leave()
            }
            PullConsent.Act.Reload -> {
                Signposter.event(Signposts.pullToRefresh)
                arrow.turn()
                room.reload()
            }
        }
    }

    /** Its load is over, or none came. */
    fun loaded() = arrow.ended()

    /** The window is left with a finger on the page, whose end may never be told: that is no release. */
    fun drop() {
        if (isPulled && held.isNaN()) lets()
        isDown = false
    }

    /** Another document comes, or this one anew. The page stays with the finger, and this pull loads nothing any more. */
    fun pageLeaves() {
        pages.removeCallbacks(waited)
        known = null
        isOfPage = false
        consent.ended()
        val _ = tracker.released()
        arrow.leave()
    }

    /** Another page is on the screen: all of it is over at once. */
    fun ends() {
        pageLeaves()
        back.stop()
        page?.translationY = 0f
        page = null
        isPulled = false
        isDown = false
        gap.color = Color.TRANSPARENT
        arrow.ended()
        arrow.leave()
    }
}
