package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsAnimation
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import com.plainbrowser.core.browsercore.ChromeGeometry
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.findSaidAfter
import com.plainbrowser.core.browsercore.findWaitsForKeyboard
import com.plainbrowser.engine.web.Found
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.BarButton
import com.plainbrowser.ui.designsystem.BarInk
import com.plainbrowser.ui.designsystem.Caret
import com.plainbrowser.ui.designsystem.ChromeScrim
import com.plainbrowser.ui.designsystem.GlassView
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.KeyboardMove
import com.plainbrowser.ui.designsystem.LargeLabelled
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PlainColor
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.followLook
import com.plainbrowser.ui.designsystem.isPrivateLook
import com.plainbrowser.ui.designsystem.setTextStyle
import kotlin.math.roundToInt

internal interface FindBarActions {
    fun typed(words: String)
    fun step(isForward: Boolean)
    fun closed()
    /** The keyboard, and the bar with it, stands still. */
    fun rests()
}

/** Find on Page's bar, in the iPhone's places: Close, the field with the count, and Find Previous with Find Next, each on glass of its own. It goes up and down with the keyboard. */
@SuppressLint("ViewConstructor")
internal class FindBar(context: Context, private val actions: FindBarActions) : ViewGroup(context) {
    private val density = resources.displayMetrics.density
    private val scrim = ChromeScrim(context, FixedChoices.chromeGlowFeather, FixedChoices.chromeGlowInset, FixedChoices.chromeGlowOpacity)
    private val glass = GlassView(context).apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    val text: EditText = FindText(context)
    private val count = TextView(context)
    private val signSide = GlyphSize.Suggestion.pixels(context)
    private val sign = ImageView(context).apply {
        setImageDrawable(Glyph.Search.load(context, GlyphSize.Suggestion))
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val close = button(Glyph.Close, GlyphSize.FindClose, BarInk.glyph, Words.string.s_close_7d9eb7ac, R.id.findClose) { actions.closed() }
    private val cross = button(Glyph.Dismiss, GlyphSize.FindCross, Palette.textTertiary, Words.string.s_clear_text_b0470df9, R.id.findClear) { text.setText("") }
    private val previous = button(Glyph.FindPrevious, GlyphSize.FindStep, Palette.placeholderInk, Words.string.s_find_previous_bf0e5179, R.id.findPrevious) { actions.step(isForward = false) }
    private val next = button(Glyph.Expand, GlyphSize.FindStep, Palette.placeholderInk, Words.string.s_find_next_664d6cdf, R.id.findNext) { actions.step(isForward = true) }
    private val buttons = listOf(close, cross, previous, next)
    /** Out of sight, and read aloud when its words change: the count that one sees changes with every letter. */
    private val voice = View(context).apply { accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }
    private var isPlains = false
    private var sought = ""

    val words get() = "${text.text}"

    var isOverDark
        get() = glass.isOverDark
        set(value) { glass.isOverDark = value }

    private fun button(glyph: Glyph, size: GlyphSize, ink: PlainColor, name: Int, id: Int, press: () -> Unit) = BarButton(context, glyph, size, context.getString(name), ink).also {
        it.id = id
        it.setOnClickListener { press() }
    }

    init {
        id = R.id.findBar
        // The glass has its shadow beyond it.
        clipChildren = false
        visibility = GONE
        // What falls between its parts is not the page's.
        isClickable = true
        isFocusable = false
        text.id = R.id.findField
        count.id = R.id.findCount
        count.setTextStyle(TextStyle.Body)
        count.maxLines = 1
        count.gravity = Gravity.CENTER_VERTICAL
        count.fontFeatureSettings = "tnum"
        for (view in listOf(scrim, glass, close, sign, text, count, cross, previous, next, voice)) addView(view)
        followLook {
            count.setTextColor(Palette.placeholderInk[it])
            sign.setColorFilter(BarInk.glyph[it])
        }
        text.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable) {
                showCross()
                // The same words pasted over themselves are no other search.
                if ("$s" == sought) return
                sought = "$s"
                if (!isPlains) { asks(); actions.typed("$s") }
            }
        })
        // Android asks for a Return key as it goes down, as it repeats and again as it comes up: each press goes on once.
        text.setOnEditorActionListener { _, action, key ->
            (action == EditorInfo.IME_ACTION_SEARCH || (action == EditorInfo.IME_NULL && key != null)).also {
                if (it && (key == null || key.action == KeyEvent.ACTION_DOWN)) actions.step(isForward = key?.isShiftPressed != true)
            }
        }
        setWindowInsetsAnimationCallback(Keyboard())
        previous.isEnabled = false
        next.isEnabled = false
        cross.visibility = INVISIBLE
    }

    /** @param words of before: one goes on typing at their end, as on the iPhone */
    fun open(words: String) {
        // One that still leaves has the count of the opening before.
        clear()
        put(words)
        text.setSelection(text.length())
        removeCallbacks(stands)
        ride.end()
        translationY = 0f
        hadKeyboard = false
        isPutAway = false
        isLeaving = false
        visibility = VISIBLE
    }

    /** What was sought does not stay in it: it may be private. */
    fun clear() {
        put("")
        show(null)
        voice.contentDescription = null
    }

    private fun put(words: String) {
        isPlains = true
        text.setText(words)
        isPlains = false
    }

    private var hadKeyboard = false
    /** As on the iPhone the count and the cross go with the keyboard. Beside keys of its own a phone shows none, and they stay. */
    private var isPutAway = false
        set(value) {
            if (field == value) return
            field = value
            showCross()
            requestLayout()
        }

    /** @param hasKeyboard a floating one too, which takes no room */
    fun told(hasKeyboard: Boolean) {
        if (hasKeyboard) hadKeyboard = true
        isPutAway = hadKeyboard && !hasKeyboard
    }

    private fun showCross() {
        val now = if (isPutAway || text.length() == 0) INVISIBLE else VISIBLE
        if (cross.visibility == now) return
        cross.visibility = now
        // The words have its room without it.
        requestLayout()
    }

    /** On its way out it is there for nobody. */
    var isLeaving = false
        set(value) {
            field = value
            importantForAccessibility = if (value) IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else IMPORTANT_FOR_ACCESSIBILITY_AUTO
            descendantFocusability = if (value) FOCUS_BLOCK_DESCENDANTS else FOCUS_BEFORE_DESCENDANTS
            if (value) removeCallbacks(says)
        }

    override fun dispatchTouchEvent(event: MotionEvent) = !isLeaving && super.dispatchTouchEvent(event)

    /** How much of it is there, from 0 to 1. */
    fun fade(share: Float) {
        scrim.alpha = share
        glass.ink = share
        glass.edgeInk = share
        text.alpha = share
        count.alpha = share
        sign.alpha = share
        for (button in buttons) button.alpha = share
    }

    // --- The count ---

    /** Other words: that the ones before were not there says nothing of them. A number stays until the next, or it would blink with every letter. */
    private fun asks() {
        removeCallbacks(says)
        if (!next.isEnabled) show(null)
    }

    /** @param found null: nothing is sought */
    fun show(found: Found?) {
        val isThere = found != null && found.of > 0
        previous.isEnabled = isThere
        next.isEnabled = isThere
        val now = if (found == null) "" else if (isThere) context.getString(Words.string.s_of_e82419ef, found.at, found.of) else context.getString(Words.string.s_no_matches_2df01a03)
        if (now != "${count.text}") {
            count.text = now
            // The one before is not to be found there any more.
            voice.contentDescription = null
            requestLayout()
        }
        removeCallbacks(says)
        if (now.isNotEmpty() && !isLeaving) postDelayed(says, FixedChoices.findSaidAfter.inWholeMilliseconds)
    }

    private val says = Runnable {
        voice.contentDescription = count.text
        voice.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
    }

    /** The button under a finger, for the large label. */
    fun labelledAt(x: Float, y: Float): LargeLabelled? = buttons.firstOrNull { it.visibility == VISIBLE && x >= it.left && x < it.right && y >= it.top && y < it.bottom }?.large

    // --- Its place ---

    /** From the window's side to the field's end, where the buttons begin. */
    private fun fieldEnd(wide: Int) = wide - px(SIDE + STEPS + Spacing.s)
    private val fieldStart = px(SIDE + CLOSE + Spacing.s)
    private fun wordsStart() = fieldStart + if (sign.visibility == VISIBLE) px(SIGN) + signSide + px(Spacing.s) else px(Spacing.l)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wide = MeasureSpec.getSize(widthMeasureSpec)
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        count.measure(free, free)
        val end = fieldEnd(wide) - px(COUNT_END)
        // By the width alone: a sign that went as the count comes would move the words.
        val usual = count.paint.measureText(context.getString(Words.string.s_of_e82419ef, 88, 88)).roundToInt()
        sign.visibility = if (end - fieldStart - px(SIGN) - signSide - px(Spacing.s) >= usual + px(Spacing.s) + px(LEAST)) VISIBLE else INVISIBLE
        val start = wordsStart()
        val room = FindRoom((if (isPutAway) fieldEnd(wide) else end) - start, if (isPutAway) 0 else count.measuredWidth, px(Spacing.s), px(LEAST))
        count.visibility = if (room.showsCount) VISIBLE else INVISIBLE
        text.measure(MeasureSpec.makeMeasureSpec(maxOf(0, minOf(room.words, fieldEnd(wide) - px(if (cross.visibility == VISIBLE) SLOT else Spacing.l) - start)), MeasureSpec.EXACTLY), free)
        // As high as the bar, and higher where large letters need it.
        setMeasuredDimension(wide, maxOf(px(ChromeGeometry.barHeight.toFloat()), text.measuredHeight, if (room.showsCount) count.measuredHeight else 0))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val (wide, high) = r - l to b - t
        val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
        fun left(start: Int, width: Int) = if (isRtl) wide - start - width else start
        fun put(view: View, start: Int, width: Int) {
            view.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(high, MeasureSpec.EXACTLY))
            left(start, width).let { view.layout(it, 0, it + width, high) }
        }
        /** @param at where its glyph stands from the start, which need not be the middle of what a finger may take */
        fun put(button: BarButton, start: Int, at: Float) {
            put(button, start, px(SLOT))
            button.glyphX = (if (isRtl) SLOT - at else at) * density
        }
        fun piece(start: Int, width: Int) = left(start, width).let { RectF(it.toFloat(), 0f, (it + width).toFloat(), high.toFloat()) }
        val end = fieldEnd(wide)
        val pieces = listOf(piece(px(SIDE), px(CLOSE)), piece(fieldStart, end - fieldStart), piece(end + px(Spacing.s), px(STEPS)))
        val reach = scrim.reach
        scrim.layout(-reach, -reach, wide + reach, high + reach)
        scrim.shapes = pieces.map { RectF(it).apply { offset(reach.toFloat(), reach.toFloat()) } }
        put(glass, 0, wide)
        glass.shapes = pieces
        put(close, px(SIDE), SLOT / 2)
        put(cross, end - px(SLOT), SLOT - CROSS)
        // Each has half of its glass, and a finger's room reaches past that on the outer side.
        put(previous, end, Spacing.s + STEPS / 4)
        put(next, end + px(SLOT), Spacing.s + STEPS * 3 / 4 - SLOT)
        put(sign, fieldStart + px(SIGN), signSide)
        put(text, wordsStart(), text.measuredWidth)
        val own = count.measuredWidth
        put(count, end - px(COUNT_END) - own, own)
        voice.layout(0, 0, 1, 1)
    }

    private fun px(dp: Float) = (dp * density).roundToInt()

    // --- The keyboard ---

    private val ride = KeyboardMove<WindowInsetsAnimation>()
    val isRiding get() = ride.isMoving

    /** A move that was called off before its first frame has no end. */
    private val stands = Runnable {
        ride.end()
        translationY = 0f
        actions.rests()
    }

    /** From where it stood to its new place, which the layout before the first frame has found. */
    private inner class Keyboard : WindowInsetsAnimation.Callback(DISPATCH_MODE_STOP) {
        override fun onPrepare(animation: WindowInsetsAnimation) {
            if (animation.typeMask and WindowInsets.Type.ime() == 0 || visibility != VISIBLE) return
            ride.begins(animation, y)
            removeCallbacks(stands)
            postDelayed(stands, FixedChoices.findWaitsForKeyboard.inWholeMilliseconds)
        }

        override fun onStart(animation: WindowInsetsAnimation, bounds: WindowInsetsAnimation.Bounds): WindowInsetsAnimation.Bounds {
            if (animation.typeMask and WindowInsets.Type.ime() != 0) removeCallbacks(stands)
            ride.starts(animation, top.toFloat())
            goes(listOf(animation)) { 0f }
            return bounds
        }

        override fun onProgress(insets: WindowInsets, running: MutableList<WindowInsetsAnimation>): WindowInsets {
            goes(running) { it.interpolatedFraction }
            return insets
        }

        private fun goes(running: List<WindowInsetsAnimation>, share: (WindowInsetsAnimation) -> Float) { ride.at(running, share)?.let { translationY = it - top } }

        override fun onEnd(animation: WindowInsetsAnimation) {
            if (!ride.ends(animation)) return
            translationY = 0f
            actions.rests()
        }
    }

    // --- The keys ---

    private var escapes = false

    /** Android's own text field gives the keys away as Escape goes down, and the end of the key then comes to nobody. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_ESCAPE) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN) escapes = true
        else if (escapes) {
            escapes = false
            if (!event.isCanceled) actions.closed()
        }
        return true
    }

    private companion object {
        /** In dp, measured on the iPhone: the glass from the window's side, Close, and the two steps together. */
        const val SIDE = 16f
        const val CLOSE = 48f
        const val STEPS = 80f
        /** In the field: its sign from the start, and from the end the middle of the cross and where the count ends. */
        const val SIGN = 14f
        const val CROSS = 25f
        const val COUNT_END = 37f
        /** As wide as a finger needs a button, and what the words keep beside the count. */
        const val SLOT = 48f
        const val LEAST = 48f
    }
}

@SuppressLint("ViewConstructor", "AppCompatCustomView")
private class FindText(context: Context) : EditText(context) {
    private val caret = GradientDrawable().apply {
        val wide = (Caret.WIDTH * resources.displayMetrics.density).roundToInt()
        setSize(wide, 0)
        cornerRadius = wide / 2f
    }

    init {
        background = null
        setPadding(0, 0, 0, 0)
        gravity = Gravity.CENTER_VERTICAL
        setTextStyle(TextStyle.Body)
        val beyond = maxOf(0, (Caret.HEIGHT * textSize).roundToInt() - paint.fontMetricsInt.run { descent - ascent })
        caret.setPadding(0, beyond / 2, 0, beyond - beyond / 2)
        textCursorDrawable = caret
        // What is sought stands in the page as it does, and no keyboard corrects it.
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_FILTER or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or (if (context.isPrivateLook) EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING else 0)
        hint = context.getString(Words.string.s_find_822b2ae4)
        ellipsize = TextUtils.TruncateAt.END
        // Else a hint in Latin letters stands at the left of a mirrored layout.
        textAlignment = TEXT_ALIGNMENT_VIEW_START
        followLook {
            setTextColor(Palette.textPrimary[it])
            setHintTextColor(Palette.placeholderInk[it])
            caret.setColor(Palette.textPrimary[it])
        }
    }

    override fun getAutofillType() = AUTOFILL_TYPE_NONE
}
