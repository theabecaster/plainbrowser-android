package com.plainbrowser.core.messagescore

/**
 * What the phone's own tables say about emoji (`android.icu.lang.UCharacter`). The app brings no table of its own (OQ-51). One object answers
 * all three, so that they are of one version.
 */
interface EmojiProperties {
    fun isEmoji(scalar: Int): Boolean

    /** Whether it takes a skin tone. */
    fun isModifierBase(scalar: Int): Boolean

    /** False for a code point that is no character yet in the phone's version of Unicode. */
    fun isAssigned(scalar: Int): Boolean
}

/** Where the character ends that begins at [start], as a person counts characters (`android.icu.text.BreakIterator`; OQ-51 as above). */
fun interface GraphemeSegmenter {
    fun end(text: String, start: Int): Int
}

/**
 * What a reaction may be: one emoji, any that a keyboard offers. A single one, one with a skin tone, several joined into one, a flag or a
 * keycap. Never letters, digits, punctuation or several emoji, so that the field cannot carry words (protocol 9).
 */
class ReactionEmoji(private val properties: EmojiProperties) {
    /** The one emoji that [text] is, sanitized, for what a person here sends: one that this phone knows. Null when it is none. */
    fun single(text: String): String? = MessageText.sanitized(text).takeIf { fits(it) && isEmoji(it, takesNew = false) }

    /** The one emoji that [text] is, sanitized, for what is counted ([ReactionUses]): one that is new since this phone too. Null when it is none. */
    fun counted(text: String): String? = MessageText.sanitized(text).takeIf { fits(it) && isEmoji(it, takesNew = true) }

    /**
     * The emoji of a body that arrived: of several the first counts. Null makes the body malformed. A character that is new since the phone's
     * version of Unicode is taken where emoji live, so that the reaction of a newer phone is not lost.
     */
    fun received(text: String, characters: GraphemeSegmenter): String? {
        val clean = MessageText.sanitized(text)
        if (clean.isEmpty() || !fits(clean)) return null
        return clean.substring(0, characters.end(clean, 0)).takeIf { isEmoji(it, takesNew = true) }
    }

    private fun fits(clean: String) = clean.utf8().size <= MAX_BYTES

    /** By the shape of emoji sequences (UTS 51). What has the shape is one character as a person counts, so nobody needs to count. */
    private fun isEmoji(text: String, takesNew: Boolean): Boolean {
        fun isFuture(s: Int) = takesNew && s in 0x1F000..0x1FAFF && !properties.isAssigned(s)
        // What an emoji can begin with: no ASCII (digits are emoji only as keycaps), no tone, no regional indicator, no tag.
        fun isBase(s: Int) = s >= 0x80 && !isRegional(s) && !isTag(s) && !isTone(s) && (isFuture(s) || properties.isEmoji(s))

        val s = text.codePoints().toArray()
        if (s.isEmpty()) return false
        // A keycap: a digit, # or *, perhaps U+FE0F, and the cap.
        if (s.last() == KEYCAP) {
            return (s[0] in '0'.code..'9'.code || s[0] == '#'.code || s[0] == '*'.code) && (s.size == 2 || (s.size == 3 && s[1] == EMOJI_STYLE))
        }
        // A flag: two regional indicators.
        if (isRegional(s[0])) return s.size == 2 && isRegional(s[1])
        // The flag of England, Scotland or Wales: the black flag, tags, the cancel tag.
        if (s.size > 2 && s.any(::isTag)) {
            return s[0] == BLACK_FLAG && s.last() == CANCEL_TAG && (1..<s.lastIndex).all { isTag(s[it]) && s[it] != CANCEL_TAG }
        }
        // Emoji joined by U+200D, each perhaps with U+FE0F or a tone: never a joiner first, last or twice.
        var i = 0
        while (true) {
            if (i == s.size || !isBase(s[i])) return false
            val base = s[i++]
            if (i < s.size && s[i] == EMOJI_STYLE) {
                i++
            } else if (i < s.size && isTone(s[i])) {
                if (!properties.isModifierBase(base) && !isFuture(base)) return false
                i++
            }
            if (i == s.size) return true
            if (s[i++] != JOINER) return false
        }
    }

    private fun isRegional(s: Int) = s in 0x1F1E6..0x1F1FF
    private fun isTag(s: Int) = s in 0xE0020..0xE007F

    /** The five skin tones are all there are (Emoji_Modifier). */
    private fun isTone(s: Int) = s in 0x1F3FB..0x1F3FF

    private companion object {
        const val MAX_BYTES = 32
        const val KEYCAP = 0x20E3
        const val EMOJI_STYLE = 0xFE0F
        const val JOINER = 0x200D
        const val BLACK_FLAG = 0x1F3F4
        const val CANCEL_TAG = 0xE007F
    }
}
