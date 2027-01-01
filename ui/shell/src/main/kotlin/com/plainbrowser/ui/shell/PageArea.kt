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
import com.plainbrowser.ui.designsystem.CurveDriver
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.Paper
import com.plainbrowser.ui.designsystem.ViewStage

/**
 * Where a window's pages stand, all panes in one view: a page that went from one parent to another would show nothing for a moment. `EnginePool` puts them in and takes
 * them out; this only lays them out. The covers lie above all pages.
 */
@SuppressLint("ViewConstructor")
class PageArea(context: Context) : ViewGroup(context), PageParent {
    /** Which pane a child fills. The view's own tag and id belong to others. */
    private class InPane(var pane: Int, var holdsKeys: Boolean = false) : LayoutParams(MATCH_PARENT, MATCH_PARENT)

    private val covers = HashMap<EngineTab, View>()
    private var state: StatePaper? = null
    /** TalkBack and the Tab key do not come to what is under it: the engine's own error page, or the page of before. */
    private var stateCover: Cover? = null

    /** The panes, from the left. None: one pane, the whole area. */
    var panes: List<Rect> = emptyList()
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    /** Where words may stand in it: beside a separating fold. Null: everywhere. */
    var clearPart: Rect? = null
        set(value) {
            field = value
            state?.clearPart = value
        }

    /** From the end of the pages to the end of the phone's safe area, in pixels: Plain's bar stands there. */
    var belowPages = 0
        set(value) {
            field = value
            (state as? PageStateView)?.below = value
        }

    /** A finger or a key reached a pane, also through its cover. */
    var touched: ((pane: Int) -> Unit)? = null

    /** A page has been drawn, or none comes: its cover is gone. */
    var uncovered: (() -> Unit)? = null

    /** A key is about to go to a page. One that has left hands the keys on first. */
    var keyComes: (() -> Unit)? = null

    /** Over all panes: why no page can be shown. Null: one can. */
    fun say(state: PageStateView.State?) = if (state == null) putState(null) else ((this.state as? PageStateView) ?: PageStateView(context).also { it.below = belowPages; putState(it) }).show(state)

    /** In its place: the sites that a typed address may have meant. They fade in over the paper of before, with less movement too: nothing moves. */
    fun offer(content: DidYouMeanView.Content) {
        (state as? DidYouMeanView)?.let { return it.show(content) }
        val before = state
        state = null
        val view = DidYouMeanView(context).also { it.show(content) }
        putState(view)
        // Straight over a page there is no fade: the engine's own error would shine through.
        if (before == null) return
        below = before
        view.alpha = 0f
        arrives.run(Motion.crossfadeDuration, Motion.crossfade.curve, ViewStage(view), completion = {
            below?.let(::removeView)
            below = null
        }) { view.alpha = it.toFloat() }
    }

    private val arrives = CurveDriver()
    /** The paper of before, until the one that arrives covers it. */
    private var below: StatePaper? = null

    private fun putState(view: StatePaper?) {
        arrives.complete()
        val _ = stateCover?.lift()
        stateCover = null
        state?.let(::removeView)
        state = view
        if (view == null) return
        view.clearPart = clearPart
        addView(view, InPane(ALL))
        stateCover = Cover(view).also { it.lay() }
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

    override fun cover(pane: Int, tab: EngineTab, isDrawn: Boolean) {
        val there = covers[tab]
        if (there != null) {
            (there.layoutParams as InPane).holdsKeys = !isDrawn
            return put(there, pane)
        }
        // The ground of the window's look: never white at night. The page's picture comes with step 7.9.
        val cover = View(context).also {
            it.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            // Nobody can have meant the page with a tap on it. Every touch ends here.
            it.isClickable = true
            it.focusable = NOT_FOCUSABLE
            Paper.applyTo(it)
        }
        covers[tab] = cover
        addView(cover, childCount - countOfState, InPane(pane, holdsKeys = !isDrawn))
    }

    override fun uncover(tab: EngineTab) {
        removeView(covers.remove(tab) ?: return)
        uncovered?.invoke()
    }

    /**
     * TalkBack does not come to a page that nobody can see yet, under a cover here or one of its own view. Not by [Cover], nor by a mark on the page: it may take the keys
     * under its cover, and [Cover] would give an old mark back.
     */
    override fun addChildrenForAccessibility(outChildren: ArrayList<View>) {
        super.addChildrenForAccessibility(outChildren)
        val hidden = covers.values.map { (it.layoutParams as InPane).pane }
        val _ = outChildren.removeAll { it.parent === this && it !in covers.values && (it.foreground != null || (it.layoutParams as InPane).pane in hidden) }
    }

    private val countOfState get() = listOfNotNull(state, below).size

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

    /** The keys whose down a page did not get, each with its keyboard: it gets no up of them either, though its cover has gone. */
    private val held = HashSet<Pair<Int, Int>>()

    /**
     * A page that was never drawn gets no key: Enter would follow a link that nobody sees. It keeps the focus, for the time when it is drawn. Nor is the key used up: Plain and
     * the phone have theirs, and Tab leads on.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val pane = (focusedChild?.layoutParams as? InPane)?.pane
        pane?.let { touched?.invoke(it) }
        val isUndrawn = covers.values.any { cover -> (cover.layoutParams as InPane).let { it.holdsKeys && it.pane == pane } }
        val key = event.deviceId to event.keyCode
        if (event.action == KeyEvent.ACTION_DOWN) if (isUndrawn) held += key else if (event.repeatCount == 0) held -= key
        val isHeld = isUndrawn || key in held
        if (event.action == KeyEvent.ACTION_UP) held -= key
        return !isHeld && super.dispatchKeyEvent(event)
    }

    private companion object {
        /** No pane's number: the whole area. */
        const val ALL = -1
    }
}
