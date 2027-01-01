package com.plainbrowser.ui.designsystem

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import android.view.WindowInsets
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.regularWindowHeight
import kotlin.math.roundToInt

/**
 * What lies over a private window while Recents shows its card: Coal and the disc with the mark, the look `cover` of the iPhone's `PrivateShield`. It comes
 * at once and goes with a short fade. It stands in its window all the time and is only not drawn, so that it needs no layout when it comes.
 *
 * @param context has the private look
 */
@SuppressLint("ViewConstructor")
class PrivateCoverView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val cover = Cover(this)
    private val fade = CurveDriver()
    private val stage = ViewStage(this)
    private var wasDrawn = false

    private val glow = Paint()
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0 }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = LINE * density
    }
    private var look = Look.of(context)
    private var side = 0f
    private var mark = Glyph.PrivateMark.load(context, size(SIDE))
    private var middle = 0f

    init {
        id = R.id.privateCover
        visibility = INVISIBLE
        Paper.applyTo(this)
        followLook { look = it; color() }
    }

    fun cover() {
        fade.stop()
        wasDrawn = false
        alpha = 1f
        isClickable = true
        visibility = VISIBLE
        cover.lay()
    }

    fun uncover() {
        if (visibility != VISIBLE || !isClickable) return
        // The page takes touches from now on.
        isClickable = false
        cover.lift()
        // One that came and went within a frame, as when a link comes to a window in front, was never seen, and its fade would be a blink.
        if (!wasDrawn) return end()
        fade.run(Motion.privateUncover.duration, Motion.privateUncover.curve, stage, completion = ::end) { alpha = (1 - it).toFloat() }
    }

    private fun end() { visibility = INVISIBLE }

    private fun color() {
        val accent = Palette.privateAccent[look]
        shadow.setSoftShadow(SHADOW_RADIUS * density, 0f, accent.withAlpha(SHADOW_INK))
        fill.color = accent.withAlpha(FILL_INK)
        line.color = accent.withAlpha(LINE_INK)
        mark.setTint(accent)
        glow()
        invalidate()
    }

    private fun glow() {
        val light = Palette.privateGlow[look]
        glow.shader = LinearGradient(0f, height / 2f, 0f, height.toFloat(), light.withAlpha(0.0), light, Shader.TileMode.CLAMP)
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) = place()

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        place()
        return insets
    }

    private fun place() {
        if (height == 0) return
        glow()
        val safe = rootWindowInsets?.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val top = safe?.top ?: 0
        val room = height - top - (safe?.bottom ?: 0)
        val now = (if (height < FixedChoices.regularWindowHeight * density) SMALL_SIDE else SIDE) * density
        if (now != side) {
            side = now
            mark = Glyph.PrivateMark.load(context, size(side / density)).apply { setTint(Palette.privateAccent[look]) }
        }
        middle = maxOf(top + room * FixedChoices.privateLockMarkHeight.toFloat(), top + Spacing.m * density + side / 2)
        val half = size(side / density).pixels(context) / 2f
        mark.setBounds((width / 2f - half).roundToInt(), (middle - half).roundToInt(), (width / 2f + half).roundToInt(), (middle + half).roundToInt())
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        wasDrawn = true
        val center = width / 2f
        canvas.drawRect(0f, height / 2f, width.toFloat(), height.toFloat(), glow)
        canvas.drawCircle(center, middle, side / 2, shadow)
        canvas.drawCircle(center, middle, side / 2, fill)
        canvas.drawCircle(center, middle, (side - line.strokeWidth) / 2, line)
        mark.draw(canvas)
    }

    private companion object {
        /** The disc, and where the height is short, in dp. */
        const val SIDE = 88f
        const val SMALL_SIDE = 64f
        const val MARK_SHARE = 0.42f
        const val FILL_INK = 0.12
        const val LINE_INK = 0.1
        const val LINE = 0.5f
        const val SHADOW_INK = 0.32
        const val SHADOW_RADIUS = 28f

        /** The iPhone's is medium, the weight of the regular drawing, in the usual scale: it is a picture, not a button. */
        fun size(side: Float) = GlyphSize(side * MARK_SHARE, GlyphScale.Medium, isSemibold = false, growsWithText = false)
    }
}
