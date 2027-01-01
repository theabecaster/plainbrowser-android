package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.EngineView
import com.plainbrowser.engine.web.PageParent
import com.plainbrowser.ui.designsystem.Cover
import com.plainbrowser.ui.designsystem.Paper

/**
 * Where a window's pages stand, all panes in one view: a page that went from one parent to another would show nothing for a moment. `EnginePool` puts them in and takes
 * them out; this only lays them out. The covers lie above all pages.
 */
@SuppressLint("ViewConstructor")
class PageArea(context: Context) : ViewGroup(context), PageParent {
    /** Which pane a child fills. The view's own tag and id belong to others. */
    private class InPane(var pane: Int) : LayoutParams(MATCH_PARENT, MATCH_PARENT)

    private val covers = HashMap<EngineTab, View>()
    private var state: PageStateView? = null
    /** TalkBack and the Tab key do not come to what is under it: the engine's own error page, or the page of before. */
    private var stateCover: Cover? = null

    /** The panes, from the left. None: one pane, the whole area. */
    var panes: List<Rect> = emptyList()
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    /** A finger or a key reached a pane, also through its cover. */
    var touched: ((pane: Int) -> Unit)? = null

    /** A page has been drawn, or none comes: its cover is gone. */
    var uncovered: (() -> Unit)? = null

    /** A key is about to go to a page. One that has left hands the keys on first. */
    var keyComes: (() -> Unit)? = null

    /** Over all panes: why no page can be shown. Null: one can. */
    fun say(state: PageStateView.State?) {
        if (state == null) {
            val _ = stateCover?.lift()
            stateCover = null
            this.state?.let(::removeView)
            this.state = null
            return
        }
        val view = this.state ?: PageStateView(context).also {
            this.state = it
            addView(it, InPane(ALL))
        }
        view.show(state)
        if (stateCover == null) stateCover = Cover(view).also { it.lay() }
    }

    // --- PageParent ---

    override val windowContext: Context get() = context

    /** It has its size at once: its load begins before the next layout, and a page that scrolls at its load needs the size. */
    override fun add(page: EngineView, pane: Int, below: Boolean) {
        addView(page.view, if (below) 0 else childCount - covers.size - countOfState, InPane(pane))
        if (width == 0 || height == 0) return
        measure(page.view, width, height)
        lay(page.view, width, height)
    }

    override fun move(page: EngineView, pane: Int) = put(page.view, pane)

    /** In the same frame, and without the fade or the hold of a layout: the pool counts on it. */
    override fun remove(page: EngineView) = removeView(page.view)

    override fun cover(pane: Int, tab: EngineTab) {
        val there = covers[tab]
        if (there != null) return put(there, pane)
        // The ground of the window's look: never white at night. The page's picture comes with step 7.9.
        val cover = View(context).also {
            it.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            Paper.applyTo(it)
        }
        covers[tab] = cover
        addView(cover, childCount - countOfState, InPane(pane))
    }

    override fun uncover(tab: EngineTab) {
        removeView(covers.remove(tab) ?: return)
        uncovered?.invoke()
    }

    private val countOfState get() = if (state == null) 0 else 1

    // --- Layout ---

    private fun put(view: View, pane: Int) {
        (view.layoutParams as InPane).pane = pane
        view.requestLayout()
    }

    private fun place(pane: Int, width: Int, height: Int) = panes.getOrNull(pane) ?: Rect(0, 0, width, height)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(width, height)
        for (at in 0 until childCount) measure(getChildAt(at), width, height)
    }

    private fun measure(child: View, width: Int, height: Int) {
        val place = place((child.layoutParams as InPane).pane, width, height)
        child.measure(MeasureSpec.makeMeasureSpec(place.width(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(place.height(), MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        for (at in 0 until childCount) lay(getChildAt(at), right - left, bottom - top)
    }

    private fun lay(child: View, width: Int, height: Int) {
        val place = place((child.layoutParams as InPane).pane, width, height)
        child.layout(place.left, place.top, place.right, place.bottom)
    }

    // --- Who is in use ---

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val pane = if (panes.isEmpty()) 0 else panes.indexOfFirst { it.contains(event.x.toInt(), event.y.toInt()) }
            if (pane >= 0) touched?.invoke(pane)
        }
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEventPreIme(event: KeyEvent): Boolean {
        keyComes?.invoke()
        return super.dispatchKeyEventPreIme(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        (focusedChild?.layoutParams as? InPane)?.let { touched?.invoke(it.pane) }
        return super.dispatchKeyEvent(event)
    }

    private companion object {
        /** No pane's number: the whole area. */
        const val ALL = -1
    }
}
