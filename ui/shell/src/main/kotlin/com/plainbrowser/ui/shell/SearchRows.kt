package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.ScrollView
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.designsystem.crossfade
import com.plainbrowser.ui.designsystem.followLook
import kotlin.math.abs

/**
 * The rows under the field, best first (ShellUI/SearchSheet.swift, `update`). Nothing slides while someone types: each place only fades from one row to the next. They
 * scroll with the keyboard up.
 */
@SuppressLint("ViewConstructor")
internal class SearchRows(context: Context, private val closed: (SearchRow) -> Unit, private val picked: (SearchRow) -> Unit) : ScrollView(context) {
    private val content = Content(context)
    private val ink = RowInk(context)
    private var look: Look? = null
    private val rows = ArrayList<SuggestionRow>()
    private val leaving = ArrayList<SuggestionRow>()
    private val spare = ArrayList<SuggestionRow>()
    private var current = emptyList<SearchRow>()
    private var pending: List<SearchRow>? = null
    private val flush = Runnable { showNow() }

    val shown: List<SearchRow> get() = current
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
        }
    }

    /** Shown in the next frame: lists of the same frame make one change. */
    fun show(next: List<SearchRow>) {
        if (pending == null) postOnAnimation(flush)
        pending = next
    }

    /** A waiting list goes in now: the search opens, and its rows belong into the first frame of that. */
    fun showNow() {
        val next = pending ?: return
        pending = null
        removeCallbacks(flush)
        if (next.size > MOST) apply(next.take(MOST)) else apply(next)
    }

    /** The search has closed. */
    fun clear() {
        pending = null
        removeCallbacks(flush)
        current = emptyList()
        update(current, isAnimated = false)
        goTo(0)
    }

    private fun apply(next: List<SearchRow>) {
        if (next == current) return
        current = next
        Signposter.interval(Signposts.suggestionsApply) {
            if (isSeen && MotionPolicy.reduces) crossfade { update(next, isAnimated = false) } else update(next, isAnimated = isSeen)
        }
    }

    private val isSeen: Boolean
        get() = isShown && windowVisibility == VISIBLE && generateSequence<Any>(this) { (it as? View)?.parent }.all { it !is View || it.alpha > 0 }

    private fun update(next: List<SearchRow>, isAnimated: Boolean) {
        val turn = RowTurn.of(next.map { it.identity }, rows, leaving) { RowPlace(it.shown!!.identity, it.place) }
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
                val fadesIn = isAnimated && turn.fadesIn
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
            for (row in rows) row.standAt(1f)
        }
        content.requestLayout()
        if (turn.goesToTop) goTo(0) else goTo(scrollY.coerceIn(0, maxOf(0, content.high() - height)))
    }

    private fun retire(row: SuggestionRow) {
        if (!leaving.remove(row)) return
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
    private var downY = 0f

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) downY = event.y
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
            return rows.sumOf { row ->
                row.measure(across, 0)
                row.measuredHeight
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val wide = MeasureSpec.getSize(widthMeasureSpec)
            val across = MeasureSpec.makeMeasureSpec(wide, MeasureSpec.EXACTLY)
            for (row in rows + leaving) row.measure(across, 0)
            setMeasuredDimension(wide, rows.sumOf { it.measuredHeight })
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            var y = 0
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
