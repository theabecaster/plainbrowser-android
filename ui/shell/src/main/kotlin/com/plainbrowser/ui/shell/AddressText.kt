package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.Layout
import android.text.TextUtils
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.BarInk
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.followLook
import com.plainbrowser.ui.designsystem.isPrivateLook
import com.plainbrowser.ui.designsystem.setTextStyle
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The address as one types it. A completion is drawn after it and is no text: the keyboard, a clip, AutoFill and a saved state never get it, and a keyboard that
 * composes is never out of step with the field.
 */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
internal class AddressText(context: Context, announce: (String) -> Unit) : EditText(context), InlineCompletionField {
    // The view's own constructor calls some of what is overridden here, before there is a value.
    private var isMade = false
    private val words = context.getString(Words.string.s_search_or_enter_address_2384f43d)
    private val keyboards = context.getSystemService(InputMethodManager::class.java)
    private val ground = Paint()

    val completions = InlineCompletionController(this, announce)

    /** The text changes: this part of a text that was so long was replaced, and what it is now. */
    var willChange: ((start: Int, end: Int, length: Int, result: String) -> Unit)? = null
    var changed: (() -> Unit)? = null

    private var isPlains = false
    private var isPasting = false
    private var suffix: String? = null

    /** What is drawn after the text, for the tests. */
    val drawnCompletion get() = suffix

    /** The private mark before the text, always there. Its box is wider than the iPhone's symbol, by [markTrim] at each side. */
    private val mark = if (context.isPrivateLook) Glyph.PrivateMark.load(context, GlyphSize.inline(TextStyle.Body)) else null
    private val markSide = GlyphSize.inline(TextStyle.Body).pixels(context)
    val markTrim = if (mark == null) 0 else (markSide * 0.1f).roundToInt()

    private val caret = GradientDrawable().apply {
        val wide = (CARET_WIDTH * resources.displayMetrics.density).roundToInt()
        setSize(wide, 0)
        cornerRadius = wide / 2f
    }

    init {
        background = null
        mark?.setBounds(0, 0, markSide, markSide)
        setCompoundDrawablesRelative(mark, null, null, null)
        compoundDrawablePadding = (Spacing.m * resources.displayMetrics.density).roundToInt() - markTrim
        setTextStyle(TextStyle.Body)
        // Android draws it from the line's top to its bottom, and beyond both by its padding.
        val beyond = maxOf(0, (CARET_HEIGHT * textSize).roundToInt() - paint.fontMetricsInt.run { descent - ascent })
        caret.setPadding(0, beyond / 2, 0, beyond - beyond / 2)
        textCursorDrawable = caret
        // One line that scrolls. It must come before the listeners: it sets the text again.
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_FULLSCREEN or (if (context.isPrivateLook) EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING else 0)
        contentDescription = context.getString(if (context.isPrivateLook) Words.string.s_private_address_ff9114d3 else Words.string.s_address_56ef8f20)
        hint = words
        // Else a hint in Latin letters stands at the left of a mirrored layout, and the caret at the right.
        textAlignment = TEXT_ALIGNMENT_VIEW_START
        followLook {
            setTextColor(Palette.ink[it])
            setHintTextColor(Palette.placeholderInk[it])
            mark?.setTint(BarInk.privateMark[it])
            caret.setColor(Palette.accent[it])
            // The selection's look, lightly: the drawn part reads as selected, as in Safari.
            ground.color = Palette.accent[it]
            ground.alpha = (255 * FixedChoices.inlineCompletionHighlightAlpha).toInt()
        }
        // And what AutoFill is told of the window for another field leaves it out.
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        isMade = true
        addTextChangedListener(Changes())
    }

    // An address is nothing that AutoFill could know, in either mode, and "not important" is not enough (docs/decisions.md, "Launch").
    override fun getAutofillType() = AUTOFILL_TYPE_NONE

    /** As the field opens and closes: nothing is completed for it, and Undo does not go back past it. Android starts the keyboard anew with it. */
    fun setByPlain(with: String, from: Int, to: Int) {
        isPlains = true
        setText(with)
        setSelection(from.coerceIn(0, with.length), to.coerceIn(0, with.length))
        isPlains = false
        completions.reset()
    }

    /**
     * While the keyboard is up, for a completion, Clear, and a suggestion that fills the field. An edit and no `setText`: that gives the keyboard a new connection,
     * and Android drops a key that still comes over the old one, a Return that follows at once above all. Undo brings the text of before back.
     */
    fun fill(with: String) {
        completions.reset()
        clearComposingText()
        isPlains = true
        text.replace(0, length(), with)
        setSelection(length())
        isPlains = false
    }

    private inner class Changes : TextWatcher {
        override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
            completions.willChange("$s", minOf(selectionStart, selectionEnd), maxOf(selectionStart, selectionEnd), isKeystroke = !isPlains && !isPasting)
            before = "$s"
            from = start
            until = start + count
        }

        private var before = ""
        private var from = 0
        private var until = 0

        override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
            if (this.before != "$s") narrow(this.before, "$s")
        }

        /** A keyboard that composes replaces its whole word at each letter: only what became another one counts as replaced. */
        private fun narrow(old: String, new: String) {
            val rest = old.length - until
            val newEnd = new.length - rest
            while (from < until && from < newEnd && old[from] == new[from]) from++
            willChange?.invoke(from, until, old.length, new)
        }

        override fun afterTextChanged(s: Editable) {
            val _ = completions.textDidChange()
            changed?.invoke()
        }
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        if (isMade) completions.selectionDidChange()
    }

    override fun onTextContextMenuItem(id: Int): Boolean {
        isPasting = true
        return super.onTextContextMenuItem(id).also { isPasting = false }
    }

    // --- The completion ---

    override val written get() = "$text"

    private val composing: IntRange?
        get() = BaseInputConnection.getComposingSpanStart(text).takeIf { it >= 0 }?.let { it until BaseInputConnection.getComposingSpanEnd(text) }

    override val isComposingForeign: Boolean
        get() {
            val span = composing ?: return false
            return Composing.isForeign(text.substring(span.first, span.last + 1), Composing.scriptOf(keyboards.currentInputMethodSubtype?.languageTag))
        }

    override val isCaretAtEnd get() = selectionStart == length() && selectionEnd == length()

    override val canDrawCompletion: Boolean
        get() {
            val lines = layout ?: return false
            if (length() == 0 || scrollX != 0 || lines.getParagraphDirection(0) != Layout.DIR_LEFT_TO_RIGHT) return false
            // The layout may still be the one of the letter before.
            val end = paint.measureText(text, 0, length())
            return end > 0 && end + textSize <= width - compoundPaddingLeft - compoundPaddingRight + 0.5f && abs(lines.getLineLeft(0)) <= FixedChoices.inlineCompletionEdgeSlack * resources.displayMetrics.density
        }

    override fun drawCompletion(suffix: String?) {
        if (suffix == this.suffix) return
        this.suffix = suffix
        // It reads as selected, and a selection has no caret.
        isCursorVisible = suffix == null
        invalidate()
    }

    override fun replaceText(with: String) = fill(with)

    private val line = Rect()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val suffix = suffix ?: return
        if (completions.current == null) return
        val lines = layout ?: return
        val from = compoundPaddingLeft + lines.getPrimaryHorizontal(length())
        val room = width - compoundPaddingRight - from
        // Cut with dots, never silently: an address cut off looks finished.
        val shown = TextUtils.ellipsize(suffix, paint, room, TextUtils.TruncateAt.END)
        val base = getLineBounds(0, line)
        paint.color = currentTextColor
        canvas.drawRect(from, (base + paint.ascent()), from + paint.measureText(shown, 0, shown.length), base + paint.descent(), ground)
        canvas.drawText(shown, 0, shown.length, from, base.toFloat(), paint)
    }

    // --- The hint ---

    /** Android cuts the hint of a field that takes keys at the edge, without dots. */
    private fun fitHint(width: Int) {
        val room = width - compoundPaddingLeft - compoundPaddingRight
        if (room <= 0) return
        val fitting = TextUtils.ellipsize(words, paint, room.toFloat(), TextUtils.TruncateAt.END)
        if ("$fitting" != "$hint") hint = fitting
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        fitHint(MeasureSpec.getSize(widthMeasureSpec))
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (suffix != null && !canDrawCompletion) completions.drawingLost()
    }

    /** TalkBack says the whole hint. */
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.hintText = typingHint ?: words
        if (length() == 0) info.text = words
    }

    /** What typing does, while the page's address stands in the field. */
    var typingHint: String? = null

    // --- The keys ---

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val connection = super.onCreateInputConnection(outAttrs) ?: return null
        return Keys(connection)
    }

    /**
     * The keyboard believes that a letter went, and hears only of a caret that moved: the last letter goes and comes back. (A new connection would lose the key
     * that follows.)
     */
    private fun tellTheKeyboard() {
        val at = length() - 1
        if (at < 0) return
        val last = text.substring(at)
        clearComposingText()
        isPlains = true
        text.delete(at, at + 1)
        text.append(last)
        isPlains = false
    }

    private inner class Keys(target: InputConnection) : InputConnectionWrapper(target, false) {
        private var batches = 0
        private var isOutOfStep = false

        override fun beginBatchEdit() = super.beginBatchEdit().also { batches++ }

        override fun endBatchEdit() = super.endBatchEdit().also {
            if (batches > 0) batches--
            catchUp()
        }

        /** What changes within the keyboard's own batch and is then as before, it never hears of. */
        private fun catchUp() {
            if (!isOutOfStep || batches > 0) return
            isOutOfStep = false
            tellTheKeyboard()
        }

        /** True when a Backspace took the completion alone. */
        private fun takesBackspace() = completions.deleteBackward().also {
            if (it) isOutOfStep = true
            catchUp()
        }

        /** What the keyboard believes to compose, while the field has another word there: its end is that of the text. */
        private var apart: WordApart? = null

        /** The keyboard has heard of the field's text: what it sends next is meant for that. */
        private fun joins() { apart = null }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            joins()
            return (beforeLength > 0 && afterLength == 0 && takesBackspace()) || super.deleteSurroundingText(beforeLength, afterLength)
        }

        override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
            joins()
            return (beforeLength > 0 && afterLength == 0 && takesBackspace()) || super.deleteSurroundingTextInCodePoints(beforeLength, afterLength)
        }

        override fun setComposingRegion(start: Int, end: Int): Boolean {
            joins()
            return super.setComposingRegion(start, end)
        }

        override fun finishComposingText(): Boolean {
            joins()
            return super.finishComposingText()
        }

        override fun setComposingText(text: CharSequence, newCursorPosition: Int) = put(text, newCursorPosition) { super.setComposingText(it, newCursorPosition) }

        override fun commitText(text: CharSequence, newCursorPosition: Int) = put(text, newCursorPosition) { super.commitText(it, newCursorPosition) }.also { joins() }

        /** A keyboard that composes sends its word again at each letter, and without the last one for a Backspace. */
        private fun put(text: CharSequence, cursor: Int, send: (CharSequence) -> Boolean): Boolean {
            val word = apart?.takeIf { cursor == 1 && isCaretAtEnd && written.endsWith(it.ours) }
                ?: composing?.let { written.substring(it.first, it.last + 1) }?.let { WordApart(it, it) }
                ?: return send(text)
            if (text.length < word.theirs.length && word.theirs.startsWith("$text") && takesBackspace()) {
                apart = WordApart("$text", word.ours).takeIf { text.isNotEmpty() }
                return true
            }
            if (apart == null) return send(text)
            val next = word.next("$text").also { apart = it } ?: return send(text)
            super.beginBatchEdit()
            super.setComposingRegion(length() - word.ours.length, length())
            // A word that is gone is composed no more, and what is left of ours stays.
            val isDone = send(next.ours)
            if (next.theirs.isEmpty()) finishComposingText()
            super.endBatchEdit()
            return isDone
        }
    }

    /** The key that the completion took: its end is the completion's too. */
    private var taken = KeyEvent.KEYCODE_UNKNOWN

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_UP && event.keyCode == taken) {
            taken = KeyEvent.KEYCODE_UNKNOWN
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && takes(event)) {
            taken = event.keyCode
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** The first one ends what a keyboard still composes in other letters, where the keyboard did not take it itself, or takes the completion away. */
    fun takesEscape(event: KeyEvent): Boolean {
        if (!isComposingForeign) return takes(event)
        BaseInputConnection.removeComposingSpans(text)
        keyboards.restartInput(this)
        return true
    }

    private fun takes(event: KeyEvent): Boolean {
        // Every key is the input method's while it composes other letters.
        if (isComposingForeign) return false
        val isPlain = event.hasNoModifiers()
        val key = when (event.keyCode) {
            KeyEvent.KEYCODE_DEL -> return isPlain && completions.deleteBackward()
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MOVE_END -> InlineCompletionKey.Accept.takeIf { isPlain || event.hasModifiers(KeyEvent.META_CTRL_ON) }
            KeyEvent.KEYCODE_TAB -> InlineCompletionKey.Accept.takeIf { isPlain }
            KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_FORWARD_DEL -> InlineCompletionKey.Dismiss.takeIf { isPlain }
            else -> null
        }
        return key != null && completions.handle(key)
    }

    override fun onConfigurationChanged(newConfig: Configuration?) {
        super.onConfigurationChanged(newConfig)
        requestLayout()
    }

    /** The iPhone's caret, measured on its pictures. */
    private companion object {
        /** In dp. */
        const val CARET_WIDTH = 2f
        /** Of the text's size: 22 points at 17, 30 at 23. */
        const val CARET_HEIGHT = 1.29f
    }
}
