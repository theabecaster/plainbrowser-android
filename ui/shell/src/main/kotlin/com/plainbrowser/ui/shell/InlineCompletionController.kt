package com.plainbrowser.ui.shell

import com.plainbrowser.core.browsercore.InlineCompletion

/** The field that a completion is drawn in ([AddressField]; a stand-in in tests). */
interface InlineCompletionField {
    /** Its text. */
    val written: String

    /** An input method is on its way to other letters than those that stand there ([Composing]). */
    val isComposingForeign: Boolean

    /** With nothing selected. */
    val isCaretAtEnd: Boolean

    /** The text starts at the field's edge, reads from left to right and leaves room, so that a completion after it is seen where it belongs. */
    val canDrawCompletion: Boolean

    /** Draws it after the text as if it were selected, without the caret; null draws nothing. The text itself never changes by it, so no keyboard gets out of step. */
    fun drawCompletion(suffix: String?)

    /** With the caret at its end. */
    fun replaceText(with: String)
}

/** A key that a completion answers. */
enum class InlineCompletionKey {
    /** The completion becomes text, the caret at its end. */
    Accept,

    /** It goes, and what was typed stays. */
    Dismiss,
}

/**
 * When the address field shows a completion.
 *
 * Only right after the person typed one letter at the end, or over a selection that ran to the end: never after a paste, a swiped word, dictation, a
 * deletion or a change that Plain made, and never while an input method composes other letters. One Backspace takes it away, and nothing comes back for that text
 * before the next letter. A letter that runs along it narrows it at once, before the rows of that letter arrive, so what is drawn never blinks.
 */
class InlineCompletionController(
    private val input: InlineCompletionField,
    /** What TalkBack says of a new one: the whole address that it would open. */
    private val announce: (String) -> Unit,
) {
    private var shown: InlineCompletion? = null

    /** The text after the last change, while that was a letter typed at the end: the only text that is completed. */
    private var typedText: String? = null

    /** What the text begins with after the change on its way, if that is typing at the end. */
    private var kept: String? = null

    /** The address that was said last, so narrowing and repeated rows say nothing new. */
    private var announcedKey: String? = null

    /** What a key made text, while the field still reads it: Return opens that page, and not what the text alone would mean (http, `www.`). */
    private var accepted: InlineCompletion? = null

    /**
     * The field is about to change. [from] and [to] are the selection; the range that Android reports would not do, since a keyboard that composes replaces its whole
     * word at each letter.
     */
    fun willChange(text: String, from: Int, to: Int, isKeystroke: Boolean) {
        kept = if (isKeystroke && !input.isComposingForeign && from <= to && to == text.length) text.substring(0, from) else null
    }

    /** The text changed, or Plain asks for its rows again. Returns what is still drawn. */
    fun textDidChange(): InlineCompletion? {
        val text = input.written
        val typing = kept?.let { text.startsWith(it) && isOneLetter(text, it.length) } == true
        kept = null
        if (accepted?.text != text || input.isComposingForeign) accepted = null
        if (input.isComposingForeign || (!typing && text != typedText)) {
            forget()
            return null
        }
        if (!typing) return shown
        typedText = text
        val narrowed = shown?.narrowed(text)
        if (narrowed != null && canShow) show(narrowed) else hide()
        return shown
    }

    private fun isOneLetter(text: String, from: Int) = from < text.length && text[from] != '\n' && text[from] != '\r' &&
        Character.codePointCount(text, from, text.length).let { count ->
            // A letter may bring its accents.
            count == 1 || (text.offsetByCodePoints(from, 1) until text.length).all { Character.getType(text[it]) == Character.NON_SPACING_MARK.toInt() }
        }

    private val canShow get() = !input.isComposingForeign && input.isCaretAtEnd && input.canDrawCompletion

    /** The rows for [typed] arrived, with their completion. Returns what is drawn now, so that its row can stand nearest the input. */
    fun offer(candidate: InlineCompletion?, typed: String): InlineCompletion? {
        if (input.written != typed) return shown
        if (candidate == null || typedText != typed || !canShow) {
            hide()
            return null
        }
        show(candidate)
        return candidate
    }

    /** Backspace. True when it took the completion away; the text stays. */
    fun deleteBackward(): Boolean {
        if (shown == null) return false
        // One that is out of sight does not take a key.
        val isSeen = current != null
        forget()
        return isSeen
    }

    /** True when the completion used it. */
    fun handle(key: InlineCompletionKey): Boolean {
        val completion = current ?: return false
        forget()
        if (key == InlineCompletionKey.Accept) {
            input.replaceText(completion.text)
            accepted = completion
        }
        return true
    }

    /** What is drawn, while the field still holds what it completes and it can be seen there. */
    val current: InlineCompletion?
        get() = shown?.takeIf { input.written == it.typed && canShow }

    /** Where Return goes instead of the typed text. */
    val returnTarget: InlineCompletion?
        get() = current ?: accepted?.takeIf { input.written == it.text && !input.isComposingForeign }

    /** The field can no longer draw it: narrower, or scrolled. */
    fun drawingLost() {
        if (shown != null) forget()
    }

    /** A caret put elsewhere, a selection, or an input method that starts: rows on their way for this text bring none back. */
    fun selectionDidChange() {
        if (!input.isCaretAtEnd || input.isComposingForeign) forget()
    }

    /** The field closed, was cleared, or Plain changed its text. */
    fun reset() {
        kept = null
        accepted = null
        forget()
    }

    private fun forget() {
        typedText = null
        hide()
    }

    private fun show(completion: InlineCompletion) {
        if (completion == shown) return
        shown = completion
        input.drawCompletion(completion.suffix)
        if (completion.key != announcedKey) {
            announcedKey = completion.key
            announce(completion.text)
        }
    }

    private fun hide() {
        announcedKey = null
        if (shown == null) return
        shown = null
        input.drawCompletion(null)
    }
}
