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
import com.plainbrowser.ui.designsystem.ToggleCircleButton
import com.plainbrowser.ui.designsystem.ViewStage
import com.plainbrowser.ui.designsystem.crossfade
import com.plainbrowser.ui.designsystem.followLook
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit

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
    private val buttons = mutableMapOf<FieldOption, View>()

    /** What shows once all is at rest, from the trailing end inward. */
    val shown get() = motion.shown

    /** What the options take from the field's text, in pixels. */
    val room get() = motion.shown.size * target

    init { clipChildren = false }

    private val copy by lazy(LazyThreadSafetyMode.NONE) { FieldOptionButton(context, Glyph.CopyLink, isAccent = true, fieldHeight) }
    private val mic by lazy(LazyThreadSafetyMode.NONE) {
        val side = FieldOptionsMotion.side(resources.configuration.fontScale.toDouble(), fieldHeight)
        ToggleCircleButton(context, Glyph.Microphone, Glyph.Dictating, GlyphSize.inDisc(FieldOptionsMotion.glyph(side).toFloat()), side.toFloat()).apply { offColor = SearchGround.sign }
    }

    private fun button(option: FieldOption) = buttons.getOrPut(option) {
        val (button, id, name) = when (option) {
            FieldOption.Copy -> Triple(copy, R.id.fieldCopy, Words.string.s_copy_link_724e78a3)
            FieldOption.Clear -> Triple(FieldOptionButton(context, Glyph.Dismiss, isAccent = false, fieldHeight), R.id.fieldClear, Words.string.s_clear_text_b0470df9)
            FieldOption.Mic -> Triple(mic, R.id.fieldMic, Words.string.s_dictate_0b7004c8)
        }
        button.also {
            it.id = id
            it.contentDescription = context.getString(name)
            if (option == FieldOption.Mic) nameMicrophone()
            it.setOnClickListener { if (option in motion.shown) pressed(option) }
            addView(it)
        }
    }

    private var listens = false
    private var comes = false

    /** Its name says what a tap does, so "selected" would say it twice. */
    private fun nameMicrophone() {
        mic.isSelected = false
        mic.contentDescription = context.getString(if (listens) Words.string.s_stop_dictation_bf399ffa else Words.string.s_dictate_0b7004c8)
        mic.stateDescription = if (comes) context.getString(Words.string.s_dictation_downloading_fc23b332) else null
    }

    /**
     * The microphone as it is now. Each letter that is typed asks: one that is as before costs nothing, and one that nobody has seen yet is not made.
     *
     * @param comes its language is on its way to the phone
     * @return how long whatever takes its place waits, so that it is seen to turn off first
     */
    fun showMicrophone(listens: Boolean, comes: Boolean, animates: Boolean): Double {
        if (listens == this.listens && comes == this.comes) return 0.0
        this.listens = listens
        this.comes = comes
        if (!listens && FieldOption.Mic !in buttons) return 0.0
        val moves = animates && isShown && FieldOption.Mic in motion.shown
        val _ = button(FieldOption.Mic)
        val wasOn = mic.isOn
        mic.setOn(listens, moves)
        nameMicrophone()
        return if (wasOn && !listens && moves) (if (MotionPolicy.reduces) Motion.crossfadeDuration else Motion.optionTurn.duration - Motion.stepFadeOut).toDouble(DurationUnit.SECONDS) else 0.0
    }

    fun nudgeMicrophone() { if (FieldOption.Mic in motion.shown && mic.isOn) mic.nudge() }

    /**
     * @param animates while the field is seen; else it is simply so
     * @param after what leaves waits for so many seconds
     */
    fun show(next: List<FieldOption>, animates: Boolean, after: Double = 0.0) {
        if (next == motion.shown) return
        for (option in next) button(option)
        // One on its way out is still seen, and takes no finger from the one that comes.
        for ((option, button) in buttons) button.isClickable = option in next
        if (!animates || !isShown) {
            driver.stop()
            motion.show(next)
            place()
        } else if (MotionPolicy.reduces && after == 0.0 && next.any { it in motion.shown }) {
            crossfade { show(next, animates = false) }
        } else {
            val whole = motion.change(next, after)
            driver.run(whole.seconds, Curve.Linear, stage) {
                motion.at(it * whole)
                place()
            }
        }
        for ((option, button) in buttons) button.importantForAccessibility = if (option in next) IMPORTANT_FOR_ACCESSIBILITY_YES else IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun showCopied(isCopied: Boolean, animates: Boolean) {
        val _ = button(FieldOption.Copy)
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
