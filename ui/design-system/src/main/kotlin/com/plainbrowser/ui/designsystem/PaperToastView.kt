package com.plainbrowser.ui.designsystem

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.InsetDrawable
import android.graphics.text.LineBreaker
import android.os.Bundle
import android.text.Layout
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.widget.TextView
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Plain's one toast: a capsule of paper over whatever it belongs to (`ToastView` in DesignSystem/Toast.swift; docs/plan/03, 2.9.8). Its rules are
 * [ToastTurns]'.
 *
 * It lies over the whole of its host, clear, and only the capsule takes a finger. So the capsule can grow, move and take a new shape with no layout
 * of the host, and the host moves all of it, over the keyboard say, with `translationY`. The capsule is as wide as its words, in the middle of the room
 * that [setRoom] gives, and grows upward from its line ([Toast.hangsUnderBar]: downward).
 *
 * Its shadow reaches 33 dp past the capsule. A host that ends nearer than that, or that is not the whole window, must not clip its children
 * (`clipChildren`), and neither may what holds it: else the shadow ends in a straight line.
 *
 * For a screen in Compose the window's content view holds it, over the `ComposeView`: a view between Compose's own layers would take every finger.
 */
@SuppressLint("ViewConstructor")
class PaperToastView(context: Context) : ViewGroup(context) {
    private val density = resources.displayMetrics.density
    private val paper = ToastSheet(context)
    private val accessibility = context.getSystemService(AccessibilityManager::class.java)
    private val voice = ToastVoice(SpeechFloor.shared, MainLater) { accessibility.isTouchExplorationEnabled }
    internal val turns = ToastTurns(Face(), ViewStage(this, paper, paper.label, paper.button), MainLater, voice, ::lasting).apply { isSeen = false }

    private var ownLook = Look.Day
    private var roomLeft = 0
    private var roomRight = 0
    private var line = 0
    private var hasRoom = false

    /** Runs as a toast starts to show. */
    var willShow by turns::willShow
    /** Runs as a toast starts to show and once it is gone, so the host ties the place to the keyboard only meanwhile. */
    var placementChanged by turns::placementChanged
    /** Runs once a toast is gone and its place is free (not after [hide]): what waits may come ([ToastQueue.goOn]). */
    var didLeave by turns::didLeave
    /** Plays a toast's haptic, as it is heard. */
    var feel: (HapticKind) -> Unit = Haptics::play
    /** Opens a toast's menu at its button, and calls the last one when it closes. A choice goes through [choose]. Without it a long press is a press. */
    var openMenu: ((button: View, choices: List<Toast.Choice>, closed: () -> Unit) -> Unit)? = null
    /** Gets all that a finger does on the paper: one that opened the menu goes on in it. */
    internal var stillHeld: ((MotionEvent) -> Unit)? = null

    val isShowing get() = turns.isShowing
    /** Until it is gone, its fade included. */
    val isOnScreen get() = turns.isOnScreen
    /** When it goes, on the clock of `System.nanoTime`, unless something holds it; null when none is up or it does not go by itself. */
    val ends get() = turns.ends
    /** What it says now. */
    val message get() = turns.message
    /** Nothing is on screen, and nothing waits to come back. */
    val isFree get() = turns.isFree
    /** It shows one that goes by itself: another that waited lets it finish. */
    val isBusy get() = turns.isBusy
    /** Its place is under the bar, not over the page's bottom. */
    val hangsUnderBar get() = turns.toast?.hangsUnderBar == true

    /** Lifted Coal with a button in its ink, while a private tab is on screen. */
    var isPrivate = context.isPrivateLook
        set(value) {
            if (field == value) return
            field = value
            color()
        }

    init {
        clipChildren = false
        visibility = GONE
        addView(paper)
        paper.button.setOnClickListener {
            val on = begun ?: paper.button.begun ?: turns.met
            begun = null
            paper.button.begun = null
            turns.press(on)
        }
        paper.button.meets = turns::met
        val dismissal = Dismissal()
        paper.voice.accessibilityDelegate = dismissal
        paper.quiet.accessibilityDelegate = dismissal
        paper.button.accessibilityDelegate = dismissal
        followLook {
            ownLook = it
            color()
        }
    }

    private fun color() = paper.color(if (isPrivate) ownLook.inPrivate else ownLook)

    /**
     * Where the capsule stands, in this view's pixels: in the middle between [left] and [right], and [Spacing.s] over [line], the top of the lowest
     * control, or under it for a toast that hangs under a bar.
     */
    fun setRoom(left: Int, right: Int, line: Int) {
        if (hasRoom && left == roomLeft && right == roomRight && line == this.line) return
        hasRoom = true
        roomLeft = left
        roomRight = right
        this.line = line
        if (isOnScreen) requestLayout()
    }

    /**
     * Shows [toast], in place of one already up: the old words go, the paper takes its new shape, the new words come.
     *
     * @param animated false where it arrives with something that moves it (the switcher)
     */
    fun show(toast: Toast, animated: Boolean = true) {
        Signposter.event(Signposts.toast)
        turns.show(toast, animated)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        turns.isSeen = visibility == VISIBLE
    }

    /** The app takes it down (a screen comes over it). One that stays is put aside until the queue goes on. */
    fun hide(animated: Boolean) = turns.hide(animated)

    /** The offer of an earlier act goes; a toast that stays is nobody's offer. */
    fun hideOffer() = turns.hideOffer()

    /** Takes down the toast about [id], wherever it waits. */
    fun remove(id: String) = turns.remove(id)

    /** Escape on a keyboard. False when there is nothing to close. */
    fun escape() = turns.escape()

    /** A choice of the menu that [openMenu] opened: its toast goes, then the choice happens. */
    fun choose(choice: Toast.Choice) = turns.choose(choice)

    /** The phone's own wish for people who need longer (Accessibility, Time to take action). */
    private fun lasting(toast: Toast, asked: Duration): Duration {
        var content = AccessibilityManager.FLAG_CONTENT_TEXT
        if (toast.button != null) content = content or AccessibilityManager.FLAG_CONTENT_CONTROLS
        if (toast.button?.symbol != null) content = content or AccessibilityManager.FLAG_CONTENT_ICONS
        return accessibility.getRecommendedTimeoutMillis(asked.inWholeMilliseconds.toInt(), content).milliseconds
    }

    // --- Layout ---

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(getDefaultSize(0, widthMeasureSpec), getDefaultSize(0, heightMeasureSpec))

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val toast = turns.met?.toast ?: return
        val from = if (hasRoom) roomLeft else 0
        val to = if (hasRoom) roomRight else width
        val gap = Spacing.s * density
        val stand = (if (hasRoom) line else height) + if (toast.hangsUnderBar) gap else -gap
        paper.arrange((from + to) / 2f, stand, ToastLayout.room((to - from).toFloat(), density), toast.hangsUnderBar, layoutDirection == LAYOUT_DIRECTION_RTL)
    }

    private inner class Face : ToastPaper {
        override fun fill(toast: Toast) {
            paper.fill(toast)
            requestLayout()
        }

        override fun setVisible(isVisible: Boolean) { visibility = if (isVisible) VISIBLE else GONE }
        override fun setInk(ink: Float) { paper.alpha = ink.coerceIn(0f, 1f) }
        override fun setLift(lift: Float) { paper.translationY = lift * density }
        override fun setWords(ink: Float) = paper.setWords(ink)
        override fun setShape(share: Float) = paper.setShape(share)
        override fun crossfade(change: () -> Unit) = paper.crossfade(changes = change)
        override fun feel(haptic: HapticKind) = this@PaperToastView.feel.invoke(haptic)
        override fun say(words: String?, isAloud: Boolean) = paper.say(words, isAloud)
        override fun clear() = paper.clear()
    }

    // --- Touches ---

    private var downX = 0f
    private var downY = 0f
    private var isOnButton = false
    /** The toast that the finger came down on: all that this finger does is for that one ([ToastTurns.owns]). */
    private var begun: Showing? = null
    /** The finger is done, though it is still down: it swiped, or opened the menu. */
    private var isSpent = true
    private val longPress = Runnable(::openMenuNow)

    private fun hitAt(x: Float, y: Float) = turns.hit(paper.holds(x, y), paper.buttonHolds(x, y))

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        // All that is not the paper is the page's.
        if (event.actionMasked == MotionEvent.ACTION_DOWN && hitAt(event.x, event.y) == ToastHit.None) return false
        return super.dispatchTouchEvent(event)
    }

    override fun onInterceptTouchEvent(event: MotionEvent) = true

    @SuppressLint("ClickableViewAccessibility") // A press ends in the button's own `performClick`.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        stillHeld?.invoke(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> down(event.x, event.y)
            MotionEvent.ACTION_MOVE -> if (!isSpent) moved(event.x, event.y)
            MotionEvent.ACTION_UP -> if (!isSpent) up()
            MotionEvent.ACTION_CANCEL -> if (!isSpent) {
                letGo()
                turns.touchCancelled()
            }
        }
        return true
    }

    private fun down(x: Float, y: Float) {
        downX = x
        downY = y
        isSpent = false
        // A sheet's or a photo's own drag waits: a swipe on the toast is the toast's.
        parent?.requestDisallowInterceptTouchEvent(true)
        isOnButton = hitAt(x, y) == ToastHit.Button
        begun = turns.met
        turns.touchDown(begun)
        if (!isOnButton) return
        paper.button.isPressed = true
        if (openMenu != null && turns.toast?.menu?.isNotEmpty() == true) postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
    }

    private fun moved(x: Float, y: Float) {
        if (ToastSwipe.isAway(x - downX, y - downY, density)) {
            val on = begun
            letGo()
            return turns.swipedDown(on)
        }
        if (isOnButton && !paper.buttonHolds(x, y, ViewConfiguration.get(context).scaledTouchSlop.toFloat())) {
            isOnButton = false
            paper.button.isPressed = false
            // The finger is still on the toast, which waits for it.
            removeCallbacks(longPress)
        }
    }

    private fun up() {
        val on = begun
        val presses = isOnButton
        letGo()
        if (!presses) return turns.touchUp(on)
        begun = on
        // Nobody is told of a press that does nothing. One that does takes [begun] in the button's own listener.
        if (turns.owns(on)) paper.button.performClick() else turns.press(on)
        begun = null
    }

    private fun letGo() {
        isSpent = true
        begun = null
        paper.button.isPressed = false
        removeCallbacks(longPress)
    }

    private fun openMenuNow() {
        val on = begun
        val choices = turns.openMenu(on) ?: return
        letGo()
        openMenu?.invoke(paper.button, choices) { turns.menuClosed(on) }
    }

    // --- TalkBack ---

    /** What TalkBack offers on the words and on the button: to send the toast away, and the choices of the button's menu. */
    private inner class Dismissal : AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.isDismissable = true
            info.addAction(AccessibilityAction.ACTION_DISMISS)
            val toast = turns.met?.toast
            info.viewIdResourceName = if (host === paper.button) toast?.button?.identifier else IDENTIFIER
            if (host !== paper.button) {
                if (toast?.stay == Toast.Stay.UntilTouched) info.addAction(AccessibilityAction.ACTION_CLICK)
                return
            }
            toast?.menu?.forEachIndexed { at, choice -> info.addAction(AccessibilityAction(CHOICES[at], choice.title)) }
        }

        // It waits while TalkBack stands on it.
        override fun sendAccessibilityEvent(host: View, eventType: Int) {
            if (eventType == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED) turns.isFocused = true
            if (eventType == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED) turns.isFocused = false
            super.sendAccessibilityEvent(host, eventType)
        }

        override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
            val on = turns.met
            if (action == AccessibilityAction.ACTION_DISMISS.id || (action == AccessibilityAction.ACTION_CLICK.id && host !== paper.button)) return turns.dismiss(on)
            val choice = CHOICES.indexOf(action).takeIf { it >= 0 && host === paper.button }?.let { on?.toast?.menu?.getOrNull(it) }
            if (choice == null) return super.performAccessibilityAction(host, action, args)
            if (!turns.owns(on)) return false
            choose(choice)
            return true
        }
    }

    private companion object {
        const val IDENTIFIER = "toast"
        val CHOICES = intArrayOf(R.id.plain_toast_choice_1, R.id.plain_toast_choice_2, R.id.plain_toast_choice_3, R.id.plain_toast_choice_4)
    }
}

/**
 * The capsule: paper, a hairline and a soft shadow, with the words and the button on it. It is laid out once for each toast, as big as the shape it has
 * and the one it takes are together, and draws the shapes between them by itself.
 */
@SuppressLint("ViewConstructor")
private class ToastSheet(context: Context) : ViewGroup(context) {
    private val density = resources.displayMetrics.density
    val label = ToastText(context)
    val button = ToastButton(context)
    /** The words as TalkBack has them: the sentence, not the lines it is drawn on, and never the old ones while these fade. */
    val voice = SpokenWords(context)
    /** The same for a toast that comes back: it was heard the first time, so this one is found and never speaks by itself. */
    val quiet = View(context)

    /** Room for the shadow, which the view that casts it holds. */
    private val margin = ceil((shadowReach(SHADOW_RADIUS) + SHADOW_DOWN) * density).toInt()
    private val plan = ToastLayout(density)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private var toast: Toast? = null
    private var share = 1f
    // The capsule's width, height and corner: when the change of shape began, and at its end.
    private var oldWidth = 0f
    private var oldHeight = 0f
    private var oldCorner = 0f
    private var newWidth = 0f
    private var newHeight = 0f
    private var newCorner = 0f
    private var hangs = false
    /** Where the capsule is now, in this view. */
    private val shape = RectF()
    private var corner = 0f

    init {
        setWillNotDraw(false)
        clipChildren = false
        label.breakStrategy = LineBreaker.BREAK_STRATEGY_SIMPLE
        label.hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
        label.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        quiet.visibility = GONE
        addView(label)
        addView(voice)
        addView(quiet)
        addView(button)
    }

    fun color(look: Look) {
        val high = look.isHighContrast
        // In the dark a step over the cards and bubbles it can cover, which are of paper too. In private a step over Coal, which lies under it.
        val card = if (look.isDark && !look.isPrivate && !high) Palette.surface else Palette.paperCard
        fill.color = card[look]
        fill.setSoftShadow(SHADOW_RADIUS * density, SHADOW_DOWN * density, Palette.floatingShadow[look].withAlpha(SHADOW_INK))
        edge.color = (if (high) Palette.paperHairline else Palette.cardEdge)[look]
        edge.strokeWidth = if (high) density.roundToInt().coerceAtLeast(1).toFloat() else Edge.pixels(density).toFloat()
        label.setTextColor(Palette.ink[look])
        button.color(Palette.accentOnPaper[look])
        invalidate()
    }

    fun fill(toast: Toast) {
        // From what is on the screen, also in the middle of another change.
        oldWidth = shape.width()
        oldHeight = shape.height()
        oldCorner = corner
        this.toast = toast
        label.visibility = if (toast.text.isEmpty()) GONE else VISIBLE
        button.visibility = if (toast.button == null) GONE else VISIBLE
        toast.button?.let { button.fill(it, isAlone = toast.text.isEmpty()) }
    }

    /** Nothing of the toast is kept, and the paper is as big as it was. */
    fun clear() {
        toast = null
        label.text = null
        button.clear()
    }

    fun say(words: String?, isAloud: Boolean) {
        val has = !words.isNullOrEmpty()
        quiet.visibility = if (has && !isAloud) VISIBLE else GONE
        quiet.contentDescription = if (isAloud) null else words
        voice.say(words.takeIf { has && isAloud })
    }

    fun setWords(ink: Float) {
        label.alpha = ink
        button.alpha = ink
    }

    fun setShape(share: Float) {
        this.share = share
        reshape()
    }

    private fun between(old: Float, new: Float) = old + (new - old) * share

    /** The capsule for [share], in the middle, on its line. */
    private fun reshape() {
        val wide = between(oldWidth, newWidth)
        val high = between(oldHeight, newHeight)
        corner = between(oldCorner, newCorner)
        val left = (width - wide) / 2
        val top = if (hangs) margin.toFloat() else height - margin - high
        shape.set(left, top, left + wide, top + high)
        invalidate()
    }

    /** Lays the sheet out for its toast: the middle of the capsule at [middle], and its foot, or its head where it hangs, at [stand]. */
    fun arrange(middle: Float, stand: Float, room: Float, hangs: Boolean, isFromTheRight: Boolean) {
        val toast = toast ?: return
        if (room <= 0) return
        this.hangs = hangs
        if (toast.button != null) button.measureIn(room)
        plan.plan(
            room, hasText = toast.text.isNotEmpty(), textWidth = label.paint.measureText(toast.text), buttonWidth = if (toast.button == null) 0f else button.measuredWidth.toFloat(),
            buttonHeight = if (toast.button == null) 0f else button.measuredHeight + if (button.lineCount > 1) Spacing.s * 2 * density else 0f, hasButton = toast.button != null,
            stacks = isLargestText(label.textSize, density),
        )
        if (toast.text.isNotEmpty()) wrap(toast, plan.textRoom)
        plan.place(label.measuredWidth.toFloat(), label.measuredHeight.toFloat(), isFromTheRight)
        newWidth = plan.width
        newHeight = plan.height
        newCorner = plan.corner
        val wide = ceil(maxOf(oldWidth, newWidth)).toInt() + margin * 2
        val high = ceil(maxOf(oldHeight, newHeight)).toInt() + margin * 2
        val left = (middle - wide / 2f).roundToInt()
        val top = if (hangs) stand.roundToInt() - margin else stand.roundToInt() + margin - high
        measure(MeasureSpec.makeMeasureSpec(wide, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(high, MeasureSpec.EXACTLY))
        layout(left, top, left + wide, top + high)
        reshape()
        val x = (wide - newWidth) / 2
        val y = if (hangs) margin.toFloat() else high - margin - newHeight
        if (toast.text.isNotEmpty()) {
            val textTop = (y + (plan.textHeight - label.measuredHeight) / 2).roundToInt()
            val textLeft = (x + plan.textLeft).roundToInt()
            label.layout(textLeft, textTop, textLeft + label.measuredWidth, textTop + label.measuredHeight)
            for (sentence in listOf(voice, quiet)) sentence.layout(textLeft, textTop, textLeft + label.measuredWidth, textTop + label.measuredHeight)
        }
        if (toast.button != null) {
            val buttonHigh = (plan.buttonHeight + plan.reach * 2).roundToInt()
            // As wide as was measured, and what the capsule and a finger need beside it.
            button.stand(plan.aside)
            button.measure(MeasureSpec.makeMeasureSpec((plan.buttonWidth + plan.reachAcross * 2).roundToInt(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(buttonHigh, MeasureSpec.EXACTLY))
            val buttonLeft = (x + plan.buttonLeft - plan.reachAcross).roundToInt()
            val buttonTop = (y + plan.buttonTop - plan.reach).roundToInt()
            button.layout(buttonLeft, buttonTop, buttonLeft + button.measuredWidth, buttonTop + buttonHigh)
        }
    }

    /** Gives the label what fits [room]: the message, its shorter form past two lines, or the lines around a name. It is then as wide as its widest line. */
    private fun wrap(toast: Toast, room: Float) {
        label.gravity = if (plan.isCentered) Gravity.CENTER else Gravity.START or Gravity.CENTER_VERTICAL
        label.textAlignment = if (plan.isCentered) TEXT_ALIGNMENT_GRAVITY else TEXT_ALIGNMENT_VIEW_START
        val name = toast.name
        label.say(if (name == null) toast.text else Toast.lines(name, toast.text, room, label.paint::measureText).joinToString("\n"))
        label.measureIn(room)
        if (name == null && toast.shorter != null && ToastLayout.isTooLong(label.measuredHeight.toFloat(), label.lineHeight.toFloat())) {
            label.say(toast.shorter)
            label.measureIn(room)
        }
    }

    // The view around arranges all of this at once: new words set there ask for no second layout of the window.
    @SuppressLint("MissingSuperCall")
    override fun requestLayout() = Unit
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) = Unit

    override fun onDraw(canvas: Canvas) {
        canvas.drawRoundRect(shape, corner, corner, fill)
        val half = edge.strokeWidth / 2
        canvas.drawRoundRect(shape.left + half, shape.top + half, shape.right - half, shape.bottom - half, corner - half, corner - half, edge)
    }

    /** Whether the capsule is under this point of the view around it. While it leaves, that is where it stood and where it goes. */
    fun holds(x: Float, y: Float): Boolean {
        val across = x - left
        val down = y - top
        return across >= shape.left && across < shape.right && down >= shape.top + minOf(0f, translationY) && down < shape.bottom + maxOf(0f, translationY)
    }

    fun buttonHolds(x: Float, y: Float, slop: Float = 0f): Boolean {
        val across = x - left - button.left
        val down = y - top - button.top
        return button.visibility == VISIBLE && across >= -slop && across < button.width + slop && down >= -slop && down < button.height + slop
    }

    private companion object {
        const val SHADOW_RADIUS = 10f
        const val SHADOW_DOWN = 3f
        const val SHADOW_INK = 0.18
    }
}

/**
 * Measures a text as wide as its widest line, with its padding and glyph: Android's own is as wide as its room once it has two. The blank that a line
 * is broken at belongs to no line.
 */
private fun TextView.measureTight(room: Float) {
    val high = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    measure(View.MeasureSpec.makeMeasureSpec(room.toInt(), View.MeasureSpec.AT_MOST), high)
    val lines = layout ?: return
    if (lines.lineCount < 2) return
    var widest = 0f
    for (at in 0 until lines.lineCount) widest = maxOf(widest, lines.getLineMax(at))
    // A hair over, so a line that was whole stays so.
    val tight = (ceil(widest).toInt() + 1 + compoundPaddingLeft + compoundPaddingRight).coerceAtMost(room.toInt())
    measure(View.MeasureSpec.makeMeasureSpec(tight, View.MeasureSpec.EXACTLY), high)
}

/**
 * What TalkBack speaks by itself: a live region that tells of new words and of nothing else. Android tells of a change of its own for what comes into
 * view, and for a first description as a change of the views around it, which no live region speaks. Here it is always one, never none and never two.
 */
@SuppressLint("ViewConstructor")
private class SpokenWords(context: Context) : View(context) {
    private val accessibility = context.getSystemService(AccessibilityManager::class.java)
    private var tells = false

    init {
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        visibility = GONE
    }

    fun say(words: String?) {
        visibility = if (words == null) GONE else VISIBLE
        contentDescription = words
        if (words == null || !accessibility.isEnabled) return
        tells = true
        sendAccessibilityEventUnchecked(
            AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED).apply { contentChangeTypes = AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION },
        )
        tells = false
    }

    override fun sendAccessibilityEventUnchecked(event: AccessibilityEvent) {
        if (tells || event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) super.sendAccessibilityEventUnchecked(event)
    }
}

/** The message. */
private class ToastText(context: Context) : TextView(context) {
    init { setTextStyle(TextStyle.Subheadline) }

    fun say(words: String) { if (!text.contentEquals(words)) text = words }

    fun measureIn(room: Float) = measureTight(room)
}

/** The toast's action: words, after a glyph where it has one. */
private class ToastButton(context: Context) : TextView(context) {
    private var glyph: android.graphics.drawable.Drawable? = null
    private var ink = 0
    /** Its padding to each side, in pixels, before the capsule's own width. */
    private var side = 0
    /** The toast that a held key came down on, as a finger's. */
    var begun: Showing? = null
    var meets: () -> Showing? = { null }

    init {
        setTextStyle(TextStyle.Subheadline)
        typeface = Typeface.create(Typeface.DEFAULT, SEMIBOLD, false)
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
    }

    fun fill(shown: Toast.Button, isAlone: Boolean) {
        text = shown.title
        contentDescription = shown.spoken
        val density = resources.displayMetrics.density
        side = ((if (isAlone) Spacing.l else Spacing.s) * density).roundToInt()
        // A glyph alone has no words to keep clear of.
        compoundDrawablePadding = if (shown.title.isEmpty()) 0 else (Spacing.s * density).roundToInt()
        // Its ink stands as far from the capsule's edge and from the words as the words do from the other edge.
        val box = SIZE.pixels(context)
        val bearing = ToastLayout.bearing(box)
        glyph = shown.symbol?.load(context, SIZE)?.let { InsetDrawable(it, -bearing, 0, -bearing, 0) }?.apply { setBounds(0, 0, box - bearing * 2, box) }
        setCompoundDrawablesRelative(glyph, null, null, null)
        color(ink)
    }

    /** As big as its glyph and its words are. */
    fun measureIn(room: Float) {
        setPaddingRelative(side, 0, side, 0)
        measureTight(room)
    }

    /** Wider by [aside] on both sides: Android would leave the glyph at the edge, far from its words. */
    fun stand(aside: Float) {
        val more = side + aside.toInt()
        setPaddingRelative(more, 0, more, 0)
    }

    fun clear() {
        text = null
        contentDescription = null
        glyph = null
        begun = null
        setCompoundDrawablesRelative(null, null, null, null)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode in PRESSES && event.repeatCount == 0) begun = meets()
        return super.onKeyDown(keyCode, event)
    }

    override fun onFocusChanged(focused: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(focused, direction, previouslyFocusedRect)
        if (!focused) begun = null
    }

    fun color(ink: Int) {
        this.ink = ink
        setTextColor(ink)
        glyph?.setTint(ink)
    }

    /** Dimmed under a finger, as the system's own plain button is on the iPhone. */
    override fun drawableStateChanged() {
        super.drawableStateChanged()
        setTextColor(if (isPressed) ink.withAlpha(PRESSED) else ink)
        glyph?.alpha = if (isPressed) (PRESSED * 255).roundToInt() else 255
    }

    override fun getAccessibilityClassName(): CharSequence = android.widget.Button::class.java.name

    private companion object {
        /** The keys that press a view. */
        val PRESSES = setOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_SPACE)
        const val SEMIBOLD = 600
        const val PRESSED = 0.3
        val SIZE = GlyphSize(TextStyle.Subheadline.sp, GlyphScale.Medium, isSemibold = true)
    }
}
