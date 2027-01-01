package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.widget.Space
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.EngineView
import com.plainbrowser.engine.web.PageFrames
import com.plainbrowser.engine.web.PageParent
import com.plainbrowser.engine.web.PageRect
import com.plainbrowser.engine.web.PageShown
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
    private open class InPane(var pane: Int, var holdsKeys: Boolean = false) : LayoutParams(MATCH_PARENT, MATCH_PARENT)

    /** @property isAlone nothing lies over the page, it is whole and lets nothing through */
    private data class Seen(val place: PageRect, val isAlone: Boolean)

    /** @property seen as the frame after the last change has it. Null: nobody sees the page there, or it is new */
    private class OfPage(pane: Int) : InPane(pane) { var seen: Seen? = null }

    /** The picture as wide as the pane, from its upper edge. */
    private class PictureView(context: Context, private val picture: Bitmap?) : View(context) {
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val place = RectF()

        override fun onDraw(canvas: Canvas) {
            val picture = picture ?: return
            place.set(0f, 0f, width.toFloat(), picture.height * (width.toFloat() / picture.width))
            canvas.drawBitmap(picture, null, place, paint)
        }
    }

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

    /** What the page of a tab looked like when it left, if that is in memory. */
    var pictureOf: (EngineTab) -> Bitmap? = { null }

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
        addView(page.view, if (below) 0 else childCount - covers.size - countOfState, OfPage(pane))
        if (width == 0 || height == 0) return
        measure(page.view, width, height)
        lay(page.view, width, height)
    }

    override fun move(page: EngineView, pane: Int) = put(page.view, pane)

    /** In the same frame, and without the fade or the hold of a layout: the pool counts on it. */
    override fun remove(page: EngineView) = removeView(page.view)

    override fun cover(pane: Int, tab: EngineTab, comes: Boolean, isDrawn: Boolean) {
        val there = covers[tab]
        if (there != null) {
            (there.layoutParams as InPane).holdsKeys = !isDrawn
            return put(there, pane)
        }
        // The ground of the window's look, never white at night, also under a picture that is shorter than the pane.
        val cover = PictureView(context, if (comes) pictureOf(tab) else null).also {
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

    // --- What its frames show ---

    private val frames = PageFrames()

    /** There for the two frames after a change alone. Its callback comes on the main thread once the frame of this very drawing is in the window. */
    private val beforeDrawing = ViewTreeObserver.OnPreDrawListener {
        val shown = frames.draws(note = ::note, more = ::invalidate)
        if (shown == null) listen(false) else viewTreeObserver.registerFrameCommitCallback(shown)
        true
    }
    private var isListening = false

    private fun listen(isOn: Boolean) {
        if (isOn == isListening) return
        isListening = isOn
        if (isOn) viewTreeObserver.addOnPreDrawListener(beforeDrawing) else viewTreeObserver.removeOnPreDrawListener(beforeDrawing)
    }

    private fun changes() {
        frames.changes()
        if (isAttachedToWindow) listen(true)
    }

    private inline fun eachPage(work: (View, OfPage) -> Unit) {
        for (at in 0 until childCount) getChildAt(at).let { view -> (view.layoutParams as? OfPage)?.let { work(view, it) } }
    }

    private fun note() = eachPage { view, page -> page.seen = seen(view) }

    /** What comes over the pages or leaves them brings a layout of the window, so nothing has to say that it does. What only fades or slides brings none: [showing] finds that. */
    private val afterLayout = ViewTreeObserver.OnGlobalLayoutListener {
        var hasChanged = false
        eachPage { view, page -> if (seen(view) != page.seen) hasChanged = true }
        if (hasChanged) changes()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnGlobalLayoutListener(afterLayout)
        listen(true)
    }

    override fun onDetachedFromWindow() {
        listen(false)
        viewTreeObserver.removeOnGlobalLayoutListener(afterLayout)
        frames.clear()
        super.onDetachedFromWindow()
    }

    override fun drawsAnew(page: EngineView) {
        (page.view.layoutParams as? OfPage)?.seen = null
        changes()
        // There may be no other reason for a frame.
        page.view.invalidate()
    }

    override val mayHoldPrivate get() = rootView.getTag(R.id.windowShowedPrivate) == true

    override fun showing(page: EngineView): PageShown {
        val now = seen(page.view) ?: return PageShown.NotYet
        val before = (page.view.layoutParams as OfPage).seen
        // It has changed since the last frame, or without a layout, as what fades or slides does.
        if (before != now) drawsAnew(page)
        return when {
            !now.isAlone || before != null && before != now -> PageShown.Apart
            before == now && frames.isSettled -> PageShown.At(now.place)
            else -> PageShown.NotYet
        }
    }

    /** Null: nobody sees it. */
    private fun seen(view: View): Seen? {
        if (!view.isVisible || view.alpha == 0f || view.width == 0 || view.height == 0) return null
        val place = IntArray(2).also(view::getLocationInWindow).let { (x, y) -> PageRect(x, y, x + view.width, y + view.height) }
        return Seen(place, isAlone = view.foreground == null && view.isWhole && !isUnder(view, place))
    }

    /** [View.getLocalVisibleRect] counts from the beginning of what the view scrolls. */
    private val View.isWhole get() = Rect().let { getLocalVisibleRect(it) && it == Rect(scrollX, scrollY, scrollX + width, scrollY + height) }

    /** Whether anything that is drawn after [view] lies over [place], in this area or beside one of the views around it, or something shows through it. */
    private fun isUnder(view: View, place: PageRect): Boolean {
        var one = view
        while (true) {
            if (one.alpha < 1f) return true
            val around = one.parent as? ViewGroup ?: return false
            for (at in around.indexOfChild(one) + 1 until around.childCount) {
                val other = around.getChildAt(at)
                if (!drawsNothing(other.javaClass) && other.isVisible && other.alpha > 0f && IntArray(2).also(other::getLocationInWindow).let { (x, y) -> place.meets(PageRect(x, y, x + other.width, y + other.height)) }) return true
            }
            one = around
        }
    }

    private val View.isVisible get() = visibility == VISIBLE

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

    companion object {
        /** No pane's number: the whole area. */
        private const val ALL = -1

        /** [Space] alone, by its contract. Any other kind may show something, also one without a background: a surface, a foreground, a shadow. What is wrongly passed over gets into a tab's picture. */
        internal fun drawsNothing(kind: Class<out View>) = kind == Space::class.java

        /**
         * Before the first frame of a private page in [window], or of the picture of one. It is never taken back: the note lies on the view that Android hands on with the surface to an Activity that it makes anew,
         * and whether a stop gives the surface back is not certain after that.
         */
        fun showsPrivate(window: Window) = window.decorView.setTag(R.id.windowShowedPrivate, true)
    }
}
