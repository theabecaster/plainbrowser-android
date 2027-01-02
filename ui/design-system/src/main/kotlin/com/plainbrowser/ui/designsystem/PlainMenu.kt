package com.plainbrowser.ui.designsystem

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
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
 * Plain's one menu (docs/plan/03, 2.2 item 8): a card of glass in the window, at the button it belongs to, that grows out of it. It lies over the whole
 * of its host, clear, and while it is open a touch beside the card closes it and does nothing else. The rules are [MenuTurns]' and [MenuPlacement]'s.
 *
 * System Back is the window's (`BackRules`, CloseMenu): it calls [close]. The host does not clip its children, or the shadow ends in a line.
 */
@SuppressLint("ViewConstructor")
class PlainMenu(context: Context) : ViewGroup(context) {
    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val card = MenuCard(context, ::choose, ::close) { turns.back() }
    private val turns: MenuTurns = MenuTurns(Face()) { finish() }
    private val placement = MenuPlacement()
    private val cover = Cover(this)
    private val behind = MenuBehind { glass, acrossX, acrossY -> card.glass.stand(glass, acrossX, acrossY, isUnseen = card.alpha == 0f) }

    internal val picture get() = card.glass.behind

    private val stage = ViewStage(this, card)
    private val growth = SpringDriver(Motion.popoverOpen, value = Motion.popoverStartScale, restDistance = LEAST_SCALE)
    private val ink = CurveDriver()
    private val dim = CurveDriver()
    private val heldRow = HeldRow(density)
    private val heldPlace = HeldPlace()

    /** The button's place in the window, asked again at each layout. */
    private var button: ((RectF) -> Boolean)? = null
    private var opening: Opening? = null
    private val buttonPlace = RectF()
    private var thing: HeldThing? = null
    private var inside: ((RectF) -> Unit)? = null
    private val insidePlace = RectF()
    private val thingShows = RectF()
    private val standsAt = RectF()
    private var isBeside = false
    private var own = Look.of(context)
    private var phonesLook = Look.ofPhone(context)
    private var isOverPage = false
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

    /** How much of its dimming the menu of a held row has over the window now, 0 to 1. A button's menu dims nothing. */
    var dimming = 0f
        private set(value) {
            if (field == value) return
            field = value
            invalidate()
            dims?.invoke()
        }
    /** Runs in each frame that [dimming] changes. */
    var dims: (() -> Unit)? = null
    private val lit get() = if (isBeside) 1 - (Palette.sheetDim[phonesLook] ushr 24) / 255.0 else 1.0

    /** It takes choices; false from the moment it goes. */
    val isOpen get() = turns.isOpen

    init {
        visibility = GONE
        clipChildren = false
        addView(card)
        followPhonesLook {
            phonesLook = it
            looksAgain()
        }
        followLook {
            own = it
            looksAgain()
        }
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
     * @param isBeside [button] is a thing of a list that was held, and stays to be seen; else the menu lies over it
     * @param isOverPage it lies over the web page: in a private window too it is light by day, as on the iPhone. Over a private sheet it is dark
     * @param closed runs once it is gone, whatever closed it
     */
    fun open(menu: Menu, button: View, name: CharSequence? = button.contentDescription, isBeside: Boolean = false, isOverPage: Boolean = false, closed: (() -> Unit)? = null): Opening {
        lateinit var opening: Opening
        val leaves = object : OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) = opening.close()
        }
        opening = open(menu, name, { button.removeOnAttachStateChangeListener(leaves); closed?.invoke() }, isBeside, isOverPage) {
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
     * @param rowCorner in dp, of a held row while the rest is dimmed
     * @param inside sets the part of it that is seen, in the window. Without room beside it a question points into the middle of that
     * @param button sets its place in the window; false: it is gone, and so the menu goes
     * @return this opening, for whoever goes away before it
     */
    fun open(menu: Menu, name: CharSequence?, closed: (() -> Unit)? = null, isBeside: Boolean = false, isOverPage: Boolean = false, rowCorner: Float = HeldRow.CORNER, inside: ((RectF) -> Unit)? = null, button: (RectF) -> Boolean): Opening =
        open(menu, name, closed, isBeside, isOverPage, rowCorner, null, inside, button)

    /** The same beside something that was held and makes room for it. */
    fun open(menu: Menu, name: CharSequence?, held: HeldThing, closed: (() -> Unit)? = null): Opening =
        open(menu, name, closed, isBeside = true, isOverPage = false, held.corner, held, null, held::rests)

    private fun open(menu: Menu, name: CharSequence?, closed: (() -> Unit)?, isBeside: Boolean, isOverPage: Boolean, rowCorner: Float, thing: HeldThing?, inside: ((RectF) -> Unit)?, button: (RectF) -> Boolean): Opening {
        val opening = Opening()
        turns.open(menu) {
            this.opening = opening
            this.button = button
            this.thing = thing
            this.inside = inside
            this.isBeside = isBeside
            this.isOverPage = isOverPage
            heldRow.corner = rowCorner
            card.color(shown(), lit)
            whenClosed = closed
            card.name = name
            takeBehind()
            held.opens()
        }
        return opening
    }

    /** In a private window the look stays the same as the phone goes dark, and that of a menu over its page does not, nor the dimming around a held row. */
    private fun shown() = if (isOverPage && own.isPrivate) phonesLook else own

    private fun looksAgain() {
        if (card.look == shown() && card.glass.lit == lit) return
        dropBehind()
        card.color(shown(), lit)
        invalidate()
    }

    /** One opening of the menu. Whoever opened it can close that one and no other. */
    inner class Opening internal constructor() {
        val isOpen get() = opening === this && turns.isOpen
        fun close() { if (opening === this) turns.close() }

        /** What it stands at may be in another place, also in the midst of a frame: the card, its pointer and the bright part go along. Where nothing of it is seen any more, the menu closes. */
        fun moves() { if (opening === this) follow() }
    }

    /** Other choices in the open menu: the zoom's new percentage. */
    fun change(menu: Menu) = turns.change(menu)
    fun close() = turns.close()

    /** Gone in this moment, also from its way out: something else takes its place, and it must not lie over that while it fades. */
    fun end() = turns.end()

    /** Marks the row [id], if it is on the page that shows: the pulse of every place mark. */
    fun mark(id: String): Boolean = turns.found(id)?.let { card.row(it) }?.let { PlaceMark.show(it); true } ?: false

    private fun choose(item: MenuItem) = turns.choose(item)

    /** Where the phone wants no blurs, the glass is opaque. Higher contrast only makes it firmer, as on the iPhone. */
    private fun takeBehind() {
        if (lingers) {
            waits = afterNextFrame {
                lingers = false
                if (turns.isOpen) takeBehind()
            }
            return
        }
        if (GlassSystem.shared.now(this).tier(hasBackdrop = true, isHighContrast = false) == GlassTier.Blur) (parent as? View)?.let { behind.take(it, card.look, lit) }
    }

    /** A picture of another size or another look is of nothing that is there. */
    private fun dropBehind() {
        behind.drop()
        card.glass.dropBehind()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        if (!behind.isOf(width, height)) dropBehind()
    }

    /** No frame without the menu that went has been drawn since: a copy of the window could have it in it, however clear it was at its end. */
    private var lingers = false
    /** Ends the wait for that frame. */
    private var waits = {}

    private fun finish() {
        waits()
        lingers = true
        waits = afterNextFrame { lingers = false }
        growth.stop()
        ink.stop()
        dim.stop()
        dimming = 0f
        letGo { held.closes() }
        dropBehind()
        card.clear()
        button = null
        opening = null
        thing?.moves(0f, 0f, 1f)
        thing = null
        inside = null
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
            // A key or a switch opened it: the row it starts at is where the next key goes. A finger's menu leaves the focus, and with it an open keyboard, where it is.
            cover.lay { if (!isInTouchMode) card.focusFirst() }
            changed?.invoke()
            card.startsFresh = true
            val scales = !stage.reducesMotion
            val small = if (card.asks) AskMotion.START_SCALE else Motion.popoverStartScale
            setScale(if (scales) small.toFloat() else 1f)
            if (scales) {
                growth.jump(small)
                growth.animate(1.0, stage, spring = if (card.asks) AskMotion.open else Motion.popoverOpen, fromFirstFrame = true) { setScale(it.toFloat()) }
            }
            card.alpha = 0f
            val fade = if (scales) Motion.popoverCardFade else Motion.crossfadeDuration
            ink.run(fade, Curve.EaseOut, stage) { card.alpha = it.toFloat() }
            if (isBeside) dim.run(RowMenuMotion.dimming, Curve.EaseOut, ViewStage(this@PlainMenu)) { dimming = it.toFloat() }
        }

        override fun leave(gone: () -> Unit) {
            letGo { held.closes() }
            thing?.moves(0f, 0f, 1f)
            card.isDone = true
            val from = card.alpha
            dim.stop()
            val dimmed = dimming
            if (!stage.reducesMotion) growth.animate(if (card.asks) AskMotion.END_SCALE else Motion.popoverEndScale, stage, spring = if (card.asks) AskMotion.close else Motion.popoverClose) { setScale(it.toFloat()) }
            ink.run(if (stage.reducesMotion) Motion.crossfadeDuration else if (card.asks) AskMotion.leaveFade else Motion.popoverLeaveFade, Curve.EaseOut, stage, completion = gone) {
                card.alpha = from * (1 - it.toFloat())
                dimming = dimmed * (1 - it.toFloat())
            }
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
        if (!finds(buttonPlace)) return
        stand()
    }

    /** False: nothing is open, or what it stands at is gone, and the menu goes too. */
    private fun finds(place: RectF): Boolean {
        val button = button ?: return false
        if (!button(place)) {
            close()
            return false
        }
        getLocationInWindow(here)
        place.offset(-here[0].toFloat(), -here[1].toFloat())
        return true
    }

    private val now = RectF()

    private fun follow() {
        if (thing != null) invalidate()
        if (width == 0 || !finds(now) || now == buttonPlace) return
        buttonPlace.set(now)
        // With what it belongs to, and not after it.
        card.startsFresh = true
        if (!isLayoutRequested) stand()
    }

    private fun stand() {
        val system = rootWindowInsets?.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
        val from = maxOf(system?.left ?: 0, clearPart?.left ?: 0)
        val to = minOf(width - (system?.right ?: 0), clearPart?.right ?: width)
        val isLargest = isLargestText(resources)
        val most = (to - from - 2 * (if (isLargest) Spacing.l else Spacing.s) * density).coerceAtLeast(0f)
        val wide = minOf((if (card.asks) (if (isLargest && !card.isShortAt((WIDE_QUESTION * density).toInt())) WIDE_QUESTION_LARGEST else WIDE_QUESTION) else if (isLargest) WIDE_LARGEST else if (thing?.hasNarrowMenu == true) WIDE_TABLET else WIDE) * density, most).toInt().toFloat()
        val high = card.heightFor(wide.toInt()).toFloat()
        val areaTop = maxOf(system?.top ?: 0, clearPart?.top ?: 0).toFloat()
        val areaBottom = minOf(height - (system?.bottom ?: 0), clearPart?.bottom ?: height).toFloat()
        standsAt.set(buttonPlace)
        thing?.let { return standBeside(it, wide, high, from.toFloat(), areaTop, to.toFloat(), areaBottom) }
        insidePlace.setEmpty()
        inside?.invoke(insidePlace)
        getLocationInWindow(here)
        val points = !insidePlace.isEmpty
        placement.place(
            standsAt.left, standsAt.top, standsAt.right, standsAt.bottom, wide, high, from.toFloat(), areaTop, to.toFloat(), areaBottom, density, apart = BESIDE, covers = !isBeside && !card.asks, asks = card.asks, sideways = !isLargest,
            insideX = if (points) insidePlace.centerX() - here[0] else Float.NaN, insideY = if (points) insidePlace.centerY() - here[1] else Float.NaN,
        )
        card.stand(placement, stage)
        invalidate()
    }

    private fun standBeside(thing: HeldThing, wide: Float, high: Float, from: Float, areaTop: Float, to: Float, areaBottom: Float) {
        val isSpacious = thing.isSpacious
        val edge = HeldPlace.edge(isSpacious)
        heldPlace.place(
            buttonPlace.left, buttonPlace.top, buttonPlace.right, buttonPlace.bottom, wide, high, maxOf(from, edge * density), areaTop, minOf(to, width - edge * density), areaBottom, density, isSpacious,
        )
        standsAt.inset(buttonPlace.width() * (1 - heldPlace.scale) / 2, buttonPlace.height() * (1 - heldPlace.scale) / 2)
        standsAt.offset(heldPlace.across, heldPlace.down)
        if (turns.isOpen) thing.moves(heldPlace.across, heldPlace.down, heldPlace.scale)
        if (heldPlace.isAside) {
            placement.placeAside(standsAt.right + heldPlace.apart, standsAt.top, wide, high, areaTop + edge * density, areaBottom - edge * density, density)
        } else {
            val middle = (from + to) / 2
            val outer = if (buttonPlace.right <= middle) CardSide.Left else if (buttonPlace.left >= middle) CardSide.Right else null
            placement.place(standsAt.left, standsAt.top, standsAt.right, standsAt.bottom, wide, high, from, areaTop, to, areaBottom, density, apart = heldPlace.apart / density, edge = edge, flush = outer)
        }
        card.stand(placement, stage)
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (dimming > 0) heldRow.draw(canvas, width, height, thing?.let(::shownNow) ?: buttonPlace, phonesLook, dimming)
        super.dispatchDraw(canvas)
    }

    private fun shownNow(thing: HeldThing): RectF {
        // One that is nowhere any more leaves no hole.
        if (!thing.shows(thingShows)) thingShows.setEmpty()
        heldRow.corner = thing.corner
        getLocationInWindow(here)
        thingShows.offset(-here[0].toFloat(), -here[1].toFloat())
        return thingShows
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        if (turns.isOpen) requestLayout()
        return super.onApplyWindowInsets(insets)
    }

    // --- Touches ---

    private var downX = 0f
    private var downY = 0f
    private var fallsBeside = false

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) fallsBeside = !card.holds(event.x, event.y)
        return fallsBeside || !turns.isOpen
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && fallsBeside) close()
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
        /** In dp, as the iPhone's menus. At the largest text they go to 16 from the sides of a phone. */
        const val WIDE = 250f
        const val WIDE_LARGEST = 370f
        const val WIDE_TABLET = 224f
        const val WIDE_QUESTION = 240f
        const val WIDE_QUESTION_LARGEST = 366f
        const val LEAST_SCALE = 0.0005
        /** From a held row to its menu. */
        const val BESIDE = 16f
    }
}

/** The card and what is on it. It covers the menu's whole view, so a page of another height changes what is drawn and lays out no host. */
@SuppressLint("ViewConstructor")
private class MenuCard(context: Context, private val choose: (MenuItem) -> Unit, private val close: () -> Unit, private val back: () -> Unit) : ViewGroup(context) {
    private val density = resources.displayMetrics.density
    val glass = CardGlass(this)
    private val frame = Frame(context)
    val look get() = glass.look

    private val shape = glass.shape
    private val from = RectF()
    private val to = RectF()
    private val change = SpringDriver(Motion.content, value = 1.0, restDistance = 0.002)
    private val words = CurveDriver()
    private var page: Page? = null
    private var leaving: Page? = null
    /** It is a question, and points at its button. */
    val asks get() = page?.rows is QuestionRows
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

    /** @param lit as in [MenuBlur.glass] */
    fun color(look: Look, lit: Double) {
        glass.color(look, lit)
        page?.rows?.color(look)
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
        // A list at its foot shows the row that comes there, and one that the person has moved stays where it is.
        val scrolled = page?.takeIf { how == MenuChange.Same }?.run { if (staysAtFoot) Int.MAX_VALUE else scrollY } ?: 0
        val fresh = Page(context, if (next.asks != null) QuestionRows(context, next, look, choose) { close() } else MenuRows(context, next, look, choose, back))
        page = fresh
        if (how == MenuChange.Fresh && next.startsAtFoot) fresh.startsAt = Int.MAX_VALUE
        fresh.staysAtFoot = next.startsAtFoot && (how != MenuChange.Same || scrolled == Int.MAX_VALUE)
        // Its rows are measured before Android has given them the window's direction, and lines once laid out keep theirs.
        fresh.layoutDirection = layoutDirection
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

    /** Its question needs no wider card. */
    fun isShortAt(width: Int) = (page?.rows as? QuestionRows)?.isShortAt(width) ?: true

    fun heightFor(width: Int): Int {
        val rows = page?.rows ?: return 0
        rows.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        return rows.measuredHeight
    }

    fun stand(place: MenuPlacement, stage: MotionStage) {
        pivotX = place.left + place.pivotX
        pivotY = place.top + place.pivotY
        glass.outline.points(if (place.pointsFrom == CardSide.Left || place.pointsFrom == CardSide.Right) pivotY else pivotX, place.pointsFrom)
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
        glass.lightUp()
        frame.show(shape)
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

    override fun onDraw(canvas: Canvas) = glass.draw(canvas)

    /** Clips the pages to the card, whose corners are round, by an outline: the graphics chip's own clip, set anew in each frame of a change. */
    private inner class Frame(context: Context) : ViewGroup(context) {
        private val seen = android.graphics.Rect()

        init {
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(seen, CardOutline.CORNER * density)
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

    private class Page(context: Context, val rows: MenuContent) : ScrollView(context) {
        /** Where it is scrolled to with its first layout; no further than its last row. */
        var startsAt = 0
        /** Until a finger or a key moves it. */
        var staysAtFoot = false
        private var isLaying = false

        init {
            isVerticalScrollBarEnabled = false
            addView(rows)
        }

        /** In another height Android would leave the last row cut, or glide to the row with the focus. */
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            if (staysAtFoot && oldh > 0) startsAt = Int.MAX_VALUE else super.onSizeChanged(w, h, oldw, oldh)
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            isLaying = true
            super.onLayout(changed, left, top, right, bottom)
            // Android adds the height to the place before it compares: the largest number overflows and is never held at the last row
            if (startsAt > 0) scrollTo(0, minOf(startsAt, maxOf(0, rows.height - height)))
            startsAt = 0
            isLaying = false
        }

        override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
            super.onScrollChanged(l, t, oldl, oldt)
            if (!isLaying) staysAtFoot = false
        }

        /** A key may go to another row with nothing scrolled: then that row is the one to keep in sight. */
        override fun requestChildFocus(child: View?, focused: View?) {
            super.requestChildFocus(child, focused)
            if (focused !== rows.firstForKeys) staysAtFoot = false
        }
    }
}
