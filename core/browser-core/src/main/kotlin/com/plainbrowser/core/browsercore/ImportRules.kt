package com.plainbrowser.core.browsercore

import kotlin.math.roundToLong
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** What Plain takes over of another browser's pages, for every kind of file (iOS: BrowserImport/HistoryFiles.swift). */
object ImportRules {
    /**
     * The address in [text] as Plain keeps it, or null when it is no page on the web: `http` or `https` with a host, at most
     * `importMaxURLLength` bytes long. Bookmarklets, `place:`, `chrome:`, `file:` and the like are not pages that Plain can open.
     */
    fun page(text: String): String? {
        val trimmed = text.swiftTrimmed()
        if (trimmed.length > FixedChoices.importMaxURLLength) return null
        if (trimmed.any { it >= '\u0080' } && trimmed.toByteArray().size > FixedChoices.importMaxURLLength) return null
        val address = WebAddress.of(trimmed) ?: return null
        return if (address.isWeb && !address.encodedHost.isNullOrEmpty()) address.text else null
    }

    /** The address as favorites compare it: exact, but an empty path is "/". */
    fun favoriteKey(address: String): String = WebAddress.of(address)?.withRootPath() ?: address

    /** Microseconds since 1970. Null for what is no sensible date (see [seconds]). */
    fun microseconds(value: Double, now: Instant): Instant? = seconds(value / 1_000_000, now)

    /** Seconds since 1970; some browsers write microseconds or milliseconds. Null for a date before 1990 or more than a day after [now]. */
    fun seconds(value: Double, now: Instant): Instant? {
        if (!value.isFinite()) return null
        var seconds = value
        while (seconds > 10_000_000_000) seconds /= 1_000
        if (seconds <= 631_152_000) return null
        // To the microsecond, the smallest unit that a browser writes: a Double has no exact place for one.
        val micros = (seconds * 1_000_000).roundToLong()
        val date = Instant.fromEpochSeconds(micros / 1_000_000, micros % 1_000_000 * 1_000)
        return if (date < now + 1.days) date else null
    }

    /** A title out of a page: without tags and entities, else as [plainTitle]. */
    fun title(raw: String?): String? {
        if (raw == null) return null
        return plainTitle(decodeEntities(if (raw.hasPiece("<")) withoutTags(raw) else raw))
    }

    /** A title that is plain text already: white space folded, cut to `importMaxTitleLength`. Null when nothing is left. */
    fun plainTitle(raw: String?): String? =
        raw?.splitToWords()?.joinToString(" ")?.firstCharacters(FixedChoices.importMaxTitleLength)?.ifEmpty { null }

    /** Everything from a "<" to the next ">". Without one after it, a "<" is text, and so is every later one. */
    private fun withoutTags(text: String): String {
        val out = StringBuilder(text.length)
        var at = 0
        while (true) {
            val open = text.indexOf('<', at)
            val close = if (open < 0) -1 else text.indexOf('>', open)
            if (close < 0) return out.append(text, at, text.length).toString()
            out.append(text, at, open)
            at = close + 1
        }
    }

    /** The few entities that browsers write, and any number. What is none stays as it is. */
    fun decodeEntities(text: String): String {
        if ('&' !in text) return text
        val out = StringBuilder(text.length)
        var done = 0
        var at = text.indexOf('&')
        while (at >= 0) {
            val end = entityEnd(text, at)
            val sign = if (end < 0) null else entity(text.substring(at + 1, end))
            if (sign == null) {
                at = text.indexOf('&', at + 1)
                continue
            }
            out.append(text, done, at).appendCodePoint(sign)
            done = end + 1
            at = text.indexOf('&', done)
        }
        return out.append(text, done, text.length).toString()
    }

    /** Where the ";" is, among the twelve characters from the "&" on; -1 without one. Both only as characters of their own, not with an accent on them. */
    private fun entityEnd(text: String, start: Int): Int {
        if (!Graphemes.isEnd(text, start) || !Graphemes.isEnd(text, start + 1)) return -1
        var at = start + 1
        repeat(11) {
            if (at >= text.length) return -1
            val end = Graphemes.end(text, at)
            if (text[at] == ';' && end == at + 1) return at
            at = end
        }
        return -1
    }

    private fun entity(name: String): Int? = when (name) {
        "amp" -> '&'.code
        "lt" -> '<'.code
        "gt" -> '>'.code
        "quot" -> '"'.code
        "apos" -> '\''.code
        "nbsp" -> ' '.code
        else -> if (name.startsWith("#")) number(name.substring(1)) else null
    }

    private fun number(digits: String): Int? {
        val isHex = digits.startsWith("x") || digits.startsWith("X")
        val text = (if (isHex) digits.substring(1) else digits).removePrefix("+")
        // Kotlin also reads the digits of other scripts and a second sign.
        if (text.isEmpty() || !text.all { it in '0'..'9' || isHex && (it in 'a'..'f' || it in 'A'..'F') }) return null
        return text.toIntOrNull(if (isHex) 16 else 10)?.takeIf { it <= 0x10FFFF && it !in 0xD800..0xDFFF }
    }
}
