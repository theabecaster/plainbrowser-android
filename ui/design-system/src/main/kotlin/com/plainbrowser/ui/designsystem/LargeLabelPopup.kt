package com.plainbrowser.ui.designsystem

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.TextView
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

/**
 * The twin of the iPhone's Large Content Viewer (docs/plan/03, 2.5 item 6): above the text size that bars follow, a finger that rests on a small control
 * shows its glyph and name large in the middle of the window. It lies over the whole host and takes no touch itself: the bar hands it its own touches
 * ([touch]). TalkBack does not find it, for the controls say their names.
 */
@SuppressLint("ViewConstructor")
class LargeLabelPopup(context: Context) : ViewGroup(context) {
    private val density = resources.displayMetrics.density
    private val card = Card(context)
    private val ink = SpringDriver(Motion.quick, restDistance = LEAST_INK)
    private val inkStage: MotionStage = object : MotionStage by ViewStage(this, card) { override val reducesMotion get() = false }
    private val turns = LargeLabelTurns(MainLater, ViewConfiguration.getLongPressTimeout().milliseconds, ::show)

    /** Runs as it comes and once the finger let go: the window's Back closes it meanwhile ([cancel]). */
    var changed: (() -> Unit)? = null
    val isShowing get() = turns.isShowing

    init {
        visibility = GONE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(card)
        followLook(card::color)
    }

    /**
     * A touch of the bar, from its `dispatchTouchEvent`. The bar asks [at] which control is under the finger, by the event's place in the bar.
     *
     * @return true while the label has the finger: the bar then sends its children a cancel, and nothing more of this touch
     */
    fun touch(event: MotionEvent, at: (x: Float, y: Float) -> LargeLabelled?): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                turns.fontScale = resources.configuration.fontScale
                turns.down(at(event.x, event.y))
            }
            MotionEvent.ACTION_MOVE -> turns.over(at(event.x, event.y))
            MotionEvent.ACTION_UP -> return turns.up(at(event.x, event.y)).also { if (it) changed?.invoke() }
            // A second finger is no hold.
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> cancel()
        }
        return turns.isShowing
    }

    fun cancel() {
        val was = isShowing
        turns.cancel()
        if (was) changed?.invoke()
    }

    override fun onDetachedFromWindow() {
        cancel()
        super.onDetachedFromWindow()
    }

    private fun show(control: LargeLabelled?) {
        if (control == null) return ink.animate(0.0, inkStage, completion = { visibility = GONE }, onFrame = { card.alpha = it.toFloat() })
        val comes = visibility != VISIBLE
        visibility = VISIBLE
        card.fill(control)
        ink.animate(1.0, inkStage) { card.alpha = it.toFloat() }
        if (comes) changed?.invoke()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(width, height)
        val most = minOf(width, height) - (2 * Spacing.xl * density).roundToInt()
        card.measure(MeasureSpec.makeMeasureSpec(maxOf(0, minOf(most, (MOST * density).roundToInt())), MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(maxOf(0, most), MeasureSpec.AT_MOST))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val x = (width - card.measuredWidth) / 2
        val y = (height - card.measuredHeight) / 2
        card.layout(x, y, x + card.measuredWidth, y + card.measuredHeight)
    }

    private class Card(context: Context) : ViewGroup(context) {
        private val density = resources.displayMetrics.density
        private val words = TextView(context).apply {
            setTextStyle(TextStyle.Title2)
            gravity = Gravity.CENTER
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private var glyph: Drawable? = null
        private var inkColor = 0
        private val side = (GLYPH * density).roundToInt()
        private val edge = (Spacing.xl * density).roundToInt()
        private val gap get() = if (glyph == null) 0 else side + (Spacing.m * density).roundToInt()

        init {
            setWillNotDraw(false)
            addView(words)
        }

        fun color(look: Look) {
            fill.color = (if (look.isDark && !look.isPrivate && !look.isHighContrast) Palette.surface else Palette.paperCard)[look]
            inkColor = Palette.ink[look]
            words.setTextColor(inkColor)
            glyph?.setTint(inkColor)
            invalidate()
        }

        fun fill(control: LargeLabelled) {
            words.text = control.label
            glyph = control.glyph?.load(context, GlyphSize.Empty)?.apply { setTint(inkColor) }
            requestLayout()
            invalidate()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val most = maxOf(0, MeasureSpec.getSize(widthMeasureSpec) - 2 * edge)
            words.measure(MeasureSpec.makeMeasureSpec(most, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(maxOf(0, MeasureSpec.getSize(heightMeasureSpec) - 2 * edge - gap), MeasureSpec.AT_MOST))
            setMeasuredDimension(maxOf(words.measuredWidth, if (glyph == null) 0 else side) + 2 * edge, words.measuredHeight + gap + 2 * edge)
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            glyph?.setBounds((width - side) / 2, edge, (width - side) / 2 + side, edge + side)
            val x = (width - words.measuredWidth) / 2
            words.layout(x, edge + gap, x + words.measuredWidth, edge + gap + words.measuredHeight)
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), CORNER * density, CORNER * density, fill)
            glyph?.draw(canvas)
        }
    }

    private companion object {
        /** In dp. */
        const val MOST = 320f
        const val GLYPH = 96f
        const val CORNER = 26f
        const val LEAST_INK = 0.004
    }
}
