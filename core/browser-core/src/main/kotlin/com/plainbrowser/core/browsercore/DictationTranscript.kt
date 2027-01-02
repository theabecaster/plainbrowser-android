package com.plainbrowser.core.browsercore

/**
 * The words of one dictation (`DictationTranscript.swift`). After a pause a recogniser may start over with only the new words, or run on with all of them. Either way
 * the words said before the pause stay, in doubt too: a word shown twice can be deleted, one that is gone was spoken for nothing.
 *
 * Android gives no times with its words. What it marks as over is a segment of its own, and the next one has other words, whatever they are.
 */
class DictationTranscript {
    /** What is over: nothing changes it. */
    private var kept = ""
    private var current = ""

    val text get() = join(listOf(kept, current))

    /** The words alone, without case or punctuation: what changes when a word is new. */
    val words get() = words(text)

    /**
     * @param endsUtterance the recogniser marked it as the end of an utterance
     * @param afterPause it came [FixedChoices.dictationPause] or more after the last new word
     */
    fun hear(next: String, endsUtterance: Boolean = false, afterPause: Boolean = false) {
        val said = next.trim()
        if (said.isNotEmpty()) {
            if (afterPause && !runsOn(said, current)) settle()
            current = said
        }
        if (endsUtterance) settle()
    }

    /** The utterance is over, or its recogniser: what comes next knows none of these words. */
    fun settle() {
        kept = text
        current = ""
    }

    private companion object {
        /**
         * [next] says the words of [earlier] again, corrected or with more after them: at least half of them in the same places, or more than half where it is
         * shorter or all of them moved by one ("I am" to "I'm").
         */
        fun runsOn(next: String, earlier: String): Boolean {
            val new = words(next)
            val old = words(earlier)
            if (old.isEmpty()) return true
            fun same(a: List<String>, b: List<String>) = a.zip(b).count { (x, y) -> x == y } * 2
            val inPlace = same(new, old)
            if (new.size >= old.size && inPlace >= old.size) return true
            return maxOf(inPlace, same(new.drop(1), old), same(new, old.drop(1))) > old.size
        }

        /** Chinese, Japanese and Thai put no spaces between words: each character counts as one there. */
        fun words(text: String): List<String> {
            val words = mutableListOf<StringBuilder>()
            var joins = false
            text.lowercase().codePoints().forEach { sign ->
                when {
                    // A vowel or tone over the letter before it.
                    isMark(sign) -> words.lastOrNull()?.appendCodePoint(sign)
                    !isOfAWord(sign) -> joins = false
                    else -> {
                        val isAlone = hasNoSpaces(sign)
                        if (!joins || isAlone) words += StringBuilder()
                        words.last().appendCodePoint(sign)
                        joins = !isAlone
                    }
                }
            }
            return words.map { "$it" }
        }

        private fun isMark(sign: Int) = when (Character.getType(sign).toByte()) {
            Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true
            else -> false
        }

        private fun isOfAWord(sign: Int) = Character.isLetterOrDigit(sign) || sign == '\''.code || sign == 0x2019 || when (Character.getType(sign).toByte()) {
            Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
            else -> false
        }

        fun join(parts: List<String>) = parts.filter { it.isNotEmpty() }.fold("") { text, part ->
            if (text.isEmpty() || (hasNoSpaces(text.codePointBefore(text.length)) && hasNoSpaces(part.codePointAt(0)))) text + part else "$text $part"
        }

        /** A character of a script written without spaces between words, or its punctuation. */
        private fun hasNoSpaces(sign: Int) = when (sign) {
            // Thai and Lao; Myanmar; Khmer.
            in 0x0E00..0x0EFF, in 0x1000..0x109F, in 0x1780..0x17FF -> true
            // Chinese and Japanese: punctuation, kana, ideographs, full-width forms. Not Hangul, which has spaces.
            in 0x3000..0x30FF, in 0x31F0..0x31FF, in 0x3400..0x4DBF, in 0x4E00..0x9FFF, in 0xF900..0xFAFF, in 0xFF00..0xFF9F -> true
            in 0x20000..0x3FFFF -> true
            else -> false
        }
    }
}
