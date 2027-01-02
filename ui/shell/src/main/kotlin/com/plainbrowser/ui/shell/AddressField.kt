package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import com.plainbrowser.core.browsercore.AddressFieldIntent
import com.plainbrowser.core.browsercore.FieldText
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.InlineCompletion
import com.plainbrowser.core.browsercore.SearchSheetGeometry
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.CapsuleLine
import com.plainbrowser.ui.designsystem.SearchGround
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.followLook
import kotlin.math.roundToInt

/** What the person does in the open address field. */
internal interface AddressFieldActions {
    /** Another text stands there than before, and not by [AddressField.open]. */
    fun typed(text: String)
    /** Return. */
    fun entered(text: String)
    /** Return on what completes the text. */
    fun completed(completion: InlineCompletion)
    fun copied(address: String)
    fun closed()
    /** The microphone was tapped. */
    fun dictate()
    /** The person did something to the text, and no voice did. */
    fun changedByHand()
}

/** The field's microphone. [None] also while it waits for the field to come to rest. */
internal enum class Microphone { None, Resting, Listening }

/** The open address field (`AddressPill.swift` while it is edited): the text, its options at the trailing end, and the border. It floats over the search's card, and the pill grows into it ([morph]). */
@SuppressLint("ViewConstructor")
internal class AddressField(context: Context, private val barHeight: Int, private val actions: AddressFieldActions) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    val text = AddressText(context, ::say)
    val options = FieldOptions(context, barHeight / density.toDouble(), ::pressed)
    val rim = FocusRim(context)
    private val capsule = Capsule(context)

    /** The page's address that the field opened with. Null: it opened with none, or with a search. */
    private var openedAddress: String? = null

    /** Null for a field that opened without the page's address. */
    var intent: AddressFieldIntent? = null
        private set

    /** Plain puts the text in, as the field opens and closes. */
    private var isPlains = false
    private var isHeard = false

    private fun put(with: FieldText) {
        isPlains = true
        text.setByPlain(with.text, with.from, with.to)
        isPlains = false
    }

    init {
        id = R.id.browserFieldRow
        isClickable = true
        addView(capsule, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        // As high as the bar, and higher where large letters need it: Arabic ones do.
        capsule.minimumHeight = barHeight
        text.id = R.id.browserField
        text.minimumHeight = barHeight
        text.gravity = Gravity.CENTER_VERTICAL
        capsule.addView(text, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL))
        capsule.addView(options, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL or Gravity.END))
        capsule.addView(rim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        capsule.cuts(text, options)
        text.willChange = { start, end, length, result ->
            openedAddress?.let { opened -> intent = intent?.after(start, end, length, result, opened) }
        }
        text.changed = {
            if (!isPlains && !isHeard) actions.changedByHand()
            // A field that opens has its option from the first frame on.
            follow(animates = !isPlains)
            if (!isPlains) actions.typed("${text.text}")
        }
        // Android asks for a Return key as it goes down, as it repeats and again as it comes up: one press opens once.
        text.setOnEditorActionListener { _, action, key ->
            (action == EditorInfo.IME_ACTION_GO || (action == EditorInfo.IME_NULL && key != null)).also {
                if (it && (key == null || (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0))) enter()
            }
        }
        giveRoom()
    }

    /**
     * @param pageAddress the page's own address, while [with] is that and not a search
     * @param touched where the finger was, as a share of the width from the left
     */
    fun open(with: FieldText, pageAddress: String?, touched: Double) {
        intent = null
        openedAddress = pageAddress
        put(with)
        if (pageAddress != null) intent = if (with.text == pageAddress) AddressFieldIntent.PageAddress else AddressFieldIntent.EditAddress
        follow(animates = false)
        rim.origin = touched
    }

    /** What was typed does not stay in it: it may be private. */
    fun clear() {
        rim.setProgress(0.0, isMoving = false)
        removeCallbacks(copyAgain)
        openedAddress = null
        intent = null
        put(FieldText("", 0, 0))
        follow(animates = false)
    }

    /** What the voice has said so far, in place of what it said before. */
    fun heard(words: String) {
        isHeard = true
        text.fill(words)
        isHeard = false
    }

    private fun enter() = text.completions.returnTarget?.let(actions::completed) ?: actions.entered("${text.text}")

    // --- The options ---

    var microphone = Microphone.None
        private set
    private var isLanguageComing = false

    val showsStop get() = microphone == Microphone.Listening && FieldOption.Mic in options.shown

    fun show(microphone: Microphone, isLanguageComing: Boolean, animates: Boolean = true) {
        if (microphone == this.microphone && isLanguageComing == this.isLanguageComing) return
        this.microphone = microphone
        this.isLanguageComing = isLanguageComing
        follow(animates)
    }

    private fun follow(animates: Boolean) {
        val isUntouched = intent == AddressFieldIntent.PageAddress && text.length() > 0
        text.typingHint = if (isUntouched) context.getString(Words.string.s_type_to_search_or_go_to_another_address_dc897c1a) else null
        val listens = microphone == Microphone.Listening
        val turns = options.showMicrophone(listens, isLanguageComing, animates)
        val next = listOfNotNull(when {
            // It keeps its place whatever stands in the field: an open microphone always has its stop button.
            listens -> FieldOption.Mic
            isUntouched -> FieldOption.Copy
            text.length() > 0 -> FieldOption.Clear
            microphone == Microphone.Resting -> FieldOption.Mic
            else -> null
        })
        if (next == options.shown) return
        if (isUntouched) options.showCopied(false, animates = false)
        options.show(next, animates, turns)
        giveRoom()
    }

    private fun giveRoom() {
        val side = (Spacing.l * density).roundToInt()
        text.setPaddingRelative((START * density).roundToInt() - text.markTrim, 0, maxOf(side, options.room), 0)
    }

    private companion object {
        /** From the field's end to its text, in dp. */
        const val START = Spacing.l + Spacing.xs
    }

    private val copyAgain = Runnable { options.showCopied(false, animates = true) }

    private fun pressed(option: FieldOption) {
        when (option) {
            FieldOption.Copy -> {
                actions.copied(openedAddress ?: return)
                options.showCopied(true, animates = true)
                say(context.getString(Words.string.s_copied_8d525e5f))
                removeCallbacks(copyAgain)
                postDelayed(copyAgain, FixedChoices.copiedConfirmation.inWholeMilliseconds)
            }
            FieldOption.Clear -> {
                if (intent != null) intent = AddressFieldIntent.NewQuery
                text.fill("")
            }
            FieldOption.Mic -> actions.dictate()
        }
    }

    // --- TalkBack ---

    /** Out of sight and read aloud when its words change: Android has no other way left for a word that no view shows. */
    private val voice = View(context).also {
        it.accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_ASSERTIVE
        addView(it, LayoutParams(1, 1))
    }

    fun say(words: String) {
        voice.contentDescription = words
        voice.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
    }

    // --- On its way ---

    /** On its way out it is there for nobody. */
    var isLeaving = false
        set(value) {
            field = value
            importantForAccessibility = if (value) IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else IMPORTANT_FOR_ACCESSIBILITY_AUTO
            descendantFocusability = if (value) FOCUS_BLOCK_DESCENDANTS else FOCUS_BEFORE_DESCENDANTS
        }

    /** Laid out open and drawn narrower on its way: past the end of its ground is the card. What is drawn is the field's from the first frame. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (isLeaving || event.actionMasked == MotionEvent.ACTION_DOWN && !capsule.reaches(event.x)) return false
        return super.dispatchTouchEvent(event)
    }

    /**
     * It is laid out as the open field. On the way from the pill it moves, and its ground is drawn at the size between: never a scale, for the ends stay round.
     * The letters come once the site's name has gone.
     *
     * @param rest the resting pill, in the pixels of this view's parent
     * @param isMoving a motion runs. Its first frame still stands at an end of the way, so the place does not tell.
     */
    fun morph(progress: Double, rest: RectF, isMoving: Boolean = false) {
        if (width == 0) return
        fun between(rest: Float, open: Int) = SearchSheetGeometry.between(rest.toDouble(), open.toDouble(), progress).toFloat()
        translationX = between(rest.left, left) - left
        translationY = between(rest.top, top) - top
        val wide = between(rest.width(), width)
        val high = between(rest.height(), height)
        // On its way out it lies under the site's name, which is back at once: the letters would run under it.
        capsule.show(wide, high, if (isLeaving) 1.0 else 1 - SearchSheetGeometry.hostAlpha(progress))
        rim.setSize(wide, high)
        rim.setProgress(progress, isMoving)
        val letters = if (isLeaving) 0f else SearchSheetGeometry.fieldAlpha(progress).toFloat()
        text.alpha = letters
        options.alpha = letters
    }

    private var escapes = false

    /** Android's own text field never hears of Escape: it gives the keys away as the key goes down, and the end of the key then comes to nobody. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_ESCAPE) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount == 0) escapes = !text.takesEscape(event)
        } else if (escapes) {
            escapes = false
            if (!event.isCanceled) actions.closed()
        }
        return true
    }

    private class Capsule(context: Context) : FrameLayout(context) {
        private val ground = Paint(Paint.ANTI_ALIAS_FLAG)
        private var wide = 0f
        private var high = 0f
        private var share = 1.0
        private val shape = CapsuleLine()
        private var cut = emptyArray<View>()

        private var isSmaller = false

        fun reaches(x: Float) = !isSmaller || x < wide

        /** The ground with its round ends, as each of what lies on it sees it. */
        private val edge = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) =
                outline.setRoundRect(-view.left, -view.top, wide.roundToInt() - view.left, high.roundToInt() - view.top, high / 2)
        }

        /** These keep their place while the ground is smaller, and never show past its ends. */
        fun cuts(vararg views: View) {
            cut = arrayOf<View>(*views)
            for (view in cut) view.outlineProvider = edge
        }

        fun show(width: Float, height: Float, share: Double) {
            if (width == wide && height == high && share == this.share) return
            if (width != wide || height != high) shape.fit(width, height)
            wide = width
            high = height
            this.share = share
            isSmaller = width != this.width.toFloat() || height != this.height.toFloat()
            for (view in cut) {
                view.clipToOutline = isSmaller
                view.invalidateOutline()
            }
            invalidate()
        }

        init {
            setWillNotDraw(false)
            followLook {
                ground.color = SearchGround.field[it]
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            val whole = ground.alpha
            ground.alpha = (whole * share).roundToInt()
            canvas.drawPath(shape.path, ground)
            ground.alpha = whole
        }
    }
}
