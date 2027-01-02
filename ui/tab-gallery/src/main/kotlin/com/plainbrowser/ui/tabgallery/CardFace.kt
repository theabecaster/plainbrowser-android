package com.plainbrowser.ui.tabgallery

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.LineHeightSpan
import android.view.View
import android.view.ViewOutlineProvider
import com.plainbrowser.ui.designsystem.GalleryInk
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Paper
import com.plainbrowser.ui.designsystem.Radius
import com.plainbrowser.ui.designsystem.Serif
import com.plainbrowser.ui.designsystem.Spacing
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A card without its title row: the page's picture, or as long as there is none the site's sign over the page's title and its host, on paper, as a page's top in small (SiteFaceView.swift). An empty
 * tab shows the mark. All of it is drawn by this one view, so a scroll moves one drawing.
 *
 * The words follow the card's width and not the text size: they are part of a picture, and the title row says the title at the reader's size.
 */
@SuppressLint("ViewConstructor")
internal class CardFace(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val icon = SiteIcon(context, TabGalleryMetrics.siteIconSide, TabGalleryMetrics.siteIconGlyphSide)
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val hostPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val picturePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val room = RectF()

    private var tab: GalleryTab? = null
    private var title: Layout? = null
    private var host: Layout? = null
    /** The words must be set anew before the next frame draws them. */
    private var isStale = true
    /** The share of the face, from its left edge, that the words keep to. */
    private var column = 1.0
    private var ground: Look? = null

    /** The plain mark, for an empty tab; null until it is read. */
    var mark: Drawable? = null
        set(value) {
            if (field === value) return
            field = value
            invalidate()
        }

    /** The page's own look: the gallery is dark, and a page is as it was. */
    var pageLook = Look.Day
        set(value) {
            if (field == value) return
            field = value
            dress()
        }

    var picture: Bitmap? = null
        set(value) {
            if (field === value) return
            field = value
            dress()
        }

    /** The line around it: 0 wide where there is none. In dp. */
    fun setEdge(width: Float, color: Int) {
        if (edge.strokeWidth == width * density && edge.color == color) return
        edge.strokeWidth = width * density
        edge.color = color
        invalidate()
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, Radius.large * density)
        }
        Serif.load(context) {
            isStale = true
            invalidate()
        }
    }

    // A new ground asks for a layout, and nothing here has another size for it.
    @SuppressLint("MissingSuperCall") override fun requestLayout() = Unit

    fun show(tab: GalleryTab) {
        if (tab == this.tab) return
        this.tab = tab
        icon.show(tab)
        isStale = true
        dress()
    }

    fun setColumn(share: Double) {
        if (share == column) return
        column = share
        isStale = true
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        isStale = true
        invalidateOutline()
    }

    private fun dress() {
        val next = if (picture != null) null else if (tab?.isPrivate == true) pageLook.inPrivate else pageLook
        if (next != ground) {
            ground = next
            if (next == null) background = null else Paper.applyTo(this, next)
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val picture = picture
        if (picture != null) drawPicture(canvas, picture) else if (tab?.url == null) drawMark(canvas) else drawWords(canvas)
        if (edge.strokeWidth == 0f) return
        val inset = edge.strokeWidth / 2
        val corner = Radius.large * density - inset
        canvas.drawRoundRect(inset, inset, width - inset, height - inset, corner, corner, edge)
    }

    /** From the page's top, as wide as the card. One that is too short for it fills its height, and its sides are cut alike. */
    private fun drawPicture(canvas: Canvas, picture: Bitmap) {
        val scale = max(width.toFloat() / picture.width, height.toFloat() / picture.height)
        val wide = picture.width * scale
        room.set((width - wide) / 2, 0f, (width + wide) / 2, picture.height * scale)
        canvas.drawBitmap(picture, null, room, picturePaint)
    }

    private fun drawMark(canvas: Canvas) {
        val side = width * MARK_SHARE
        val isPrivate = tab?.isPrivate == true
        val drawing = if (isPrivate) privateMark else mark ?: return
        // The mark's own art has air around it.
        val half = (if (isPrivate) side else side / MARK_IN_ART) / 2
        val (x, y) = width / 2f to height * MARK_MIDDLE
        drawing.setBounds((x - half).roundToInt(), (y - half).roundToInt(), (x + half).roundToInt(), (y + half).roundToInt())
        if (isPrivate) drawing.setTint(GalleryInk.privateMark[Look.Coal])
        drawing.draw(canvas)
    }
    private val privateMark by lazy(LazyThreadSafetyMode.NONE) { Glyph.PrivateBrowsing.load(context, GlyphSize.Empty) }

    // --- The site's face ---

    /** A view that is laid out and never measured does not hear the direction from above. */
    private val isFromTheRight = resources.configuration.layoutDirection == LAYOUT_DIRECTION_RTL
    private var wordsX = 0f
    private var wordsY = 0f
    private var wordsWidth = 0

    private fun drawWords(canvas: Canvas) {
        val look = ground ?: return
        if (isStale) setWords()
        icon.draw(canvas, if (isFromTheRight) wordsX + wordsWidth - icon.side else wordsX, wordsY, look)
        val title = title ?: return
        titlePaint.color = Palette.ink[look]
        hostPaint.color = Palette.inkSecondary[look]
        canvas.save()
        canvas.translate(wordsX, wordsY + icon.side + Spacing.m * density)
        title.draw(canvas)
        canvas.translate(0f, title.height + Spacing.xs * density)
        host?.draw(canvas)
        canvas.restore()
    }

    private fun setWords() {
        isStale = false
        val tab = tab ?: return
        val (wide, high) = (width / density).toDouble() to (height / density).toDouble()
        val size = rounded(wide * TabGalleryMetrics.siteTitleWidthShare).coerceIn(TabGalleryMetrics.siteTitleMin, TabGalleryMetrics.siteTitleMax)
        titlePaint.textSize = size.toFloat() * density
        titlePaint.typeface = Serif.face(size.toFloat())
        hostPaint.textSize = rounded(size * TabGalleryMetrics.siteHostScale).toFloat() * density
        val inset = rounded(wide * TabGalleryMetrics.siteInsetWidthShare).coerceIn(TabGalleryMetrics.siteInsetMin, TabGalleryMetrics.siteInsetMax)
        wordsX = inset.toFloat() * density
        wordsY = rounded(high * TabGalleryMetrics.siteTopHeightShare).coerceIn(inset, inset * 2).toFloat() * density
        wordsWidth = (max(0.0, min(wide - inset * 2, wide * column - inset - Spacing.s)) * density).toInt()
        val name = tab.title.trim()
        val site = tab.host ?: tab.url.orEmpty()
        title = lines(name.ifEmpty { site }.inLines(size * density), titlePaint, TabGalleryMetrics.siteTitleLines)
        // A host says where the page is at both of its ends.
        host = if (name.isEmpty()) null else lines(TextUtils.ellipsize(site, hostPaint, wordsWidth.toFloat(), TextUtils.TruncateAt.MIDDLE), hostPaint, 1)
    }

    /** The words stand on the side from which the app is read, whatever language they are in. */
    private fun lines(text: CharSequence, paint: TextPaint, most: Int): StaticLayout {
        val direction = if (isFromTheRight) TextDirectionHeuristics.FIRSTSTRONG_RTL else TextDirectionHeuristics.FIRSTSTRONG_LTR
        val runsAlong = direction.isRtl(text, 0, text.length) == isFromTheRight
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, wordsWidth)
            .setTextDirection(direction).setAlignment(if (runsAlong) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE)
            .setIncludePad(false).setMaxLines(most).setEllipsize(TextUtils.TruncateAt.END).build()
    }

    private companion object {
        /** The mark's side as a share of the card's width, and its middle as a share of the height: as on the start screen. */
        const val MARK_SHARE = 0.42f
        const val MARK_MIDDLE = 0.4f

        /** The title's lines as the iPhone's serif sets them, over its size: closer than our serif's own. */
        const val TITLE_ASCENT = 0.92
        const val TITLE_DESCENT = 0.27
        fun String.inLines(size: Double): CharSequence = SpannableString(this).also {
            val lines = LineHeightSpan { _, _, _, _, _, metrics ->
                metrics.ascent = -(size * TITLE_ASCENT).roundToInt()
                metrics.descent = (size * TITLE_DESCENT).roundToInt()
                metrics.top = metrics.ascent
                metrics.bottom = metrics.descent
            }
            it.setSpan(lines, 0, length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        }
    }
}

/** How much of its art's side the mark takes: the launcher's picture keeps a margin for Android's shapes. */
internal const val MARK_IN_ART = 0.41f
