package com.plainbrowser.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Shader
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import android.widget.TextView
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PaletteRoles
import com.plainbrowser.ui.designsystem.PlainColor
import com.plainbrowser.ui.designsystem.Radius
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.SpringDriver
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.ViewStage
import com.plainbrowser.ui.designsystem.followLook
import com.plainbrowser.ui.designsystem.moveOrCrossfade
import com.plainbrowser.ui.designsystem.setTextStyle
import com.plainbrowser.ui.designsystem.towardsEnd
import com.plainbrowser.ui.designsystem.typeface

// The parts of [TokensActivity]. Hundreds of samples are a few views that draw, not a view each.

internal fun Context.dp(value: Float) = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics))
internal fun Context.sp(value: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)

internal class RoundedEdge(private val radius: Float) : ViewOutlineProvider() {
    override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, radius)
}

/** As many equal columns as fit the width it gets, so a phone has one and an open foldable two or three. */
@SuppressLint("ViewConstructor")
internal class Columns(context: Context, private val minimum: Int, private val gap: Int, private val rowGap: Int = gap) : ViewGroup(context) {
    private var columns = 1

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val width = MeasureSpec.getSize(widthSpec)
        columns = ((width + gap) / (minimum + gap)).coerceIn(1, maxOf(childCount, 1))
        val child = MeasureSpec.makeMeasureSpec((width - gap * (columns - 1)) / columns, MeasureSpec.EXACTLY)
        for (i in 0 until childCount) getChildAt(i).measure(child, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val rows = (0 until childCount step columns).map(::rowHeight)
        setMeasuredDimension(width, rows.sum() + rowGap * maxOf(rows.size - 1, 0))
    }

    private fun rowHeight(first: Int) = (first until minOf(first + columns, childCount)).maxOf { getChildAt(it).measuredHeight }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        var top = 0
        for (first in 0 until childCount step columns) {
            for (i in first until minOf(first + columns, childCount)) getChildAt(i).run {
                val at = (i - first) * (measuredWidth + gap)
                val left = if (this@Columns.layoutDirection == LAYOUT_DIRECTION_RTL) r - l - at - measuredWidth else at
                layout(left, top, left + measuredWidth, top + measuredHeight)
            }
            top += rowHeight(first) + rowGap
        }
    }
}

/** One glyph, centered, in the look of the screen or in [look] for good. */
@SuppressLint("ViewConstructor")
internal class GlyphView(context: Context, glyph: Glyph, size: GlyphSize, color: PlainColor, look: Look? = null, private val side: Int = size.pixels(context)) : View(context) {
    private val drawing = glyph.load(context, size)

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        if (look != null) drawing.setTint(color[look]) else followLook {
            drawing.setTint(color[it])
            invalidate()
        }
    }

    override fun onRtlPropertiesChanged(layoutDirection: Int) {
        drawing.layoutDirection = layoutDirection
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val left = (width - side) / 2
        val top = (height - side) / 2
        drawing.setBounds(left, top, left + side, top + side)
        drawing.draw(canvas)
    }
}

/** Samples in a grid, each with lines of small text under it. */
@SuppressLint("ViewConstructor")
internal abstract class SamplesView(context: Context, protected var look: Look, private val count: Int, private val least: Float, private val sample: Int, private val lines: Int) : View(context) {
    private val name = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = context.sp(TextStyle.Caption2.sp)
        typeface = TextStyle.Caption2.typeface
    }
    private val line = name.fontSpacing
    private val gap = context.dp(Spacing.s)
    private val cell = sample + line * lines + gap * 1.5f
    private var columns = 1

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val width = MeasureSpec.getSize(widthSpec)
        // Larger text gets wider cells.
        columns = ((width + gap) / (context.sp(least) + gap)).toInt().coerceAtLeast(1)
        setMeasuredDimension(width, Math.ceil(((count + columns - 1) / columns * cell).toDouble()).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        name.color = Palette.inkSecondary[look]
        val wide = (width - gap * (columns - 1)) / columns.toFloat()
        for (i in 0 until count) {
            val column = i % columns
            val left = (if (layoutDirection == LAYOUT_DIRECTION_RTL) columns - 1 - column else column) * (wide + gap)
            val top = i / columns * cell
            drawSample(canvas, i, left, top, wide)
            for (n in 0 until lines) {
                val text = TextUtils.ellipsize(text(i, n), name, wide, TextUtils.TruncateAt.MIDDLE)
                canvas.drawText(text, 0, text.length, left, top + sample + line * (n + 1), name)
            }
        }
    }

    override fun onRtlPropertiesChanged(layoutDirection: Int) = invalidate()

    abstract fun text(index: Int, line: Int): String
    abstract fun drawSample(canvas: Canvas, index: Int, left: Float, top: Float, width: Float)
}

@SuppressLint("ViewConstructor")
internal class GlyphsView(context: Context) : SamplesView(context, Look.of(context), Glyph.entries.size, 76f, context.dp(36f), 1) {
    private val side = GlyphSize.Row.pixels(context)
    private val drawings = Glyph.entries.map { it.load(context, GlyphSize.Row) }

    init {
        contentDescription = "${Glyph.entries.size} glyphs"
        followLook {
            look = it
            for (drawing in drawings) drawing.setTint(Palette.accentOnPaper[it])
            invalidate()
        }
    }

    override fun onRtlPropertiesChanged(layoutDirection: Int) {
        for (drawing in drawings) drawing.layoutDirection = layoutDirection
        super.onRtlPropertiesChanged(layoutDirection)
    }

    override fun text(index: Int, line: Int) = Glyph.entries[index].name

    override fun drawSample(canvas: Canvas, index: Int, left: Float, top: Float, width: Float) {
        drawings[index].setBounds(left.toInt(), top.toInt(), left.toInt() + side, top.toInt() + side)
        drawings[index].draw(canvas)
    }
}

/** Roles of the palette in one look, on that look's paper, so a thin colour is seen as thin. */
@SuppressLint("ViewConstructor")
internal class SwatchesView(context: Context, look: Look, private val roles: List<PaletteRoles.Role>) :
    SamplesView(context, look, roles.size, 88f, context.dp(SWATCH), 2) {
    private val tall = context.dp(SWATCH).toFloat()
    private val corner = context.dp(Radius.large).toFloat()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(1f).toFloat()
        color = Palette.paperHairline[look]
    }

    init { contentDescription = roles.joinToString { it.name } }

    override fun text(index: Int, line: Int) = roles[index].run { if (line == 0) name else colors.joinToString(" ") { hex(it[look]) } }

    private fun hex(color: Int) = "%06X".format(color and 0xFFFFFF) + (color ushr 24).let { if (it == 255) "" else " ${Math.round(it / 2.55f)}%" }

    override fun drawSample(canvas: Canvas, index: Int, left: Float, top: Float, width: Float) {
        val colors = roles[index].colors
        fill.color = colors.first()[look]
        fill.shader = if (colors.size == 1) null else LinearGradient(left, 0f, left + width, 0f, IntArray(colors.size) { colors[it][look] }, null, Shader.TileMode.CLAMP)
        if (colors.size > 1) fill.alpha = 255
        canvas.drawRoundRect(left, top, left + width, top + tall, corner, corner, fill)
        canvas.drawRoundRect(left, top, left + width, top + tall, corner, corner, edge)
    }

    private companion object { const val SWATCH = 40f }
}

/** A few springs side by side. A tap sends them all to the other end, also in the middle of the way. */
@SuppressLint("ViewConstructor")
internal class SpringsView(context: Context) : LinearLayout(context) {
    private val springs = listOf(
        "quick" to Motion.quick, "content" to Motion.content, "reflow" to Motion.reflow, "surfaceArrive" to Motion.surfaceArrive, "zoom" to Motion.zoom, "celebrate" to Motion.celebrate,
    )
    private val runs = mutableListOf<(Boolean) -> Unit>()
    private var isAway = false

    init {
        orientation = VERTICAL
        val side = dp(Spacing.xl)
        for ((name, spring) in springs) {
            addView(TextView(context).apply {
                text = name
                setTextStyle(TextStyle.Caption1)
                followLook { setTextColor(Palette.inkSecondary[it]) }
            })
            val dot = View(context).apply { followLook { setBackgroundColor(Palette.accent[it]) } }
            addView(dot, LayoutParams(side, side))
            val stage = ViewStage(dot)
            val driver = SpringDriver(spring, restDistance = dp(1f) / 2.0)
            runs += { away -> driver.animate(if (away) towardsEnd((width - side).toDouble()) else 0.0, stage) { dot.translationX = it.toFloat() } }
        }
        setOnClickListener {
            isAway = !isAway
            moveOrCrossfade { for (run in runs) run(isAway) }
        }
    }

    private fun dp(value: Float) = context.dp(value)
}
