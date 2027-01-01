package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.core.browsercore.characters
import kotlin.time.Duration

/**
 * What a toast says: one short message, with at most one button (docs/plan/03, 2.9.8). Two toasts with the same words are two toasts.
 *
 * @property text the message; empty where the button says it all (the switcher's "Reopen Tab")
 * @property name the thing [text] names ("notes.zip" in "notes.zip downloaded"): a line of its own where the sentence takes more than one, cut in its
 *   middle if it must be. [text] is one sentence of the strings, so a language puts the name where its grammar wants it.
 * @property shorter said in place of [text] where that takes more than two lines
 * @property menu more choices behind a long press on the button; TalkBack gets them as actions
 * @property haptic of what it reports: it is felt as the toast comes on screen
 * @property id what it is about: a toast takes the place of one with the same id, and [PaperToastView.remove] finds it
 * @property announcement what TalkBack says, where that is not [text]
 * @property takesOnlyItsButton it tells about something else on screen and is in nobody's way: around its button the page is under the finger
 * @property hangsUnderBar it hangs under a bar at the top and grows downward
 * @property swiped it was swiped away
 * @property ended it is no longer what the toast says, whoever ended it
 */
class Toast(
    val text: String,
    val name: String? = null,
    val shorter: String? = null,
    val button: Button? = null,
    val menu: List<Choice> = emptyList(),
    val haptic: HapticKind? = null,
    val stay: Stay = Stay.Timed(),
    val id: String? = null,
    val announcement: String? = null,
    val takesOnlyItsButton: Boolean = false,
    val hangsUnderBar: Boolean = false,
    val swiped: (() -> Unit)? = null,
    val ended: (() -> Unit)? = null,
    val action: (() -> Unit)? = null,
) {
    init { require(menu.size <= MOST_CHOICES) { "A toast's menu has ${menu.size} choices" } }

    sealed interface Stay {
        /** Gone by itself after this long. */
        data class Timed(val duration: Duration = FixedChoices.toastDuration) : Stay
        /** Gone at this moment of `System.nanoTime`, for one that goes on in another place: the phone's wish for a longer time is in it already. */
        data class Until(val end: Long) : Stay
        /** Up until the person touches it (a closed account). */
        data object UntilTouched : Stay
        /** Up while the work it names goes on, until [PaperToastView.remove] or its result. */
        data object WhileWorking : Stay
    }

    /**
     * @property spoken what TalkBack says for it, where that is not [title]
     * @property identifier how a test finds it
     */
    class Button(val title: String, val symbol: Glyph? = null, val spoken: String? = null, val identifier: String = "toastButton")

    class Choice(val title: String, val symbol: Glyph? = null, val subtitle: String? = null, val identifier: String? = null, val action: () -> Unit)

    internal val stays get() = stay == Stay.UntilTouched || stay == Stay.WhileWorking

    companion object {
        /** As many as [ToastButton] has names for. */
        internal const val MOST_CHOICES = 4

        /**
         * A sentence that also stands in running text, as a toast says it: one sentence has no full stop, two keep theirs. For fixed wording, not
         * for a line that may end with a name.
         */
        fun line(sentence: String): String {
            val rest = sentence.removeSuffix(".")
            return if (rest.any { it in ".?!" }) sentence else rest
        }

        /**
         * The lines of [sentence] in [room]: whole where it fits on one; else the words before [name], the name, cut in its middle to fit
         * ("a-very-lo…file.zip"), and the words after it.
         */
        internal fun lines(name: String, sentence: String, room: Float, width: (String) -> Float): List<String> {
            val at = sentence.indexOf(name)
            if (room <= 0 || at < 0 || width(sentence) <= room) return listOf(sentence)
            val shown = if (width(name) <= room) name else cut(name, room, width)
            return listOf(sentence.substring(0, at).trim(), shown, sentence.substring(at + name.length).trim()).filter { it.isNotEmpty() }
        }

        /** With the most characters that fit, half from each end, found by halving. */
        private fun cut(name: String, room: Float, width: (String) -> Float): String {
            val characters = name.characters()
            fun keeping(count: Int): String {
                val head = (count + 1) / 2
                return characters.take(head).joinToString("") + "…" + characters.takeLast(count - head).joinToString("")
            }
            var low = 0
            var high = characters.size - 1
            while (low < high) {
                val middle = (low + high + 1) / 2
                if (width(keeping(middle)) <= room) low = middle else high = middle - 1
            }
            return keeping(low)
        }
    }
}
