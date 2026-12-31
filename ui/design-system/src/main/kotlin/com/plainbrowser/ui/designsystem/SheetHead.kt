package com.plainbrowser.ui.designsystem

import android.graphics.Path

/**
 * A sheet's outline as the iPhone has it: its upper corners are iOS's continuous ones, which begin to bend 1.53 radii before the corner, where a circle begins at one.
 * The lower corners are square: they lie at the window's edge.
 */
fun Path.addSheetHead(left: Float, top: Float, right: Float, bottom: Float, corner: Float) {
    fun leftX(at: Int) = left + corner * HEAD[at]
    fun rightX(at: Int) = right - corner * HEAD[at]
    fun y(at: Int) = top + corner * HEAD[at + 1]
    moveTo(left, bottom)
    lineTo(leftX(18), y(18))
    cubicTo(leftX(16), y(16), leftX(14), y(14), leftX(12), y(12))
    cubicTo(leftX(10), y(10), leftX(8), y(8), leftX(6), y(6))
    cubicTo(leftX(4), y(4), leftX(2), y(2), leftX(0), y(0))
    lineTo(rightX(0), y(0))
    cubicTo(rightX(2), y(2), rightX(4), y(4), rightX(6), y(6))
    cubicTo(rightX(8), y(8), rightX(10), y(10), rightX(12), y(12))
    cubicTo(rightX(14), y(14), rightX(16), y(16), rightX(18), y(18))
    lineTo(right, bottom)
    close()
}

/** From the top edge round to the side, in radii from the corner: measured on the iPhone's picture, within a third of a point. */
private val HEAD = floatArrayOf(
    1.5287f, 0f, 1.0885f, 0f, 0.8684f, 0f, 0.6507f, 0.0702f,
    0.3728f, 0.1691f, 0.1691f, 0.3728f, 0.0749f, 0.6315f,
    0f, 0.8684f, 0f, 1.0885f, 0f, 1.5287f,
)
