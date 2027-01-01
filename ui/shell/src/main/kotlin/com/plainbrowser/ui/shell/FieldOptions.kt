package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.Curve
import com.plainbrowser.ui.designsystem.CurveDriver
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Metrics
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.SearchGround
import com.plainbrowser.ui.designsystem.ViewStage
import com.plainbrowser.ui.designsystem.crossfade
import com.plainbrowser.ui.designsystem.followLook
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

/**
 * The search field's trailing end (`FieldOptions.swift`): each option is always the same button in the same place, so a change is only one of what shows
 * ([FieldOptionsMotion]). Only a button that is seen takes a touch; the rest is the text's.
 *
 * @param fieldHeight in dp
 */
@SuppressLint("ViewConstructor")
internal class FieldOptions(context: Context, private val fieldHeight: Double, private val pressed: (FieldOption) -> Unit) : ViewGroup(context) {
    private val target = (Metrics.controlSize * resources.displayMetrics.density).roundToInt()
    private val motion = FieldOptionsMotion()
    private val driver = CurveDriver()
    private val stage = ViewStage(this)
    private val buttons = mutableMapOf<FieldOption, FieldOptionButton>()

    /** What shows once all is at rest, from the trailing end inward. */
    val shown get() = motion.shown

    /** What the options take from the field's text, in pixels. */
    val room get() = motion.shown.size * target

    init { clipChildren = false }

    private fun button(option: FieldOption) = buttons.getOrPut(option) {
        val (glyph, name) = when (option) {
            FieldOption.Copy -> Glyph.CopyLink to Words.string.s_copy_link_724e78a3
            FieldOption.Clear -> Glyph.Dismiss to Words.string.s_clear_text_b0470df9
            FieldOption.Mic -> error("it comes with dictation")
        }
        FieldOptionButton(context, glyph, option == FieldOption.Copy, fieldHeight).also {
            it.id = when (option) {
                FieldOption.Copy -> R.id.fieldCopy
                FieldOption.Clear -> R.id.fieldClear
                FieldOption.Mic -> NO_ID
            }
            it.contentDescription = context.getString(name)
            it.setOnClickListener { pressed(option) }
            addView(it)
        }
    }

    /** @param animates while the field is seen; else it is simply so */
    fun show(next: List<FieldOption>, animates: Boolean) {
        if (next == motion.shown) return
        for (option in next) button(option)
        if (!animates || !isShown) {
            driver.stop()
            motion.show(next)
            place()
        } else if (MotionPolicy.reduces && next.any { it in motion.shown }) {
            crossfade { show(next, animates = false) }
        } else {
            val whole = motion.change(next)
            driver.run(whole.seconds, Curve.Linear, stage) {
                motion.at(it * whole)
                place()
            }
        }
        for ((option, button) in buttons) button.importantForAccessibility = if (option in next) IMPORTANT_FOR_ACCESSIBILITY_YES else IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun showCopied(isCopied: Boolean, animates: Boolean) {
        val copy = button(FieldOption.Copy)
        copy.contentDescription = context.getString(if (isCopied) Words.string.s_copied_8d525e5f else Words.string.s_copy_link_724e78a3)
        val glyph = if (isCopied) Glyph.Copied else Glyph.CopyLink
        if (copy.glyph == glyph) return
        if (animates && isShown) crossfade { copy.glyph = glyph } else copy.glyph = glyph
    }

    private fun place() {
        val isFromTheRight = layoutDirection == LAYOUT_DIRECTION_RTL
        for ((option, button) in buttons) {
            val ink = motion.ink(option).toFloat()
            button.alpha = ink
            button.visibility = if (ink > 0) VISIBLE else INVISIBLE
            val scale = if (MotionPolicy.reduces) 1f else (Motion.closeScale + (1 - Motion.closeScale) * ink).toFloat()
            button.scaleX = scale
            button.scaleY = scale
            val way = (motion.place(option) * target).toFloat()
            button.translationX = if (isFromTheRight) way else -way
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val side = MeasureSpec.makeMeasureSpec(target, MeasureSpec.EXACTLY)
        for (at in 0 until childCount) getChildAt(at).measure(side, side)
        setMeasuredDimension(FieldOptionsMotion.MOST * target, target)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val left = if (layoutDirection == LAYOUT_DIRECTION_RTL) 0 else width - target
        for (at in 0 until childCount) getChildAt(at).layout(left, 0, left + target, target)
        place()
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean = event.actionMasked == MotionEvent.ACTION_DOWN && !touches(event)

    private fun touches(event: MotionEvent): Boolean {
        // The field has not come so far yet: the finger is the text's.
        if (alpha == 0f) return false
        val fromEnd = if (layoutDirection == LAYOUT_DIRECTION_RTL) event.x else width - event.x
        return motion.touched(fromEnd / target.toDouble()) != null
    }
}

/** One option: a glyph in a round button. It draws itself, as [BarButton] does. */
@SuppressLint("ViewConstructor")
internal class FieldOptionButton(context: Context, glyph: Glyph, private val isAccent: Boolean, fieldHeight: Double) : View(context) {
    private val density = resources.displayMetrics.density
    private val size: GlyphSize = GlyphSize.inDisc(FieldOptionsMotion.glyph(FieldOptionsMotion.side(resources.configuration.fontScale.toDouble(), fieldHeight)).toFloat())
    private var drawing: Drawable = glyph.load(context, size)
    private val side: Int = size.pixels(context)
    private var look = Look.Day
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * density
    }

    var glyph: Glyph = glyph
        set(value) {
            field = value
            drawing = value.load(context, size)
            color()
        }

    init {
        isClickable = true
        isFocusable = true
        defaultFocusHighlightEnabled = false
        followLook {
            look = it
            color()
        }
    }

    private fun color() {
        ring.color = Palette.accentOnGlass[look]
        drawing.setTint((if (isAccent) Palette.accentOnGlass else SearchGround.sign)[look])
        drawableStateChanged()
        invalidate()
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        drawing.alpha = if (isPressed) 128 else 255
        invalidate()
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    override fun onDraw(canvas: Canvas) {
        if (isFocused && !isInTouchMode) canvas.drawCircle(width / 2f, height / 2f, width / 2f - ring.strokeWidth * 2, ring)
        val left = (width - side) / 2
        val top = (height - side) / 2
        drawing.setBounds(left, top, left + side, top + side)
        drawing.draw(canvas)
    }
}
