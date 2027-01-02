package com.plainbrowser.ui.designsystem

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.text.Editable
import android.text.Layout
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
import android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
import android.view.WindowManager
import android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
import android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.regularWindowHeight
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A question in the middle of the window, on a card of the menus' glass, as the iPhone's alerts: a title shown whole, words that scroll under it, fields, and
 * one answer or two beside each other. Where a low window has no room for that, the words and the fields scroll together over the answers, which stay. A window of
 * its own, so nothing under it takes a touch or a key, and Android's Back takes it away.
 *
 * An answer is said as it is given, and the motion after it carries nothing. [dismiss] takes the card away at once.
 *
 * @param behind a view that fills the window which asks
 */
class CardDialog(context: Context, private val behind: View, asks: Asks) : Dialog(context, R.style.ThemeOverlay_Plain_CardDialog) {
    /**
     * @property title or [message]: one of them at least
     * @property isTitleAnAddress it reads from the left in every language
     * @property no null: there is nothing to decline
     * @property isYesMain it has the accent's colour
     * @property isDestructive the main answer deletes something: it is red, and with keys the card begins at the other one
     * @property isOfASheet both answers have the sheet's tint for their words
     * @property isOneWhole its words are a warning: where they have no room, they scroll with the title and the fields, never in a part of their own
     */
    class Asks(
        val title: CharSequence?, val message: CharSequence?, val yes: CharSequence, val no: CharSequence? = null, val isTitleAnAddress: Boolean = false,
        val isYesMain: Boolean = no != null, val isOneWhole: Boolean = false, val isOfASheet: Boolean = false, val isDestructive: Boolean = false, val fields: List<EditText> = emptyList(), val onNo: () -> Unit = {}, val onYes: () -> Unit,
    )

    private val card = DialogCard(getContext(), behind, asks, { answers(asks.onYes) }, { answers(asks.onNo) })
    private val turn = DialogTurn()
    /** Runs once, as the person has answered or gone back, and before the card goes. */
    var answered: () -> Unit = {}
    /** Beside a fold the half of the window that the card stands in, in pixels ([PlainMenu.clearPart]). Null: all of it is clear. */
    var clearPart: Rect? by card::clearPart
    internal val picture get() = card.behindNow

    /** Nobody else takes a card away that is on its way out as its window ends. */
    private val leaves = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = Unit
        override fun onViewDetachedFromWindow(view: View) { if (turn.isOver) dismiss() }
    }

    init {
        setCanceledOnTouchOutside(false)
        // What TalkBack says as it comes, and the system keeps with the window: never a page's own words.
        asks.title?.let(::setTitle)
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(card)
        val window = window ?: return
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        window.setDecorFitsSystemWindows(false)
        window.setSoftInputMode(SOFT_INPUT_ADJUST_RESIZE or if (card.asks.fields.isEmpty()) 0 else SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
    }

    /** False: Android has taken the window or its display away, and told nobody yet. Then nothing of the card stays, and no listener hears of it. */
    fun comes(): Boolean {
        try {
            show()
            return true
        } catch (_: WindowManager.BadTokenException) {} catch (_: WindowManager.InvalidDisplayException) {}
        dismiss()
        return false
    }

    override fun onStart() {
        super.onStart()
        // The bars' signs stay as the window under it has them.
        val signs = APPEARANCE_LIGHT_STATUS_BARS or APPEARANCE_LIGHT_NAVIGATION_BARS
        behind.windowInsetsController?.let { window?.insetsController?.setSystemBarsAppearance(it.systemBarsAppearance and signs, signs) }
        behind.addOnAttachStateChangeListener(leaves)
        card.arrive()
    }

    /** The main answer, as if it were pressed. */
    fun answerYes() = answers(card.asks.onYes)

    private fun answers(answer: () -> Unit): Unit = turn.answers({ answer(); answered() }) { card.leave { dismiss() } }

    /** Back and Escape. */
    override fun cancel(): Unit = turn.answers(answered) { card.leave { super.cancel() } }

    override fun dismiss() {
        turn.ends()
        behind.removeOnAttachStateChangeListener(leaves)
        card.end()
        super.dismiss()
    }
}

/** It covers the whole window: the dimming, and the card in the middle of what the bars and the keyboard leave free. */
@SuppressLint("ViewConstructor")
private class DialogCard(context: Context, private val behind: View, val asks: CardDialog.Asks, yes: () -> Unit, no: () -> Unit) : ViewGroup(context) {
    private val density = resources.displayMetrics.density
    private val scrim = Paint()
    private var dim = 0
    private var shown = 0f
        set(value) {
            field = value
            paper.alpha = value
            invalidate()
        }
    /** The card is wider then, and its answers stand under each other, as on the iPhone. */
    private val isLargest = isLargestText(resources)
    private val paper = Paper(context)
    private val parts = Parts(context)
    private val answers = Answers(context)
    private val card = Card(context).also(paper::addView)
    private val roll = Roll(context).also(card::addView)
    private val foot = ScrollView(context).apply { isVerticalScrollBarEnabled = false; addView(answers) }.also(card::addView)
    private val glass = CardGlass(paper)
    val behindNow get() = glass.behind
    var clearPart: Rect? = null
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
            paper.requestLayout()
        }
    private val picture = MenuBehind { picture, acrossX, acrossY -> glass.stand(picture, acrossX, acrossY, isUnseen = paper.alpha == 0f) }

    private val title = asks.title?.let { words(it, if (asks.message == null) TextStyle.Body else TextStyle.Headline) }?.apply {
        // Alone it is what is asked.
        id = if (asks.message == null) android.R.id.message else android.R.id.title
        isAccessibilityHeading = true
        if (asks.isTitleAnAddress) textDirection = TEXT_DIRECTION_LTR
    }
    private val message = asks.message?.let { words(it, TextStyle.Subheadline) }?.apply { id = android.R.id.message }
    private val titleRoll = title?.let(::roll)
    private val messageRoll = message?.let(::roll)
    private val fields = asks.fields.takeIf { it.isNotEmpty() }?.let { Fields(context, it) }?.also(parts::addView)
    private val no = asks.no?.let { answer(it, android.R.id.button2, isMain = false, no) }
    private val yes = answer(asks.yes, android.R.id.button1, asks.isYesMain, yes)

    private val stage = ViewStage(this, paper)
    private val coming = SpringDriver(DialogMotion.spring, restDistance = 0.002)
    /** In its place where the phone wants no motion. */
    private val fade = CurveDriver()
    /** As the keyboard comes or goes under it. */
    private val rise = SpringDriver(Motion.content, restDistance = 0.5)

    init {
        setWillNotDraw(false)
        clipChildren = false
        addView(paper)
        followPhonesLook { dim = Palette.sheetDim[it]; color() }
        followLook { color() }
        shown = 0f
        // With keys the window gives its focus once it is laid out, and would else begin with the words.
        if (fields == null) (this.no?.takeIf { asks.isDestructive } ?: this.yes).isFocusedByDefault = true
        for (scrolls in listOfNotNull(roll, foot, titleRoll, messageRoll)) scrolls.defaultFocusHighlightEnabled = false
        for (field in asks.fields) {
            field.addTextChangedListener(roll)
            field.setOnClickListener { roll.showField() }
        }
    }

    private fun words(said: CharSequence, style: TextStyle) = TextView(context).apply {
        setCardStyle(style)
        text = said
        textAlignment = TEXT_ALIGNMENT_VIEW_START
    }

    private fun roll(words: TextView) = ScrollView(context).apply {
        addView(words)
        parts.addView(this)
    }

    private fun answer(said: CharSequence, name: Int, isMain: Boolean, press: () -> Unit) = Answer(context).apply {
        id = name
        setAnswerStyle(isMain)
        text = said
        setOnClickListener { press() }
        answers.addView(this)
    }

    private class Answer(context: Context) : TextView(context) {
        init {
            gravity = Gravity.CENTER
            isFocusable = true
        }

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.className = Button::class.java.name
        }
    }

    private fun color() {
        val look = Look.of(context)
        glass.color(look, lit = 1 - (dim ushr 24) / 255.0)
        title?.setTextColor(MenuInk.words[look])
        message?.setTextColor(MenuInk.quiet[look])
        fields?.color(look)
        val words = (if (asks.isOfASheet) Palette.accentOnPaper else MenuInk.words)[look]
        no?.color(words, MenuInk.answer[look], MenuInk.answerPressed[look])
        if (asks.isYesMain) Palette.accent[look].let { yes.color(Palette.onAccent[look], it, it and 0xFFFFFF or PRESSED) } else yes.color(if (asks.isDestructive) MenuInk.answerDestructive[look] else words, MenuInk.answer[look], MenuInk.answerPressed[look])
        changedBehind()
        invalidate()
    }

    private fun Answer.color(ink: Int, ground: Int, pressed: Int) {
        setTextColor(ink)
        fun capsule(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = px(CORNER).toFloat() }
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), capsule(pressed))
            addState(intArrayOf(android.R.attr.state_focused), capsule(pressed))
            addState(intArrayOf(), capsule(ground))
        }
        // After the background, which brings a padding of its own.
        setPadding(px(Spacing.m), px(OVER_ANSWER), px(Spacing.m), px(OVER_ANSWER))
    }

    private var hasArrived = false
    /** Ends the wait for a frame of the window under this one. Null: none is waited for. */
    private var waits: (() -> Unit)? = null

    /**
     * Two looks may change in one moment, and the window with them: one picture for all. It is of a frame in which the window under this one has changed too and is as
     * large as this one; until then the glass is opaque.
     */
    private fun changedBehind() {
        if (!hasArrived) return
        picture.drop()
        glass.dropBehind()
        if (waits != null) return
        waits = behind.afterNextFrame {
            waits = null
            if (behind.width == width && behind.height == height) takeBehind()
        }
    }

    /** The two windows get their new size one after the other. */
    private val resized = OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) changedBehind()
    }

    /** Where the phone wants no blurs, the glass is opaque. */
    private fun takeBehind() {
        if (GlassSystem.shared.now(this).tier(hasBackdrop = true, isHighContrast = false) == GlassTier.Blur) picture.take(behind, glass.look, 1 - (dim ushr 24) / 255.0)
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        if (oldWidth != 0) changedBehind()
    }

    // --- It comes and goes ---

    fun arrive() {
        hasArrived = true
        behind.addOnLayoutChangeListener(resized)
        roll.staysAtStart = true
        takeBehind()
        if (stage.reducesMotion) return fade.run(Motion.crossfadeDuration, Curve.EaseOut, AtOnce(stage)) { shown = it.toFloat() }
        fun standsAt(to: Double) {
            shown = to.toFloat()
            (DialogMotion.START_SCALE + (1 - DialogMotion.START_SCALE) * to).toFloat().let { paper.scaleX = it; paper.scaleY = it }
        }
        coming.jump(0.0)
        standsAt(0.0)
        coming.animate(1.0, AtOnce(stage), fromFirstFrame = true, onFrame = ::standsAt)
    }

    fun leave(gone: () -> Unit) {
        val from = shown
        if (stage.reducesMotion) return fade.run(Motion.crossfadeDuration, Curve.EaseOut, stage, completion = gone) { shown = from * (1 - it.toFloat()) }
        coming.jump(from.toDouble())
        coming.animate(0.0, stage, completion = gone) { shown = it.toFloat() }
    }

    /** Its window is not on the screen yet when it begins. */
    private class AtOnce(private val stage: MotionStage) : MotionStage by stage { override val isShown get() = true }

    fun end() {
        hasArrived = false
        behind.removeOnLayoutChangeListener(resized)
        waits?.invoke()
        waits = null
        coming.stop()
        fade.stop()
        rise.stop()
        picture.drop()
        glass.dropBehind()
    }

    private fun goes(from: Double) {
        if (abs(from) < 1) return
        rise.jump(rise.value + from)
        // In this frame already.
        paper.translationY = rise.value.toFloat()
        rise.animate(0.0, stage) { paper.translationY = it.toFloat() }
    }

    override fun onDraw(canvas: Canvas) {
        scrim.color = dim.withAlpha((dim ushr 24) / 255.0 * shown)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrim)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        roll.staysAtStart = false
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        roll.staysAtStart = false
        return super.dispatchKeyEvent(event)
    }

    // --- Its place ---

    private fun px(dp: Float) = (dp * density).roundToInt()

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        requestLayout()
        // It has the same size as before, and Android would take its last measures.
        paper.requestLayout()
        return super.onApplyWindowInsets(insets)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
        paper.measure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) = paper.layout(0, 0, width, height)

    /** The glass, and the card's parts on it in the middle of what is free. */
    private inner class Paper(context: Context) : ViewGroup(context) {
        private val free = Rect()

        init {
            setWillNotDraw(false)
            clipChildren = false
        }

        override fun onDraw(canvas: Canvas) = glass.draw(canvas)

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val wide = MeasureSpec.getSize(widthMeasureSpec)
            val high = MeasureSpec.getSize(heightMeasureSpec)
            setMeasuredDimension(wide, high)
            val insets = rootWindowInsets
            val system = insets?.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            val clear = clearPart
            free.set(
                maxOf(system?.left ?: 0, clear?.left ?: 0), maxOf(system?.top ?: 0, clear?.top ?: 0),
                minOf(wide - (system?.right ?: 0), clear?.right ?: wide), minOf(high - (system?.bottom ?: 0), clear?.bottom ?: high),
            )
            val card = minOf(px(if (isLargest) WIDE_LARGEST else WIDE), free.width() - 2 * px(Spacing.l)).coerceAtLeast(0)
            fun fit(around: Int) {
                // Else Android answers from what it remembers of these measures, and [Parts.isWhole] is of the other ones.
                this@DialogCard.card.forceLayout()
                this@DialogCard.card.measure(MeasureSpec.makeMeasureSpec(card, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec((free.height() - 2 * around).coerceAtLeast(0), MeasureSpec.AT_MOST))
            }
            parts.isLow = false
            fit(px(Spacing.s))
            if (parts.isWhole || high >= FixedChoices.regularWindowHeight * density) return
            // A phone on its side: as on the iPhone, whose clock goes then, the clock's line is room too. A camera's is not.
            free.top = maxOf(insets?.getInsets(WindowInsets.Type.captionBar() or WindowInsets.Type.displayCutout())?.top ?: 0, clear?.top ?: 0)
            parts.isLow = true
            fit(px(Spacing.xs))
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            val all = this@DialogCard.card
            val card = all.measuredWidth
            val high = all.measuredHeight
            val x = free.left + (free.width() - card) / 2
            val y = free.top + maxOf(0, free.height() - high) / 2
            val shape = glass.shape
            if (!shape.isEmpty && shown > 0 && shape.left == x.toFloat()) goes(from = (shape.centerY() - y - high / 2f).toDouble())
            if (shape.left != x.toFloat() || shape.top != y.toFloat() || shape.width() != card.toFloat() || shape.height() != high.toFloat()) {
                shape.set(x.toFloat(), y.toFloat(), (x + card).toFloat(), (y + high).toFloat())
                glass.lightUp()
            }
            pivotX = shape.centerX()
            pivotY = shape.centerY()
            all.layout(x, y, x + card, y + high)
        }
    }

    /** The words with the fields, and the answers under them. Each scrolls where a low window has no room for it. */
    private inner class Card(context: Context) : ViewGroup(context) {
        init {
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, CardOutline.CORNER * density)
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val most = MeasureSpec.getSize(heightMeasureSpec)
            val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            foot.measure(widthMeasureSpec, free)
            parts.most = most - foot.measuredHeight
            roll.measure(widthMeasureSpec, free)
            val answers = foot.measuredHeight
            val spare = px(MARGIN - Spacing.xs)
            // Over a keyboard who asks has a line, and the answers all of theirs.
            val low = if (fields == null) DialogRoom.answers(most, roll.measuredHeight, answers, spare) else DialogRoom.answers(most, roll.measuredHeight, answers, spare, least = parts.whoAsks)
            foot.measure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(low, MeasureSpec.EXACTLY))
            roll.measure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(minOf(roll.measuredHeight, most - low), MeasureSpec.EXACTLY))
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), roll.measuredHeight + low)
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            roll.layout(0, 0, width, roll.measuredHeight)
            foot.layout(0, roll.measuredHeight, width, height)
        }
    }

    /** What stands over the answers. */
    private inner class Roll(context: Context) : ScrollView(context), TextWatcher {
        /** Who asks is seen first: neither the focus nor the keyboard takes the card away from there, until the person does something. */
        var staysAtStart = true

        init {
            isVerticalScrollBarEnabled = false
            addView(parts)
        }

        /** Nobody types unseen: the field with the focus rolls into sight, or where it is too high for that, the line with the caret. While that line is seen, who asks keeps its place. */
        fun showField() {
            val _ = post {
                val field = findFocus() as? EditText ?: return@post
                val line = field.layout ?: return@post
                val caret = line.getLineForOffset(maxOf(0, field.selectionEnd)).let { Rect(0, field.totalPaddingTop + line.getLineTop(it), field.width, field.totalPaddingTop + line.getLineBottom(it)) }
                offsetDescendantRectToMyCoords(field, caret)
                if (caret.top >= scrollY && caret.bottom <= scrollY + height) return@post
                val rect = if (field.height > height) caret else Rect(0, 0, field.width, field.height).also { offsetDescendantRectToMyCoords(field, it) }
                scrollBy(0, computeScrollDeltaToGetChildRectOnScreen(rect))
            }
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            if (staysAtStart) scrollTo(0, DialogRoom.start(parts.warning, parts.height, height))
        }

        override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect) = if (staysAtStart) 0 else super.computeScrollDeltaToGetChildRectOnScreen(rect)

        override fun requestChildFocus(child: View?, focused: View?) {
            // The keyboard's own key went on to the next field.
            if (focused !== asks.fields.firstOrNull()) staysAtStart = false
            super.requestChildFocus(child, focused)
            showField()
        }

        override fun onRequestSendAccessibilityEvent(child: View, event: AccessibilityEvent): Boolean {
            if (event.eventType == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED) staysAtStart = false
            return super.onRequestSendAccessibilityEvent(child, event)
        }

        override fun beforeTextChanged(text: CharSequence, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(text: CharSequence, start: Int, before: Int, count: Int) {
            staysAtStart = false
            showField()
        }
        override fun afterTextChanged(text: Editable) = Unit
    }

    private fun View.fit(width: Int, height: Int? = null) =
        measure(MeasureSpec.makeMeasureSpec(maxOf(0, width), MeasureSpec.EXACTLY), if (height == null) MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED) else MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))

    /** @return its foot */
    private fun View.stand(x: Int, y: Int): Int {
        layout(x, y, x + measuredWidth, y + measuredHeight)
        return y + measuredHeight
    }

    /** The title, the message and the fields, from the top down. */
    private inner class Parts(context: Context) : ViewGroup(context) {
        /** What the answers leave. */
        var most = 0
            set(value) {
                if (field == value) return
                field = value
                forceLayout()
                // It is asked with the same measures as before, and Android would take its last answer.
                roll.forceLayout()
            }
        /** On a phone's side the iPhone's field stands closer under the words, and short answers stay beside each other: else a keyboard leaves no room for both. */
        var isLow = false
            set(value) {
                if (field == value) return
                field = value
                answers.forceLayout()
                foot.forceLayout()
                forceLayout()
                roll.forceLayout()
            }
        private val overFields get() = px(if (isLow) OVER_FIELDS_LOW else OVER_FIELDS)
        /** Nothing of the card needs to scroll. */
        var isWhole = true
            private set
        /** The title says only what the main answer says: a low card over a keyboard begins under it. A site's name is who asks, and stays. */
        val warning get() = if (fields == null || title == null || message == null || asks.isTitleAnAddress) 0 else px(OVER) + titleRoll!!.measuredHeight + px(BETWEEN + OVER_LETTERS)
        /** From there to the end of the line that says who asks. */
        val whoAsks get() = (if (warning > 0) -px(OVER_LETTERS) else px(OVER)) + (if (warning > 0) message else title ?: message)!!.lineHeight

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val card = MeasureSpec.getSize(widthMeasureSpec)
            fields?.fit(card - 2 * px(AROUND_FIELDS))
            val rest = around() + (fields?.measuredHeight ?: 0)
            val room = most - rest
            // Alone it stands in the middle while it is one line.
            if (message == null) title!!.textAlignment = if (Layout.getDesiredWidth(title.text, title.paint) <= card - 2 * px(SIDE)) TEXT_ALIGNMENT_CENTER else TEXT_ALIGNMENT_VIEW_START
            for (roll in listOfNotNull(titleRoll, messageRoll)) roll.fit(card - 2 * px(SIDE))
            val (named, said) = (titleRoll?.measuredHeight ?: 0) to (messageRoll?.measuredHeight ?: 0)
            isWhole = named + said <= room
            if (!DialogRoom.scrolls(room, named, said, LINES * (message ?: title)!!.lineHeight, asks.isOneWhole)) {
                val title = DialogRoom.title(room, named, said)
                titleRoll?.fit(card - 2 * px(SIDE), title)
                messageRoll?.fit(card - 2 * px(SIDE), DialogRoom.message(room, title, said))
            }
            setMeasuredDimension(card, rest + (titleRoll?.measuredHeight ?: 0) + (messageRoll?.measuredHeight ?: 0))
        }

        /** The answers bring [MARGIN] over them. */
        private fun around() = px(OVER) + (if (titleRoll != null && messageRoll != null) px(BETWEEN) else 0) + (if (fields != null) overFields + px(UNDER_FIELDS) else px(if (messageRoll != null) AFTER else AFTER_TITLE)) - px(MARGIN)

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            var y = px(OVER)
            titleRoll?.let { y = it.stand(px(SIDE), y) + if (messageRoll != null) px(BETWEEN) else 0 }
            messageRoll?.let { y = it.stand(px(SIDE), y) }
            fields?.stand(px(AROUND_FIELDS), y + overFields)
        }
    }

    /** One answer, or two beside each other, or under each other where half of the card is too narrow for one, and at the largest text. */
    private inner class Answers(context: Context) : ViewGroup(context) {
        private var areStacked = false

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val card = MeasureSpec.getSize(widthMeasureSpec)
            val across = card - 2 * px(MARGIN)
            val half = (across - px(Spacing.s)) / 2
            areStacked = no != null && (isLargest && !parts.isLow || listOf(no, yes).any { it.paint.measureText("${it.text}") > half - 2 * px(Spacing.m) })
            // TalkBack goes from the top down.
            if (no != null) (if (areStacked) yes.id else NO_ID).let { if (no.accessibilityTraversalAfter != it) no.accessibilityTraversalAfter = it }
            for (answer in listOfNotNull(no, yes)) {
                answer.minHeight = px(ANSWER)
                answer.fit(if (no == null || areStacked) across else half)
            }
            setMeasuredDimension(card, high() + 2 * px(MARGIN))
        }

        private fun high() = no.let { if (it == null) yes.measuredHeight else if (areStacked) it.measuredHeight + px(Spacing.s) + yes.measuredHeight else maxOf(it.measuredHeight, yes.measuredHeight) }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            val y = px(MARGIN)
            val from = px(MARGIN)
            val no = no
            when {
                no == null -> yes.stand(from, y)
                areStacked -> no.stand(from, yes.stand(from, y) + px(Spacing.s))
                else -> {
                    val (first, second) = if (layoutDirection == LAYOUT_DIRECTION_RTL) yes to no else no to yes
                    first.layout(from, y, from + first.measuredWidth, y + high())
                    val next = width - px(MARGIN) - second.measuredWidth
                    second.layout(next, y, next + second.measuredWidth, y + high())
                }
            }
        }
    }

    /** One field, or two in one box with a line between them. */
    private class Fields(context: Context, private val all: List<EditText>) : LinearLayout(context) {
        private val density = resources.displayMetrics.density
        private val line = Paint()
        private val carets: List<GradientDrawable>

        init {
            orientation = VERTICAL
            setWillNotDraw(false)
            for (field in all) {
                // On its side a phone's keyboard would else cover the whole window, and with it who asks.
                field.imeOptions = field.imeOptions or EditorInfo.IME_FLAG_NO_FULLSCREEN
                field.background = null
                field.setTextStyle(TextStyle.Body)
                val side = (Spacing.l * density).roundToInt()
                field.setPaddingRelative(side, 0, side, 0)
                field.gravity = Gravity.CENTER_VERTICAL
                field.minimumHeight = (ANSWER * density).roundToInt()
                field.minHeight = field.minimumHeight
                addView(field, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }
            carets = all.map(Caret::of)
        }

        fun color(look: Look) {
            carets.forEach { it.setColor(Palette.accent[look]) }
            background = GradientDrawable().apply { setColor(MenuInk.answer[look]); cornerRadius = ANSWER / 2 * density }
            line.color = MenuInk.answerPressed[look]
            for (field in all) {
                field.setTextColor(MenuInk.words[look])
                field.setHintTextColor(MenuInk.quiet[look])
            }
        }

        override fun onDraw(canvas: Canvas) {
            for (field in all.drop(1)) canvas.drawRect(field.left + Spacing.l * density, field.top - density, field.right - Spacing.l * density, field.top.toFloat(), line)
        }
    }

    private companion object {
        /** In dp, from the iPhone's pictures: the card, around its answers, beside the words and over them, and between the parts. */
        const val WIDE = 320f
        const val WIDE_LARGEST = 366f
        const val MARGIN = 16f
        const val AROUND_FIELDS = 15f
        const val SIDE = 30f
        const val OVER = 22.7f
        const val BETWEEN = 7f
        const val AFTER = 20.4f
        const val AFTER_TITLE = 19.4f
        const val OVER_FIELDS = 16.5f
        const val OVER_FIELDS_LOW = 4.5f
        /** Of the empty part over a line's letters, which a low card does without. */
        const val OVER_LETTERS = 2f
        const val UNDER_FIELDS = 20f
        const val ANSWER = 48f
        const val OVER_ANSWER = 13f
        const val CORNER = 24f
        /** With less of the title and of the message, they scroll together with the fields. */
        const val LINES = 2
        const val PRESSED = 0xBF shl 24
    }
}
