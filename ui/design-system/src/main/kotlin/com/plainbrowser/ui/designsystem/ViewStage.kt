package com.plainbrowser.ui.designsystem

import android.view.View

/**
 * Views that a motion moves. While one runs, each of [moving] asks the display for its high rate, and takes that back when it is over, also
 * when the views went away in the middle.
 *
 * @param host what must be seen for the motion to go on.
 * @param moving the views that move themselves. Not a parent of them: its wish does not reach its children, and a view that does not move is
 *   not asked (docs/plan/03, 2.5 item 2).
 */
class ViewStage(private val host: View, private vararg val moving: View, override val clock: FrameClock = DisplayClock) : MotionStage {
    /** One view that moves by itself. */
    constructor(view: View) : this(view, view)

    override val isShown get() = host.isShown && host.windowVisibility == View.VISIBLE
    override val reducesMotion get() = MotionPolicy.reduces

    override fun began() { for (view in moving) FrameRateVote.of(view).ask() }
    override fun ended() { for (view in moving) FrameRateVote.of(view).takeBack() }
}

/**
 * A view's wish for the display's high rate (90 to 120 Hz; the iPhone asks for 80 to 120). It counts in each frame in which the view is drawn or
 * moves, so a view at rest costs nothing, but one that only blinks a cursor would: whoever asks takes it back. Two motions of one view ask
 * twice, and the wish stays until the second has ended.
 */
internal class FrameRateVote(private val rate: () -> Float, private val setRate: (Float) -> Unit) {
    private var askers = 0
    private var before = 0f

    fun ask() {
        if (askers++ > 0) return
        before = rate()
        setRate(View.REQUESTED_FRAME_RATE_CATEGORY_HIGH)
    }

    fun takeBack() {
        if (--askers == 0) setRate(before)
    }

    companion object {
        fun of(view: View) = view.getTag(R.id.plain_frame_rate_vote) as FrameRateVote?
            ?: FrameRateVote(view::getRequestedFrameRate, view::setRequestedFrameRate).also { view.setTag(R.id.plain_frame_rate_vote, it) }
    }
}

/** A way to go along the line, for `translationX`: to the right, and to the left where the screen is read from the right. */
fun View.towardsEnd(distance: Double) = towardsEnd(distance, isFromTheRight = layoutDirection == View.LAYOUT_DIRECTION_RTL)

internal fun towardsEnd(distance: Double, isFromTheRight: Boolean) = if (isFromTheRight) -distance else distance
