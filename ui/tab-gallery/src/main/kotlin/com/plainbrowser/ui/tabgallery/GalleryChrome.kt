package com.plainbrowser.ui.tabgallery

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.BarButton
import com.plainbrowser.ui.designsystem.ChromeScrim
import com.plainbrowser.ui.designsystem.GalleryInk
import com.plainbrowser.ui.designsystem.GlassTint
import com.plainbrowser.ui.designsystem.GlassView
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.LargeLabelled
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Metrics
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.setTextStyle
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The gallery's bar (GalleryChrome.swift): glass that stands still at the lower edge, More at its beginning, New Tab and Done at its end. Its middle is kept for the switch between Private and Tabs.
 */
@SuppressLint("ViewConstructor")
internal class GalleryBar(context: Context) : ViewGroup(context) {
    private val density = resources.displayMetrics.density
    private val scrim = ChromeScrim(context, FixedChoices.chromeGlowFeather, FixedChoices.chromeGlowInset, FixedChoices.chromeGlowOpacity)
    private val leading = piece()
    private val trailing = piece()
    val menu = BarButton(context, Glyph.More, GlyphSize.GalleryMore, context.getString(Words.string.s_more_d47d7cb0)).also { it.id = R.id.galleryMenu }
    val newTab = BarButton(context, Glyph.NewTab, GlyphSize.GalleryBar, context.getString(Words.string.s_new_tab_b2f8fd63)).also { it.id = R.id.galleryNewTab }
    val done = BarButton(context, Glyph.Copied, GlyphSize.GalleryBar, context.getString(Words.string.s_done_11a6767d), Palette.accentOnGlass).also { it.id = R.id.galleryDone }

    init {
        clipChildren = false
        addView(scrim)
        addView(leading)
        addView(trailing)
        addView(menu)
        addView(newTab)
        addView(done)
    }

    private fun piece() = GlassView(context, tint = GlassTint.OnPaper).apply {
        isOverDark = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setShown(menu: Boolean, newTab: Boolean, done: Boolean) {
        for ((button, isShown) in listOf(this.menu to menu, this.newTab to newTab, this.done to done)) {
            val next = if (isShown) VISIBLE else GONE
            if (button.visibility == next) continue
            button.visibility = next
            requestLayout()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wide = min(px(SWITCH + (Spacing.m + TRAILING) * 2), MeasureSpec.getSize(widthMeasureSpec))
        setMeasuredDimension(wide, px(HEIGHT))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val (wide, high) = r - l to b - t
        val held = listOf(newTab, done).filter { it.visibility == VISIBLE }
        trailing.visibility = if (held.isEmpty()) GONE else VISIBLE
        leading.visibility = menu.visibility
        // The glass is as wide as what it holds, and each button keeps its place.
        val side = px(Metrics.controlSize)
        val pad = px(PADDING)
        val end = if (done.visibility == VISIBLE) wide else wide - side
        val start = wide - px(TRAILING) + if (newTab.visibility == VISIBLE) 0 else side
        exactly(trailing, start, 0, end, high)
        exactly(leading, 0, 0, side + pad * 2, high)
        scrim.shapes = listOf(leading, trailing).filter { it.visibility == VISIBLE }.map { RectF(it.left.toFloat(), 0f, it.right.toFloat(), high.toFloat()) }
        exactly(scrim, 0, 0, wide, high)
        // A finger is offered more than the drawn size, outwards and over the bar's height.
        val more = px((Metrics.tapTarget - Metrics.controlSize))
        exactly(menu, pad - more, 0, pad + side + more, high)
        menu.glyphX = menu.width / 2f
        val middle = wide - pad - side
        exactly(newTab, middle - side - more, 0, middle, high)
        newTab.glyphX = newTab.width - side / 2f
        exactly(done, middle, 0, middle + side + more, high)
        done.glyphX = side / 2f
    }

    private fun exactly(view: View, l: Int, t: Int, r: Int, b: Int) {
        view.measure(MeasureSpec.makeMeasureSpec(r - l, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(b - t, MeasureSpec.EXACTLY))
        view.layout(l, t, r, b)
    }

    /** The control under a finger, for the large label. */
    fun labelledAt(x: Float, y: Float): LargeLabelled? =
        listOf(menu, newTab, done).firstOrNull { it.visibility == VISIBLE && x >= it.left && x < it.right && y >= it.top && y < it.bottom }?.large

    private fun px(dp: Float) = (dp * density).roundToInt()

    companion object {
        /** In dp. */
        const val HEIGHT = 52f
        private const val PADDING = 4f
        /** The room of the switch between Private and Tabs, with two digits on each side, as on the iPhone. New Tab and Done stand where they do beside it. */
        private const val SWITCH = 166f
        private const val TRAILING = Metrics.controlSize * 2 + PADDING * 2
    }
}

/** Which page of the grid shows. They are looked at, not pressed. */
@SuppressLint("ViewConstructor")
internal class PageDots(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var pages = 0
    private var page = 0

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun show(page: Int, pages: Int) {
        val count = if (pages > 1) min(pages, MOST) else 0
        // With more pages than dots the last dot stands for the rest.
        val at = min(page, count - 1)
        if (count == this.pages && at == this.page) return
        this.pages = count
        this.page = at
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val step = (SIDE + GAP) * density
        val radius = SIDE / 2 * density
        val start = (width - (pages * step - GAP * density)) / 2 + radius
        for (dot in 0..<pages) {
            paint.color = (if (dot == page) GalleryInk.dot else GalleryInk.dotAside)[Look.Night]
            canvas.drawCircle(start + dot * step, height / 2f, radius, paint)
        }
    }

    companion object {
        const val SIDE = 6f
        private const val GAP = 8f
        private const val MOST = 12
    }
}

/** A list with nothing in it: the mark, one sentence and New Tab. */
@SuppressLint("ViewConstructor")
internal class EmptyGallery(context: Context, private val isPrivate: Boolean) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private val look = Look.of(context)
    private val sign = View(context)
    val button = Button(context)

    var mark: Drawable? = null
        set(value) {
            field = value
            if (!isPrivate) sign.background = value
        }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        clipChildren = false
        val side = px(MARK)
        // The launcher's art has air around the mark, which takes no room here.
        val art = if (isPrivate) side else (side / MARK_IN_ART).roundToInt()
        if (isPrivate) sign.background = Glyph.PrivateBrowsing.load(context, GlyphSize.Empty).apply { setTint(Palette.privateAccent[look]) }
        addView(sign, LayoutParams(art, art).apply { setMargins((side - art) / 2, (side - art) / 2, (side - art) / 2, (side - art) / 2 + px(Spacing.xl)) })
        addView(TextView(context).apply {
            setTextStyle(TextStyle.Body)
            setTextColor(Palette.textSecondary[look])
            gravity = Gravity.CENTER
            setText(if (isPrivate) Words.string.s_private_tabs_show_up_here_and_plain_keep_8a5ceb99 else Words.string.s_your_open_tabs_show_up_here_b7eadedf)
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        button.run {
            id = R.id.emptyNewTab
            setTextStyle(TextStyle.Body)
            isAllCaps = false
            setTextColor(Palette.onAccent[look])
            stateListAnimator = null
            minHeight = px(Metrics.tapTarget)
            minWidth = 0
            background = Capsule(Palette.accent[look])
            setPadding(px(Spacing.xl), px(Spacing.m), px(Spacing.xl), px(Spacing.m))
            setText(if (isPrivate) Words.string.s_new_private_tab_1bde3ae7 else Words.string.s_new_tab_b2f8fd63)
        }
        addView(button, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = px(Spacing.l) })
    }

    private fun px(dp: Float) = (dp * density).roundToInt()

    private class Capsule(color: Int) : android.graphics.drawable.GradientDrawable() {
        init { setColor(color) }
        override fun onBoundsChange(r: android.graphics.Rect) {
            super.onBoundsChange(r)
            cornerRadius = max(r.width(), r.height()).toFloat()
        }
    }

    private companion object { const val MARK = 88f }
}
