package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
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

    private val message = TextView(context).apply {
        id = R.id.pageStateMessage
        setTextStyle(TextStyle.Body)
        gravity = Gravity.CENTER
        maxWidth = pixels(MOST_WIDE)
        breakStrategy = LineBreaker.BREAK_STRATEGY_BALANCED
        hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
        followLook { setTextColor(Palette.textPrimary[it]) }
    }
    private val button = button(R.id.pageStateButton).apply {
        followLook {
            fun fill(color: Int) = GradientDrawable().apply { cornerRadius = pixels(Metrics.tapTarget).toFloat(); setColor(color) }
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), fill(pressed(Palette.accent[it])))
                addState(intArrayOf(), fill(Palette.accent[it]))
                setExitFadeDuration(Motion.quick.duration.inWholeMilliseconds.toInt())
            }
            setTextColor(Palette.onAccent[it])
        }
    }
    private val second = button(R.id.pageStateSecond).apply {
        background = null
        followLook {
            val color = Palette.accent[it]
            setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf()), intArrayOf(pressed(color), color)))
        }
    }

    private fun button(id: Int) = Button(context).apply {
        this.id = id
        setTextStyle(TextStyle.Body)
        isAllCaps = false
        stateListAnimator = null
        minHeight = pixels(Metrics.tapTarget)
        minWidth = pixels(Metrics.tapTarget)
        setPadding(pixels(Spacing.m), pixels(Spacing.s), pixels(Spacing.m), pixels(Spacing.s))
    }

    init {
        val wrap = LinearLayout.LayoutParams.WRAP_CONTENT
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            // The iPhone's stands two steps above the middle.
            setPadding(pixels(Spacing.xl), pixels(Spacing.xl), pixels(Spacing.xl), pixels(Spacing.xl * 5))
            addView(message, LinearLayout.LayoutParams(wrap, wrap))
            addView(button, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = pixels(Spacing.l) })
            addView(second, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = pixels(Spacing.xs) })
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
        /** A line of text stays readable on a wide window, in dp. */
        const val MOST_WIDE = 560f
        /** Lighter under the finger, as the iPhone's. */
        fun pressed(color: Int) = color and 0xFFFFFF or (0xBF shl 24)
    }
}
