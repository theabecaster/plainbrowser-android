package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.text.LineBreaker
import android.text.Layout
import android.view.Gravity
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.plainbrowser.ui.designsystem.Metrics
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Paper
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.followLook
import com.plainbrowser.ui.designsystem.setTextStyle
import kotlin.math.roundToInt

/** What stands where a page cannot be shown: one sentence in Plain's words and one main button, as on the iPhone. It scrolls where large text has no room. */
@SuppressLint("ViewConstructor")
class PageStateView(context: Context) : ScrollView(context) {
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
        followLook { setTextColor(Palette.ink[it]) }
    }
    private val button = button(R.id.pageStateButton) { fill, ripple ->
        followLook {
            fill.setColor(Palette.accentOnPaper[it])
            setTextColor(Palette.onAccentOnPaper[it])
            ripple.setColor(ColorStateList.valueOf(Palette.onAccentOnPaper[it] and 0xFFFFFF or PRESSED))
        }
    }
    private val second = button(R.id.pageStateSecond) { fill, ripple ->
        fill.setColor(Color.TRANSPARENT)
        followLook {
            setTextColor(Palette.accentOnPaper[it])
            ripple.setColor(ColorStateList.valueOf(Palette.accentOnPaper[it] and 0xFFFFFF or PRESSED))
        }
    }

    private fun button(id: Int, colours: Button.(GradientDrawable, RippleDrawable) -> Unit) = Button(context).apply {
        this.id = id
        setTextStyle(TextStyle.Body)
        isAllCaps = false
        stateListAnimator = null
        minHeight = pixels(Metrics.tapTarget)
        minWidth = pixels(Metrics.tapTarget)
        setPadding(pixels(Spacing.xl), pixels(Spacing.s), pixels(Spacing.xl), pixels(Spacing.s))
        val fill = GradientDrawable().apply { cornerRadius = pixels(Metrics.tapTarget).toFloat() }
        // A mask, so that a press shows on a button without a colour of its own.
        val ripple = RippleDrawable(ColorStateList.valueOf(0), fill, GradientDrawable().apply {
            cornerRadius = pixels(Metrics.tapTarget).toFloat()
            setColor(Color.WHITE)
        })
        background = ripple
        colours(fill, ripple)
    }

    init {
        isFillViewport = true
        Paper.applyTo(this)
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

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // It comes long after the window was told.
        requestApplyInsets()
    }

    private var keyboard = 0

    /** The keyboard stays when this comes, as on the iPhone. The button can be scrolled above it. The bars of the phone and of Plain lie outside. */
    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom
        makeRoom()
        return insets
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (changed) post(::makeRoom)
    }

    private fun makeRoom() {
        val place = IntArray(2).also(::getLocationInWindow)
        setPadding(0, 0, 0, maxOf(0, keyboard - (rootView.height - place[1] - height)))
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

    private fun pixels(dp: Float) = (dp * resources.displayMetrics.density).roundToInt()

    private companion object {
        /** A line of text stays readable on a wide window, in dp. */
        const val MOST_WIDE = 560f
        const val PRESSED = 0x33000000
    }
}
