package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.os.PowerManager
import android.view.View
import com.plainbrowser.ui.designsystem.CapsuleLine
import com.plainbrowser.ui.designsystem.CurveDriver
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.ViewStage
import com.plainbrowser.ui.designsystem.followLook

/** The search field's border from mint to Lagoon (`FocusRim.swift`). [FocusRimMotion] says when it shows and how it runs out of the finger's place. */
@SuppressLint("ViewConstructor")
internal class FocusRim(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private var look = Look.Day
    private val power = context.getSystemService(PowerManager::class.java)
    private val motion = FocusRimMotion {
        FocusRimMotion.entrance(look.isHighContrast, isPlain = MotionPolicy.reduces || power.isPowerSaveMode)
    }
    private val growth = CurveDriver()
    private val stage = ViewStage(this)

    /** How far the growth is, 1 when none runs. */
    private var share = 1.0

    /** Where the finger touched, as a share of the width from its left. */
    var origin = 0.5

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = WIDTH * density
    }
    private val layer = Paint()

    /** Clear to solid over one pixel, stretched to the soft end by [place]. */
    private val softEnd = LinearGradient(0f, 0f, 1f, 0f, IntArray(STEPS + 1) { step -> (step / STEPS.toFloat()).let { (255 * it * it * (3 - 2 * it) + 0.5f).toInt() shl 24 } }, null, Shader.TileMode.CLAMP)
    private val veil = Paint().apply {
        blendMode = BlendMode.DST_IN
        shader = softEnd
    }
    private val place = Matrix()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        followLook {
            look = it
            color()
        }
    }

    private fun color() {
        if (width == 0) return
        stroke.shader = colors(width.toFloat())
        invalidate()
    }

    private fun colors(width: Float) = LinearGradient(0f, 0f, width, 0f, Palette.focusRim(look), null, Shader.TileMode.CLAMP)

    /** As large as the field that it is laid over, and it asks for no room itself: a plain View would take all that there is, and the field would grow with it. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(resolveSize(0, widthMeasureSpec), resolveSize(0, heightMeasureSpec))

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        setSize(w.toFloat(), h.toFloat())
        color()
    }

    private var wide = 0f
    private var high = 0f
    private val line = CapsuleLine()

    /** The size of the glass that it goes round, in pixels, while that is on its way from the pill's. */
    fun setSize(width: Float, height: Float) {
        if (width == wide && height == high) return
        line.fit(width, height, inset = stroke.strokeWidth / 2)
        wide = width
        high = height
        invalidate()
    }

    fun comes() = motion.comes()

    fun leaves(from: Double, isHeld: Boolean = false) = motion.leaves(from, isHeld)

    /** [next]: 0 resting, 1 open. */
    fun setProgress(next: Double, isMoving: Boolean) {
        motion.setProgress(next, isMoving)
        if (!motion.mayGrow && growth.isRunning) growth.stop()
        if (motion.takesGrowth()) {
            share = 0.0
            growth.run(Motion.fieldBorder, Motion.fieldBorderCurve, stage) {
                share = it
                invalidate()
            }
        }
        if (!growth.isRunning) share = 1.0
        invalidate()
    }

    // It is only a line, and a layer for its alpha is not wanted.
    override fun hasOverlappingRendering() = false

    override fun onDraw(canvas: Canvas) = draw(canvas, motion.ink)

    /** For [SearchDrawings]: a border that stands in no window. */
    fun drawAhead(canvas: Canvas, width: Float, height: Float, share: Double) {
        setSize(width, height)
        stroke.shader = colors(width)
        this.share = share
        draw(canvas, 1.0)
    }

    private fun draw(canvas: Canvas, ink: Double) {
        if (ink <= 0) return
        val right = wide
        val bottom = high
        if (share >= 1) {
            stroke.alpha = (255 * ink + 0.5).toInt()
            canvas.drawPath(line.path, stroke)
            return
        }
        val veiled = FocusRimMotion.veil(origin, wide / density.toDouble(), share)
        val soft = (veiled.soft * density).toFloat()
        if (soft < 1) return
        stroke.alpha = 255
        layer.alpha = (255 * ink + 0.5).toInt()
        canvas.saveLayer(0f, 0f, right, bottom, layer)
        canvas.drawPath(line.path, stroke)
        // Each half of the veil on its own side of the finger's place, where both are solid.
        val middle = (origin * wide).toInt().toFloat()
        place.setScale(soft, 1f)
        place.postTranslate((veiled.start * density).toFloat(), 0f)
        softEnd.setLocalMatrix(place)
        canvas.drawRect(0f, 0f, middle, bottom, veil)
        place.setScale(-soft, 1f)
        place.postTranslate((veiled.end * density).toFloat(), 0f)
        softEnd.setLocalMatrix(place)
        canvas.drawRect(middle, 0f, right, bottom, veil)
        canvas.restore()
    }

    private companion object {
        const val WIDTH = 2f
        const val STEPS = 16
    }
}
