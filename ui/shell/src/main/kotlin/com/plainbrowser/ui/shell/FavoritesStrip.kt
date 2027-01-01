package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.widget.Button
import android.widget.HorizontalScrollView
import com.plainbrowser.core.browsercore.AddressBarSuggestion
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HostDisplay
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.Curve
import com.plainbrowser.ui.designsystem.CurveDriver
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Metrics
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.ViewStage
import com.plainbrowser.ui.designsystem.typeface
import java.text.BreakIterator
import kotlin.math.roundToInt

/**
 * The favorites under the empty field (ShellUI/SearchSheet.swift, `FavoritesStrip`): one row that scrolls sideways and fades where more waits. Held, it offers to edit them.
 * Only what is seen has views, and a little beside it: a person may have hundreds. A view keeps its favorite for as long as it stands there, so a finger opens what it
 * went down on or nothing.
 */
@SuppressLint("ViewConstructor")
internal class FavoritesStrip(context: Context, private val picked: (AddressBarSuggestion.Page) -> Unit, private val held: (View) -> Unit) : HorizontalScrollView(context) {
    private val density = resources.displayMetrics.density
    private val content = Content(context)
    private val ink = TileInk(context)
    /** Side by side as they stand. */
    private val tiles = ArrayList<FavoriteTile>()
    private val spare = ArrayList<FavoriteTile>()
    private var favorites = emptyList<AddressBarSuggestion.Page>()
    private val fade = CurveDriver()

    var isLeaving = true
        private set
    /** False while something is typed: it may still be seen, and is there for the eye alone, as on its way out. */
    var isLive = true
        set(value) {
            field = value
            takesChanged()
        }
    private val takes get() = isLive && !isLeaving
    private var hasFinger = false
    /** Where it stands while it leaves, in the list's pixels. */
    var standsAt = 0

    init {
        id = R.id.searchFavorites
        visibility = GONE
        focusable = NOT_FOCUSABLE
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_ALWAYS
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength((FixedChoices.favoritesEdgeFade * density).roundToInt())
        addView(content, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        content.setOnLongClickListener { hold() }
        content.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun hold(): Boolean {
        if (takes) held(this)
        return true
    }

    fun color(look: Look) {
        ink.color(look)
        for (tile in tiles + spare) tile.invalidate()
    }

    fun show(next: List<AddressBarSuggestion.Page>) {
        if (next == favorites) return
        favorites = next
        val places = HashMap<String, Int>()
        for ((place, page) in next.withIndex()) { val _ = places.putIfAbsent(page.url, place) }
        for (tile in tiles.toList()) {
            val place = places.remove(tile.favorite?.url)
            if (place == null) retire(tile) else tile.show(next[place], place)
        }
        tiles.sortBy { it.place }
        content.order(tiles)
        content.requestLayout()
    }

    fun come(isAnimated: Boolean) {
        if (!isLeaving) return
        isLeaving = false
        takesChanged()
        standsAt = 0
        if (visibility != VISIBLE) alpha = 0f
        visibility = VISIBLE
        fadeTo(1f, isAnimated)
    }

    fun leave(isAnimated: Boolean) {
        if (isLeaving) {
            if (!isAnimated) fadeTo(0f, false, ::isGone)
            return
        }
        isLeaving = true
        takesChanged()
        standsAt = top
        fadeTo(0f, isAnimated, ::isGone)
    }

    private fun isGone() {
        visibility = GONE
        scrollTo(if (layoutDirection == LAYOUT_DIRECTION_RTL) maxOf(0, content.width - width) else 0, 0)
    }

    private fun fadeTo(share: Float, isAnimated: Boolean, ended: () -> Unit = {}) {
        fade.stop()
        if (!isAnimated) {
            alpha = share
            return ended()
        }
        val from = alpha
        fade.run(Motion.suggestionFade, Curve.Linear, ViewStage(this), ended) { alpha = from + (share - from) * it.toFloat() }
    }

    private fun takesChanged() {
        importantForAccessibility = if (takes) IMPORTANT_FOR_ACCESSIBILITY_YES else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        if (!takes) dropFinger()
    }

    /** What the finger began is over, a hold on its way too. It has to come down anew. */
    private fun dropFinger() {
        if (!hasFinger) return
        hasFinger = false
        val now = SystemClock.uptimeMillis()
        val end = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        val _ = super.dispatchTouchEvent(end)
        end.recycle()
    }

    /** The first finger's alone: another one that comes down does nothing. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            dropFinger()
            finger = event.getPointerId(0)
            hasFinger = takes
        }
        if (!hasFinger) return false
        val at = event.findPointerIndex(finger)
        val isItsOwn = action != MotionEvent.ACTION_POINTER_DOWN && action != MotionEvent.ACTION_POINTER_UP || event.actionIndex == at
        if (at < 0 || !isItsOwn) return true
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_UP) hasFinger = false
        if (event.pointerCount == 1) return super.dispatchTouchEvent(event)
        val alone = MotionEvent.obtain(event.downTime, event.eventTime, if (action == MotionEvent.ACTION_POINTER_UP) MotionEvent.ACTION_UP else action, event.getX(at), event.getY(at), event.metaState)
        return super.dispatchTouchEvent(alone).also { alone.recycle() }
    }
    private var finger = 0

    /** Makes views for the places that are seen, and takes back those of all others. */
    private fun fill() {
        if (content.width == 0) return
        val start = if (layoutDirection == LAYOUT_DIRECTION_RTL) content.width - scrollX - width else scrollX
        val across = ACROSS * density
        val seen = maxOf(0, (start / across).toInt() - BESIDE)..minOf(favorites.size - 1, ((start + width) / across).toInt() + BESIDE)
        for (tile in tiles.toList()) if (tile.place !in seen) retire(tile)
        for (place in seen) {
            val at = tiles.binarySearchBy(place) { it.place }
            if (at < 0) make(place, -at - 1)
        }
    }

    private fun make(place: Int, at: Int) {
        val tile = spare.removeLastOrNull() ?: FavoriteTile(context, ink).also { tile ->
            tile.setOnClickListener { if (takes) tile.favorite?.let(picked) }
            tile.setOnLongClickListener { hold() }
        }
        tile.show(favorites[place], place)
        tiles.add(at, tile)
        content.put(tile, at)
    }

    /** Taken out of the window it forgets a press, and a click that has not run yet. */
    private fun retire(tile: FavoriteTile) {
        val _ = tiles.remove(tile)
        content.drop(tile)
        spare += tile
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        fill()
    }

    /** Only here is it known how wide it is and how far it is scrolled. */
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        fill()
        for (tile in tiles) content.place(tile)
    }

    override fun shouldDelayChildPressedState() = false

    /** Its tiles come, go and stand without a layout of the window: a scroll makes some in most of its frames. */
    private inner class Content(context: Context) : ViewGroup(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val all = (favorites.size * ACROSS - Spacing.s) * density
            // As wide as the strip at least, so that a mirrored one begins at its right end.
            setMeasuredDimension(maxOf(all.roundToInt(), this@FavoritesStrip.measuredWidth), MeasureSpec.getSize(heightMeasureSpec))
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = Unit

        fun put(tile: FavoriteTile, at: Int) {
            val _ = addViewInLayout(tile, at, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT), true)
            place(tile)
            invalidate()
        }

        fun drop(tile: FavoriteTile) {
            removeViewInLayout(tile)
            invalidate()
        }

        /** TalkBack and the eye have them in one order. */
        fun order(tiles: List<FavoriteTile>) { for (tile in tiles) tile.bringToFront() }

        fun place(tile: FavoriteTile) {
            val top = (Spacing.s * density).roundToInt()
            val wide = (FavoriteTile.WIDE * density).roundToInt()
            tile.measure(MeasureSpec.makeMeasureSpec(wide, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height - top, MeasureSpec.EXACTLY))
            val from = (tile.place * ACROSS * density).roundToInt().let { if (layoutDirection == LAYOUT_DIRECTION_RTL) width - it - wide else it }
            tile.layout(from, top, from + wide, height)
        }

        override fun shouldDelayChildPressedState() = false
    }

    companion object {
        /** In dp: of all of it, and from one favorite to the next. */
        const val HIGH = 88f
        const val ACROSS = FavoriteTile.WIDE + Spacing.s
        /** So many wait unseen at each end, for TalkBack's next step and a quick finger. */
        private const val BESIDE = 2
    }
}

/** What all tiles are drawn with. */
private class TileInk(private val context: Context) {
    private val metrics = context.resources.displayMetrics
    val disc = Paint(Paint.ANTI_ALIAS_FLAG)
    val letter = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
        textSize = 22 * metrics.density
        typeface = TextStyle.Headline.typeface
        textAlign = Paint.Align.CENTER
    }
    val name = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
        // Larger it no longer fits under the disc.
        textSize = minOf(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, TextStyle.Caption1.sp, metrics), LARGEST * metrics.density)
        typeface = TextStyle.Caption1.typeface
        textAlign = Paint.Align.CENTER
    }
    var surface = 0
        private set
    var pressed = 0
        private set

    fun color(look: Look) {
        surface = Palette.surface[look]
        pressed = Palette.pressed[look]
        letter.color = Palette.accent[look]
        name.color = Palette.textPrimary[look]
    }

    private companion object {
        const val LARGEST = 18f
    }
}

/** One favorite: its first letter on a disc, and its name under that. */
@SuppressLint("ViewConstructor")
private class FavoriteTile(context: Context, private val ink: TileInk) : View(context) {
    private val density = resources.displayMetrics.density
    var favorite: AddressBarSuggestion.Page? = null
        private set
    var place = 0
        private set
    private var name = ""
    private var letter = ""
    private var cut: String? = null

    init {
        isClickable = true
        // The Tab key goes from the field to the handle.
        focusable = NOT_FOCUSABLE
    }

    fun show(next: AddressBarSuggestion.Page, place: Int) {
        this.place = place
        if (next == favorite) return
        favorite = next
        name = next.title?.ifEmpty { null } ?: HostDisplay.host(next.url)?.removePrefix("www.") ?: next.url
        letter = firstSign(name).uppercase()
        cut = null
        invalidate()
    }

    /** What a person sees as one letter: a flag or a face is several characters. */
    private fun firstSign(words: String): String {
        val start = words.take(64)
        val end = BreakIterator.getCharacterInstance().apply { setText(start) }.next()
        return if (end == BreakIterator.DONE) "" else start.substring(0, end)
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { cut = null }

    override fun onDraw(canvas: Canvas) {
        val middle = width / 2f
        val half = Metrics.favoriteTile * density / 2
        ink.disc.color = if (isPressed) ink.pressed else ink.surface
        canvas.drawCircle(middle, half, half, ink.disc)
        canvas.drawText(letter, middle, half - (ink.letter.ascent() + ink.letter.descent()) / 2, ink.letter)
        // A page may have put a book into its title.
        val words = cut ?: TextUtils.ellipsize(name.take(200).replace('\n', ' '), ink.name, width.toFloat(), TextUtils.TruncateAt.END).toString().also { cut = it }
        canvas.drawText(words, middle, 2 * half + Spacing.xs * density - ink.name.ascent(), ink.name)
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.text = name
        info.viewIdResourceName = "favorite.$place"
        info.addAction(AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, context.getString(Words.string.s_edit_favorites_ab2990b0)))
    }

    companion object {
        /** In dp. */
        const val WIDE = 68f
    }
}
