package com.plainbrowser.ui.shell

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.ReplacementSpan
import android.text.style.TypefaceSpan
import android.util.TypedValue
import com.plainbrowser.core.browsercore.PillCut
import com.plainbrowser.core.browsercore.PillFace
import com.plainbrowser.core.browsercore.PillInk
import com.plainbrowser.core.browsercore.PillLead
import com.plainbrowser.core.browsercore.PillPiece
import com.plainbrowser.core.browsercore.PillText
import com.plainbrowser.ui.designsystem.BarInk
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PlainColor
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.typeface
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Sets the pill's text in the phone's own letters: how wide it is, for `PillFit`, and its one line. */
internal class PillLettering(private val context: Context) {
    private val metrics = context.resources.displayMetrics
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = TextStyle.Body.typeface
        // As the iPhone's pill: past its largest usual size the text would leave the glass.
        textSize = minOf(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, TextStyle.Body.sp, metrics), GlyphSize.PILL_MOST * metrics.density)
    }
    private val signs = HashMap<PillLead, Drawable>()

    /** From the text's top to its bottom, in pixels. */
    val height: Float = paint.fontMetrics.run { descent - ascent }

    /** In dp. */
    fun width(text: PillText): Double = Layout.getDesiredWidth(spanned(text, null), paint) / metrics.density.toDouble()

    fun line(face: PillFace, look: Look): Layout {
        val text = spanned(face.text, look)
        val whole = ceil(Layout.getDesiredWidth(text, paint)).toInt()
        // Only what is no host cuts itself. A host is drawn whole, smaller or with its head out of sight.
        val cut = when (face.cut) {
            PillCut.HostFades -> null
            PillCut.Start -> TextUtils.TruncateAt.START
            PillCut.Middle -> TextUtils.TruncateAt.MIDDLE
            PillCut.End -> TextUtils.TruncateAt.END
        }
        val width = if (cut == null) whole else minOf(whole, (face.room * metrics.density).toInt())
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, maxOf(width, 0))
            // What a cut leaves is less than the room.
            .setAlignment(if (width < whole) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL)
            // What fades is drawn in two parts, the mark or sign at the left and the rest: letters that run from the right must not take the mark to the other end.
            .setMaxLines(1).setEllipsize(cut).setIncludePad(false).setTextDirection(if (face.fades) TextDirectionHeuristics.LTR else TextDirectionHeuristics.FIRSTSTRONG_LTR).build()
    }

    /** @param look null for the width alone */
    private fun spanned(text: PillText, look: Look?): CharSequence {
        val out = SpannableStringBuilder()
        for (piece in text.pieces) {
            val start = out.length
            val color = look?.let { ink(piece.ink)[it] } ?: 0
            when (piece) {
                is PillPiece.Words -> {
                    out.append(piece.text)
                    if (piece.isStrong) out.over(start, TypefaceSpan(TextStyle.Headline.typeface))
                    if (look != null) out.over(start, ForegroundColorSpan(color))
                }
                is PillPiece.Sign -> {
                    out.append(PillText.SIGN)
                    out.over(start, SignSpan(signs.getOrPut(piece.of) { glyph(piece.of).load(context, GlyphSize.PillSign) }, GlyphSize.PillSign.pixels(context), color))
                }
            }
        }
        return out
    }

    private fun SpannableStringBuilder.over(start: Int, span: Any) = setSpan(span, start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

    private fun ink(of: PillInk): PlainColor = when (of) {
        PillInk.Site -> Palette.textPrimary
        PillInk.Quiet -> Palette.textSecondary
        PillInk.Placeholder -> Palette.placeholderInk
        PillInk.Private -> BarInk.privateMark
    }

    private fun glyph(of: PillLead) = when (of) {
        PillLead.Private -> Glyph.PrivateMark
        PillLead.Reader -> Glyph.Reader
        PillLead.PostView -> Glyph.PostView
        PillLead.Translated -> Glyph.Translate
        PillLead.NotSecure -> Glyph.Insecure
    }

    /** A glyph as a letter, in the middle of the capitals' height. */
    private class SignSpan(private val glyph: Drawable, private val side: Int, private val color: Int) : ReplacementSpan() {
        override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, metrics: Paint.FontMetricsInt?): Int {
            // Without this a text that is one sign alone would have no height.
            if (metrics != null) paint.getFontMetricsInt(metrics)
            return side
        }

        override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
            val capitals = paint.textSize * CAPITALS
            val left = x.roundToInt()
            val above = (y - capitals / 2 - side / 2f).roundToInt()
            glyph.setBounds(left, above, left + side, above + side)
            glyph.setTint(color)
            glyph.draw(canvas)
        }

        private companion object {
            /** The height of a capital in the phone's sans, of the text's size. */
            const val CAPITALS = 0.711f
        }
    }
}
