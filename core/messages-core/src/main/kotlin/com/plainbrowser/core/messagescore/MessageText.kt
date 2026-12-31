package com.plainbrowser.core.messagescore

import java.text.Normalizer

/** The text rules of protocol 9, for who sends before sealing and for who receives before showing and counting. */
object MessageText {
    /**
     * Without control characters other than the line feed, without the marks that turn the direction of a line and without what is no character;
     * then in one spelling (NFC).
     */
    fun sanitized(text: String): String {
        // Most messages: nothing to take out, and below U+0300 there is only one spelling.
        if (text.all { it == '\n' || it in ' '..'\u007F' || it in '\u00A0'..'\u02FF' }) return text
        return Normalizer.normalize(text.keepingScalars { it == '\n'.code || !isStripped(it) }, Normalizer.Form.NFC)
    }

    /**
     * C0, C1 and bidirectional controls, and the noncharacters: no strict reader takes a body that has one of those.
     */
    internal fun isStripped(scalar: Int): Boolean = when (scalar) {
        in 0x00..0x1F, in 0x80..0x9F, 0x061C, 0x200E, 0x200F, in 0x202A..0x202E, in 0x2066..0x2069 -> true
        else -> isNoncharacter(scalar)
    }

    /**
     * [text] as our JSON carries it: without noncharacters, and with U+FFFD for half a surrogate pair. What is signed or hashed beside the JSON has to
     * be this. The rules for texts above leave nothing for it to do.
     */
    internal fun written(text: String): String = if (text.any { it >= '\uD800' }) text.keepingScalars { !isNoncharacter(it) } else text

    /** The 66 that Unicode keeps for no use: 32 in a row, and the last two of every plane. */
    internal fun isNoncharacter(scalar: Int): Boolean = scalar in 0xFDD0..0xFDEF || scalar and 0xFFFE == 0xFFFE

    /**
     * Whether [text] holds `@handle`, in capitals or not (protocol 8). Before it stands nothing of `a-z0-9._` and after it nothing of
     * `a-z0-9_`, so a point after the handle ends the mention.
     */
    fun mentions(handle: String, text: String): Boolean {
        val wanted = "@$handle"
        return handle.isNotEmpty() && (0..text.length - wanted.length).any { start ->
            wanted.indices.all { small(text[start + it]) == small(wanted[it]) } && standsAlone(text, start, start + wanted.length)
        }
    }

    /**
     * Where `@handle` stands, for a range: found by [CaseFolding] as the iPhone's search does, so that one letter may be two of the handle ("ß" is
     * "ss") and the words can be shorter or longer than it. It is none when a point and a sign of a handle follow (`@ana.dev`).
     */
    internal fun places(handle: String, text: String): List<IntRange> {
        val wanted = folded(handle)
        if (wanted.isEmpty()) return emptyList()
        return text.indices.mapNotNull { start ->
            val end = if (text[start] == '@') endOf(wanted, text, start + 1) else null
            if (end == null || !standsAlone(text, start, end) || end + 1 < text.length && text[end] == '.' && isHandleSign(text[end + 1])) null else start until end
        }
    }

    /** Where the characters end that become exactly [wanted], from [start] on; null when they do not. */
    private fun endOf(wanted: String, text: String, start: Int): Int? {
        var at = start
        var found = 0
        while (found < wanted.length) {
            if (at == text.length) return null
            val point = text.codePointAt(at)
            val folded = CaseFolding.character(point)
            if (!wanted.startsWith(folded, found)) return null
            found += folded.length
            at += Character.charCount(point)
        }
        return at
    }

    private fun folded(text: String) = buildString { text.codePoints().forEach { append(CaseFolding.character(it)) } }

    private fun standsAlone(text: String, start: Int, end: Int) =
        (start == 0 || !isHandleSign(text[start - 1]) && text[start - 1] != '.') && (end == text.length || !isHandleSign(text[end]))

    /** Unicode's White_Space, written out: it has not changed since 2013, and neither Kotlin's nor Java's own check is it. */
    internal fun isWhiteSpace(c: Char): Boolean = when (c) {
        in '\u0009'..'\u000D', ' ', '\u0085', '\u00A0', '\u1680', in '\u2000'..'\u200A', '\u2028', '\u2029', '\u202F', '\u205F', '\u3000' -> true
        else -> false
    }

    /** Foundation's `CharacterSet.whitespaces`: no line break, and U+200B, which Unicode counts as no blank. */
    internal fun isBlank(c: Char): Boolean = c == '\u200B' || isWhiteSpace(c) && c !in '\u000A'..'\u000D' && c != '\u0085' && c != '\u2028' && c != '\u2029'

    private fun small(c: Char) = if (c in 'A'..'Z') c + 32 else c
    private fun isHandleSign(c: Char) = small(c) in 'a'..'z' || c in '0'..'9' || c == '_'
}

/** The note of a report as it is sent and hashed (moderation 5.1). */
object ReportNote {
    private const val MAX_SCALARS = 280
    private val BREAKS = Regex("[\n\r\t\u0085]")

    /** Without controls and U+FEFF, which the owner's tool would print escaped, and without white space at its ends. Not put in one spelling. */
    fun normalized(note: String): String = note.keepingScalars { !MessageText.isStripped(it) && it != 0xFEFF }.trim(MessageText::isWhiteSpace)

    /** What becomes of a note that somebody typed: a line break or a tab keeps two words apart as a space, and what is too long is cut off. */
    fun typed(text: String): String {
        val spaced = text.replace(BREAKS, " ").keepingScalars { it != 0x7F }
        return normalized(normalized(spaced).firstScalars(MAX_SCALARS))
    }

    /** [normalized], refused when it is longer than the server takes. Its other limit, 1,120 bytes, is these characters four times. */
    fun checked(note: String): String {
        val text = normalized(note)
        if (text.codePointCount(0, text.length) > MAX_SCALARS) throw CanonicalException(CanonicalError.BadLength)
        return text
    }
}

/** The one rule for a person's name: the name they set, else their handle without the namespace `plain.` of Plain's own accounts. */
object ShownName {
    private const val NAMESPACE = "plain."

    fun of(name: String?, handle: String): String = given(name) ?: bare(handle)

    /** The name they set, without blanks around it; null when there is none. Blank are space, tab and line breaks, as in the store's SQL. */
    fun given(name: String?): String? = name?.trim(' ', '\t', '\n', '\r')?.takeIf { it.isNotEmpty() }

    /** The whole handle when nothing would be left of it. */
    fun bare(handle: String): String {
        val isPlains = handle.length > NAMESPACE.length && NAMESPACE.indices.all { (if (handle[it] in 'A'..'Z') handle[it] + 32 else handle[it]) == NAMESPACE[it] }
        return if (isPlains) handle.substring(NAMESPACE.length) else handle
    }
}

/** The first [most] scalars. */
internal fun String.firstScalars(most: Int): String = if (codePointCount(0, length) <= most) this else substring(0, offsetByCodePoints(0, most))

/** U+FFFD for each half of a surrogate pair without its other half. A Swift string cannot hold one, and makes the same of it. */
internal fun String.keepingScalars(keeps: (Int) -> Boolean): String {
    val out = StringBuilder(length)
    var at = 0
    while (at < length) {
        val point = codePointAt(at)
        at += Character.charCount(point)
        val scalar = if (point in 0xD800..0xDFFF) 0xFFFD else point
        if (keeps(scalar)) out.appendCodePoint(scalar)
    }
    return out.toString()
}

/** The bytes of the text. The JDK would write a question mark for half a surrogate pair. */
internal fun String.utf8(): ByteArray = (if (any { it.isSurrogate() }) keepingScalars { true } else this).toByteArray(Charsets.UTF_8)
