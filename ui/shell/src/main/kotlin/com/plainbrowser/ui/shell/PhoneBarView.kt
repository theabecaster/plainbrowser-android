package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import com.plainbrowser.core.browsercore.BarButtonKind
import com.plainbrowser.core.browsercore.BarChange
import com.plainbrowser.core.browsercore.BarGate
import com.plainbrowser.core.browsercore.BarSpan
import com.plainbrowser.core.browsercore.ChromeGeometry
import com.plainbrowser.core.browsercore.ChromeRest
import com.plainbrowser.core.browsercore.ControlVisibility
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HistoryMenus
import com.plainbrowser.core.browsercore.PhoneBarSlots
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.BarButton
import com.plainbrowser.ui.designsystem.ChromeScrim
import com.plainbrowser.ui.designsystem.GlassView
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.LargeLabelled
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.SpringDriver
import com.plainbrowser.ui.designsystem.ToggleCircleButton
import com.plainbrowser.ui.designsystem.ViewStage
import com.plainbrowser.ui.designsystem.followLook
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** What the phone's bar is told. A new one is the start screen's. */
internal data class PhoneBarModel(
    val back: ControlVisibility = ControlVisibility.Hidden,
    val forward: ControlVisibility = ControlVisibility.Hidden,
    val messages: ControlVisibility = ControlVisibility.Hidden,
    val more: ControlVisibility = ControlVisibility.Shown,
    val isBesidePill: Boolean = true,
    val pill: PillModel = PillModel(),
    /** Which buttons list pages at a long press. */
    val history: HistoryMenus = HistoryMenus(),
    /** A long press on More opens the tabs menu. */
    val moreHoldsTabs: Boolean = false,
    /** The page under the glass is dark. */
    val isOverDark: Boolean = false,
) {
    fun of(kind: BarButtonKind) = when (kind) {
        BarButtonKind.Back -> back
        BarButtonKind.Forward -> forward
        BarButtonKind.Messages -> messages
        BarButtonKind.More -> more
    }

    val shown: Set<BarButtonKind> get() = BarButtonKind.entries.filterTo(LinkedHashSet()) { of(it).isVisible }
}

/**
 * The phone's one bar (ShellUI/ButtonBar.swift with BrowserViewController.swift): Back and Forward, the address pill, Messages and More, in one row of glass over the
 * page. Where each stands is `PhoneBarSlots`'; this view puts them there, on a spring when a button comes or goes.
 *
 * It is as wide as the window and as high as the row. What is not glass lets a finger through to the page. Nothing changes its place or meaning while a finger is
 * on it or a menu of it is open (`BarGate`).
 */
@SuppressLint("ViewConstructor")
internal class PhoneBarView(context: Context) : ViewGroup(context), OverPages {
    private val density = resources.displayMetrics.density
    val pill = PillView(context)
    private val scrim = ChromeScrim(context, FixedChoices.chromeGlowFeather, FixedChoices.chromeGlowInset, FixedChoices.chromeGlowOpacity)
    private val leading = GlassView(context)
    private val trailing = GlassView(context)
    /** Each is made when it first shows: the start screen needs More alone. */
    private val buttons = HashMap<BarButtonKind, Slot>()
    /** The same, for a frame: going through the map makes an object. */
    private val made = ArrayList<Slot>()
    private val glow = listOf(RectF(), RectF())

    val gate = BarGate({ post(it) }, { time, act -> postDelayed(act, time.inWholeMilliseconds) })

    /** A button was pressed. */
    var pressed: ((BarButtonKind) -> Unit)? = null

    /** A long press on a button that has a menu. */
    var opensMenu: ((BarButtonKind, BarButton) -> Unit)? = null

    /** The pill has its place anew, also in each frame in which it grows or shrinks. */
    var placed: (() -> Unit)? = null

    private var model = PhoneBarModel()
    private var look = Look.Day
    private var shape = Shape(model.shown, model.isBesidePill)
    private var hasModel = false
    private lateinit var slots: PhoneBarSlots

    /** What the window leaves for the row, in dp from its leading edge. */
    private var lane = BarSpan(0.0, 0.0)
    /** From the window's sides, in pixels: a cutout, the system's bar on a phone on its side, the other half beside a fold. */
    private var insetLeft = 0
    private var insetRight = 0

    private class Shape(val shown: Set<BarButtonKind>, val isBesidePill: Boolean) {
        override fun equals(other: Any?) = other is Shape && shown == other.shown && isBesidePill == other.isBesidePill
        override fun hashCode() = shown.hashCode()
    }

    /** A button, and how much of it shows. */
    private class Slot(val view: View) {
        val ink = SpringDriver(Motion.quick, value = 0.0, restDistance = LEAST_INK)
        var isIn = false
        val stage = ViewStage(view)
    }

    // Everything's place follows from these, in dp. A spring each, so one that is turned round goes on at its own speed.
    private val stage = ViewStage(this, pill, leading, trailing)
    private val leadingWidth = SpringDriver(Motion.reflow, restDistance = LEAST)
    private val trailingWidth = SpringDriver(Motion.reflow, restDistance = LEAST)
    private val pillStart = SpringDriver(Motion.reflow, restDistance = LEAST)
    private val pillEnd = SpringDriver(Motion.reflow, restDistance = LEAST)
    private val slotWidth = SpringDriver(Motion.reflow, restDistance = LEAST)

    init {
        clipChildren = false
        for (glass in listOf(leading, trailing)) glass.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(scrim)
        addView(pill)
        addView(leading)
        addView(trailing)
        leading.visibility = GONE
        followLook {
            look = it
            shine()
        }
    }

    /** The start screen is dark by night; of a page the model says it. */
    private fun shine() {
        val isDark = if (model.isBesidePill) look.isDark else model.isOverDark
        pill.isOverDark = isDark
        leading.isOverDark = isDark
        trailing.isOverDark = isDark
    }

    // --- What it shows ---

    /** Before the first layout, and in a window that is not seen, everything is there at once. */
    fun show(next: PhoneBarModel) {
        if (hasModel && next == model) return
        val isFirst = !hasModel
        hasModel = true
        model = next
        for (kind in BarButtonKind.entries) gate.apply(BarChange.Button(kind)) { face(kind) }
        gate.apply(BarChange.Shape, ::reshape)
        shine()
        // The address and the load go on under a finger: only what stands where waits.
        fitPill()
        if (isFirst && width == 0) drawAhead()
    }

    /**
     * The drawings of the glass, on another thread while the window is made. In the first layout they took 3 ms, and the first picture that the graphics chip
     * gets takes it 6 more, for which the first frame waited (docs/decisions.md, "The phone's bar"). A size guessed wrong is drawn in the layout.
     */
    private fun drawAhead() {
        val window = context.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds.width()
        val slots = PhoneBarSlots(BarSpan(0.0, window / density.toDouble()), shape.shown, shape.isBesidePill)
        fun area(span: BarSpan) = RectF(0f, 0f, (span.lastPixel(density) - span.firstPixel(density)).toFloat(), (ChromeGeometry.barHeight * density).roundToInt().toFloat())
        val work = ArrayList<Runnable>(6)
        work += pill.ahead(area(slots.pill))
        for ((glass, span) in listOf(trailing to slots.trailingCapsule, leading to slots.leadingCapsule)) {
            val area = area(span ?: continue)
            glass.ahead(area)?.let(work::add)
            work += scrim.ahead(area)
        }
        val _ = thread(name = "glass") { work.forEach(Runnable::run) }
    }

    private fun face(kind: BarButtonKind) {
        val rule = model.of(kind)
        // One on its way out keeps its last look.
        if (!rule.isVisible) return
        val view = button(kind).view
        if (view.isEnabled != rule.isEnabled) view.isEnabled = rule.isEnabled
        val hasMenu = when (kind) {
            BarButtonKind.Back -> model.history.back
            BarButtonKind.Forward -> model.history.forward
            BarButtonKind.More -> model.moreHoldsTabs
            BarButtonKind.Messages -> false
        }
        (view as? BarButton)?.run { if (hasMenu != (opensMenu != null)) opensMenu = if (hasMenu) ({ this@PhoneBarView.opensMenu?.invoke(kind, this) }) else null }
    }

    private fun button(kind: BarButtonKind) = buttons.getOrPut(kind) {
        val view = make(kind)
        view.setOnClickListener { pressed?.invoke(kind) }
        view.visibility = INVISIBLE
        view.alpha = 0f
        addView(view)
        Slot(view).also { made += it }
    }

    private fun make(kind: BarButtonKind): View = when (kind) {
        BarButtonKind.Back -> BarButton(context, Glyph.Back, GlyphSize.PageButton, context.getString(Words.string.s_back_76900f1b)).also { it.id = R.id.browserBack }
        BarButtonKind.Forward ->
            BarButton(context, Glyph.Disclosure, GlyphSize.PageButton, context.getString(Words.string.s_forward_f1c65e14)).also { it.id = R.id.browserForward }
        BarButtonKind.Messages -> ToggleCircleButton.messages(context).also {
            it.id = R.id.browserMessages
            it.contentDescription = context.getString(Words.string.s_messages_04d7b483)
        }
        BarButtonKind.More -> BarButton(context, Glyph.More, GlyphSize.PageButton, context.getString(Words.string.s_more_d47d7cb0)).also { it.id = R.id.browserMore }
    }

    private fun reshape() {
        val next = Shape(model.shown, model.isBesidePill)
        if (next == shape && buttons.isNotEmpty()) return
        val was = shape
        shape = next
        if (width == 0) return
        val moves = isShown && windowVisibility == VISIBLE
        if (BarButtonKind.Forward in was.shown != BarButtonKind.Forward in next.shown && was.isBesidePill == next.isBesidePill) Signposter.event(Signposts.barForward)
        settle(moves)
    }

    /** Works the row out anew, and brings everything there. */
    private fun settle(moves: Boolean) {
        slots = PhoneBarSlots(lane, shape.shown, shape.isBesidePill)
        fitPill()
        for (kind in BarButtonKind.entries) showButton(kind, kind in shape.shown, moves)
        val row = slots.row
        // A capsule that leaves keeps its last width: it is gone at once, as on the iPhone.
        slots.leadingCapsule?.let { go(leadingWidth, it.width, moves && leading.visibility == VISIBLE) }
        slots.trailingCapsule?.let { go(trailingWidth, it.width, moves && trailing.visibility == VISIBLE) }
        leading.visibility = if (slots.leadingCapsule == null) GONE else VISIBLE
        trailing.visibility = if (slots.trailingCapsule == null) GONE else VISIBLE
        go(pillStart, slots.pill.start - row.start, moves)
        go(pillEnd, row.end - slots.pill.end, moves)
        go(slotWidth, if (shape.isBesidePill) ChromeGeometry.barHeight else FixedChoices.topBarHeight, moves)
        put()
    }

    /** Each part stands in its place, and none is on its way. */
    internal val isAtRest get() = listOf(leadingWidth, trailingWidth, pillStart, pillEnd, slotWidth).none { it.isRunning } && buttons.values.none { it.ink.isRunning }

    private fun go(driver: SpringDriver, to: Double, moves: Boolean) {
        if (moves) driver.animate(to, stage) { put() } else driver.jump(to)
    }

    private fun showButton(kind: BarButtonKind, isIn: Boolean, moves: Boolean) {
        val slot = if (isIn) button(kind) else buttons[kind] ?: return
        if (isIn) face(kind)
        if (slot.isIn == isIn) return
        slot.isIn = isIn
        val view = slot.view
        if (isIn) view.visibility = VISIBLE
        // Nothing presses a button that is leaving, and it opens nothing: a finger there is the pill's. [face] gives the menu back.
        view.isClickable = isIn
        if (!isIn) (view as? BarButton)?.opensMenu = null
        view.isFocusable = isIn
        view.importantForAccessibility = if (isIn) IMPORTANT_FOR_ACCESSIBILITY_AUTO else IMPORTANT_FOR_ACCESSIBILITY_NO
        fun ink(share: Double) { view.alpha = share.toFloat().coerceIn(0f, 1f) * shareOfButtons * shareOfScroll }
        val to = if (isIn) 1.0 else 0.0
        if (!moves) {
            slot.ink.jump(to)
            ink(to)
            if (!isIn) view.visibility = INVISIBLE
        } else {
            slot.ink.animate(to, slot.stage, spring = Motion.reflow, completion = { if (!slot.isIn) view.visibility = INVISIBLE }) { ink(it) }
        }
    }

    private fun fitPill() {
        if (width > 0 && ::slots.isInitialized) pill.show(model.pill, slots.pill.width)
    }

    // --- The search ---

    /** While the search has the bar, nothing in it is pressed, reached or read. */
    var takesTouches = true
    /** How much of the buttons the search leaves. */
    private var shareOfButtons = 1f

    /** The pill goes up into the search's field, and the buttons ride along and fade. */
    fun ride(by: Float, buttons: Double, pill: Double, comesBack: Boolean) {
        translationY = by
        this.pill.giveWay(pill, comesBack)
        val share = buttons.toFloat()
        if (share == shareOfButtons) return
        shareOfButtons = share
        inks()
    }

    // --- With the page's scroll ---

    private var progress = 0.0
    private var geometry: ChromeGeometry? = null
    /** How much of the capsules the scroll leaves. */
    private var shareOfScroll = 1f

    /** Where the bar rests or goes. Nobody reads or reaches a button that has left, and off the screen nothing at all. */
    private var heading = ChromeRest.Expanded

    fun headsFor(rest: ChromeRest) { heading = rest }

    /** The letters of the small pill, before the first frame that needs them. */
    fun fitSmall() { if (::slots.isInitialized) pill.fitSmall(slots.row.width) }

    /** The bar at [progress] of its way ([ChromeGeometry]): places, scales and opacities. Every frame of a scroll comes through here. */
    fun collapse(progress: Double, geometry: ChromeGeometry) {
        this.progress = progress
        this.geometry = geometry
        if (!::slots.isInitialized) return
        val scale = geometry.pillScale(progress)
        val widening = ChromeGeometry.phoneBarWidening(progress)
        val row = slots.row
        val own = slots.pill
        val centring = ChromeGeometry.phoneBarCentring(widening, scale, own.width, row.width, own.start + own.width / 2, row.start + row.width / 2)
        pill.translationX = (centring * density).toFloat() * (if (layoutDirection == LAYOUT_DIRECTION_RTL) -1 else 1)
        pill.translationY = (geometry.pillTranslation(progress) * density).toFloat()
        pill.scaleX = scale.toFloat()
        pill.scaleY = scale.toFloat()
        val capsules = ChromeGeometry.phoneBarCapsulesAlpha(progress).toFloat()
        pill.collapse(progress > 0, ChromeGeometry.phoneBarOutset(widening, scale, own.width, row.width), widening, row.width, capsules, ChromeGeometry.pillAlpha(progress).toFloat())
        val down = (geometry.barTranslation(progress) * density).toFloat()
        scrim.translationY = down
        leading.translationY = down
        trailing.translationY = down
        for (at in made.indices) made[at].view.translationY = down
        if (capsules == shareOfScroll) return
        shareOfScroll = capsules
        inks()
    }

    /** The row at its own place while anything of it is left there. After that the pill alone, from its upper edge down. */
    override val drawnFrom: Int get() {
        val (_, y) = IntArray(2).also(::getLocationInWindow)
        if (progress == 0.0 || shareOfScroll > 0f) return y
        return (y + pill.top + pill.translationY + pill.height * (1 - pill.scaleY) / 2).roundToInt()
    }

    override val softRows get() = scrim.reach

    /** Whether the pill is drawn at a place of this view. */
    fun isPillAt(x: Float, y: Float): Boolean {
        // About its middle, as its scale is.
        val fromMiddleX = (x - pill.translationX - pill.left - pill.width / 2f) / pill.scaleX
        val fromMiddleY = (y - pill.translationY - pill.top - pill.height / 2f) / pill.scaleY
        return pill.isDrawnAt(fromMiddleX + pill.width / 2f, fromMiddleY + pill.height / 2f)
    }

    private fun inks() {
        val share = shareOfButtons * shareOfScroll
        scrim.alpha = share
        val glass = shareOfButtons * ChromeGeometry.phoneBarGlassAlpha(shareOfScroll.toDouble()).toFloat()
        leading.ink = glass
        trailing.ink = glass
        for (at in made.indices) made[at].run { view.alpha = ink.value.toFloat().coerceIn(0f, 1f) * share }
    }

    // --- Its place ---

    /** What it leaves free at the window's left and right, in pixels. */
    fun setSides(left: Int, right: Int) {
        if (left == insetLeft && right == insetRight) return
        insetLeft = left
        insetRight = right
        if (width > 0) relane(width)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (ChromeGeometry.barHeight * density).roundToInt())

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (changed || !::slots.isInitialized) relane(right - left) else put()
    }

    override fun onRtlPropertiesChanged(layoutDirection: Int) { if (width > 0) relane(width) }

    /** Another window size: nothing glides from the old one. */
    private fun relane(width: Int) {
        val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val start = if (isRtl) insetRight else insetLeft
        lane = BarSpan(start / density.toDouble(), (width - insetLeft - insetRight) / density.toDouble())
        settle(moves = false)
    }

    private fun put() {
        if (!::slots.isInitialized) return
        val row = slots.row
        val high = height
        pill.place(BarSpan(row.start + pillStart.value, row.width - pillStart.value - pillEnd.value), high)
        val back = BarSpan(row.start, leadingWidth.value)
        val more = BarSpan(row.end - trailingWidth.value, trailingWidth.value)
        leading.place(back, high)
        trailing.place(more, high)
        for ((kind, slot) in buttons) {
            val touch = slots.touch(kind) ?: continue
            slot.view.place(touch, high)
            val middle = if (kind.isLeading) {
                row.start + (leadingIndex(kind) + 0.5) * slotWidth.value
            } else {
                row.end - (trailingIndex(kind) + 0.5) * slotWidth.value
            }
            val fromStart = ((middle - touch.start) * density).toFloat()
            val fromLeft = if (layoutDirection == LAYOUT_DIRECTION_RTL) slot.view.width - fromStart else fromStart
            when (val view = slot.view) {
                is BarButton -> view.glyphX = fromLeft
                is ToggleCircleButton -> view.glyphX = fromLeft
            }
        }
        glowUnder()
        if (progress > 0) geometry?.let { collapse(progress, it) }
        placed?.invoke()
    }

    private fun leadingIndex(kind: BarButtonKind) = if (kind == BarButtonKind.Forward && BarButtonKind.Back in shape.shown) 1 else 0
    private fun trailingIndex(kind: BarButtonKind) = if (kind == BarButtonKind.Messages) 1 else 0

    private fun View.place(span: BarSpan, high: Int) {
        val isRtl = this@PhoneBarView.layoutDirection == LAYOUT_DIRECTION_RTL
        val from = span.firstPixel(density)
        val to = maxOf(from, span.lastPixel(density))
        val whole = this@PhoneBarView.width
        val left = if (isRtl) whole - to else from
        val right = if (isRtl) whole - from else to
        // The pill and the glass draw anew only when they are another size.
        if (right - left == width && high == height) {
            offsetLeftAndRight(left - this.left)
        } else {
            measure(MeasureSpec.makeMeasureSpec(right - left, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(high, MeasureSpec.EXACTLY))
            layout(left, 0, right, high)
        }
    }

    /** Only under the glass: the page shows in the gaps, so the capsules float apart. */
    private fun glowUnder() {
        val reach = scrim.reach
        scrim.layout(-reach, -reach, width + reach, height + reach)
        val shapes = ArrayList<RectF>(2)
        for ((at, glass) in listOf(leading, trailing).withIndex()) {
            if (glass.visibility != VISIBLE) continue
            shapes += glow[at].apply { set(glass.left + reach.toFloat(), reach.toFloat(), glass.right + reach.toFloat(), (glass.height + reach).toFloat()) }
        }
        scrim.shapes = shapes
    }

    // --- Fingers and keys ---

    /** It sees every touch before its children and takes none itself. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        // On its way the bar stands elsewhere than its views: [BarEdge] has the finger then.
        if ((!takesTouches || progress > 0) && event.actionMasked == MotionEvent.ACTION_DOWN) return false
        val isTaken = super.dispatchTouchEvent(event)
        when (event.actionMasked) {
            // One that falls between the capsules is the page's, and its end is never told here.
            MotionEvent.ACTION_DOWN -> if (isTaken) gate.touchBegan()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> gate.touchEnded()
        }
        return isTaken
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) gate.leftFront()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        gate.leftFront()
    }

    /** What a long press at a place of this view shows large; null where nothing does. */
    fun labelled(x: Float, y: Float): LargeLabelled? {
        // On its way the buttons are not where they stand, or are gone.
        if (progress > 0) return null
        for (slot in buttons.values) {
            val view = slot.view
            if (slot.isIn && x >= view.left && x < view.right && y >= 0 && y < height) return (view as? BarButton)?.large ?: (view as? ToggleCircleButton)?.large
        }
        return if (y >= 0 && y < height) pill.labelled(x - pill.left)?.large else null
    }

    /** From the left as they are read: Back, Forward, the address, Messages, More. TalkBack and the Tab key both go by it. Android says which of them may be read: none under a sheet. */
    override fun addChildrenForAccessibility(outChildren: ArrayList<View>) {
        if (!takesTouches) return
        val read = ArrayList<View>().also { super.addChildrenForAccessibility(it) }
        inOrder { if (it in read) outChildren += it }
    }

    override fun addFocusables(views: ArrayList<View>, direction: Int, focusableMode: Int) {
        if (!takesTouches || heading == ChromeRest.Hidden) return
        val isInOrder = direction == FOCUS_FORWARD || direction == FOCUS_BACKWARD
        // The arrow keys go by places, and those of a small bar's buttons are empty.
        if (!isInOrder && heading == ChromeRest.Expanded || descendantFocusability == FOCUS_BLOCK_DESCENDANTS) return super.addFocusables(views, direction, focusableMode)
        inOrder { it.addFocusables(views, direction, focusableMode) }
    }

    private inline fun inOrder(each: (View) -> Unit) {
        if (heading == ChromeRest.Hidden) return
        for (kind in BarButtonKind.entries) {
            if (kind == BarButtonKind.Messages) each(pill)
            buttons[kind]?.takeIf { it.isIn && heading == ChromeRest.Expanded }?.let { each(it.view) }
        }
    }

    private companion object {
        /** A spring is at rest within this, in dp: under half a pixel of the finest screens. */
        const val LEAST = 0.1
        const val LEAST_INK = 0.004
    }
}
