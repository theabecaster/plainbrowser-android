package com.plainbrowser.ui.designsystem

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowInsetsAnimation
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HapticKind
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

/** What stands in a sheet. A feature gives it, and the shell never sees how it is made (docs/plan/01, `DesignSystem`). */
interface SheetContent {
    val view: View

    /**
     * The room, in pixels, that the content keeps under its last row, and that a sheet fitted to it counts on: the system's bar, and what of the sheet lies under the window's edge at its lower stop.
     * The keyboard is not in it: for that the view itself becomes less high.
     */
    fun setFoot(pixels: Int)

    /** It stands in a popover at a button, which may give it less room than its rows want, or in a sheet. */
    fun setInPopover(isIt: Boolean) = Unit

    /** The control at a point of [view] that keeps its size at large text, for the large label. */
    fun labelled(x: Float, y: Float): LargeLabelled? = null

    /** Sets where the part [id] stands, in the window's pixels, for a menu that opens from it. False: it is not there. */
    fun place(id: String, into: RectF): Boolean = false

    /** The sheet is gone, and nothing in it may go on. The same content can come again with the next opening. */
    fun gone() = Unit
}

/**
 * Plain's one sheet (docs/plan/03, 2.6 item 2), a view over the whole of its host: paper that comes from below over a dimmed page, or a card in the middle
 * of a window that is wide and not low, or there a popover at its button ([anchor]). The rules of its places are [SheetStops]', [FittedSheet]'s and [MenuPlacement]'s.
 *
 * Its content is laid out when it opens, when the window changes and once for each move of the keyboard. Between those only `translationY` changes, so a
 * finger drags one picture. System Back is the window's (`BackRules`, CloseSheet), which hands on its gesture: [backHeld], [backCancelled], [close].
 *
 * @param stops where it rests, the first one first
 * @param name what TalkBack says when it comes: its title
 * @param form how it is cut where it comes from below
 */
@SuppressLint("ViewConstructor")
class PlainSheet(context: Context, private val content: SheetContent, private val stops: List<SheetStop>, private val name: CharSequence,
    private val form: SheetForm = SheetForm.Edge,
) : ViewGroup(context) {
    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val scrim = View(context)
    private val panel = Panel(context)
    private val line = FloatingLine(context)
    private val holder = FrameLayout(context)
    private val cover = Cover(this)
    private val driver = SpringDriver(Motion.sidePaneSettle(flicked = false), restDistance = 0.5 * density)
    private val ink = CurveDriver()
    private val stage = ViewStage(this, panel, scrim)
    private val swelling = CurveDriver()
    /** How far a finger has made the floating card larger, 0 to 1. */
    private var swollen = 0f

    private var places: SheetStops? = null
    private var part: SheetRoom? = null
    private val isCard get() = part?.isCard == true
    private val isFloating get() = form.gap > 0 && !isCard
    /** A sheet that is only ever whole shows no handle, as on the iPhone; a finger pulls it down all the same. */
    private val hasGrabber = stops != listOf(SheetStop.Large)
    private var isOpening = false
    private val popover = Popover()
    /** Where it rests, or is on its way to. */
    var stop = stops.first()
        private set
    /** It takes touches; false from the moment it goes. */
    var isOpen = false
        private set

    /** False while a report is on its way: a pull, a tap beside it and Back leave it where it is. */
    var canClose = true
    /** Beside a fold the half of the host that the sheet stands in, in the host's pixels; folded like a laptop the lower one. Null: all of it is clear. */
    var clearPart: Rect? = null
        set(value) {
            field = value
            requestLayout()
        }
    /**
     * The button that a wide window's sheet hangs from, set in the window's pixels; false: it has none now, and the popover stays at the place it had. Asked
     * again at each layout. Null: a wide window has a card.
     */
    var anchor: ((RectF) -> Boolean)? = null
    /** How much of its scrim's whole ink lies over the page now, 0 to 1. */
    val dimming get() = if (visibility == VISIBLE) scrim.alpha * alpha else 0f
    /** Runs in each frame that may have changed [dimming]. */
    var dimmed: (() -> Unit)? = null

    /** Runs as it opens and once it is gone: the window's Back changes with it. */
    var changed: (() -> Unit)? = null
    /** Runs once it is gone, whatever closed it. */
    var closed: (() -> Unit)? = null
    /** Plays what says that nothing happened, when [canClose] is false. */
    var feel: (HapticKind) -> Unit = Haptics::play

    init {
        visibility = GONE
        addView(scrim)
        addView(panel)
        if (form.gap > 0) addView(line)
        panel.addView(holder)
        holder.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, PopoverShape.CORNER * density)
        }
        holder.addView(content.view, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        // The keys are the sheet's from its first moment, before anything in it is chosen. TalkBack does not stop at it ([Ways]).
        panel.isFocusableInTouchMode = true
        panel.defaultFocusHighlightEnabled = false
        scrim.setOnClickListener { askToClose() }
        // The page's own way out has a name for TalkBack, that of the action below.
        scrim.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        followPhonesLook { scrim.setBackgroundColor(Palette.sheetDim[it]) }
        followLook { look ->
            Paper.applyTo(panel)
            panel.color(look)
            line.color(look)
        }
        panel.accessibilityDelegate = Ways()
        setWindowInsetsAnimationCallback(Keyboard())
    }

    // --- Coming and going ---

    fun open() {
        if (isOpen) return
        // One that is still on its way out ends first. What it was closed for may open it itself.
        finish()
        if (isOpen) return
        isOpen = true
        stop = stops.first()
        isOpening = true
        // Nothing is dark before it has its place: only then it is known whether it is a popover.
        scrim.alpha = 0f
        alpha = 1f
        panel.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        visibility = VISIBLE
        cover.lay { panel.requestFocus() }
        popover.rests()
        panel.accessibilityPaneTitle = name
        // The page's keyboard goes as the sheet comes: it belongs to a field nobody sees.
        hideKeyboard()
        requestLayout()
        changed?.invoke()
    }

    /** Closes it, whatever [canClose] says: that is the person's part. */
    fun close() = leave(speed = 0f)

    /**
     * Closes it for something else of the window that comes at the same moment: what lies under it has the keys and TalkBack from here on, while it still leaves.
     *
     * @return false: it is not open, or on its way out already
     */
    fun handOver(): Boolean {
        if (!isOpen) return false
        leave(speed = 0f)
        val _ = cover.lift()
        return true
    }

    /** What its content has under a finger, for the large label, by a place in this view. */
    fun labelled(x: Float, y: Float): LargeLabelled? = if (isOpen && !isDragged) content.labelled(x - panel.left - holder.left, y - panel.translationY - panel.top - holder.top) else null

    /** Where a part of its content stands. False also once the sheet goes: what hangs from it goes too. */
    fun place(id: String, into: RectF): Boolean = isOpen && content.place(id, into)

    /** Gone in this moment, also from its way out: something else takes its place, and it must not lie over that while it leaves. */
    fun end() = finish()

    /** The person wants it gone: a tap beside it, Escape, Back. @return whether it goes */
    fun askToClose(): Boolean {
        if (!isOpen) return false
        if (canClose) leave(speed = 0f) else refuse()
        return canClose
    }

    private fun refuse() {
        feel(HapticKind.NothingThere)
        settle(speed = 0f)
    }

    private fun leave(speed: Float, since: Long = Long.MIN_VALUE) {
        if (!isOpen) return
        isOpen = false
        hideKeyboard()
        // Nobody has seen it yet.
        if (isOpening) return finish()
        endAll()
        // The page under it stays covered until it is gone: TalkBack would read on in what is not there yet.
        panel.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        if (popover.isIt && !stage.reducesMotion) popover.leave() else if (stage.reducesMotion) {
            val from = alpha
            ink.run(Motion.crossfadeDuration, Curve.EaseOut, stage, completion = ::finish) { alpha = from * (1 - it.toFloat()) }
        } else {
            driver.animate(height.toDouble(), stage, velocity = speed.toDouble(), spring = Motion.sidePaneSettle(flicked = false), since = since, completion = ::finish) { show(it.toFloat()) }
        }
    }

    private fun finish() {
        if (visibility == GONE) return
        isOpen = false
        endAll()
        covered = 0
        hidden = 0
        driver.stop()
        ink.stop()
        shrinkAtOnce()
        popover.rests()
        panel.accessibilityPaneTitle = null
        cover.end({ isOpen }, gone = content::gone, closed = closed, changed = changed)
    }

    /**
     * The one end of all that this opening began and that a next one must not find: the finger, the list's pull, the speeds, the keyboard's move, the
     * display's high rate and an opening not laid out yet. The spring or the fade that takes it away is not in it, and neither is [covered]: what
     * leaves keeps its shape.
     */
    private fun endAll() {
        isOpening = false
        moves.end()
        room.end()
        isDragged = false
        isPulled = false
        flingIsOurs = false
        travel.lifted()
        movedAt = Long.MIN_VALUE
        speeds?.recycle()
        speeds = null
        if (!hasFinger) return
        hasFinger = false
        swellTo(0f)
        // What in it had that finger lets go now, or it would answer to a long press that has no sheet any more.
        if (isDispatching) owesCancel = true else cancelContent()
    }

    /**
     * The way out has lost its motion or its shape: a new size, a fold that makes a popover of it, or anything else that stopped what was to end it. It is out of sight with this frame, and gone
     * before the next: who hears of the end may change the window's views, which nobody may in a layout.
     */
    private fun goesAtOnce() {
        alpha = 0f
        post { if (!isOpen) finish() }
    }

    /** Another window may keep the finger's end to itself. */
    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) swellTo(0f)
    }

    override fun onDetachedFromWindow() {
        finish()
        super.onDetachedFromWindow()
    }

    private fun hideKeyboard() {
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
    }

    /** To [to], if it is one of its stops: a sheet that needs more room for its own field. */
    fun moveTo(to: SheetStop) {
        if (!isOpen || to !in stops) return
        stop = to
        settle(speed = 0f)
    }

    private fun settle(speed: Float, spring: Spring = Motion.sidePaneSettle(flicked = false), since: Long = Long.MIN_VALUE) {
        val places = places ?: return
        updateFoot()
        val to = places.place(stop)
        driver.animate(to.toDouble(), stage, velocity = speed.toDouble(), spring = spring, since = since) { show(it.toFloat()) }
    }

    private fun show(at: Float) {
        panel.translationY = at
        if (isFloating) floats(at)
        // The page behind a popover keeps its light, as on the iPhone.
        scrim.alpha = if (popover.isIt) 0f else places?.dim(at) ?: 0f
        dimmed?.invoke()
    }

    /** Under its rest the card goes as one picture; over it only its end is drawn anew. */
    private fun floats(at: Float) {
        val shown = places?.shown(at)?.roundToInt() ?: return
        line.translationY = at
        panel.end = shown
        line.end = shown
        swells()
    }

    /** Only the finished picture of the card and its line is scaled: nothing in it is laid out. */
    private fun swellTo(to: Float) {
        if (to == swollen && !swelling.isRunning || to > 0 && (!isFloating || stage.reducesMotion)) return
        val from = swollen
        swelling.run(if (to > from) Motion.sheetSwell else Motion.sheetSwellReturn, Curve.EaseOut, stage) {
            swollen = from + (to - from) * it.toFloat()
            swells()
        }
    }

    private fun shrinkAtOnce() {
        swelling.stop()
        swollen = 0f
        swells()
    }

    private fun swells() {
        if (!isFloating || panel.width == 0 || panel.end == 0) return
        val x = 1 + 2 * SWELL_SIDE * density * swollen / panel.width
        val y = 1 + (SWELL_HEAD + SWELL_FOOT) * density * swollen / panel.end
        panel.scales(x, y, 0)
        line.scales(x, y, line.around)
    }

    private fun View.scales(x: Float, y: Float, around: Int) {
        pivotX = width / 2f
        pivotY = around + panel.end * SWELL_HEAD / (SWELL_HEAD + SWELL_FOOT)
        scaleX = x
        scaleY = y
    }

    /** As it fades, with the motion of the phone turned down. */
    override fun setAlpha(alpha: Float) {
        super.setAlpha(alpha)
        dimmed?.invoke()
    }

    // --- Its place ---

    private var covered = 0
    /** What the keyboard takes of the sheet: it begins at the window's edge, a floating card only over its gap. */
    private var hidden = 0
    private var foot = -1

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(width, height)
        if (visibility == GONE || width == 0 || height == 0) return
        scrim.measure(exactly(width), exactly(height))
        val insets = rootWindowInsets
        val bars = insets?.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val safe = SheetRoom.Part(bars?.left ?: 0, bars?.top ?: 0, width - (bars?.right ?: 0), height - (bars?.bottom ?: 0))
        val part = SheetRoom(width, height, safe, clearPart?.run { SheetRoom.Part(left, top, right, bottom) }, CARD_FROM * density, LOW_WINDOW * density)
        this.part = part
        if (!isFloating) {
            swelling.stop()
            swollen = 0f
            line.end = 0
            panel.end = 0
        }
        if (popover.measure(part, height)) return
        val top = part.top
        val gap = if (isFloating) (form.gap * density).roundToInt() else 0
        val wide = if (isCard) minOf(CARD_WIDTH * density, part.width - 2 * Spacing.l * density).coerceAtLeast(0f).roundToInt() else maxOf(0, part.width - 2 * gap)
        val bottom = part.under
        hidden = maxOf(covered - gap, 0)
        val under = maxOf(hidden - (if (isCard) 0 else bottom), 0)
        val free = (if (isCard) minOf(part.bottom, height - covered) else height) - top
        val own = if (SheetStop.Fitted in stops) heightOfContent(wide, height - top - gap) + bottom + under else null
        val places = if (isCard) {
            val high = minOf(own?.toFloat() ?: Float.MAX_VALUE, CARD_HEIGHT * density, free - 2 * Spacing.l * density).coerceAtLeast(0f)
            SheetStops(height.toFloat(), top + (free - high) / 2, stops, high, density, isCard = true)
        } else {
            // What the system takes at the foot lies inside a floating card and is no part of its share.
            val inset = if (isFloating) bottom else 0
            val room = height - top - gap - inset
            val fitted = own?.let { FittedSheet.height((it - inset).toDouble() / density, room.toDouble() / density, part.isLow, belowSystemItems = null) * density + inset }
            SheetStops(height.toFloat(), top + SheetStops.TOP_GAP * density, stops, fitted?.toFloat(), density, form = form, gap = gap.toFloat())
        }
        val before = this.places
        this.places = places
        if (isDragged && before?.endsAs(places) == false) hold(driver.value.toFloat())
        // The paper goes on under the window's edge, so a sheet that a finger or a bounce lifts shows no end of it, however far over the window its head goes.
        panel.measure(exactly(wide), exactly(if (isCard) places.height.roundToInt() else height + ceil(2 * form.give * density).toInt()))
        // Before the content is measured: it is laid out once, with the right foot. The view's own height is still that of the last layout here.
        updateFoot()
        holder.measure(exactly(wide), exactly(maxOf(0, places.height.roundToInt() - (if (isCard) 0 else hidden))))
        if (isFloating) line.measure(exactly(wide + 2 * line.around), exactly(panel.measuredHeight + 2 * line.around))
    }

    /** Without its foot, whose change it may answer only with its next layout. */
    private fun heightOfContent(width: Int, most: Int): Int {
        if (foot < 0) giveFoot(ownFoot())
        content.view.measure(exactly(width), MeasureSpec.makeMeasureSpec(most, MeasureSpec.AT_MOST))
        return content.view.measuredHeight - foot
    }

    /** What the window's end keeps, as far as no keyboard lies over it. */
    private fun ownFoot() = maxOf((part?.under ?: 0) - hidden, 0)

    private fun updateFoot() {
        val places = places ?: return
        giveFoot(ownFoot() + places.under(stop).roundToInt())
    }

    private fun giveFoot(next: Int) {
        if (next == foot) return
        foot = next
        content.setFoot(next)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        stand(changed)
        if (!isOpen && visibility == VISIBLE && (changed || !driver.isRunning && !ink.isRunning)) goesAtOnce()
    }

    private fun stand(changed: Boolean) {
        val places = places ?: return
        scrim.layout(0, 0, width, height)
        val from = part?.start(panel.measuredWidth) ?: 0
        if (popover.isIt) return popover.layout(places.place(stop))
        panel.layout(from, 0, from + panel.measuredWidth, panel.measuredHeight)
        holder.layout(0, 0, holder.measuredWidth, holder.measuredHeight)
        if (isFloating) line.layout(from - line.around, -line.around, from - line.around + line.measuredWidth, line.measuredHeight - line.around)
        val to = places.place(stop)
        when {
            !isOpen -> show(driver.value.toFloat())
            isOpening -> {
                isOpening = false
                if (stage.reducesMotion) {
                    driver.jump(to.toDouble())
                    // First: whoever hears of the dimming hears only what a frame shows.
                    alpha = 0f
                    show(to)
                    ink.run(Motion.crossfadeDuration, Curve.EaseOut, stage) { alpha = it.toFloat() }
                } else {
                    // It began as the finger left, so the first frame has it on its way already. From its beginning that frame would show nothing.
                    val way = (to - height).toDouble()
                    val spring = Motion.sidePaneSettle(flicked = false)
                    driver.jump(height + spring.value(way, 0.0, HEAD_START))
                    show(driver.value.toFloat())
                    settle(speed = spring.velocity(way, 0.0, HEAD_START).toFloat(), spring)
                }
            }
            isDragged || moves.isMoving -> show(driver.value.toFloat())
            driver.isRunning -> if (driver.target != to.toDouble()) driver.velocity.toFloat().let { settle(it, places.spring(it)) }
            changed -> { driver.jump(to.toDouble()); show(to) }
            driver.value != to.toDouble() -> settle(speed = 0f)
        }
        // Also where it stays at its place: it may have been a card, or have another height.
        if (isFloating) floats(panel.translationY)
    }

    private fun exactly(size: Int) = MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY)

    // --- The keyboard ---

    private val moves = KeyboardMove<WindowInsetsAnimation>()
    private val room = SheetFoot { covered = it; requestLayout() }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val ime = insets.getInsets(WindowInsets.Type.ime()).bottom
        if (isOpen) {
            // Its own field has the keyboard: a half sheet gives it the whole room.
            if (ime > 0 && stop == SheetStop.Medium && SheetStop.Large in stops && !isDragged) stop = SheetStop.Large
            room.keyboard(ime)
            requestLayout()
        }
        // Its content's insets are the sheet's to give.
        return WindowInsets.CONSUMED
    }

    /** The sheet goes with the keyboard: from where it was to its new place, which the layout before the first frame has found. */
    private inner class Keyboard : WindowInsetsAnimation.Callback(DISPATCH_MODE_STOP) {
        override fun onPrepare(animation: WindowInsetsAnimation) {
            if (animation.typeMask and WindowInsets.Type.ime() == 0 || !isOpen || isDragged || popover.isIt) return
            driver.stop()
            moves.begins(animation, panel.translationY)
        }

        override fun onStart(animation: WindowInsetsAnimation, bounds: WindowInsetsAnimation.Bounds): WindowInsetsAnimation.Bounds {
            places?.let { moves.starts(animation, it.place(stop)) }
            return bounds
        }

        override fun onProgress(insets: WindowInsets, running: MutableList<WindowInsetsAnimation>): WindowInsets {
            moves.at(running) { it.interpolatedFraction }?.let { at ->
                driver.jump(at.toDouble())
                show(at)
            }
            return insets
        }

        override fun onEnd(animation: WindowInsetsAnimation) {
            if (moves.ends(animation) && isOpen) settle(speed = 0f)
        }
    }

    // --- A finger on the paper ---

    private var isDragged = false
        set(value) {
            if (field == value) return
            field = value
            if (value) { moves.end(); stage.began(); swellTo(0f) } else stage.ended()
            room.isDragged = value
        }
    private var downX = 0f
    private var downY = 0f
    /** Where the edge would be if nothing resisted. */
    private var wanted = 0f
    /** How far past its end it was caught ([SheetStops.farOut]). */
    private var out = 0f
    private var lastY = 0f
    private var isBeside = false
    /** When the finger last moved, on the display's clock. */
    private var movedAt = Long.MIN_VALUE
    private var speeds: VelocityTracker? = null
    /** A finger is down that came down in this opening. One from before it is nobody's until it lifts. */
    private var hasFinger = false
    /** The content has an event of a finger in hand. What closes the sheet in the middle of that sends its cancel after it. */
    private var isDispatching = false
    private var owesCancel = false

    private fun take() {
        if (isDragged) return
        hold(driver.stop().toFloat())
        isDragged = true
    }

    /** From here on the finger has the edge [at] this place, also when the sheet's ends have moved under it. */
    private fun hold(at: Float) {
        out = places?.farOut(at, canClose) ?: 0f
        wanted = places?.wanted(at, canClose, out) ?: at
    }

    /** The finger has gone beyond the slop. That much it needed to be a drag; the rest is the sheet's at once, so the edge starts under it with no jump. */
    private fun takeOver(event: MotionEvent) {
        val way = event.y - downY
        lastY = event.y
        take()
        drag(if (way > 0) way - slop else way + slop)
    }

    private fun drag(by: Float) {
        val places = places ?: return
        wanted += by
        val at = places.follow(wanted, canClose, out)
        driver.jump(at.toDouble())
        show(at)
    }

    private fun letGo(speed: Float) {
        if (!isDragged) return
        val places = places
        isDragged = false
        if (places == null || !isOpen) return
        // The finger's speed says where to; the paper goes on with its own, which past an end is less.
        val to = places.release(panel.translationY, speed, canClose)
        val own = places.speed(wanted, speed, canClose, out)
        if (to == null) return leave(own, movedAt)
        // It wanted to go and may not.
        if (!canClose && places.release(wanted, speed, canClose = true) == null) feel(HapticKind.NothingThere)
        stop = to
        settle(own, places.spring(speed), since = movedAt)
    }

    /** Of every event, also those that a list keeps to itself: the speed and the way are the finger's own. */
    private fun track(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) { speeds?.recycle(); speeds = VelocityTracker.obtain() }
        speeds?.addMovement(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { travel.down(event.y); isPulled = false; flingIsOurs = false; if (panel.holds(event.x, event.y)) swellTo(1f) }
            MotionEvent.ACTION_MOVE -> { travel.moved(event.y); movedAt = event.eventTimeNanos }
            // The first of the fingers is the one that counts. When it lifts, the next one stands somewhere else.
            MotionEvent.ACTION_POINTER_UP -> if (event.actionIndex == 0) {
                travel.goesOnAt(event.getY(1))
                lastY = event.getY(1)
                downX += event.getX(1) - event.x
                downY += event.getY(1) - event.y
            }
            MotionEvent.ACTION_UP -> { hasFinger = false; swellTo(0f); endPull(speed(event)) }
            MotionEvent.ACTION_CANCEL -> { hasFinger = false; swellTo(0f); endPull(0f) }
        }
    }

    /** Of the finger that lifts. Without its number Android may answer for one that has long gone. */
    private fun speed(lift: MotionEvent): Float = speeds?.run { computeCurrentVelocity(1000); getYVelocity(lift.getPointerId(0)) } ?: 0f

    /** Thrown, it is out of sight before its spring rests, and never comes back: what lies under it has the finger from there on. Without a throw its edge is seen to the end. */
    private val isPastTheEnd get() = !isOpen && !popover.isIt && panel.translationY >= height

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) hasFinger = isOpen
        if (event.actionMasked == MotionEvent.ACTION_DOWN && isPastTheEnd) return false
        if (!hasFinger) return true
        track(event)
        isDispatching = true
        try { return super.dispatchTouchEvent(event) } finally {
            isDispatching = false
            if (owesCancel) cancelContent()
        }
    }

    private fun cancelContent() {
        owesCancel = false
        val now = SystemClock.uptimeMillis()
        val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, downX, downY, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                lastY = event.y
                isBeside = !panel.holds(event.x, event.y)
                // One that is still on its way is the finger's at once.
                if (popover.isIt) return false
                if (!isBeside && driver.isRunning && !moves.isMoving) { take(); return true }
            }
            // What the content wants for itself it has said by now: a list by its nested scroll, a slider by asking that nobody intercepts.
            MotionEvent.ACTION_MOVE -> if (!isBeside && !isPulled && !popover.isIt && isVertical(event) && downY - panel.translationY < HEAD * density) {
                takeOver(event)
                return true
            }
        }
        return false
    }

    private fun isVertical(event: MotionEvent) = abs(event.y - downY) > slop && abs(event.y - downY) > abs(event.x - downX)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isBeside || popover.isIt) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (isDragged) drag(event.y - lastY) else if (isVertical(event)) takeOver(event)
                lastY = event.y
            }
            MotionEvent.ACTION_UP -> letGo(speed(event))
            MotionEvent.ACTION_CANCEL -> letGo(0f)
        }
        return true
    }

    // --- A list in it that has come to its end ---

    private var isPulled = false
    /** The lift threw the sheet, so the list does not fly on. */
    private var flingIsOurs = false
    private val travel = FingerTravel()

    override fun onStartNestedScroll(child: View, target: View, axes: Int) = isOpen && !popover.isIt && axes and SCROLL_AXIS_VERTICAL != 0

    override fun onNestedPreScroll(target: View, dx: Int, dy: Int, consumed: IntArray) {
        val places = places ?: return
        // Up: the sheet first, to its highest stop, then the list. A list that is not at its top scrolls down by itself.
        val above = wantedNow() - places.highest
        if (dy <= 0 || above <= 0) return
        val rise = travel.rise(dy, above)
        consumed[1] = rise.taken
        pulled(-rise.way)
    }

    override fun onNestedScroll(target: View, dxConsumed: Int, dyConsumed: Int, dxUnconsumed: Int, dyUnconsumed: Int) {
        travel.spend(-dyConsumed.toFloat())
        if (dyUnconsumed < 0) pulled(travel.spend(-dyUnconsumed.toFloat()))
    }

    override fun onNestedPreFling(target: View, velocityX: Float, velocityY: Float) = flingIsOurs || !isOpen

    /** With the lift itself, not when the list says so, which may be a frame later. */
    private fun endPull(speed: Float) {
        travel.lifted()
        if (!isPulled) return
        isPulled = false
        // At its highest stop the sheet is done, and the finger's speed is the list's.
        flingIsOurs = panel.translationY > (places?.highest ?: 0f) + 1
        letGo(if (flingIsOurs) speed else 0f)
    }

    private fun wantedNow() = if (isDragged) wanted else panel.translationY

    /** The list's finger moves the sheet by [way], which [travel] allowed. */
    private fun pulled(way: Float) {
        if (way == 0f) return
        isPulled = true
        take()
        drag(way)
    }

    // --- Back, keys and TalkBack ---

    /** The finger holds Back, [progress] of the way: the sheet goes down a little and shows what is behind. */
    fun backHeld(progress: Float) {
        val places = places ?: return
        if (!isOpen || isDragged || !canClose || popover.isIt) return
        val at = places.back(places.place(stop), progress)
        driver.jump(at.toDouble())
        show(at)
    }

    fun backCancelled() { if (isOpen && !isDragged) settle(speed = 0f) }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Under a menu it is not the sheet's: unanswered, Android makes Back of it, and that is the menu's.
        if (event.keyCode != KeyEvent.KEYCODE_ESCAPE || !isOpen || cover.isUnderAnother) return super.dispatchKeyEvent(event)
        if (super.dispatchKeyEvent(event)) return true
        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) Haptics.withoutFeedback(::askToClose)
        return true
    }

    private inner class Ways : AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.isFocusable = false
            info.removeAction(AccessibilityAction.ACTION_FOCUS)
            info.isDismissable = canClose
            if (canClose) info.addAction(AccessibilityAction.ACTION_DISMISS)
            val canMove = places?.differs(SheetStop.Medium, SheetStop.Large) == true
            if (canMove && stop == SheetStop.Medium) info.addAction(AccessibilityAction.ACTION_EXPAND)
            if (canMove && stop == SheetStop.Large) info.addAction(AccessibilityAction.ACTION_COLLAPSE)
        }

        override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
            when (action) {
                AccessibilityAction.ACTION_DISMISS.id -> return askToClose()
                AccessibilityAction.ACTION_EXPAND.id -> moveTo(SheetStop.Large)
                AccessibilityAction.ACTION_COLLAPSE.id -> moveTo(SheetStop.Medium)
                else -> return super.performAccessibilityAction(host, action, args)
            }
            return true
        }
    }

    // --- At its button ---

    /**
     * On a wide window: a card of paper with an arrow, over or under the button, that grows out of it and shrinks back into it (PagePopoverMotion.swift). It moves only the
     * scale and the light of the panel and of what is in it, so nothing is laid out on the way. No finger drags it.
     */
    private inner class Popover {
        var isIt = false
            private set
        private val growth = SpringDriver(Motion.popoverOpen, value = 1.0, restDistance = 0.0005)
        private val words = CurveDriver()
        private val place = MenuPlacement()
        private val button = RectF()
        private val asked = RectF()
        private val here = IntArray(2)
        /** From the middle of what is in it to the arrow's tip, as one step of that way. */
        private var towardsX = 0f
        private var towardsY = 0f
        private val arrow = (FixedChoices.pageSheetPopoverArrow.height * density).roundToInt()

        /** @return false: this window has a sheet or a card */
        fun measure(part: SheetRoom, height: Int): Boolean {
            val was = isIt
            isIt = part.isCard && anchor?.let(::find) == true
            if (was != isIt) {
                clipChildren = !isIt
                holder.clipToOutline = isIt
                panel.clipToOutline = !isIt
                if (!isIt) panel.isSheetAgain()
                content.setInPopover(isIt)
                // A window that is folded with it open: nothing of the one's motion stays on the other.
                rests()
                if (!isOpen) ink.stop()
                isDragged = false
                isPulled = false
            }
            if (!isIt) return false
            val bottom = minOf(part.bottom, height - covered)
            val wide = minOf(POPOVER_WIDTH * density, part.width - 2 * Spacing.s * density).coerceAtLeast(0f)
            // First the most that it could have, then where it stands with what it needs.
            fun stand(high: Float) = place.place(
                button.left, button.top, button.right, button.bottom, wide, high, part.left.toFloat(), part.top.toFloat(), (part.left + part.width).toFloat(), bottom.toFloat(), density, apart = Spacing.xxs,
            )
            stand((bottom - part.top).toFloat())
            val most = (place.height.roundToInt() - arrow).coerceAtLeast(0)
            stand((heightOfContent(wide.roundToInt(), most) + arrow).toFloat())
            val high = place.height.roundToInt()
            places = SheetStops(height.toFloat(), place.top.roundToInt().toFloat(), stops, high.toFloat(), density, isCard = true)
            panel.measure(exactly(wide.roundToInt()), exactly(high))
            updateFoot()
            holder.measure(exactly(wide.roundToInt()), exactly(maxOf(0, high - arrow)))
            return true
        }

        private fun find(anchor: (RectF) -> Boolean): Boolean {
            getLocationInWindow(here)
            if (anchor(asked)) button.apply { set(asked); offset(-here[0].toFloat(), -here[1].toFloat()) }
            return !button.isEmpty
        }

        fun layout(at: Float) {
            val left = place.left.roundToInt()
            panel.layout(left, 0, left + panel.measuredWidth, panel.measuredHeight)
            val head = if (place.isAbove) 0 else arrow
            holder.layout(0, head, holder.measuredWidth, head + holder.measuredHeight)
            panel.point(place.pivotX, place.isAbove)
            panel.pivotX = place.pivotX
            panel.pivotY = if (place.isAbove) panel.measuredHeight.toFloat() else 0f
            val x = panel.pivotX - panel.measuredWidth / 2f
            val y = panel.pivotY - panel.measuredHeight / 2f
            val way = maxOf(1f, hypot(x, y))
            towardsX = x / way
            towardsY = y / way
            driver.jump(at.toDouble())
            show(at)
            if (!isOpening) return
            isOpening = false
            if (stage.reducesMotion) {
                alpha = 0f
                ink.run(Motion.crossfadeDuration, Curve.EaseOut, stage) { this@PlainSheet.alpha = it.toFloat() }
            } else grow()
        }

        private fun grow() {
            growth.jump(Motion.popoverStartScale)
            scale(Motion.popoverStartScale)
            growth.animate(1.0, stage, spring = Motion.popoverOpen, fromFirstFrame = true) { scale(it) }
            panel.alpha = 0f
            ink.run(Motion.popoverCardFade, Curve.EaseOut, stage) { panel.alpha = it.toFloat() }
            holder.alpha = 0f
            words.run(Motion.popoverContentFade, Curve.EaseOut, stage) { holder.alpha = it.toFloat() }
        }

        /** From wherever it is, and from rest, as on the iPhone: the speed of its growth would make it larger for a moment. What is in it goes on to its place. */
        fun leave() {
            val from = panel.alpha
            growth.animate(Motion.popoverEndScale, stage, velocity = 0.0, spring = Motion.popoverClose) { panel.scaleX = it.toFloat(); panel.scaleY = it.toFloat() }
            ink.run(Motion.popoverLeaveFade, Curve.EaseOut, stage, completion = this@PlainSheet::finish) { panel.alpha = from * (1 - it.toFloat()) }
        }

        private fun scale(to: Double) {
            panel.scaleX = to.toFloat()
            panel.scaleY = to.toFloat()
            // What is in it comes the last few points with the card.
            val left = ((1 - to) / (1 - Motion.popoverStartScale) * Motion.popoverContentSettle * density).toFloat()
            holder.translationX = towardsX * left
            holder.translationY = towardsY * left
        }

        fun rests() {
            growth.stop()
            words.stop()
            growth.jump(1.0)
            scale(1.0)
            panel.alpha = 1f
            holder.alpha = 1f
        }
    }

    /** The paper, with round corners at its head; the card's and a floating one's are round all about. A popover's is one shape with its arrow, and has a shadow and an edge. */
    private inner class Panel(context: Context) : FrameLayout(context) {
        private val shape = RectF()
        private val grabber = Paint(Paint.ANTI_ALIAS_FLAG)
        private val outline = Path()
        private val head = Path()
        private val shadow = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

        /** Where a floating one's paper ends, from its head. */
        var end = 0
            set(value) {
                if (field == value) return
                field = value
                invalidateOutline()
            }
        private val grip get() = form.grabber

        init {
            clipToOutline = true
            setWillNotDraw(false)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    if (!isCard && form == SheetForm.Edge) {
                        head.rewind()
                        head.addSheetHead(0f, 0f, view.width.toFloat(), view.height.toFloat(), SheetForm.HEAD * density)
                        return outline.setPath(head)
                    }
                    val corner = (if (isCard) SheetForm.Edge else form).corner * density
                    outline.setRoundRect(0, 0, view.width, if (isFloating) end else view.height + if (isCard) 0 else corner.roundToInt(), corner)
                }
            }
        }

        fun color(look: Look) {
            grabber.color = when (form) {
                SheetForm.Edge -> Palette.sheetGrabber
                SheetForm.Share -> Palette.shareGrabber
                SheetForm.Floating -> Palette.floatingGrabber
            }[look]
            shadow.color = Paper.flat(look)
            shadow.setSoftShadow(SHADOW_RADIUS * density, SHADOW_DOWN * density, Palette.floatingShadow[look].withAlpha(SHADOW_INK))
            edge.color = Palette.paperHairline[look]
            edge.strokeWidth = 1f
            invalidate()
        }

        /** The popover's shape for its size now. */
        fun point(tip: Float, isAbove: Boolean) {
            (background as? PaperDrawable)?.shape = outline
            PopoverShape.draw(outline, measuredWidth, measuredHeight, tip, isAbove, density)
            invalidate()
        }

        fun isSheetAgain() { (background as? PaperDrawable)?.shape = null }

        override fun draw(canvas: Canvas) {
            if (popover.isIt) canvas.drawPath(outline, shadow)
            super.draw(canvas)
        }

        fun holds(x: Float, y: Float) = x >= left && x < right && y >= translationY && y < translationY + if (isFloating) end else height

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            invalidateOutline()
        }

        override fun onDrawForeground(canvas: Canvas) {
            super.onDrawForeground(canvas)
            if (popover.isIt) canvas.drawPath(outline, edge)
            if (isCard || !hasGrabber) return
            val half = grip.width * density / 2
            val high = grip.height * density
            shape.set(width / 2f - half, grip.top * density, width / 2f + half, grip.top * density + high)
            canvas.drawRoundRect(shape, high / 2, high / 2, grabber)
        }

        // The sheet measures and lays out the holder: its height is the sheet's, not the paper's.
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) = Unit
    }

    /** A hairline just outside a floating card's paper, stronger at its sides than at its head and foot. The paper's own view cannot draw it: it is cut at its edge. */
    private inner class FloatingLine(context: Context) : View(context) {
        /** In pixels: what this view is larger than the paper, on each side. */
        val around = ceil(density).toInt()
        private val wide = LINE * density
        private val corner = form.corner * density
        private val shape = RectF()
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = wide }
        private var sides = 0
        private var ends = 0
        var end = 0
            set(value) {
                if (field == value) return
                field = value
                shade()
            }

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        fun color(look: Look) {
            sides = Palette.floatingLine[look]
            ends = Palette.floatingLineEnds[look]
            shade()
        }

        /** From the one ink to the other along the corners. */
        private fun shade() {
            invalidate()
            if (end <= 0) return
            val bend = (corner / end).coerceAtMost(0.5f)
            ink.shader = LinearGradient(0f, around.toFloat(), 0f, (around + end).toFloat(), intArrayOf(ends, sides, sides, ends), floatArrayOf(0f, bend, 1 - bend, 1f), Shader.TileMode.CLAMP)
        }

        override fun onDraw(canvas: Canvas) {
            if (end <= 0) return
            val out = around - wide / 2
            shape.set(out, out, width - out, around + end + wide / 2)
            canvas.drawRoundRect(shape, corner + wide / 2, corner + wide / 2, ink)
        }
    }

    private companion object {
        /** In dp: Android's medium width class. */
        const val CARD_FROM = 600f
        /** In seconds: a frame of 60 Hz. */
        const val HEAD_START = 1 / 60.0
        const val CARD_WIDTH = 540f
        const val CARD_HEIGHT = 620f
        const val POPOVER_WIDTH = 360f
        /** A menu's. */
        const val SHADOW_RADIUS = 10f
        const val SHADOW_DOWN = 3f
        const val SHADOW_INK = 0.18
        /** In dp: Android's compact height class. */
        const val LOW_WINDOW = 480f
        const val LINE = 0.5f
        /** In dp, as on the iPhone: what a floating card gains under a finger at each side, its head and its foot. */
        const val SWELL_SIDE = 1.3f
        const val SWELL_HEAD = 1.3f
        const val SWELL_FOOT = 2f
        /** In dp from its edge: a drag that begins here is the sheet's, whatever lies there. */
        const val HEAD = 64f
    }
}
