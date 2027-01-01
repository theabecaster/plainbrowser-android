package com.plainbrowser.ui.shell

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.HardwareBufferRenderer
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.view.View
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.SearchGround
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.addCapsule
import com.plainbrowser.ui.designsystem.followLook
import java.util.concurrent.Executor

/**
 * Every kind of drawing in the search's first opening, once more where nobody sees it. Android makes the GPU's program for a kind as it is first drawn, in the
 * middle of a frame, and keeps it on the disk from then on. Only the kind counts: how it is blended, cut, faded and turned, whether it lies on whole pixels.
 * So a new drawing in the opening belongs in here too; else `benchmark`'s `openFirst` has late frames.
 *
 * @param context with the look of the window
 */
class SearchDrawings(private val context: Context) {
    private var look = Look.Day
    init { View(context).followLook { look = it } }

    private val density = context.resources.displayMetrics.density
    private fun ink(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).also { it.color = color }
    /** As a view paints its ground. */
    private fun flat(color: Int) = Paint().also { it.color = color }

    private val pieces = listOf(::pressedPill, ::cardOnItsWay, ::openCard, ::privateCard, ::buttons, ::glass, ::border, ::borderAtRest, ::fadingLetters, ::letters)
    val count get() = pieces.size

    /** @param done on [answers]: whether it was drawn */
    fun draw(piece: Int, answers: Executor, done: (Boolean) -> Unit) {
        val buffer = HardwareBuffer.create(WIDTH, HEIGHT, HardwareBuffer.RGBA_8888, 1, HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE)
        val renderer = HardwareBufferRenderer(buffer)
        renderer.setContentRoot(node(WIDTH, HEIGHT, pieces[piece]))
        renderer.obtainRenderRequest().draw(answers) { result ->
            result.fence.close()
            renderer.close()
            buffer.close()
            done(result.status == HardwareBufferRenderer.RenderResult.SUCCESS)
        }
    }

    private fun node(width: Int, height: Int, draw: (Canvas) -> Unit) = RenderNode("ahead").apply {
        setPosition(0, 0, width, height)
        // A view says so. Without it Android fades each drawing by itself and makes no layer.
        setHasOverlappingRendering(true)
        draw(beginRecording())
        endRecording()
    }

    private fun pressedPill(canvas: Canvas) = canvas.drawPath(Path().apply { addCapsule(RectF(0f, 0f, PILL, FIELD)) }, ink(Palette.pressed[look]))

    /** With the dimmed page behind it. */
    private fun cardOnItsWay(canvas: Canvas) {
        canvas.drawRenderNode(node(WIDTH, HEIGHT) { it.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), flat(Palette.sheetScrim[look])) }.apply { alpha = HALF })
        for (isPrivate in listOf(false, true)) canvas.drawRenderNode(card(isPrivate).apply { alpha = HALF })
    }

    private fun openCard(canvas: Canvas) = canvas.drawRenderNode(card(isPrivate = false))

    // Its search may be the first after the drawings of a regular window.
    private fun privateCard(canvas: Canvas) = canvas.drawRenderNode(card(isPrivate = true))

    private fun card(isPrivate: Boolean): RenderNode {
        val wide = WIDTH - 2 * SIDE
        val paper = SearchPaper(density).apply {
            color(if (isPrivate) look.inPrivate else Look(look.isDark, isHighContrast = look.isHighContrast))
            fit(wide.toFloat(), HEIGHT.toFloat())
        }
        return node(wide, HEIGHT) {
            paper.draw(it)
            // The edge goes before the handle, as in the sheet: Android draws the two as one.
            paper.drawEdge(it)
            it.drawRoundRect(500.5f, 10.5f, 540.2f, 16.3f, 2.9f, 2.9f, ink(Palette.sheetGrabber[look]))
        }.apply {
            translationX = SIDE.toFloat()
            translationY = BETWEEN
        }
    }

    /** The bar's: on glass, and smaller as they go. */
    private fun buttons(canvas: Canvas) {
        val glass = Bitmap.createBitmap(BUTTON, BUTTON, Bitmap.Config.ARGB_8888).apply { eraseColor(SearchGround.field[look] and 0x80FFFFFF.toInt()) }
        val glyph = glyph(at = 40)
        for (size in listOf(1f, 0.93f)) canvas.drawRenderNode(node(BUTTON, BUTTON) {
            it.drawBitmap(glass, null, RectF(0f, 0f, BUTTON.toFloat(), BUTTON.toFloat()), null)
            glyph.draw(it)
        }.apply {
            alpha = HALF
            scaleX = size
            scaleY = size
        })
    }

    /**
     * The bar's as it goes: three parts of one picture ([com.plainbrowser.ui.designsystem.GlassView]), which fade as one. With a single part Android makes no
     * layer, and a picture's edges are smoothed only between two pixels and only by a paint that asks for it, as the glass's own does.
     */
    private fun glass(canvas: Canvas) {
        val glass = Bitmap.createBitmap(BUTTON, BUTTON, Bitmap.Config.ARGB_8888).apply { eraseColor(SearchGround.field[look] and 0x80FFFFFF.toInt()) }
        val layer = canvas.saveLayerAlpha(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), 128)
        canvas.translate(BETWEEN, BETWEEN)
        val end = BUTTON / 2
        val smooth = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        for ((from, to) in listOf(Rect(0, 0, end, BUTTON) to Rect(0, 0, end, BUTTON), Rect(end, 0, end + 1, BUTTON) to Rect(end, 0, 900, BUTTON), Rect(end + 1, 0, BUTTON, BUTTON) to Rect(900, 0, 900 + end, BUTTON))) {
            canvas.drawBitmap(glass, from, to, smooth)
        }
        canvas.restoreToCount(layer)
    }

    private fun border(canvas: Canvas) = FocusRim(context).drawAhead(canvas, 870.3f, FIELD + BETWEEN, share = 0.5)

    /** On whole pixels it is another kind. */
    private fun borderAtRest(canvas: Canvas) {
        FocusRim(context).drawAhead(canvas, 1016f, FIELD, share = 0.5)
        FocusRim(context).drawAhead(canvas, 1016f, FIELD, share = 1.0)
    }

    private fun fadingLetters(canvas: Canvas) = letters(canvas, HALF)
    private fun letters(canvas: Canvas) = letters(canvas, 1f)

    /**
     * What stands in the field: a selection, and a long address, its selection and a glyph that the field's round end cuts while it is narrower. The field
     * widens between two pixels and ends on whole ones, and what is cut is another kind in each. What does not reach the round end is not cut.
     */
    private fun letters(canvas: Canvas, fade: Float) = listOf(0f, BETWEEN).forEach { letters(canvas, fade, it) }

    private fun letters(canvas: Canvas, fade: Float, at: Float) {
        val letters = ink(Palette.textPrimary[look]).apply { textSize = 40f }
        val glyph = glyph(at = 940)
        fun selection(on: Canvas, end: Float) = on.drawRect(10.3f, 30.2f, end, 90.7f, ink(Palette.pressed[look]))
        canvas.drawRenderNode(node(1016, FIELD.toInt()) {
            selection(it, end = 400.6f)
            it.drawText("place", 12f, 80f, letters)
        }.apply {
            alpha = fade
            translationX = at
        })
        canvas.drawRenderNode(node(1016, FIELD.toInt()) {
            selection(it, end = 1000.6f)
            it.drawText("w".repeat(45), 12f, 80f, letters)
            glyph.draw(it)
        }.apply {
            alpha = fade
            translationX = at
            setOutline(Outline().apply { setRoundRect(0, 0, 975, FIELD.toInt(), FIELD / 2) })
            clipToOutline = true
        })
    }

    private fun glyph(at: Int) = Glyph.CopyLink.load(context, GlyphSize.inline(TextStyle.Body)).apply {
        setTint(Palette.accentOnGlass[look])
        setBounds(at, 40, at + 50, 90)
    }

    /** In pixels: about a phone's. */
    private companion object {
        const val WIDTH = 1100
        const val HEIGHT = 200
        const val PILL = 754f
        const val FIELD = 126f
        const val BUTTON = 136
        const val SIDE = 21
        /** Off the whole pixels, as a motion is. */
        const val BETWEEN = 0.3f
        const val HALF = 0.5f
    }
}
