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
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.SpringDriver
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.ViewStage
import com.plainbrowser.ui.designsystem.setTextStyle
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.Duration

/**
 * The gallery's bar (GalleryChrome.swift): glass that stands still at the lower edge, More at its beginning, New Tab and Done at its end. Its middle is kept for the switch between Private and Tabs.
 */
@SuppressLint("ViewConstructor")
internal class GalleryBar(context: Context) : ViewGroup(context) {
    private val density = resources.displayMetrics.density
    private val leading = Piece()
    private val trailing = Piece()
    val menu = BarButton(context, Glyph.More, GlyphSize.GalleryMore, context.getString(Words.string.s_more_d47d7cb0)).also { it.id = R.id.galleryMenu }
    val newTab = BarButton(context, Glyph.NewTab, GlyphSize.GalleryBar, context.getString(Words.string.s_new_tab_b2f8fd63)).also { it.id = R.id.galleryNewTab }
    val done = BarButton(context, Glyph.Copied, GlyphSize.GalleryBar, context.getString(Words.string.s_done_11a6767d), Palette.accentOnGlass).also { it.id = R.id.galleryDone }

    /** A question of the gallery is open: Done is grey, as the iPhone greys a tint beside one. */
    var isAside = false
        set(value) {
            field = value
            done.ink = if (value) GalleryInk.doneAside else Palette.accentOnGlass
        }

    /** One piece of glass with the glow under it. */
    private inner class Piece {
        val scrim = ChromeScrim(context, FixedChoices.chromeGlowFeather, FixedChoices.chromeGlowInset, FixedChoices.chromeGlowOpacity)
        val glass = GlassView(context, tint = GlassTint.OnPaper).apply {
            isOverDark = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        fun ink(share: Float) {
            scrim.alpha = share
            glass.ink = share
            glass.edgeInk = share
        }

        fun place(left: Int, right: Int, high: Int) {
            exactly(glass, left, 0, right, high)
            scrim.shapes = listOf(RectF(0f, 0f, (right - left).toFloat(), high.toFloat()))
            exactly(scrim, left, 0, right, high)
        }
    }

    /** Something that fades in and out. */
    private inner class Fade(private val views: List<View>, private val set: (Float) -> Unit) {
        private val ink = SpringDriver(Motion.quick, value = 1.0, restDistance = 0.01)
        private val stage = ViewStage(views.first())
        private var isIn = true
        val isSeen get() = views.first().visibility == VISIBLE

        fun goes(isIn: Boolean, moves: Boolean) {
            this.isIn = isIn
            if (isIn) for (view in views) view.visibility = VISIBLE
            val to = if (isIn) 1.0 else 0.0
            if (moves) return ink.animate(to, stage, completion = ::rests) { set(it.toFloat().coerceIn(0f, 1f)) }
            ink.jump(to)
            set(to.toFloat())
            rests()
        }

        private fun rests() { if (!isIn) for (view in views) view.visibility = INVISIBLE }
    }

    private val buttons = mapOf(BarPart.More to menu, BarPart.NewTab to newTab, BarPart.Done to done)
    private val fades = buttons.mapValues { (_, button) -> Fade(listOf(button)) { button.alpha = it } }
    private val leadingFade = Fade(listOf(leading.glass, leading.scrim), leading::ink)
    private val trailingFade = Fade(listOf(trailing.glass, trailing.scrim), trailing::ink)

    /** The glass's two ends, from the bar's end inwards, in dp: it is as wide as what it holds. */
    private val stage = ViewStage(this)
    private val start = SpringDriver(Motion.barGlide, value = TRAILING.toDouble(), restDistance = 0.1)
    private val end = SpringDriver(Motion.barGlide, value = 0.0, restDistance = 0.1)

    init {
        clipChildren = false
        for (piece in listOf(leading, trailing)) addView(piece.scrim)
        for (view in listOf(leading.glass, trailing.glass, menu, newTab, done)) addView(view)
    }

    private val turn: BarTurn = BarTurn(object : BarTurn.Row {
        override fun leaves() = fade(isIn = false, moves = true)
        override fun arrives() {
            glide(moves = trailingFade.isSeen)
            fade(isIn = true, moves = true)
        }
        override fun lands() {
            fade(isIn = false, moves = false)
            glide(moves = false)
            fade(isIn = true, moves = false)
        }
    }, ::later)

    private fun later(time: Duration, act: () -> Unit): () -> Unit {
        val due = Runnable(act)
        postDelayed(due, time.inWholeMilliseconds)
        return { removeCallbacks(due) }
    }

    /** @param mayMove no finger is on the gallery, and it is seen. A motion that a finger finds under way goes on, as on the iPhone */
    fun setShown(menu: Boolean, newTab: Boolean, done: Boolean, mayMove: () -> Boolean) {
        val next = buildSet {
            if (menu) add(BarPart.More)
            if (newTab) add(BarPart.NewTab)
            if (done) add(BarPart.Done)
        }
        turn.to(next) { mayMove() && isAttachedToWindow && width > 0 && visibility == VISIBLE && !MotionPolicy.reduces }
    }

    private val holdsTrailing get() = BarPart.NewTab in turn.shown || BarPart.Done in turn.shown

    private fun fade(isIn: Boolean, moves: Boolean) {
        for ((part, fade) in fades) if (part in turn.shown == isIn) {
            fade.goes(isIn, moves)
            // One on its way out is nobody's any more, and one that is still to come not yet.
            buttons.getValue(part).run {
                isClickable = isIn
                isFocusable = isIn
                importantForAccessibility = if (isIn) IMPORTANT_FOR_ACCESSIBILITY_AUTO else IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        }
        if (BarPart.More in turn.shown == isIn) leadingFade.goes(isIn, moves)
        if (holdsTrailing == isIn) trailingFade.goes(isIn, moves)
    }

    /** Glass that leaves keeps its width. */
    private fun glide(moves: Boolean) {
        if (!holdsTrailing) return
        val (from, to) = trailingEnds(BarPart.NewTab in turn.shown, BarPart.Done in turn.shown)
        for ((driver, goal) in listOf(start to from, end to to)) if (moves) driver.animate(goal, stage) { putTrailing() } else driver.jump(goal)
        putTrailing()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        turn.end()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wide = min(px(SWITCH + (Spacing.m + TRAILING) * 2), MeasureSpec.getSize(widthMeasureSpec))
        setMeasuredDimension(wide, px(HEIGHT))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val (wide, high) = r - l to b - t
        val side = px(Metrics.controlSize)
        val pad = px(PADDING)
        leading.place(0, side + pad * 2, high)
        putTrailing()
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

    /** Each button keeps its place meanwhile. */
    private fun putTrailing() {
        if (width > 0) trailing.place(width - px(start.value.toFloat()), width - px(end.value.toFloat()), height)
    }

    private fun exactly(view: View, l: Int, t: Int, r: Int, b: Int) {
        view.measure(MeasureSpec.makeMeasureSpec(r - l, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(b - t, MeasureSpec.EXACTLY))
        view.layout(l, t, r, b)
    }

    /** The control under a finger, for the large label. */
    fun labelledAt(x: Float, y: Float): LargeLabelled? =
        listOf(menu, newTab, done).firstOrNull { it.isClickable && x >= it.left && x < it.right && y >= it.top && y < it.bottom }?.large

    private fun px(dp: Float) = (dp * density).roundToInt()

    companion object {
        /** In dp. */
        const val HEIGHT = 52f
        private const val PADDING = 4f
        /** The room of the switch between Private and Tabs, with two digits on each side, as on the iPhone. New Tab and Done stand where they do beside it. */
        private const val SWITCH = 166f
        private const val TRAILING = Metrics.controlSize * 2 + PADDING * 2

        /** Where the glass at the end begins and ends for what it holds, from the bar's end inwards. */
        fun trailingEnds(newTab: Boolean, done: Boolean) =
            (if (newTab) TRAILING else TRAILING - Metrics.controlSize).toDouble() to (if (done) 0f else Metrics.controlSize).toDouble()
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
        if (isPrivate) sign.background = Glyph.PrivateBrowsing.load(context, GlyphSize.Empty).apply { setTint(GalleryInk.privateMark[look]) }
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
