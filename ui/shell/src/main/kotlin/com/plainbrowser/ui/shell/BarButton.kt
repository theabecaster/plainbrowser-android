package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import com.plainbrowser.ui.designsystem.BarInk
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.LargeLabelled
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Metrics
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PlainColor
import com.plainbrowser.ui.designsystem.followLook
import kotlin.math.roundToInt

/**
 * A glyph on the bar's glass (`BarButton` in ShellUI/ButtonBar.swift). The view is as big as what a finger may take; the glyph stands where [glyphX] says, which
 * need not be its middle. It draws itself: an `ImageButton` brings a background with ripples, which costs the first frame.
 */
@SuppressLint("ViewConstructor")
internal class BarButton(context: Context, glyph: Glyph, private val size: GlyphSize, name: CharSequence) : View(context) {
    private val density = resources.displayMetrics.density
    private var drawing: Drawable = glyph.load(context, size)
    private val side = size.pixels(context)
    private val ground = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = RING * density
    }
    private var look = Look.Day

    /** The glyph's colour while it can act. */
    var ink: PlainColor = BarInk.glyph
        set(value) {
            if (field === value) return
            field = value
            color()
        }

    private var glyph = glyph

    /** What a long press shows large. Not the view itself: Kotlin does not take `View.isEnabled` for the interface's. */
    val large = object : LargeLabelled {
        override val label get() = "$contentDescription"
        override val glyph get() = this@BarButton.glyph
        override val hasMenu get() = isLongClickable
        override val isEnabled get() = this@BarButton.isEnabled
        override fun press() { performClick() }
    }

    /** The glyph's middle, from the view's left edge in pixels. */
    var glyphX = 0f
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** Opens the menu of a long press. Null: it has none. */
    var opensMenu: (() -> Unit)? = null
        set(value) {
            field = value
            isLongClickable = value != null
        }

    /** What a finger does that opened the menu, from its down on: it goes on over the rows (`PlainMenu.follow`). */
    var follows: ((MotionEvent) -> Unit)? = null
    private var down: MotionEvent? = null

    @SuppressLint("ClickableViewAccessibility") // A press stays the view's own.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val follows = follows
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            this.follows = null
            down?.recycle()
            down = if (opensMenu != null) MotionEvent.obtain(event) else null
        } else {
            follows?.invoke(event)
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            down?.recycle()
            down = null
            this.follows = null
        }
        return super.onTouchEvent(event)
    }

    /** Hands the finger that is on this button to [menu], if there is one: a key or TalkBack opens the menu without. */
    fun handTo(menu: (MotionEvent) -> Unit) {
        val down = down ?: return
        menu(down)
        follows = menu
    }

    init {
        contentDescription = name
        setOnLongClickListener { opensMenu?.let { it(); true } ?: false }
        isLongClickable = false
        isClickable = true
        isFocusable = true
        // Its own ring says it, in the glass's shape.
        defaultFocusHighlightEnabled = false
        followLook {
            look = it
            color()
        }
    }

    fun show(glyph: Glyph, name: CharSequence) {
        if (this.glyph != glyph) {
            this.glyph = glyph
            drawing = glyph.load(context, size)
            drawing.layoutDirection = layoutDirection
            color()
        }
        if (contentDescription != name) contentDescription = name
    }

    private fun color() {
        ground.color = Palette.pressed[look]
        ring.color = Palette.accentOnGlass[look]
        drawableStateChanged()
        invalidate()
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        drawing.setTint((if (isEnabled) ink else BarInk.glyphDimmed)[look])
        drawing.alpha = if (isPressed) PRESSED else 255
        invalidate()
    }

    override fun onRtlPropertiesChanged(layoutDirection: Int) {
        drawing.layoutDirection = layoutDirection
        invalidate()
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    override fun onDraw(canvas: Canvas) {
        val y = height / 2f
        val radius = Metrics.controlSize / 2 * density
        if (isHovered && isEnabled) canvas.drawCircle(glyphX, y, radius, ground)
        if (isFocused && !isInTouchMode) canvas.drawCircle(glyphX, y, radius - ring.strokeWidth, ring)
        val left = (glyphX - side / 2f).roundToInt()
        val top = (y - side / 2f).roundToInt()
        drawing.setBounds(left, top, left + side, top + side)
        drawing.draw(canvas)
    }

    private companion object {
        /** Dimmed under a finger, as the system's own plain button is on the iPhone: three tenths. */
        const val PRESSED = 77
        const val RING = 2f
    }
}
