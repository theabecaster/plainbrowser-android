package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.graphics.text.LineBreaker
import android.text.Layout
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.plainbrowser.ui.designsystem.Metrics
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.followLook
import com.plainbrowser.ui.designsystem.setTextStyle

/** What stands where a page cannot be shown: one sentence in Plain's words and one main button, as on the iPhone. */
@SuppressLint("ViewConstructor")
class PageStateView(context: Context) : StatePaper(context) {
    /**
     * @property message empty: paper alone, while a page is on its way
     * @property button null: nothing that the person could do here would help
     * @property second a quieter one, only where the person can help in two places
     */
    data class State(val message: String, val button: Button?, val second: Button? = null) {
        class Button(val title: String, val action: () -> Unit)
    }

    /** What a finger has over and under a button that is seen, in pixels: together the whole difference, whatever the screen's density. */
    private val unseen = pixels(Metrics.tapTarget) - pixels(Metrics.controlSize)
    private val unseenOver = unseen / 2

    private val message = TextView(context).apply {
        id = R.id.pageStateMessage
        setTextStyle(TextStyle.Body)
        gravity = Gravity.CENTER
        maxWidth = pixels(readableWidth(textSize / resources.displayMetrics.density))
        // Each line as full as it gets, as in the iPhone's label.
        breakStrategy = LineBreaker.BREAK_STRATEGY_SIMPLE
        hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
        followLook { setTextColor(Palette.textPrimary[it]) }
    }
    private val button = button(R.id.pageStateButton).apply {
        followLook {
            fun fill(color: Int) = GradientDrawable().apply { cornerRadius = pixels(Metrics.tapTarget).toFloat(); setColor(color) }
            val fills = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), fill(pressed(Palette.accent[it])))
                addState(intArrayOf(), fill(Palette.accent[it]))
                setExitFadeDuration(Motion.quick.duration.inWholeMilliseconds.toInt())
            }
            // Seen as high as the iPhone's, and a finger has Android's height.
            background = InsetDrawable(fills, 0, unseenOver, 0, unseen - unseenOver)
            pad()
            setTextColor(Palette.onAccent[it])
        }
    }
    private val second = button(R.id.pageStateSecond).apply {
        background = null
        pad()
        followLook {
            val color = Palette.accent[it]
            setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf()), intArrayOf(pressed(color), color)))
        }
    }

    /** After each background, which brings a padding of its own. */
    private fun Button.pad() = setPadding(pixels(BESIDE_WORDS), pixels(OVER_WORDS) + unseenOver, pixels(BESIDE_WORDS), pixels(OVER_WORDS) + unseen - unseenOver)

    private fun button(id: Int) = Button(context).apply {
        this.id = id
        setTextStyle(TextStyle.Body)
        isAllCaps = false
        stateListAnimator = null
        minHeight = pixels(Metrics.tapTarget)
        minWidth = pixels(Metrics.tapTarget)
        // Android's own button is never narrower than 88.
        minimumWidth = minWidth
    }

    private val column = LinearLayout(context)

    /** How far the phone's safe area goes on under this view, in pixels: under Plain's bar. */
    var below = 0
        set(value) {
            if (field == value) return
            field = value
            placeColumn()
        }

    override fun leftBelowChanged() = placeColumn()

    /** The iPhone's stands two steps above the middle of the safe area, which begins where this view does. Over the keyboard it is the middle of what that leaves. */
    private fun placeColumn() {
        val up = pixels(Spacing.xl * 4) - minOf(below, leftBelow)
        val around = pixels(Spacing.xl)
        column.setPadding(pixels(Spacing.s), around + maxOf(0, -up), pixels(Spacing.s), around + maxOf(0, up))
    }

    init {
        val wrap = LinearLayout.LayoutParams.WRAP_CONTENT
        placeColumn()
        addView(column.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(message, LinearLayout.LayoutParams(wrap, wrap))
            addView(button, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = pixels(Spacing.l) - unseenOver })
            addView(second, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = pixels(Spacing.xs) - unseen })
        })
    }

    fun show(state: State) {
        message.text = state.message
        message.visibility = if (state.message.isEmpty()) GONE else VISIBLE
        for ((view, what) in listOf(button to state.button, second to state.second)) {
            view.visibility = if (what == null) GONE else VISIBLE
            view.text = what?.title
            view.setOnClickListener { what?.action?.invoke() }
        }
    }

    private companion object {
        /** From a button's words to its edge, measured on the iPhone. */
        const val BESIDE_WORDS = 9.5f
        const val OVER_WORDS = 7f
        /** Lighter under the finger, as the iPhone's. */
        fun pressed(color: Int) = color and 0xFFFFFF or (0xBF shl 24)
    }
}

/** How wide a line of text may get on a wide window, in dp, where [text] is the size of its words: a straight line through the iPhone's widths at seven text sizes. */
internal fun readableWidth(text: Float) = 896 + 51.6f * (text - 17)
