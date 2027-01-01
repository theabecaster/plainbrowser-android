package com.plainbrowser.ui.designsystem

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/** The side of a card that its pointer stands on. [turn]: from a pointer that hangs down. */
internal enum class CardSide(val turn: Float) { Left(90f), Top(180f), Right(-90f), Bottom(0f) }

/** The outline of a menu's card: round corners, and for a question the pointer that grows out of its edge. */
internal class CardOutline(private val density: Float) {
    private val path = Path()
    private val pointer = Path()
    private val turned = Matrix()
    private val corners = FloatArray(8)
    private var tip = 0f
    private var side: CardSide? = null

    /** @param at where the pointer's middle is along its [side], in the card's view. No side: it has none */
    fun points(at: Float, side: CardSide?) {
        tip = at
        this.side = side
    }

    /** @param out how far outside the card's own edge, in pixels */
    fun draw(canvas: Canvas, card: RectF, out: Float, paint: Paint) {
        val corner = CORNER * density + out
        val side = side ?: return canvas.drawRoundRect(card.left - out, card.top - out, card.right + out, card.bottom + out, corner, corner, paint)
        path.rewind()
        path.addRoundRect(card.left - out, card.top - out, card.right + out, card.bottom + out, squeezed(card, side, corner), Path.Direction.CW)
        point(out * (STEEP - 1))
        turned.setRotate(side.turn)
        when (side) {
            CardSide.Left -> turned.postTranslate(card.left - out, tip)
            CardSide.Top -> turned.postTranslate(tip, card.top - out)
            CardSide.Right -> turned.postTranslate(card.right + out, tip)
            CardSide.Bottom -> turned.postTranslate(tip, card.bottom + out)
        }
        pointer.transform(turned)
        path.op(pointer, Path.Op.UNION)
        canvas.drawPath(path, paint)
    }

    /** A corner near the pointer is shorter along that side, so that the pointer's foot has its place. */
    private fun squeezed(card: RectF, side: CardSide, corner: Float): FloatArray {
        val isUpright = side == CardSide.Left || side == CardSide.Right
        val foot = FOOT * density
        val first = (tip - foot - if (isUpright) card.top else card.left).coerceIn(0f, corner)
        val last = ((if (isUpright) card.bottom else card.right) - tip - foot).coerceIn(0f, corner)
        corners.fill(corner)
        // Left and right, then up and down, of each corner: top left, top right, bottom right, bottom left.
        when (side) {
            CardSide.Left -> { corners[1] = first; corners[7] = last }
            CardSide.Top -> { corners[0] = first; corners[2] = last }
            CardSide.Right -> { corners[3] = first; corners[5] = last }
            CardSide.Bottom -> { corners[6] = first; corners[4] = last }
        }
        return corners
    }

    /** As measured in the iPhone's pictures: soft shoulders, straight sides and a round tip. Here it hangs down from 0, 0. */
    private fun point(out: Float) = pointer.run {
        fun x(dp: Float) = dp * density
        fun y(dp: Float) = out + dp * density
        rewind()
        // Its foot lies inside the card, so that no seam is left.
        moveTo(x(-FOOT), x(-2f))
        lineTo(x(-FOOT), 0f)
        cubicTo(x(-13.3f), 0f, x(-12.3f), y(1.2f), x(-10.8f), y(2.8f))
        lineTo(x(-2.9f), y(11.4f))
        cubicTo(x(-1.3f), y(13.1f), x(1.3f), y(13.1f), x(2.9f), y(11.4f))
        lineTo(x(10.8f), y(2.8f))
        cubicTo(x(12.3f), y(1.2f), x(13.3f), 0f, x(FOOT), 0f)
        lineTo(x(FOOT), x(-2f))
        close()
    }

    companion object {
        /** In dp: the card's corner, how far the pointer stands out, and half of its foot, and how near its middle comes to the card's corner. */
        const val CORNER = 32f
        const val POINTER = 12.7f
        private const val FOOT = 16f
        const val LEAST = FOOT + 12
        /** A wide shadow that is hardly seen. */
        const val SHADOW_RADIUS = 24f
        const val SHADOW_DOWN = 4f
        const val SHADOW_INK = 0.11
        /** A step out from the pointer's sloped side is this much along its height. */
        private const val STEEP = 1.45f
    }
}
