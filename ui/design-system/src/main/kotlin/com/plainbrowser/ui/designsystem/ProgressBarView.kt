package com.plainbrowser.ui.designsystem

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.ProgressCreep

/**
 * Plain's progress bar: mint to blue, ending in a coral tip; in private grey to Coal's ink (docs/plan/03, SH-012 and TD-109). A page's load wears it along
 * the address pill's foot, a transfer with a [track]. Its rules are [LoadLine]'s.
 *
 * It is as high as its host makes it, 2.5 dp on the pill, and its ends are round. The gradient lies under it at its full length and is moved, so the tip is
 * always coral and a step makes no layout. It fills from the left in every language, as the iPhone's does.
 *
 * TalkBack skips it: the pill, or the transfer's row, says how far it is.
 */
@SuppressLint("ViewConstructor")
class ProgressBarView(context: Context, private val track: Boolean = false, creep: ProgressCreep? = null) : View(context) {
    private val face = object : LoadLineFace {
        override fun setShare(share: Float) {
            if (share == this@ProgressBarView.share) return
            this@ProgressBarView.share = share
            invalidate()
        }

        override fun setInk(ink: Float) { alpha = ink }
    }
    private var share = 0f
    private val line = LoadLine(face, ViewStage(this), MainLater, track, creep).apply { isAttached = false }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ground = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ends = Path()
    private var ownLook = Look.Day

    /** The colours of private browsing, while a private tab is on screen. */
    var isPrivate = context.isPrivateLook
        set(value) {
            if (field == value) return
            field = value
            color()
        }

    /** How far it is, 0 to 1: the last report, or the creep's last step. */
    val progress get() = line.progress

    init {
        alpha = 0f
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        followLook {
            ownLook = it
            color()
        }
    }

    fun begin() = line.begin()
    fun setProgress(value: Double, animated: Boolean = true) = line.setProgress(value, animated)
    fun finish() = line.finish()
    fun reset() = line.reset()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        line.isAttached = true
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        line.isAttached = false
    }

    // Its parts lie side by side and the shown one hides the track: no layer of its own for a fade.
    override fun hasOverlappingRendering() = track

    private fun color() {
        val look = if (isPrivate) ownLook.inPrivate else ownLook
        val colors = if (look.isPrivate) Palette.privateProgress else Palette.progress
        ground.color = Palette.paperHairline[look]
        fill.shader = if (width == 0) null else LinearGradient(0f, 0f, width.toFloat(), 0f, IntArray(colors.size) { colors[it][look] }, STOPS, Shader.TileMode.CLAMP)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val corner = h / 2f
        ends.rewind()
        ends.addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), corner, corner, Path.Direction.CW)
        color()
    }

    override fun onDraw(canvas: Canvas) {
        val wide = width.toFloat()
        canvas.clipPath(ends)
        if (track) canvas.drawRect(0f, 0f, wide, height.toFloat(), ground)
        if (share <= 0f) return
        canvas.translate(-(1 - share) * wide, 0f)
        canvas.drawRect(0f, 0f, wide, height.toFloat(), fill)
    }

    companion object {
        private val STOPS = floatArrayOf(0f, 0.82f, 1f)

        /** A page's load: it creeps while the server is quiet. */
        fun pageLoad(context: Context) = ProgressBarView(context, creep = FixedChoices.progressCreep)
    }
}
