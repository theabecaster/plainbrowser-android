package com.plainbrowser.core.browsercore

import java.text.Normalizer
import java.util.UUID

// The few text rules of Swift and Foundation that Kotlin does differently, where both phones must come to the same answer.

/** An id as the iPhone writes it: in capitals. `UUID.toString` writes small letters. */
val UUID.iosText: String get() = toString().uppercase()

/** Reads all 36 characters, in either case. `UUID.fromString` also takes shorter forms, which the iPhone refuses. */
fun uuidOrNull(text: String): UUID? {
    if (text.length != 36) return null
    for (at in text.indices) {
        val c = text[at]
        val fits = if (at == 8 || at == 13 || at == 18 || at == 23) c == '-' else c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
        if (!fits) return null
    }
    return UUID.fromString(text)
}

/** The order of two ids by their text, as on the iPhone. `UUID.compareTo` compares signed numbers: another order. */
internal val byIDText: Comparator<UUID> = Comparator { a, b ->
    val high = java.lang.Long.compareUnsigned(a.mostSignificantBits, b.mostSignificantBits)
    if (high != 0) high else java.lang.Long.compareUnsigned(a.leastSignificantBits, b.leastSignificantBits)
}

/** Unicode's White_Space, which is Swift's `isWhitespace`. Kotlin's leaves out U+0085 and adds four control characters. */
internal fun isSwiftWhitespace(c: Char): Boolean = c in '\u0009'..'\u000D' || c == '\u0085' || Character.isSpaceChar(c)

/** Whether this character, one of [characters], is white space: an accent written on a space does not change that. */
fun String.isSwiftSpace(): Boolean = isNotEmpty() && isSwiftWhitespace(this[0])

/** Whether there is white space anywhere, as Swift's `contains(where: \.isWhitespace)` asks. */
internal fun String.hasSwiftWhitespace(): Boolean = any(::isSwiftWhitespace) && oneSignEach().any(::isSwiftWhitespace)

/** Foundation's `trimmingCharacters(in: .whitespacesAndNewlines)`. Unlike [isSwiftWhitespace] it takes a zero-width space away too. */
fun String.swiftTrimmed(): String = trim { isSwiftWhitespace(it) || it == '\u200B' }

/** Foundation's `trimmingCharacters(in: .whitespaces)`: line breaks stay. */
internal fun String.swiftSpacesTrimmed(): String = trim { it == '\t' || it == '\u200B' || Character.getType(it) == Character.SPACE_SEPARATOR.toInt() }

/** Swift's `isLetter` of a character: its first code point is alphabetic. */
fun isSwiftLetter(point: Int): Boolean = Character.isAlphabetic(point)

/** Swift's `wholeNumberValue` of one code point; null for what is no whole number. */
internal fun wholeNumber(point: Int): Long? = when {
    point >= 0x80 -> WholeNumbers.of(point)
    point >= '0'.code && point <= '9'.code -> (point - '0'.code).toLong()
    else -> null
}

/** Swift's `isNumber`: anything with a value, so also fractions and the Chinese numerals. */
fun isSwiftNumber(point: Int): Boolean = when (Character.getType(point).toByte()) {
    Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
    else -> wholeNumber(point) != null
}

/** The characters of the text that are numbers: Swift's `filter(\.isNumber)`. */
internal fun String.numbersOnly(): String = charactersWhere(::isSwiftNumber)

/** The characters of the text that are letters or numbers, in one spelling. */
internal fun String.lettersAndNumbers(): String = charactersWhere { isSwiftLetter(it) || isSwiftNumber(it) }.inOneSpelling()

private inline fun String.charactersWhere(isKept: (Int) -> Boolean): String =
    characters().filter { isKept(it.codePointAt(0)) }.joinToString("")

/** Swift's `Int(text)`, which has 64 bits: only the digits 0 to 9 after a sign. Kotlin's also takes those of other scripts. */
internal fun swiftLong(text: String): Long? {
    val digits = if (text.startsWith('+') || text.startsWith('-')) text.substring(1) else text
    return if (digits.isNotEmpty() && digits.all { it in '0'..'9' }) text.toLongOrNull() else null
}

/** The same for a small number: null also for one that an `Int` does not hold. */
internal fun swiftInt(text: String): Int? = swiftLong(text)?.let { if (it == it.toInt().toLong()) it.toInt() else null }

/**
 * Swift's `hasPrefix`: two spellings of a letter are one, and a prefix ends where a character does ("e" does not begin "e\u0301").
 */
fun String.beginsWith(prefix: String): Boolean {
    if (startsWith(prefix) && Graphemes.isEnd(this, prefix.length)) return true
    val whole = inOneSpelling()
    val start = prefix.inOneSpelling()
    return whole.startsWith(start) && Graphemes.isEnd(whole, start.length)
}

/** The text after [start], or the whole text when it does not begin so. [start] may be spelled otherwise here, and longer or shorter then. */
fun String.withoutStart(start: String): String = when {
    startsWith(start) && Graphemes.isEnd(this, start.length) -> substring(start.length)
    beginsWith(start) -> characters().drop(start.characterCount()).joinToString("")
    else -> this
}

/** Swift's `contains` with a text: [piece] as whole characters, so not where an accent changes its last one. */
internal fun String.hasPiece(piece: String): Boolean {
    var at = indexOf(piece)
    while (at >= 0) {
        if (Graphemes.isEnd(this, at + piece.length)) return true
        at = indexOf(piece, at + 1)
    }
    return false
}

/** How many characters a person counts. */
fun String.characterCount(): Int = if (all { it < '\u0300' && it != '\r' }) length else characters().size

/** The text cut into what a person counts as characters. */
fun String.characters(): List<String> {
    val found = ArrayList<String>(length)
    var at = 0
    while (at < length) {
        val end = Graphemes.end(this, at)
        found += substring(at, end)
        at = end
    }
    return found
}

/** The pieces between the characters that [isBreak] takes, without empty ones: Swift's `split(whereSeparator:)`. */
internal inline fun String.splitAt(isBreak: (String) -> Boolean): List<String> {
    val pieces = ArrayList<String>()
    var start = 0
    var at = 0
    for (character in characters()) {
        if (isBreak(character)) {
            if (at > start) pieces += substring(start, at)
            start = at + character.length
        }
        at += character.length
    }
    if (at > start) pieces += substring(start)
    return pieces
}

/** The text between white space, without empty pieces. An accent written on a space is part of that space, as Swift counts characters. */
internal fun String.splitToWords(): List<String> {
    val words = ArrayList<String>()
    var start = -1
    var at = 0
    while (at < length) {
        if (!isSwiftWhitespace(this[at])) {
            if (start < 0) start = at
            at++
            continue
        }
        if (start >= 0) words += substring(start, at)
        start = -1
        at = Graphemes.end(this, at)
    }
    if (start >= 0) words += substring(start)
    return words
}

/** The first [count] characters as a person counts them: a letter with its accents is one. */
internal fun String.firstCharacters(count: Int): String {
    if (length <= count) return this
    var end = 0
    repeat(count) { if (end < length) end = Graphemes.end(this, end) }
    return substring(0, end)
}

/** The characters as a person counts them that fit whole into [units] of Kotlin's `length`. */
fun String.wholeCharacters(units: Int): String {
    if (length <= units) return this
    // Two more tell whether the last character goes on there, and no character is read to an end that may be far.
    val start = substring(0, minOf(length, units + 2))
    var end = 0
    while (end < units) end = Graphemes.end(start, end).takeIf { it <= units } ?: break
    return start.substring(0, end)
}

/** Whether the text has fewer than [count] characters as a person counts them. */
internal fun String.hasFewerCharactersThan(count: Int): Boolean = length < count || firstCharacters(count - 1).length == length

/** Swift's `==` for texts: two spellings of one letter (one code point, or a letter and its accent) are one text. */
fun sameText(a: String?, b: String?): Boolean {
    if (a == b) return true
    if (a == null || b == null) return false
    return a.inOneSpelling() == b.inOneSpelling()
}

/** Every letter as one code point where there is one. Below the first accent (U+0300) a text has only one spelling. */
internal fun String.inOneSpelling(): String = if (all { it < '\u0300' }) this else Normalizer.normalize(this, Normalizer.Form.NFC)

/** The text without its white space: Swift's `filter { !$0.isWhitespace }`. */
internal fun String.withoutWhitespace(): String = splitToWords().joinToString("")

/** Swift's `isUppercase` of one character: a capital, or one that changes only when it is made small. */
internal fun isSwiftUppercase(character: String): Boolean {
    if (character.codePointCount(0, character.length) == 1 && Character.isUpperCase(character.codePointAt(0))) return true
    return character.uppercase() == character && character.swiftLowercase() != character
}

/** Swift's `isLowercase` of one character. */
internal fun isSwiftLowercase(character: String): Boolean {
    if (character.codePointCount(0, character.length) == 1 && Character.isLowerCase(character.codePointAt(0))) return true
    return character.swiftLowercase() == character && character.uppercase() != character
}

/** Swift's `lowercased`: letter by letter. Kotlin's writes a sigma at a word's end in its final form. */
internal fun String.swiftLowercase(): String {
    if (none { it in 'A'..'Z' || it >= '\u0080' }) return this
    val out = StringBuilder(length)
    var at = 0
    while (at < length) {
        val point = codePointAt(at)
        at += Character.charCount(point)
        if (point == 0x130) out.append("i\u0307") else out.appendCodePoint(Character.toLowerCase(point))
    }
    return out.toString()
}

/** Without the accents and other marks that combine with a letter. */
internal fun String.withoutMarks(): String {
    if (all { it < '\u0080' }) return this
    val apart = Normalizer.normalize(this, Normalizer.Form.NFD)
    val out = StringBuilder(apart.length)
    var at = 0
    while (at < apart.length) {
        val point = apart.codePointAt(at)
        at += Character.charCount(point)
        if (Character.getType(point) != Character.NON_SPACING_MARK.toInt()) out.appendCodePoint(point)
    }
    return Normalizer.normalize(out, Normalizer.Form.NFC)
}

/**
 * A profile's name as Foundation folds it (`folding`, without capitals and accents); two names with one key are never both kept.
 *
 * A letter written with its accent loses it when it is Latin, Greek or Cyrillic only, so \u304C stays apart from \u304B. A mark written on its own
 * goes after those letters too. After any other letter only an accent of the first block goes (U+0300 to U+036F), and not even that where the
 * letter before it was a capital: Foundation then has looked at the letter already.
 */
internal fun nameKey(name: String): String = folded(name, everyMark = false)

/**
 * Whether Foundation compares two texts, such as the names of two profiles, as the same, without capitals and accents. Unlike [nameKey] it passes
 * over every mark that follows a letter or another sign. The marks at the very start belong to none and count.
 */
internal fun isOneName(a: String, b: String): Boolean =
    folded(a.inOneSpelling(), everyMark = true) == folded(b.inOneSpelling(), everyMark = true) ||
        folded(a, everyMark = true) == folded(b, everyMark = true)

/** Foundation's `folding` without accents only: capitals stay, and so does a sharp s. */
internal fun String.withoutAccents(): String = folded(this, everyMark = false, everyCase = false)

private fun folded(name: String, everyMark: Boolean, everyCase: Boolean = true): String {
    val out = StringBuilder(name.length)
    // What may follow the last letter: any mark goes, or only an accent, or none.
    // A mark at the very start stays.
    var isStart = true
    var marksGo = false
    var accentsGo = false
    var at = 0
    while (at < name.length) {
        val point = name.codePointAt(at)
        at += Character.charCount(point)
        if (point < 0x80) {
            isStart = false
            out.append(point.toChar().let { if (everyCase) it.lowercaseChar() else it })
            marksGo = true
            continue
        }
        if (extendsCharacter(point) && point != ZERO_WIDTH_JOINER) {
            if (everyMark && !isStart || marksGo || accentsGo && point in 0x300..0x36F) continue
            out.appendCodePoint(point)
            // Where capitals stay, so does every mark after one that stayed.
            if (!everyCase) accentsGo = false
            continue
        }
        val letter = Character.toString(point)
        // Marks at the start before a sign that joins what stands before it, as an Indic vowel sign does: Foundation passes over them.
        if (isStart && everyMark && out.isNotEmpty() && Graphemes.end("a$letter", 0) > 1) out.setLength(0)
        isStart = false
        val bare = if (losesAccent(point)) letter.withoutMarks() else letter
        // Up and down again also makes "ss" of a sharp s and one letter of the two small sigmas.
        val small = when {
            !everyCase || point == DOTLESS_I || point in 0x1C80..0x1C88 -> bare
            point == CAPITAL_SHARP_S -> "ss"
            else -> bare.uppercase().swiftLowercase()
        }
        out.append(small)
        marksGo = losesMarks(point)
        accentsGo = small == bare
    }
    return out.toString().inOneSpelling()
}

private fun losesAccent(point: Int) = when (point) {
    in 0x1FCD..0x1FCF, in 0x1FDD..0x1FDF -> false
    // The sign for angstrom, and the three signs made of an ASCII one and a stroke.
    in 0x80..0x52F, in 0x1E00..0x1FFF, 0x212B, 0x2260, 0x226E, 0x226F -> true
    else -> false
}

/** The letters after which every mark goes, as Foundation's own table has them. */
private fun losesMarks(point: Int) = when (point) {
    0x23A, 0x23E, 0x1E9C, 0x1E9D, 0x1E9F, in 0x1EFA..0x1EFF, 0x1FBD, 0x1FBF, 0x1FC0, in 0x1FCD..0x1FCF, in 0x1FDD..0x1FDF, 0x1FFE -> false
    in 0x80..0x50F, in 0x1E00..0x1FFF, 0x2126, 0x212A, 0x212B, 0x2260, 0x226E, 0x226F -> true
    0x2C62, 0x2C64, in 0x2C6D..0x2C70, 0x2C7E, 0x2C7F -> true
    else -> false
}

private const val ZERO_WIDTH_JOINER = 0x200D
private const val DOTLESS_I = 0x131
private const val CAPITAL_SHARP_S = 0x1E9E

/** Whether a code point belongs to the character before it: an accent, a joiner, a skin tone. */
internal fun extendsCharacter(point: Int): Boolean = when (point) {
    0x200C, ZERO_WIDTH_JOINER, 0xFF9E, 0xFF9F, in 0x1F3FB..0x1F3FF -> true
    // A vowel sign of Ahom, a spacing one since Unicode 14.
    0x1171E -> false
    else -> when (Character.getType(point).toByte()) {
        Character.NON_SPACING_MARK, Character.ENCLOSING_MARK -> true
        Character.COMBINING_SPACING_MARK -> isExtendingSpacingMark(point)
        else -> false
    }
}

/** The spacing marks that Unicode counts to the character before them (Grapheme_Extend), mostly second halves of Indic vowel signs. */
private fun isExtendingSpacingMark(point: Int): Boolean = when (point) {
    0x9BE, 0x9D7, 0xB3E, 0xB57, 0xBBE, 0xBD7, 0xCC0, 0xCC2, in 0xCC7..0xCC8, in 0xCCA..0xCCB, in 0xCD5..0xCD6, 0xD3E, 0xD57, 0xDCF, 0xDDF,
    0x1B35, 0x1B3B, 0x1B3D, in 0x1B43..0x1B44, 0x1BAA, in 0x1BF2..0x1BF3, in 0x302E..0x302F, 0xA953, 0xA9C0, 0x111C0, 0x11235, 0x1133E,
    0x1134D, 0x11357, 0x114B0, 0x114BD, 0x115AF, 0x116B6, 0x11930, 0x1193D, in 0x16FF0..0x16FF1, in 0x1D165..0x1D166, in 0x1D16D..0x1D172
    -> true
    else -> false
}
