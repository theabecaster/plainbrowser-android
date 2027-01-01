package com.plainbrowser.ui.designsystem

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/** What a held row's menu does to the window under it, as on the iPhone: all of it grows darker but the row, which stays as it is, with round corners and a shadow. */
class HeldRow internal constructor(private val density: Float) {
    /** In dp. */
    internal var corner = CORNER
    private val around = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG)

    /** @param share how much of the dimming is there, 0 to 1 */
    internal fun draw(canvas: Canvas, width: Int, height: Int, row: RectF, look: Look, share: Float) {
        val corner = corner * density
        around.rewind()
        around.fillType = Path.FillType.EVEN_ODD
        around.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        around.addRoundRect(row, corner, corner, Path.Direction.CW)
        val color = Palette.sheetDim[look]
        paint.color = color.withAlpha((color ushr 24) / 255.0 * share)
        canvas.drawPath(around, paint)
        shadow.setSoftShadow(CardOutline.SHADOW_RADIUS * density, CardOutline.SHADOW_DOWN * density, Palette.floatingShadow[look].withAlpha(CardOutline.SHADOW_INK * share))
        canvas.save()
        canvas.clipPath(around)
        canvas.drawRoundRect(row, corner, corner, shadow)
        canvas.restore()
    }

    companion object {
        /** In dp, of a row in the middle of its card. The first and the last row have the card's own corner, and have it on all sides. */
        const val CORNER = 12f
    }
}
