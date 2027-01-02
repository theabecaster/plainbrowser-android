package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Insets
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowInsets
import android.widget.Space
import com.plainbrowser.core.browsercore.StartShortcut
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
import com.plainbrowser.ui.designsystem.isUnderOldLook

/** A view beside the pages that is drawn elsewhere than it stands. */
internal interface OverPages {
    /** The window's row from which on it is drawn. Null: it draws nothing. */
    val drawnFrom: Int?

    /** So many rows above that its soft edge reaches, which a person hardly sees. */
    val softRows: Int
}

/**
 * Where a window's pages stand, all panes in one view: a page that went from one parent to another would show nothing for a moment. `EnginePool` puts them in and takes
 * them out; this only lays them out. The covers lie above all pages.
 */
@SuppressLint("ViewConstructor")
class PageArea(context: Context) : ViewGroup(context), PageParent {
    /** Which pane a child fills. The view's own tag and id belong to others. */
    private open class InPane(var pane: Int, var holdsKeys: Boolean = false) : LayoutParams(MATCH_PARENT, MATCH_PARENT)

    /**
     * @property isAlone nothing lies over the page, it is whole and lets nothing through
     * @property softRows its lowest rows, on which the bar's soft edge lies
     */
    private data class Seen(val place: PageRect, val isAlone: Boolean, val softRows: Int)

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
            start?.below = value
        }

    /** Where the window begins and ends, seen from this view, in pixels. */
    var window: IntRange? = null
        set(value) {
            field = value
            start?.window = value
        }

    /** Something else stands over all panes, or nothing any more. */
    var stateChanged: (() -> Unit)? = null

    /** So much of the pages' lower edge lies under the phone's line and the strip that brings the bar back, in pixels. A page that asks for the safe area leaves it free. */
    var covered = 0
        set(value) {
            if (field == value) return
            field = value
            told?.let { super.dispatchApplyWindowInsets(ofPages(it)) }
        }

    private var told: WindowInsets? = null

    override fun dispatchApplyWindowInsets(insets: WindowInsets): WindowInsets {
        told = insets
        return super.dispatchApplyWindowInsets(ofPages(insets))
    }

    /** WebView hands the window's insets to its page wherever it stands (measured on 149), and the page stands beside all of them but [covered]: it would leave the same room twice. */
    private fun ofPages(insets: WindowInsets) = WindowInsets.Builder(insets)
        .setInsets(WindowInsets.Type.statusBars(), Insets.NONE)
        .setInsets(WindowInsets.Type.captionBar(), Insets.NONE)
        .setInsets(WindowInsets.Type.displayCutout(), Insets.NONE)
        .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, covered))
        .build()

    /** A finger or a key reached a pane, also through its cover. */
    var touched: ((pane: Int) -> Unit)? = null

    /** Every event of a finger, before a page has it. What comes back goes to the page, in its place. */
    var finger: ((MotionEvent) -> MotionEvent)? = null

    /** The page on top in the first pane. */
    internal val shownPage: View? get() = (childCount - 1 downTo 0).map(::getChildAt).firstOrNull { it !in covers.values && (it.layoutParams as InPane).pane == 0 }

    /** A page has been drawn, or none comes: its cover is gone. */
    var uncovered: (() -> Unit)? = null

    /** What the page of a tab looked like when it left, if that is in memory. */
    var pictureOf: (EngineTab) -> Bitmap? = { null }

    /** A key is about to go to a page. One that has left hands the keys on first. */
    var keyComes: (() -> Unit)? = null

    /** Over all panes: why no page can be shown. Null: one can. */
    fun say(state: PageStateView.State?) = if (state == null) putState(null) else ((this.state as? PageStateView) ?: PageStateView(context).also { it.below = belowPages; putState(it) }).show(state)

    /** The start page, while the tab has no page. */
    val start get() = state as? StartPage

    fun start(content: StartPage.Content, search: () -> Unit, pressed: (StartShortcut) -> Unit) {
        val page = start ?: StartPage(context).also { it.below = belowPages }
        page.search = search
        page.pressed = pressed
        page.show(content)
        if (page !== state) putState(page)
    }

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
        stateChanged?.invoke()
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

    private var hasBarMoved = false

    /** It stands, and the window may still show a frame in which it moved. */
    private var hasBarStood = false

    /** Also if it comes back to where it was: the window still shows the frame before. Whoever leaves meanwhile is no page without a picture: it draws itself. */
    fun barMoves() { hasBarMoved = true }

    /** The bar has come to rest. That brings no layout of the window, and after a finger that stood still no frame either. */
    fun standsAnew() {
        if (!hasBarMoved && !hasChanged) return
        if (hasBarMoved) hasBarStood = true
        hasBarMoved = false
        changes()
        invalidate()
    }

    private val hasChanged: Boolean get() {
        eachPage { view, page -> if (seen(view) != page.seen) return true }
        return false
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
        hasBarStood = false
        changes()
        // There may be no other reason for a frame.
        page.view.invalidate()
    }

    override val mayHoldPrivate get() = rootView.getTag(R.id.windowShowedPrivate) == true

    override fun showing(page: EngineView): PageShown {
        val now = seen(page.view) ?: return PageShown.NotYet
        val before = (page.view.layoutParams as OfPage).seen
        // It has changed since the last frame, or without a layout, as what fades or slides does.
        if (frames.hasAll) hasBarStood = false
        val isBehindBar = hasBarMoved || hasBarStood
        if (before == null) drawsAnew(page) else if (before != now) {
            // It stays a page that was drawn: whoever asks again before the next frame hears the same.
            changes()
            page.view.invalidate()
        }
        return when {
            !now.isAlone || before != null && (before != now || isBehindBar) -> PageShown.Apart
            before == now && frames.isSettled -> PageShown.At(now.place, now.softRows)
            else -> PageShown.NotYet
        }
    }

    /** Null: nobody sees it. */
    private fun seen(view: View): Seen? {
        if (!view.isVisible || view.alpha == 0f || view.width == 0 || view.height == 0) return null
        val place = IntArray(2).also(view::getLocationInWindow).let { (x, y) -> PageRect(x, y, x + view.width, y + view.height) }
        return Seen(place, isAlone = view.foreground == null && view.isWhole && !isUnder(view, place) && !view.isUnderOldLook(Rect(place.left, place.top, place.right, place.bottom)), softRows(view, place))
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
                if (!drawsNothing(other.javaClass) && other.isVisible && other.alpha > 0f && other.liesOver(place)) return true
            }
            one = around
        }
    }

    private fun View.liesOver(place: PageRect) =
        if (this is OverPages) drawnFrom.let { it != null && it < place.bottom } else IntArray(2).also(::getLocationInWindow).let { (x, y) -> place.meets(PageRect(x, y, x + width, y + height)) }

    private fun softRows(view: View, place: PageRect): Int {
        var most = 0
        var one = view
        while (true) {
            val around = one.parent as? ViewGroup ?: return most
            for (at in around.indexOfChild(one) + 1 until around.childCount) {
                val other = around.getChildAt(at)
                if (other !is OverPages || !other.isVisible || other.alpha == 0f) continue
                other.drawnFrom?.let { most = maxOf(most, place.bottom - it + other.softRows) }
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

    /** The page that is seen in [pane]; null while something else stands there. Another tab's may lie over it, out of sight. */
    internal fun page(pane: Int): View? {
        if (countOfState > 0 || covers.values.any { (it.layoutParams as InPane).pane == pane }) return null
        return (childCount - 1 downTo 0).map(::getChildAt).firstOrNull { (it.layoutParams as InPane).pane == pane && it.visibility == VISIBLE && it.alpha > 0 }
    }

    /** Where the page of [pane] stands. */
    internal fun place(pane: Int) = Rect(place(pane, width, height))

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
        val told = finger?.invoke(event) ?: event
        return super.dispatchTouchEvent(told).also { if (told !== event) told.recycle() }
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
