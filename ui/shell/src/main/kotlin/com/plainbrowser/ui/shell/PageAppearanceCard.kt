package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.platform.strings.R.string
import com.plainbrowser.ui.designsystem.GlassShape
import com.plainbrowser.ui.designsystem.GlassTint
import com.plainbrowser.ui.designsystem.GlassView
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Metrics
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.MotionStage
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.SpringDriver
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.ViewStage
import com.plainbrowser.ui.designsystem.followLook
import com.plainbrowser.ui.designsystem.setTextStyle
import com.plainbrowser.ui.designsystem.typeface
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The one suggestion to choose a page appearance: Dark on a light page in dark colors, Light on a dark page in light colors (`DarkPagesSuggestionView` in the iPhone's
 * shell). The shell decides when it shows (`DarkPagesSuggestion`) and hides it the moment its page is not on screen.
 *
 * Its shadow reaches past it, so what holds it does not clip its children.
 */
@SuppressLint("ViewConstructor")
class PageAppearanceCard(context: Context) : FrameLayout(context) {
    enum class Outcome { TurnOn, NoThanks, TimedOut, Hidden }
    private enum class Mark { Shown }

    /** From when it shows until it starts to leave. */
    private var offer: PageAppearanceOffer? = null
    val isShowing get() = offer != null

    private val density = resources.displayMetrics.density
    private val accessibility = context.getSystemService(AccessibilityManager::class.java)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val question = TextView(context).apply {
        setTextStyle(TextStyle.Subheadline)
        // The ink, not the secondary grey, which reads as disabled on glass.
        followLook { setTextColor(Palette.textPrimary[it]) }
    }
    private val words = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(TextView(context).apply {
            setTextStyle(TextStyle.Subheadline)
            typeface = TextStyle.Headline.typeface
            setText(string.s_page_appearance_950e8f6a)
            followLook { setTextColor(Palette.textPrimary[it]) }
        })
        addView(question, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = pixels(Spacing.xxs) })
        isFocusable = true
        isScreenReaderFocusable = true
    }
    private val noThanks = answer(R.id.pageAppearanceNoThanks, TextStyle.Subheadline, Outcome.NoThanks).apply {
        setText(string.s_no_thanks_c6394418)
        followLook { setTextColor(Palette.textPrimary[it]) }
    }
    private val turnOn = answer(R.id.pageAppearanceTurnOn, TextStyle.Headline, Outcome.TurnOn).apply { followLook { setTextColor(Palette.accentTextOnGlass[it]) } }
    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPaddingRelative(pixels(Spacing.l), pixels(Spacing.m), pixels(Spacing.s), pixels(Spacing.xs))
        // The sign reaches over its line, into the padding.
        clipChildren = false
        clipToPadding = false
        addView(LinearLayout(context).apply {
            clipChildren = false
            // At the largest sizes the words take the sign's room: beside it they break in the middle of a word.
            val side = GlyphSize.CardSign.pixels(context)
            if (!isLarge(context)) addView(sign(), LinearLayout.LayoutParams(side, side).apply {
                marginEnd = pixels(Spacing.s)
                // Its box is taller than the title's line, and stands around it.
                topMargin = (question.lineHeight - side) / 2
            })
            addView(words, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        })
        addView(Answers(), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = pixels(Spacing.xs) })
    }
    private val glass = GlassView(context, GlassShape.Rounded(CORNER), GlassTint.Card).apply { addView(column) }

    private val moves = ViewStage(this)
    /** The fade stays where the person asked for less movement; only the slide goes. */
    private val fades = object : MotionStage by moves { override val reducesMotion get() = false }
    private val ink = SpringDriver(Motion.reflow, restDistance = LEAST_INK)
    private val slide = CardSlide()
    private val timeOut = Runnable { offer?.end(Outcome.TimedOut) }
    private val readerChanged = AccessibilityManager.TouchExplorationStateChangeListener { keepTime() }
    private var downX = 0f
    private var downY = 0f

    init {
        id = R.id.pageAppearanceSuggestion
        clipChildren = false
        visibility = GONE
        addView(glass, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    /** What it will say: its height hangs on that. Not while it shows. */
    fun say(theme: PageAppearance) {
        check(!isShowing)
        val isLight = theme == PageAppearance.Light
        glass.isOverDark = isLight
        question.setText(if (isLight) string.s_show_every_website_light_even_ones_made_5ae689a3 else string.s_show_every_website_dark_even_ones_made_o_835f9813)
        turnOn.setText(if (isLight) string.s_use_light_a4132788 else string.s_use_dark_6756ec8b)
        words.contentDescription = context.getString(string.s_page_appearance_6e99325c, question.text)
    }

    /** While it shows another one it refuses, and the first stays as it is. */
    fun show(offer: PageAppearanceOffer): Boolean {
        if (isShowing || !offer.isOpen) return false
        say(offer.theme)
        this.offer = offer
        offer.left = ::leave
        Signposter.event(Signposts.darkPagesSuggestion, Mark.Shown)
        visibility = VISIBLE
        slide.turn(ink.value, toInk = 1.0, to = 0.0)
        draw(ink.value)
        ink.animate(1.0, fades, onFrame = ::draw)
        accessibility.addTouchExplorationStateChangeListener(readerChanged)
        keepTime()
        return true
    }

    /** With TalkBack there is no clock: it stays until it is answered or its page goes. Switched off, it has its whole time. */
    private fun keepTime() {
        removeCallbacks(timeOut)
        if (accessibility.isTouchExplorationEnabled) {
            post { if (isShowing) words.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) }
            return
        }
        val content = AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS
        postDelayed(timeOut, accessibility.getRecommendedTimeoutMillis(FixedChoices.darkPagesSuggestionDuration.inWholeMilliseconds.toInt(), content).toLong())
    }

    /** Without an answer: its page left the screen, or something else needs the place. */
    fun hide() { offer?.end(Outcome.Hidden) }

    private fun leave(outcome: Outcome) {
        offer = null
        accessibility.removeTouchExplorationStateChangeListener(readerChanged)
        removeCallbacks(timeOut)
        Signposter.event(Signposts.darkPagesSuggestion, outcome)
        slide.turn(ink.value, toInk = 0.0, to = CardSlide.LEAVING)
        ink.animate(0.0, fades, spring = Motion.quick, completion = { if (!isShowing) visibility = GONE }, onFrame = ::draw)
    }

    private fun draw(shown: Double) {
        glass.ink = shown.toFloat().coerceIn(0f, 1f)
        column.alpha = glass.ink
        translationY = if (moves.reducesMotion) 0f else (slide.at(shown) * density).toFloat()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        hide()
        // Nobody draws its way out.
        ink.complete()
    }

    /** A swipe that lands on the card is meant for the page: the card goes. One that leaves takes no finger. */
    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y }
            MotionEvent.ACTION_MOVE -> if (maxOf(abs(event.x - downX), abs(event.y - downY)) > slop) hide()
        }
        return !isShowing
    }

    /** What falls between its words and buttons is the card's, never the page's. */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_MOVE && maxOf(abs(event.x - downX), abs(event.y - downY)) > slop) hide()
        return true
    }

    /** Side by side at the end, and one under the other where they do not fit whole. */
    private inner class Answers : LinearLayout(context) {
        init {
            addView(noThanks)
            addView(turnOn)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val open = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            noThanks.measure(open, open)
            turnOn.measure(open, open)
            val isStacked = noThanks.measuredWidth + turnOn.measuredWidth + 2 * pixels(Spacing.xs) > MeasureSpec.getSize(widthMeasureSpec)
            orientation = if (isStacked) VERTICAL else HORIZONTAL
            gravity = Gravity.END
            stand(noThanks, isStacked)
            stand(turnOn, isStacked)
            (turnOn.layoutParams as LayoutParams).run {
                marginStart = if (isStacked) 0 else pixels(Spacing.xs)
                topMargin = if (isStacked) pixels(Spacing.xs) else 0
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }

        /** Under each other a finger has the whole line, and the words stay at its end. */
        private fun stand(button: Button, isStacked: Boolean) {
            button.layoutParams.width = if (isStacked) LayoutParams.MATCH_PARENT else LayoutParams.WRAP_CONTENT
            button.gravity = Gravity.CENTER_VERTICAL or if (isStacked) Gravity.END else Gravity.CENTER_HORIZONTAL
        }
    }

    private fun sign() = ImageView(context).apply {
        val drawn = Glyph.PageAppearance.load(context, GlyphSize.CardSign)
        setImageDrawable(drawn)
        followLook { drawn.setTint(Palette.accentOnGlass[it]) }
    }

    private fun answer(id: Int, style: TextStyle, outcome: Outcome) = Button(context).apply {
        this.id = id
        setTextStyle(TextStyle.Subheadline)
        typeface = style.typeface
        isAllCaps = false
        stateListAnimator = null
        minWidth = 0
        minimumWidth = 0
        minHeight = pixels(Metrics.tapTarget)
        minimumHeight = minHeight
        setPadding(pixels(Spacing.s), 0, pixels(Spacing.s), 0)
        followLook {
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(Palette.pressed[it]))
                addState(intArrayOf(android.R.attr.state_focused), ColorDrawable(Palette.pressed[it]))
            }
        }
        setOnClickListener { offer?.end(outcome) }
    }

    private fun pixels(dp: Float) = (dp * resources.displayMetrics.density).roundToInt()

    companion object {
        /** In dp, as on the iPhone. */
        internal const val WIDEST = 420f
        private const val CORNER = 22f
        private const val LEAST_INK = 0.004

        /** As for Plain's questions. */
        private const val LARGE_TEXT = 1.5f

        internal fun isLarge(context: Context) = context.resources.configuration.fontScale >= LARGE_TEXT
    }
}

/** How far below its place the card is, in dp, as its ink goes. Turned back halfway it goes on from where it is. */
internal class CardSlide {
    private var fromInk = 0.0
    private var toInk = 1.0
    private var from = ENTERING
    private var to = 0.0

    fun at(ink: Double) = if (toInk == fromInk) to else from + (to - from) * (ink - fromInk) / (toInk - fromInk)

    /** From [ink] on it goes to [to], where it is at [toInk]. One that is not seen comes from its beginning. */
    fun turn(ink: Double, toInk: Double, to: Double) {
        from = if (ink == 0.0) ENTERING else at(ink)
        fromInk = ink
        this.toInk = toInk
        this.to = to
    }

    companion object {
        const val ENTERING = 12.0
        /** It leaves for less than it came. */
        const val LEAVING = ENTERING * 0.66
    }
}
