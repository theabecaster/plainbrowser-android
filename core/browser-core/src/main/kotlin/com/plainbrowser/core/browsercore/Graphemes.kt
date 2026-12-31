package com.plainbrowser.core.browsercore

/**
 * Where one of Swift's characters ends: the extended grapheme clusters of Unicode 17 (UAX #29), as the pinned app's system has them.
 *
 * Java's own (`\X`) follows the Unicode version of the phone, and an older one knows nothing of Indic letters bound by a sign. What may be sent to
 * a search engine is decided by characters, so that must not differ from phone to phone.
 */
internal object Graphemes {
    private val table = CodePointRanges(GraphemeData.BREAKS, GraphemeData.KINDS)

    // The kinds, by their number in the table.
    private const val OTHER = -1
    private const val CONTROL = 0
    private const val EXTEND = 1
    /** The one that belongs to the character before it but binds no consonants: the non-joiner. */
    private const val APART = 2
    /** It binds two consonants of an Indic script. */
    private const val LINKER = 3
    private const val JOINER = 4
    private const val SPACING_MARK = 5
    private const val PREPEND = 6
    private const val LEADING = 7
    private const val VOWEL = 8
    private const val TRAILING = 9
    private const val COUNTRY = 10
    private const val PICTURE = 11
    private const val CONSONANT = 12
    // Not in the table: whole Korean syllables, without and with a last sound.
    private const val OPEN_SYLLABLE = 13
    private const val CLOSED_SYLLABLE = 14

    private fun kind(point: Int): Int = if (point in 0xAC00..0xD7A3) {
        if ((point - 0xAC00) % 28 == 0) OPEN_SYLLABLE else CLOSED_SYLLABLE
    } else {
        table.of(point)
    }

    /** Whether a character of [text] ends at [at], and does not go on there. */
    fun isEnd(text: String, at: Int): Boolean {
        if (at <= 0 || at >= text.length) return true
        // Behind a sign of the first blocks the count begins anew, whatever stands before it.
        var end = at - 1
        while (end > 0 && text[end] >= '\u0300') end--
        while (end < at) end = end(text, end)
        return end == at
    }

    /** The end of the character of [text] that begins at [start]. */
    fun end(text: String, start: Int): Int {
        var at = start + Character.charCount(text.codePointAt(start))
        if (text[start] == '\r') return if (at < text.length && text[at] == '\n') at + 1 else at
        var before = kind(text.codePointAt(start))
        if (before == CONTROL) return at
        // What the signs so far leave open: a picture that a joiner may bind to the next, a consonant likewise, half a flag.
        var hasPicture = before == PICTURE
        var bindsPicture = false
        var hasConsonant = before == CONSONANT
        var bindsConsonant = false
        var isHalfFlag = before == COUNTRY
        while (at < text.length) {
            val point = text.codePointAt(at)
            val kind = kind(point)
            val goesOn = when (kind) {
                CONTROL -> false
                EXTEND, APART, LINKER, JOINER, SPACING_MARK -> true
                else -> before == PREPEND || when (kind) {
                    LEADING, OPEN_SYLLABLE, CLOSED_SYLLABLE -> before == LEADING
                    VOWEL -> before == LEADING || before == VOWEL || before == OPEN_SYLLABLE
                    TRAILING -> before == VOWEL || before == OPEN_SYLLABLE || before == TRAILING || before == CLOSED_SYLLABLE
                    COUNTRY -> isHalfFlag && before == COUNTRY
                    PICTURE -> bindsPicture
                    CONSONANT -> bindsConsonant
                    else -> false
                }
            }
            if (!goesOn) return at
            bindsPicture = kind == JOINER && hasPicture
            hasPicture = kind == PICTURE || hasPicture && (kind == EXTEND || kind == APART || kind == LINKER)
            bindsConsonant = hasConsonant && (kind == LINKER || bindsConsonant && (kind == EXTEND || kind == JOINER))
            hasConsonant = kind == CONSONANT || hasConsonant && (kind == LINKER || kind == EXTEND || kind == JOINER)
            isHalfFlag = kind == COUNTRY && !isHalfFlag
            before = kind
            at += Character.charCount(point)
        }
        return at
    }
}

/**
 * The text with one sign for each of Swift's characters, for rules that ask about characters: a sign alone is itself, and one with others bound to
 * it is a letter, a number, white space or none of them, as its first sign is (Swift's `isLetter`, `isNumber`, `isWhitespace`), and equal to
 * nothing. So a dot with an accent is no dot, and a letter with a sign that nobody sees is one letter.
 *
 * Where this phone can't tell what the iPhone takes a sign for, it counts as a letter, so that text is held back when in doubt: a sign newer than
 * the phone's Unicode that names may have, and one of the first plane's signs for private use, of which Apple's system has letters.
 */
internal fun String.oneSignEach(): String {
    if (all { it < '\u0300' && it != '\r' }) return this
    val out = StringBuilder(length)
    var at = 0
    while (at < length) {
        val end = Graphemes.end(this, at)
        val point = codePointAt(at)
        val isAlone = end == at + 1 && !mayBeALetter(point)
        out.append(if (isAlone) this[at] else signLike(point))
        at = end
    }
    return out.toString()
}

private fun mayBeALetter(point: Int): Boolean = when (Character.getType(point).toByte()) {
    Character.UNASSIGNED -> Idna.allows(point)
    Character.PRIVATE_USE -> point < 0x10000
    else -> false
}

private fun signLike(point: Int): Char {
    val isLetter = isSwiftLetter(point) || mayBeALetter(point)
    return when {
        point < 0x10000 && isSwiftWhitespace(point.toChar()) -> '\u00A0'
        isLetter && isSwiftNumber(point) -> '\u4E09'
        isLetter -> '\u00E4'
        isSwiftNumber(point) -> '\u00B2'
        else -> '\uFFFD'
    }
}

/** Whether every sign of [oneSignEach] is a letter, as Swift's `allSatisfy(\.isLetter)` asks. True for no text. */
internal fun String.isAllLetters(): Boolean = all { isSwiftLetter(it.code) }
