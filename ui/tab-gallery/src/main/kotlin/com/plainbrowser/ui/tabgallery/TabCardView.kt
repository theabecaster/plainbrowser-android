package com.plainbrowser.ui.tabgallery

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.widget.Button
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.GalleryInk
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Metrics
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Radius
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.setSoftShadow
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A card's title is a step smaller in the grid, where cards are small. */
internal fun titlePaint(context: Context, isCompact: Boolean) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, (if (isCompact) TextStyle.Subheadline else TextStyle.Footnote).sp, context.resources.displayMetrics)
    typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, TextStyle.Headline.weight, false)
}

internal val TextPaint.lineHeight get() = ceil(fontMetrics.run { descent - ascent })

/**
 * One tab's card (TabCardView.swift): the site's sign and the title, under them the page. A tap opens the tab, the × closes it.
 *
 * The gallery puts it in its place with its translation, its scale and its height over the others alone, in every frame of a scroll. Its parts are laid out once for each size ([setSize]), and nothing
 * in it ever asks for another layout. It scales around the middle of its page, so a card in the stack stays centred there.
 */
@SuppressLint("ViewConstructor")
internal class TabCardView(context: Context) : ViewGroup(context) {
    private val density = resources.displayMetrics.density
    private val look = Look.of(context)

    var tab: GalleryTab? = null
        private set
    val id: TabID? get() = tab?.id
    /** The number of the picture that is on the card or on its way to it. */
    var pictureAsked: Int? = null

    var opens: () -> Unit = {}
    var closes: () -> Unit = {}
    /** A long press, also on the ×. False: nothing came of it. */
    var holds: () -> Boolean = { false }

    private val shadow = CardShadow(context)
    val face = CardFace(context)
    private val header = CardHeader(context)
    val close = CloseMark(context)

    private var wide = 0
    private var high = 0
    private var headerHigh = 0
    private val clip = Rect()
    private var clipWidth = -1f

    init {
        setId(R.id.tabCard)
        // Two fingers on the card and its × are one touch.
        isMotionEventSplittingEnabled = false
        clipChildren = false
        outlineProvider = null
        addView(shadow)
        addView(face)
        addView(header)
        addView(close)
        isClickable = true
        isFocusable = true
        setOnClickListener { opens() }
        close.setOnClickListener { closes() }
        for (view in listOf(this, close)) view.setOnLongClickListener { holds() }
    }

    @SuppressLint("MissingSuperCall") override fun requestLayout() = Unit
    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    // --- What it shows ---

    /** @param edge the grid marks the tab on screen; in the cascade it is the one in the middle */
    fun show(next: GalleryTab, isSelected: Boolean, edge: Boolean) {
        val was = tab
        if (was?.id != next.id) {
            face.picture = null
            pictureAsked = null
        }
        this.isSelected = isSelected
        if (isSelected && edge) face.setEdge(SELECTED_EDGE, (if (next.isPrivate) GalleryInk.selectedPrivateEdge else GalleryInk.selectedEdge)[look]) else face.setEdge(1f, Palette.cardEdge[look])
        if (was == next) return
        tab = next
        val name = next.name ?: context.getString(Words.string.s_new_tab_b2f8fd63)
        face.show(next)
        header.show(next, name)
        close.color(if (next.isPrivate) look.inPrivate else look)
        close.contentDescription = context.getString(Words.string.s_close_d666ed92, name)
        contentDescription = listOfNotNull(name, next.host?.takeIf { it != name }, context.getString(Words.string.s_private_c63eb672).takeIf { next.isPrivate }).joinToString()
    }

    fun dress(pageLook: Look, mark: Drawable?) {
        face.pageLook = pageLook
        face.mark = mark
    }

    /** Its page alone rises for its menu, over its own row, which stays. @param across and [down] in pixels of the window */
    fun raise(across: Float, down: Float, scale: Float) {
        for (part in listOf(shadow, face)) {
            part.translationX = across / scaleX
            part.translationY = down / scaleY
            part.scaleX = scale
            part.scaleY = scale
        }
        val isRaised = across != 0f || down != 0f || scale != 1f
        if (isChildrenDrawingOrderEnabled != isRaised) isChildrenDrawingOrderEnabled = isRaised
    }

    /** The row first. */
    override fun getChildDrawingOrder(childCount: Int, drawingPosition: Int) = (drawingPosition + 2) % childCount

    fun showPicture(picture: Bitmap?) { face.picture = picture }

    // --- Its parts ---

    /** In pixels. The gallery calls it when the card gets another size, never for a scroll. */
    fun setSize(wide: Int, high: Int, headerHigh: Int, title: TextPaint, column: Double) {
        face.setColumn(column)
        if (header.setPaint(title) or (wide != this.wide || high != this.high || headerHigh != this.headerHigh)) {
            this.wide = wide
            this.high = high
            this.headerHigh = headerHigh
            layout(0, 0, wide, high)
            face.layout(0, headerHigh, wide, high)
            shadow.layout(0, headerHigh, wide, high)
            val row = headerHigh - (TabGalleryMetrics.headerGap * density).roundToInt()
            header.layout(0, 0, wide, row)
            val target = min((Metrics.tapTarget * density).roundToInt(), wide)
            close.middle = row / 2f
            close.layout(0, 0, target, min((Metrics.tapTarget * density).roundToInt(), high))
            pivotX = wide / 2f
            pivotY = headerHigh + (high - headerHigh) / 2f
            clipWidth = -1f
            uncover(1f, wide.toFloat())
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = Unit

    /**
     * How much of the card the next one leaves free: the title goes where it could not be read, and the × stands at the edge of the free part, until less than half of the card shows. Once a frame.
     *
     * @param shown the free part's width, in pixels of the card
     */
    fun uncover(titleInk: Float, shown: Float) {
        header.setTitleInk(titleInk)
        val icon = (TabGalleryMetrics.faviconSize * density).toFloat()
        // Deep in the stack less shows than an icon is wide, and they would lie on each other.
        header.setIconInk(((shown - icon - ICON_GAP * density) / (ICON_GAP * density)).coerceIn(0f, 1f))
        val edge = min(shown, wide.toFloat())
        val hasClose = edge >= wide * TabGalleryMetrics.closeMinimumShownFraction
        val was = close.visibility == VISIBLE
        if (was != hasClose) close.visibility = if (hasClose) VISIBLE else INVISIBLE
        if (hasClose) close.translationX = edge - close.width
        var end = max((ICON_GAP * density) + icon, shown - ICON_GAP * density)
        if (hasClose) end = max((ICON_GAP * density) + icon, min(end, edge - titleEnd(density)))
        if (abs(end - clipWidth) <= 0.5f) return
        clipWidth = end
        val bleed = (ICON_GAP * density).roundToInt()
        clip.set(-bleed, -bleed, end.roundToInt(), headerHigh + bleed)
        header.clipBounds = clip
    }

    /** TalkBack stands on it or on its ×. */
    val isRead get() = isAccessibilityFocused || close.isAccessibilityFocused

    /** Off once it is closed: a finger is the next card's, or whatever lies behind it. */
    var takesTouches = true

    override fun dispatchTouchEvent(event: MotionEvent) = takesTouches && super.dispatchTouchEvent(event)

    /** Ready for another tab. */
    fun rest() {
        // A tap on it that is still to come was meant for this one.
        cancelPendingInputEvents()
        opens = {}
        closes = {}
        holds = { false }
        alpha = 1f
        scaleX = 1f
        scaleY = 1f
        raise(0f, 0f, 1f)
        takesTouches = true
        isPressed = false
    }

    // --- TalkBack ---

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.addAction(AccessibilityAction(R.id.closeTab, context.getString(Words.string.s_close_tab_f271892d)))
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (action != R.id.closeTab) return super.performAccessibilityAction(action, arguments)
        closes()
        return true
    }

    companion object {
        const val SELECTED_EDGE = 2f
        const val ICON_GAP = 8f
        fun titleEnd(density: Float) = (TabGalleryMetrics.closeInset + TabGalleryMetrics.closePlateSide + Spacing.xs).toFloat() * density
    }
}

/** A soft shadow under the card's page, of a drawing of its own: the page is clipped to its corners. */
@SuppressLint("ViewConstructor")
private class CardShadow(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0
        setSoftShadow(RADIUS * density, DOWN * density, GalleryInk.cardShadow[Look.of(context)])
    }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(canvas: Canvas) = canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), Radius.large * density, Radius.large * density, paint)

    private companion object {
        const val RADIUS = 14f
        const val DOWN = 4f
    }
}

/** The row over the page: the sign, the private mark, the title. The two inks are the alphas of two views, so that a scroll draws neither again. */
@SuppressLint("ViewConstructor")
private class CardHeader(context: Context) : ViewGroup(context) {
    private val density = resources.displayMetrics.density
    private val look = Look.of(context)
    private val icon = SiteIcon(context, TabGalleryMetrics.faviconSize, TabGalleryMetrics.faviconGlyphSide)
    private var paint: TextPaint? = null
    private var name = ""
    private var isPrivate = false
    private var line: Layout? = null
    private val privateMark by lazy(LazyThreadSafetyMode.NONE) { Glyph.PrivateMark.load(context, markSize).apply { setTint(GalleryInk.privateMark[look]) } }
    private val markSize = GlyphSize.Status

    private val sign = object : View(context) {
        override fun onDraw(canvas: Canvas) = icon.draw(canvas, ICON_X * density, (height - icon.side) / 2, look)
        override fun hasOverlappingRendering() = false
    }
    private val title = object : View(context) {
        override fun onDraw(canvas: Canvas) = drawTitle(canvas)
        override fun hasOverlappingRendering() = false
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        clipChildren = false
        addView(sign)
        addView(title)
    }

    @SuppressLint("MissingSuperCall") override fun requestLayout() = Unit
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        sign.layout(0, 0, r - l, b - t)
        title.layout(0, 0, r - l, b - t)
        line = null
    }

    fun show(tab: GalleryTab, name: String) {
        icon.show(tab)
        sign.invalidate()
        this.name = name
        isPrivate = tab.isPrivate
        line = null
        title.invalidate()
    }

    /** @return whether it is another one */
    fun setPaint(next: TextPaint): Boolean {
        if (next === paint) return false
        paint = next
        line = null
        title.invalidate()
        return true
    }

    fun setTitleInk(ink: Float) { if (title.alpha != ink) title.alpha = ink }
    fun setIconInk(ink: Float) { if (sign.alpha != ink) sign.alpha = ink }

    private fun drawTitle(canvas: Canvas) {
        val paint = paint ?: return
        var x = ICON_X * density + icon.side + TabCardView.ICON_GAP * density
        if (isPrivate) {
            val side = markSize.pixels(context)
            val top = (height - side) / 2
            privateMark.setBounds(x.roundToInt(), top, x.roundToInt() + side, top + side)
            privateMark.draw(canvas)
            x += side + Spacing.xs * density
        }
        paint.color = Palette.textPrimary[look]
        val line = line ?: oneLine(name, paint, max(0f, width - TabCardView.titleEnd(density) - x).toInt()).also { line = it }
        canvas.save()
        canvas.translate(x, (height - line.height) / 2f)
        line.draw(canvas)
        canvas.restore()
    }

    private fun oneLine(text: String, paint: TextPaint, room: Int): Layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, room)
        .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR).setIncludePad(false).setMaxLines(1).setEllipsize(TextUtils.TruncateAt.END).build()

    private companion object { const val ICON_X = 2f }
}

/** A card's ×: a small plate in a target that a finger finds. */
@SuppressLint("ViewConstructor")
internal class CloseMark(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val plate = Paint(Paint.ANTI_ALIAS_FLAG)
    private val size = GlyphSize.plate(TabGalleryMetrics.closePlateSide.toFloat())
    private val cross = Glyph.Close.load(context, size)
    /** The title row's, from the top. */
    var middle = 0f

    init {
        id = R.id.closeTab
        isClickable = true
        isFocusable = true
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    fun color(look: Look) {
        plate.color = GalleryInk.closePlate[look]
        cross.setTint(GalleryInk.closeGlyph[look])
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val radius = (TabGalleryMetrics.closePlateSide / 2 * density).toFloat()
        val x = width - (TabGalleryMetrics.closeInset * density).toFloat() - radius
        val y = max(radius, middle)
        canvas.drawCircle(x, y, radius, plate)
        val half = size.pixels(context) / 2
        cross.setBounds(x.roundToInt() - half, y.roundToInt() - half, x.roundToInt() + half, y.roundToInt() + half)
        cross.draw(canvas)
    }
}
