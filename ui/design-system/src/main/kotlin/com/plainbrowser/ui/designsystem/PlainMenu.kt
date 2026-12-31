package com.plainbrowser.ui.designsystem

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.widget.ScrollView
import com.plainbrowser.core.browsercore.HapticKind
import kotlin.math.roundToInt

/**
 * Plain's one menu (docs/plan/03, 2.2 item 8): a card of paper in the window, at the button it belongs to, that grows out of it. It lies over the whole
 * of its host, clear, and while it is open a touch beside the card closes it and does nothing else. The rules are [MenuTurns]' and [MenuPlacement]'s.
 *
 * System Back is the window's (`BackRules`, CloseMenu): it calls [close]. The host does not clip its children, or the shadow ends in a line.
 */
@SuppressLint("ViewConstructor")
class PlainMenu(context: Context) : ViewGroup(context) {
    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val card = MenuCard(context, ::choose) { turns.back() }
    private val turns: MenuTurns = MenuTurns(Face()) { finish() }
    private val placement = MenuPlacement()
    private val cover = Cover(this)

    private val stage = ViewStage(this, card)
    private val growth = SpringDriver(Motion.popoverOpen, value = Motion.popoverStartScale, restDistance = LEAST_SCALE)
    private val ink = CurveDriver()

    /** The button's place in the window, asked again at each layout. */
    private var button: ((RectF) -> Boolean)? = null
    private var opening: Opening? = null
    private val buttonPlace = RectF()
    private var whenClosed: (() -> Unit)? = null

    /** Plays the tick as a held finger goes from row to row. */
    var feel: (HapticKind) -> Unit = Haptics::play
    /** Runs as one opens and once it is gone: the window's Back changes with it. */
    var changed: (() -> Unit)? = null

    /** Beside a fold the half of the host that the menu stands in and scrolls in, in the host's pixels ([PlainSheet.clearPart]). Null: all of it is clear. */
    var clearPart: Rect? = null
        set(value) {
            field = value
            requestLayout()
        }

    /** It takes choices; false from the moment it goes. */
    val isOpen get() = turns.isOpen

    init {
        visibility = GONE
        clipChildren = false
        addView(card)
        followLook(card::color)
        accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.isDismissable = true
                info.addAction(AccessibilityAction.ACTION_DISMISS)
            }

            override fun performAccessibilityAction(host: View, action: Int, args: android.os.Bundle?): Boolean {
                if (action != AccessibilityAction.ACTION_DISMISS.id) return super.performAccessibilityAction(host, action, args)
                close()
                return true
            }
        }
    }

    /**
     * Opens [menu] at [button], a view of the same window.
     *
     * @param name what TalkBack calls a menu that has no title: the button's own name
     * @param closed runs once it is gone, whatever closed it
     */
    fun open(menu: Menu, button: View, name: CharSequence? = button.contentDescription, closed: (() -> Unit)? = null): Opening {
        lateinit var opening: Opening
        val leaves = object : OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) = opening.close()
        }
        opening = open(menu, name, { button.removeOnAttachStateChangeListener(leaves); closed?.invoke() }) {
            button.getLocationInWindow(there)
            it.set(there[0].toFloat(), there[1].toFloat(), there[0] + button.width * button.scaleX, there[1] + button.height * button.scaleY)
            button.isAttachedToWindow
        }
        if (opening.isOpen) button.addOnAttachStateChangeListener(leaves)
        return opening
    }

    /**
     * The same at something that is no view.
     *
     * @param button sets its place in the window; false: it is gone, and so the menu goes
     * @return this opening, for whoever goes away before it
     */
    fun open(menu: Menu, name: CharSequence?, closed: (() -> Unit)? = null, button: (RectF) -> Boolean): Opening {
        val opening = Opening()
        turns.open(menu) {
            this.opening = opening
            this.button = button
            whenClosed = closed
            card.name = name
            held.opens()
        }
        return opening
    }

    /** One opening of the menu. Whoever opened it can close that one and no other. */
    inner class Opening internal constructor() {
        val isOpen get() = opening === this && turns.isOpen
        fun close() { if (opening === this) turns.close() }
    }

    /** Other choices in the open menu: the zoom's new percentage. */
    fun change(menu: Menu) = turns.change(menu)
    fun close() = turns.close()

    /** Gone in this moment, also from its way out: something else takes its place, and it must not lie over that while it fades. */
    fun end() = turns.end()

    /** Marks the row [id], if it is on the page that shows: the pulse of every place mark. */
    fun mark(id: String): Boolean = turns.found(id)?.let { card.row(it) }?.let { PlaceMark.show(it); true } ?: false

    private fun choose(item: MenuItem) = turns.choose(item)

    private fun finish() {
        growth.stop()
        ink.stop()
        letGo { held.closes() }
        card.clear()
        button = null
        opening = null
        val ended = whenClosed
        whenClosed = null
        cover.end({ opening != null }, closed = ended, changed = changed)
    }

    override fun onDetachedFromWindow() {
        letGo { held.end() }
        turns.end()
        super.onDetachedFromWindow()
    }

    private inner class Face : MenuPaper {
        override fun show(page: MenuPage, change: MenuChange) {
            card.show(page, change)
            requestLayout()
        }

        override fun arrive() {
            visibility = VISIBLE
            // A key or a switch opened it: the first row is where the next key goes. A finger's menu leaves the focus, and with it an open keyboard, where it is.
            cover.lay { if (!isInTouchMode) card.focusFirst() }
            changed?.invoke()
            card.startsFresh = true
            val scales = !stage.reducesMotion
            setScale(if (scales) Motion.popoverStartScale.toFloat() else 1f)
            if (scales) {
                growth.jump(Motion.popoverStartScale)
                growth.animate(1.0, stage, spring = Motion.popoverOpen, fromFirstFrame = true) { setScale(it.toFloat()) }
            }
            card.alpha = 0f
            val fade = if (scales) Motion.popoverCardFade else Motion.crossfadeDuration
            ink.run(fade, Curve.EaseOut, stage) { card.alpha = it.toFloat() }
        }

        override fun leave(gone: () -> Unit) {
            letGo { held.closes() }
            card.isDone = true
            val from = card.alpha
            if (!stage.reducesMotion) growth.animate(Motion.popoverEndScale, stage, spring = Motion.popoverClose) { setScale(it.toFloat()) }
            ink.run(if (stage.reducesMotion) Motion.crossfadeDuration else Motion.popoverLeaveFade, Curve.EaseOut, stage, completion = gone) { card.alpha = from * (1 - it.toFloat()) }
        }

        private fun setScale(scale: Float) {
            card.scaleX = scale
            card.scaleY = scale
        }
    }

    // --- Its place ---

    private val here = IntArray(2)
    private val there = IntArray(2)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(width, height)
        card.measure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        card.layout(0, 0, width, height)
        val button = button ?: return
        getLocationInWindow(here)
        if (!button(buttonPlace)) return close()
        buttonPlace.offset(-here[0].toFloat(), -here[1].toFloat())
        val system = rootWindowInsets?.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
        val from = maxOf(system?.left ?: 0, clearPart?.left ?: 0)
        val to = minOf(width - (system?.right ?: 0), clearPart?.right ?: width)
        val most = to - from - 2 * Spacing.s * density
        val wide = minOf((if (isLargestText(resources)) WIDE_LARGEST else WIDE) * density, most).toInt().toFloat()
        placement.place(
            buttonPlace.left, buttonPlace.top, buttonPlace.right, buttonPlace.bottom, wide, card.heightFor(wide.toInt()).toFloat(),
            from.toFloat(), maxOf(system?.top ?: 0, clearPart?.top ?: 0).toFloat(), to.toFloat(), minOf(height - (system?.bottom ?: 0), clearPart?.bottom ?: height).toFloat(), density,
        )
        card.stand(placement, stage)
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        if (turns.isOpen) requestLayout()
        return super.onApplyWindowInsets(insets)
    }

    // --- Touches ---

    private var downX = 0f
    private var downY = 0f
    private var isBeside = false

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) isBeside = !card.holds(event.x, event.y)
        return isBeside || !turns.isOpen
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && isBeside) close()
        return true
    }

    private val held = HeldFinger(slop.toFloat())

    /**
     * All touches of the button that opens this menu with a long press, from its down on: the finger goes on over the rows, and lifting on one chooses it.
     * Only their places on the screen count.
     */
    fun follow(event: MotionEvent) {
        getLocationOnScreen(here)
        val x = event.rawX - here[0]
        val y = event.rawY - here[1]
        val finger = event.getPointerId(0)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> held.down(finger, event.rawX, event.rawY)
            MotionEvent.ACTION_MOVE -> {
                val isNew = held.moves(finger, event.rawX, event.rawY) && turns.isOpen && card.point(x, y)
                // A hand on a mouse does not feel the phone.
                if (isNew && event.getToolType(0) != MotionEvent.TOOL_TYPE_MOUSE) feel(HapticKind.Selection)
            }
            MotionEvent.ACTION_UP -> {
                val chooses = held.lifts(finger, event.rawX, event.rawY) && turns.isOpen
                if (chooses) card.point(x, y)
                val item = if (chooses) card.pointed else null
                card.pointNowhere()
                item?.let(turns::choose)
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> letGo { held.end() }
        }
    }

    private fun letGo(ends: () -> Unit) {
        ends()
        card.pointNowhere()
    }

    /** One that comes down here while the opening finger holds is a second one: a host that splits touches tells the button nothing of it. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && held.isHolding) letGo { held.end() }
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_ESCAPE || !turns.isOpen) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) close()
        return true
    }

    private companion object {
        /** In dp: the iPhone's menus are 250 pt wide. At the largest text a word needs more. */
        const val WIDE = 250f
        const val WIDE_LARGEST = 340f
        const val LEAST_SCALE = 0.0005
    }
}

/** The card and what is on it. It covers the menu's whole view, so a page of another height changes what is drawn and lays out no host. */
@SuppressLint("ViewConstructor")
private class MenuCard(context: Context, private val choose: (MenuItem) -> Unit, private val back: () -> Unit) : ViewGroup(context) {
    private val density = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val frame = Frame(context)
    private var look = Look.of(context)

    private val shape = RectF()
    private val from = RectF()
    private val to = RectF()
    private val change = SpringDriver(Motion.content, value = 1.0, restDistance = 0.002)
    private val words = CurveDriver()
    private var page: Page? = null
    private var leaving: Page? = null
    /** The next place is the first one, and is taken with no motion. */
    var startsFresh = true
    var isDone = false
    var name: CharSequence? = null
    var pointed: MenuItem? = null
        private set

    init {
        setWillNotDraw(false)
        clipChildren = false
        addView(frame)
    }

    fun color(look: Look) {
        this.look = look
        val high = look.isHighContrast
        val ground = if (look.isDark && !look.isPrivate && !high) Palette.surface else Palette.paperCard
        fill.color = ground[look]
        fill.setSoftShadow(SHADOW_RADIUS * density, SHADOW_DOWN * density, Palette.floatingShadow[look].withAlpha(SHADOW_INK))
        edge.color = (if (high) Palette.paperHairline else Palette.cardEdge)[look]
        edge.strokeWidth = if (high) density.roundToInt().coerceAtLeast(1).toFloat() else Edge.pixels(density).toFloat()
        page?.rows?.color(look)
        invalidate()
    }

    fun show(next: MenuPage, how: MenuChange) {
        if (how == MenuChange.Fresh) {
            clear()
            isDone = false
        }
        pointNowhere()
        // The same rows with other values: nothing dissolves, and the finger's next tap is on the row it was on.
        if (how == MenuChange.Same && page?.rows?.takes(next, look) == true) {
            accessibilityPaneTitle = next.title ?: name
            return
        }
        leaving?.let(frame::removeView)
        leaving = page
        val scrolled = if (how == MenuChange.Same) page?.scrollY ?: 0 else 0
        val fresh = Page(context, MenuRows(context, next, look, choose, back))
        page = fresh
        frame.addView(fresh)
        accessibilityPaneTitle = next.title ?: name
        val old = leaving ?: return
        old.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        if (how == MenuChange.Same) {
            frame.removeView(old)
            leaving = null
            fresh.startsAt = scrolled
        } else {
            fresh.alpha = 0f
            words.run(Motion.popoverContentFade, Curve.EaseOut, ViewStage(this, fresh, old), completion = {
                frame.removeView(old)
                if (leaving === old) leaving = null
            }) {
                fresh.alpha = it.toFloat()
                old.alpha = 1 - it.toFloat()
            }
        }
    }

    fun clear() {
        change.stop()
        words.stop()
        frame.removeAllViews()
        page = null
        leaving = null
        pointed = null
        accessibilityPaneTitle = null
    }

    fun row(item: MenuItem): View? = page?.rows?.row(item)
    fun focusFirst() { page?.rows?.focusFirst() }

    fun heightFor(width: Int): Int {
        val rows = page?.rows ?: return 0
        rows.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        return rows.measuredHeight
    }

    fun stand(place: MenuPlacement, stage: MotionStage) {
        pivotX = place.left + place.pivotX
        pivotY = place.top + place.pivotY
        frame.measure(MeasureSpec.makeMeasureSpec(place.width.roundToInt(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(place.height.roundToInt(), MeasureSpec.EXACTLY))
        frame.layout(place.left.roundToInt(), place.top.roundToInt(), place.left.roundToInt() + frame.measuredWidth, place.top.roundToInt() + frame.measuredHeight)
        // The paper ends where its rows do, on whole pixels.
        val isOnItsWay = change.isRunning && to.left == frame.left.toFloat() && to.top == frame.top.toFloat() && to.right == frame.right.toFloat() && to.bottom == frame.bottom.toFloat()
        to.set(frame.left.toFloat(), frame.top.toFloat(), frame.right.toFloat(), frame.bottom.toFloat())
        // Laid out again on its way to the same place: it goes on.
        if (isOnItsWay && !startsFresh) return
        from.set(shape)
        if (startsFresh || from == to || stage.reducesMotion) {
            startsFresh = false
            change.jump(1.0)
            shape.set(to)
            reshape()
            return
        }
        change.jump(0.0)
        change.animate(1.0, ViewStage(this)) {
            val share = it.toFloat()
            shape.set(between(from.left, to.left, share), between(from.top, to.top, share), between(from.right, to.right, share), between(from.bottom, to.bottom, share))
            reshape()
        }
    }

    private fun between(old: Float, new: Float, share: Float) = old + (new - old) * share

    private fun reshape() {
        frame.show(shape)
        invalidate()
    }

    // It grows out of its button: what stands under a finger is found as it is drawn.
    private fun ownX(x: Float) = pivotX + (x - pivotX) / scaleX
    private fun ownY(y: Float) = pivotY + (y - pivotY) / scaleY

    fun holds(x: Float, y: Float) = shape.contains(ownX(x), ownY(y))

    /** The held finger is here. @return whether it came onto another row */
    fun point(x: Float, y: Float): Boolean {
        val rows = page?.rows ?: return false
        val on = if (holds(x, y)) rows.itemAt(ownX(x) - frame.left, ownY(y) - frame.top + (page?.scrollY ?: 0)) else null
        if (on === pointed) return false
        pointNowhere()
        pointed = on
        on?.let { rows.row(it)?.isPressed = true }
        return on != null
    }

    fun pointNowhere() {
        pointed?.let { page?.rows?.row(it)?.isPressed = false }
        pointed = null
    }

    override fun dispatchTouchEvent(event: MotionEvent) = !isDone && super.dispatchTouchEvent(event)
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
    // The menu lays out the frame once it knows the place (stand).
    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) = Unit

    override fun onDraw(canvas: Canvas) {
        if (shape.isEmpty) return
        val corner = CORNER * density
        canvas.drawRoundRect(shape, corner, corner, fill)
        val inset = edge.strokeWidth / 2
        canvas.drawRoundRect(shape.left + inset, shape.top + inset, shape.right - inset, shape.bottom - inset, corner - inset, corner - inset, edge)
    }

    /** Clips the pages to the card, whose corners are round, by an outline: the graphics chip's own clip, set anew in each frame of a change. */
    private inner class Frame(context: Context) : ViewGroup(context) {
        private val seen = android.graphics.Rect()

        init {
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(seen, CORNER * density)
            }
        }

        fun show(shape: RectF) {
            seen.set((shape.left - left).roundToInt(), (shape.top - top).roundToInt(), (shape.right - left).roundToInt(), (shape.bottom - top).roundToInt())
            invalidateOutline()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
            for (at in 0 until childCount) getChildAt(at).measure(widthMeasureSpec, heightMeasureSpec)
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            for (at in 0 until childCount) getChildAt(at).run { layout(0, 0, measuredWidth, measuredHeight) }
        }
    }

    private class Page(context: Context, val rows: MenuRows) : ScrollView(context) {
        /** Where it is scrolled to with its first layout. */
        var startsAt = 0

        init {
            isVerticalScrollBarEnabled = false
            addView(rows)
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            if (startsAt > 0) scrollTo(0, startsAt)
            startsAt = 0
        }
    }

    private companion object {
        /** In dp. The shadow is the toast's: both lie over a page. */
        const val CORNER = 26f
        const val SHADOW_RADIUS = 10f
        const val SHADOW_DOWN = 3f
        const val SHADOW_INK = 0.18
    }
}
