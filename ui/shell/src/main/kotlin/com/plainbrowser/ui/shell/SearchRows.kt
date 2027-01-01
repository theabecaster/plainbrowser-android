package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.ScrollView
import com.plainbrowser.core.browsercore.AddressBarSuggestion
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.designsystem.crossfade
import com.plainbrowser.ui.designsystem.followLook
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The rows under the field, best first (ShellUI/SearchSheet.swift, `update`). Nothing slides while someone types: each place only fades from one row to the next. They
 * scroll with the keyboard up.
 */
@SuppressLint("ViewConstructor")
internal class SearchRows(context: Context, private val closed: (SearchRow) -> Unit, private val edits: (View) -> Unit = {}, private val picked: (SearchRow) -> Unit) : ScrollView(context) {
    private val content = Content(context)
    private val ink = RowInk(context)
    private var look: Look? = null
    private val rows = ArrayList<SuggestionRow>()
    private val leaving = ArrayList<SuggestionRow>()
    private val spare = ArrayList<SuggestionRow>()
    private class Showing(val rows: List<SearchRow>, val favorites: List<AddressBarSuggestion.Page>)
    private var current = Showing(emptyList(), emptyList())
    private var pending: Showing? = null
    private var closesGap = false
    private val flush = Runnable { showNow() }

    /** Made for the first favorites. It stands over the rows and scrolls with them. */
    private var strip: FavoritesStrip? = null
    private val isStripShown get() = strip?.isLeaving == false
    private val stripHigh get() = if (isStripShown) (FavoritesStrip.HIGH * resources.displayMetrics.density).roundToInt() else 0

    val shown: List<SearchRow> get() = current.rows
    val isEmpty get() = current.rows.isEmpty() && current.favorites.isEmpty() && pending == null
    val isAtTop get() = scrollY <= 0
    /** Runs after each step of a scroll and each layout: what is to be seen may be another part. */
    var moved: (() -> Unit)? = null
    /** Whether more than half of the reminder's row is to be seen. */
    val showsReminder: Boolean
        get() {
            val row = rows.firstOrNull { it.shown is SearchRow.DefaultBrowser } ?: return false
            return 2 * (minOf(row.bottom - scrollY, height) - maxOf(row.top - scrollY, 0)) > row.height
        }

    init {
        id = R.id.searchRows
        focusable = NOT_FOCUSABLE
        overScrollMode = OVER_SCROLL_ALWAYS
        // A leaving row may stand under the end of a list that got shorter.
        clipChildren = false
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        followLook { look ->
            this.look = look
            ink.color(look)
            for (row in rows + leaving + spare) row.draw(look)
            strip?.color(look)
        }
    }

    /** Something is typed, and its rows are on their way: the favorites are seen until then, and take nothing. */
    fun typing() {
        takesFavorites = false
        strip?.isLive = false
    }
    private var takesFavorites = true

    /** Shown in the next frame: lists of the same frame make one change. */
    fun show(next: List<SearchRow>, favorites: List<AddressBarSuggestion.Page> = emptyList()) {
        if (favorites.isNotEmpty()) {
            takesFavorites = true
            strip?.isLive = true
        }
        if (pending == null) postOnAnimation(flush)
        pending = Showing(next, favorites)
    }

    /** The row that the next list lacks was closed: the ones under it move up. */
    fun closesGap() { closesGap = true }

    /** A waiting list goes in now: the search opens, and its rows belong into the first frame of that. */
    fun showNow() {
        val next = pending ?: return
        pending = null
        removeCallbacks(flush)
        apply(Showing(next.rows.take(MOST), next.favorites))
        closesGap = false
    }

    /** The search has closed. */
    fun clear() {
        pending = null
        removeCallbacks(flush)
        closesGap = false
        current = Showing(emptyList(), emptyList())
        update(current, isAnimated = false)
        goTo(0)
    }

    private fun apply(next: Showing) {
        if (next.rows == current.rows && next.favorites == current.favorites) return
        current = next
        Signposter.interval(Signposts.suggestionsApply) {
            if (isSeen && MotionPolicy.reduces) crossfade { update(next, isAnimated = false) } else update(next, isAnimated = isSeen)
        }
    }

    private val isSeen: Boolean
        get() = isShown && windowVisibility == VISIBLE && generateSequence<Any>(this) { (it as? View)?.parent }.all { it !is View || it.alpha > 0 }

    private fun update(showing: Showing, isAnimated: Boolean) {
        val next = showing.rows
        val hadStrip = strip?.isShown == true
        val stood = stripHigh
        turnStrip(showing.favorites, isAnimated = isAnimated && (rows.isNotEmpty() || leaving.isNotEmpty() || hadStrip))
        val isMoved = isAnimated && stood != stripHigh
        val slides = closesGap && isAnimated && !isMoved
        val turn = RowTurn.of(next.map { it.identity }, rows, leaving, isMoved, slides) { RowPlace(it.shown!!.identity, it.place) }
        val seenAt = if (slides) turn.rows.associateWith { (it?.top ?: 0) + (it?.translationY ?: 0f) } else emptyMap()
        for (row in turn.leaves) {
            row.isLeaving = true
            row.standsAt = row.top
            leaving += row
        }
        rows.clear()
        for ((place, kept) in turn.rows.withIndex()) {
            val row = kept ?: spare.removeLastOrNull() ?: makeRow()
            row.show(next[place], place)
            rows += row
            if (kept == null) {
                content.addView(row)
                row.isLeaving = false
                val fadesIn = isAnimated && (turn.fadesIn || hadStrip)
                row.standAt(if (fadesIn) 0f else 1f)
                if (fadesIn) row.fadeTo(1f)
            } else if (row.isLeaving) {
                leaving -= row
                row.isLeaving = false
                row.fadeTo(1f)
            }
        }
        if (isAnimated) {
            for (row in turn.leaves) row.fadeTo(0f) { retire(row) }
        } else {
            for (row in leaving.toList()) retire(row)
            for (row in rows) {
                row.standStill()
                row.standAt(1f)
            }
        }
        if (slides) {
            var y = stripHigh
            val across = MeasureSpec.makeMeasureSpec(content.width, MeasureSpec.EXACTLY)
            for (row in rows) {
                seenAt[row]?.let { row.slideFrom(it - y) }
                row.measure(across, 0)
                y += row.measuredHeight
            }
        }
        content.requestLayout()
        if (turn.goesToTop) goTo(0) else goTo(scrollY.coerceIn(0, maxOf(0, content.high() - height)))
    }

    private fun turnStrip(favorites: List<AddressBarSuggestion.Page>, isAnimated: Boolean) {
        if (favorites.isEmpty()) {
            strip?.leave(isAnimated)
            return
        }
        val strip = strip ?: FavoritesStrip(context, { picked(SearchRow.Suggested(it)) }, edits).also {
            strip = it
            look?.let(it::color)
            it.isLive = takesFavorites
            content.addView(it, 0)
        }
        strip.show(favorites)
        strip.come(isAnimated)
    }

    private fun retire(row: SuggestionRow) {
        if (!leaving.remove(row)) return
        row.standStill()
        row.standAt(1f)
        content.removeView(row)
        spare += row
    }

    private fun makeRow() = SuggestionRow(context, ink) { row -> if (!row.isLeaving) row.shown?.let(closed) }.also { row ->
        look?.let(row::draw)
        row.setOnClickListener { if (!row.isLeaving) row.shown?.let(picked) }
    }

    /** What leaves stays where it is seen. */
    private fun goTo(y: Int) {
        val way = y - scrollY
        if (way == 0) return
        // The second of two empty moves so close together ends whatever still glides.
        smoothScrollBy(0, 0)
        smoothScrollBy(0, 0)
        scrollTo(0, y)
        for (row in leaving) row.standsAt += way
        strip?.let { if (it.isLeaving) it.standsAt += way }
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        moved?.invoke()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        moved?.invoke()
    }

    /** A finger marks its row at once, and a drag takes that back. */
    override fun shouldDelayChildPressedState() = false

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = event.x
            downY = event.y
        }
        // More sideways than down, on the favorites: theirs.
        val isOnStrip = isStripShown && downY + scrollY < stripHigh
        if (isOnStrip && event.actionMasked == MotionEvent.ACTION_MOVE && abs(event.x - downX) > abs(event.y - downY)) return false
        // A list that fits is let go by Android, and a drag that ends on the row it began on would pick it.
        val fits = !canScrollVertically(1) && !canScrollVertically(-1)
        val isDrag = if (fits) {
            (event.actionMasked == MotionEvent.ACTION_MOVE && abs(event.y - downY) > slop).also { if (it) begin(event) }
        } else {
            super.onInterceptTouchEvent(event)
        }
        if (isDrag && event.actionMasked == MotionEvent.ACTION_MOVE) Signposter.event(Signposts.suggestionsScroll)
        return isDrag
    }

    private fun begin(event: MotionEvent) {
        val down = MotionEvent.obtain(event)
        down.action = MotionEvent.ACTION_DOWN
        super.onTouchEvent(down)
        down.recycle()
    }

    /** Under the last row it is the card's. */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && event.y + scrollY >= content.height) return false
        return super.onTouchEvent(event)
    }

    private inner class Content(context: Context) : ViewGroup(context) {
        init { clipChildren = false }

        /** Of the rows as they are now, laid out or not. */
        fun high(): Int {
            val across = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY)
            return stripHigh + rows.sumOf { row ->
                row.measure(across, 0)
                row.measuredHeight
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val wide = MeasureSpec.getSize(widthMeasureSpec)
            val across = MeasureSpec.makeMeasureSpec(wide, MeasureSpec.EXACTLY)
            for (row in rows + leaving) row.measure(across, 0)
            strip?.takeIf { it.visibility != GONE }?.measure(across, MeasureSpec.makeMeasureSpec((FavoritesStrip.HIGH * resources.displayMetrics.density).roundToInt(), MeasureSpec.EXACTLY))
            setMeasuredDimension(wide, stripHigh + rows.sumOf { it.measuredHeight })
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            strip?.takeIf { it.visibility != GONE }?.let {
                val from = if (it.isLeaving) it.standsAt else 0
                it.layout(0, from, width, from + it.measuredHeight)
            }
            var y = stripHigh
            for (row in rows) {
                row.layout(0, y, width, y + row.measuredHeight)
                y += row.measuredHeight
            }
            for (row in leaving) row.layout(0, row.standsAt, width, row.standsAt + row.measuredHeight)
        }

        override fun shouldDelayChildPressedState() = false
    }

    private companion object {
        /** The list while one types, or what stands there before (`SearchSheet.maxRows`). */
        val MOST = maxOf(FixedChoices.maxAddressBarSuggestions, 2 + FixedChoices.focusReadingList + FixedChoices.focusRecentPages + FixedChoices.focusClosedTabs)
    }
}
