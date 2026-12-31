package com.plainbrowser.ui.designsystem

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import com.plainbrowser.core.browsercore.HapticKind
import kotlin.math.roundToInt

/**
 * A round icon button that turns on in place: the search field's microphone and Browse for Me, the bars' Messages (docs/plan/03, 2.9.20, TD-105). On, the
 * filled glyph stands in a disc of its own colour at a fifth. How it turns is [CircleTurn]'s; the button draws the outline, and over it the filled look
 * clipped to the circle, by itself: a frame of a turn makes no layout and no object.
 *
 * The caller says what it is with `contentDescription`; TalkBack adds that it is selected.
 *
 * @param discSide in dp
 * @param onScale the filled glyph's size against the outline's: under 1 for a wide glyph that would come too close to the disc's edge
 */
@SuppressLint("ViewConstructor")
class ToggleCircleButton(
    context: Context, private val off: Glyph, on: Glyph, private val glyphSize: GlyphSize, private val discSide: Float = ToggleCircle.SIDE, private val onScale: Float = 1f,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val outline: Drawable = off.load(context, glyphSize)
    private val filled: Drawable = on.load(context, glyphSize)
    private val turn = CircleTurn(ViewStage(this), MainLater, { feel(it) }, ::invalidate)
    private val disc = Paint(Paint.ANTI_ALIAS_FLAG)
    private val circle = Path()
    private var ownLook = Look.Day

    /** Plays the turn's haptic, at its moment. */
    var feel: (HapticKind) -> Unit = Haptics::play

    var isPrivate = context.isPrivateLook
        set(value) {
            if (field == value) return
            field = value
            color()
        }

    /** The outline's colour. */
    var offColor: PlainColor = Palette.textSecondary
        set(value) {
            field = value
            color()
        }

    /** The glyph's middle, from the view's left edge in pixels; null for the view's own middle. A finger's place may reach further on one side. */
    var glyphX: Float? = null
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    private val middle get() = glyphX ?: (width / 2f)

    val isOn get() = turn.isOn

    /** What a hold shows large. */
    val large = object : LargeLabelled {
        override val label get() = "$contentDescription"
        override val glyph get() = off
        override val hasMenu get() = isLongClickable
        override val isEnabled get() = this@ToggleCircleButton.isEnabled
        override fun press() { performClick() }
    }

    init {
        isClickable = true
        isFocusable = true
        val side = glyphSize.pixels(context)
        for (glyph in listOf(outline, filled)) glyph.setBounds(-side / 2, -side / 2, side - side / 2, side - side / 2)
        followLook {
            ownLook = it
            color()
        }
        followReduceMotion { turn.settle() }
    }

    private fun color() {
        val look = if (isPrivate) ownLook.inPrivate else ownLook
        val ink = Palette.accentOnGlass[look]
        outline.setTint(offColor[look])
        filled.setTint(ink)
        disc.color = ink.withAlpha(DISC_INK)
        invalidate()
    }

    /** Turns on or off where it stands, from the finger whose tap asked for it. */
    fun setOn(on: Boolean, animated: Boolean = true) {
        if (on == isOn) return
        turn.setOn(on, animated, glyphSize.pixels(context) * ToggleCircle.REACH)
        isSelected = on
    }

    /** The glyph swells once inside its disc: it still listens. */
    fun nudge() = turn.nudge()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val least = (Metrics.tapTarget * density).roundToInt()
        setMeasuredDimension(resolveSize(least, widthMeasureSpec), resolveSize(least, heightMeasureSpec))
    }

    override fun onRtlPropertiesChanged(layoutDirection: Int) {
        outline.layoutDirection = layoutDirection
        filled.layoutDirection = layoutDirection
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> turn.pressed(event.x - middle, event.y - height / 2f, isFelt = event.getToolType(0) != MotionEvent.TOOL_TYPE_MOUSE)
            // Slid away, it is no longer pressed.
            MotionEvent.ACTION_UP -> if (isPressed) turn.pressEnded() else turn.pressCancelled()
            MotionEvent.ACTION_CANCEL -> turn.pressCancelled()
        }
        return super.onTouchEvent(event)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (action == AccessibilityNodeInfo.ACTION_CLICK) turn.pressedByName()
        return super.performAccessibilityAction(action, arguments)
    }

    override fun getAccessibilityClassName(): CharSequence = android.widget.Button::class.java.name

    override fun onDraw(canvas: Canvas) {
        canvas.translate(middle, height / 2f)
        val share = turn.share
        val radius = ToggleCircle.radius(share, discSide * density)
        val scale = ToggleCircle.scale(share, onScale)
        // The circle goes from where it began to the middle as it grows.
        val x = turn.originX * (1 - share)
        val y = turn.originY * (1 - share)
        val clips = share > 0 && share < 1
        if (clips) {
            circle.rewind()
            circle.addCircle(x, y, radius, Path.Direction.CW)
        }
        drawOutline(canvas, scale, clips)
        if (share > 0) drawFilled(canvas, x, y, radius, scale, clips)
    }

    private fun drawOutline(canvas: Canvas, scale: Float, clips: Boolean) {
        val ink = (turn.offInk * 255).roundToInt()
        if (ink == 0) return
        val saved = canvas.save()
        if (clips) canvas.clipOutPath(circle)
        // With less movement each look keeps its own size: the outline never takes the filled one's.
        if (clips) canvas.scale(scale, scale)
        outline.alpha = ink
        outline.draw(canvas)
        canvas.restoreToCount(saved)
    }

    private fun drawFilled(canvas: Canvas, x: Float, y: Float, radius: Float, scale: Float, clips: Boolean) {
        val ink = turn.onInk
        if (ink <= 0) return
        val saved = canvas.save()
        val own = disc.alpha
        disc.alpha = (own * ink).roundToInt()
        canvas.drawCircle(x, y, radius, disc)
        disc.alpha = own
        if (clips) canvas.clipPath(circle)
        canvas.scale(scale * turn.swell, scale * turn.swell)
        filled.alpha = (ink * turn.dim * 255).roundToInt()
        filled.draw(canvas)
        canvas.restoreToCount(saved)
    }

    companion object {
        private const val DISC_INK = 0.2

        /** Messages in a bar: its disc is as wide as the control, and the glyph stops growing before it fills that. */
        fun messages(context: Context) = ToggleCircleButton(
            context, Glyph.Messages, Glyph.MessagesShown, GlyphSize.Bar, discSide = Metrics.controlSize, onScale = ToggleCircle.bubbles(GlyphSize.Bar.textSize),
        ).apply { offColor = BarInk.glyph }
    }
}
