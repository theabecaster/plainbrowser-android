package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.followLook

/** The light at the foot of the start page. It belongs to the whole window, so it goes on under the bars. */
internal class StartLight {
    private val paint = Paint(Paint.DITHER_FLAG)

    /** @param top the window's first line and [bottom] its end, where the light is whole, in the pixels of the view that draws */
    fun place(top: Int, bottom: Int, color: Int) {
        paint.shader = if (bottom <= top) null else {
            val steps = List(STEPS + 1) { it / STEPS.toFloat() }
            LinearGradient(
                0f, top + (bottom - top) * FROM, 0f, bottom.toFloat(),
                LongArray(steps.size) { at -> strength(steps[at], color).let { (red, green, blue, alpha) -> Color.pack(red, green, blue, alpha) } }, steps.toFloatArray(), Shader.TileMode.CLAMP,
            )
        }
    }

    fun draw(canvas: Canvas, width: Int, height: Int) { if (paint.shader != null) canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint) }

    companion object {
        /** From this share of the height on it gets stronger. */
        private const val FROM = 0.35f
        /** Android mixes colours another way than iOS between two stops. Over an eighth of the way nobody sees it. */
        private const val STEPS = 8

        /** As on the iPhone it comes out of clear black, which dims the paper a little on the way: red, green, blue and alpha from 0 to 1. */
        fun strength(share: Float, color: Int): List<Float> =
            listOf(color ushr 16 and 0xFF, color ushr 8 and 0xFF, color and 0xFF, color ushr 24).map { it / 255f * share }
    }
}

/** The start page's light where the pages do not reach: under Plain's bar and beside a cutout. */
@SuppressLint("ViewConstructor")
internal class StartLightAround(context: Context, private val pages: View) : View(context) {
    private val light = StartLight()
    private var color = 0

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
        followLook { color = (if (it.isPrivate) Palette.privateGlow else Palette.startGlow)[it]; place() }
    }

    private fun place() {
        light.place(0, height, color)
        invalidate()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) = place()

    override fun onDraw(canvas: Canvas) {
        canvas.clipOutRect(pages.left, pages.top, pages.right, pages.bottom)
        light.draw(canvas, width, height)
    }
}
