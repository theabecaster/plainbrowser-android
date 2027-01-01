package com.plainbrowser.ui.designsystem

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import kotlin.math.roundToInt

/** How a card of glass is drawn: its ground, what lies behind it, its edge and the light that falls in from above. [view] covers all of the window's part that the card lies over. */
internal class CardGlass(private val view: View) {
    private val density = view.resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    /** What lies behind, in the glass's colours, over all of [view]; drawn over [fill], which is the glass until it is there. */
    private val seen = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val light = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = LIGHT * density }
    var behind: Bitmap? = null
        private set
    private val coming = CurveDriver()
    val outline = CardOutline(density)
    /** Where the card is, in [view]. Whoever changes it calls [lightUp]. */
    val shape = RectF()
    var look = Look.of(view.context)
        private set

    /** As in [MenuBlur.glass]; no number until it has a colour. */
    var lit = Double.NaN
        private set

    fun color(look: Look, lit: Double) {
        this.look = look
        this.lit = lit
        fill.color = MenuTone.of(Palette.paperCard[look], look, lit)
        fill.setSoftShadow(CardOutline.SHADOW_RADIUS * density, CardOutline.SHADOW_DOWN * density, Palette.floatingShadow[look].withAlpha(CardOutline.SHADOW_INK))
        edge.strokeWidth = EDGE * density
        lightUp()
    }

    /**
     * The picture is there, as a rule before anything of the card is seen; else it comes in softly.
     *
     * @param acrossX how many of the view's pixels one of its own is
     */
    fun stand(picture: Bitmap, acrossX: Float, acrossY: Float, isUnseen: Boolean) {
        dropBehind()
        behind = picture
        seen.shader = BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setScale(acrossX, acrossY) })
        }
        if (isUnseen) seen.alpha = 255
        else coming.run(Motion.popoverCardFade, Curve.EaseOut, ViewStage(view)) {
            seen.alpha = (it * 255).roundToInt()
            view.invalidate()
        }
        view.invalidate()
    }

    fun dropBehind() {
        coming.stop()
        seen.shader = null
        seen.alpha = 0
        behind?.recycle()
        behind = null
        view.invalidate()
    }

    fun draw(canvas: Canvas) {
        if (shape.isEmpty) return
        outline.draw(canvas, shape, 0f, fill)
        if (behind != null) outline.draw(canvas, shape, 0f, seen)
        outline.draw(canvas, shape, -light.strokeWidth / 2, light)
        // Around the glass, not on it.
        outline.draw(canvas, shape, edge.strokeWidth / 2, edge)
    }

    /** The edge is dark at the sides and nearly gone above and below; the light is the other way round. */
    fun lightUp() {
        view.invalidate()
        if (shape.isEmpty) return
        val corner = CardOutline.CORNER * density
        val sides = (if (look.isDark) 0.65 else 0.30)
        val ends = (if (look.isDark) 0.25 else 0.12)
        val bend = (corner / shape.height()).coerceAtMost(0.5f)
        fun down(vararg inks: Pair<Float, Int>) = LinearGradient(0f, shape.top, 0f, shape.bottom, IntArray(inks.size) { inks[it].second }, FloatArray(inks.size) { inks[it].first }, Shader.TileMode.CLAMP)
        val black = 0xFF shl 24
        val white = 0xFFFFFF
        edge.shader = down(0f to black.withAlpha(ends), bend to black.withAlpha(sides), 1 - bend to black.withAlpha(sides), 1f to black.withAlpha(ends))
        light.shader = down(0f to white.withAlpha(if (look.isDark) 0.30 else 0.80), bend to white.withAlpha(0.0), 1 - bend / 2 to white.withAlpha(0.0), 1f to white.withAlpha(0.12))
    }

    private companion object {
        /** In dp, as in the iPhone's pictures: a fine dark edge. */
        const val EDGE = 2f / 3
        const val LIGHT = 1f
    }
}
