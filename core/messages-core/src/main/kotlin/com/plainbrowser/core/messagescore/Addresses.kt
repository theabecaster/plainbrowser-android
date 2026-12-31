package com.plainbrowser.core.messagescore

import com.plainbrowser.core.browsercore.SecureWebAddress

/** The address of a card. */
internal object CardAddress {
    private const val START = "https://"
    private const val MAX_BYTES = 2048

    /** `https` in small letters, a host, and at most 2,048 bytes. A mark that joins the last slash makes another character of it, and no scheme. */
    fun isValid(url: String, characters: GraphemeSegmenter): Boolean =
        url.startsWith(START) && url.length in START.length + 1..MAX_BYTES && url.utf8().size <= MAX_BYTES &&
            characters.end(url, START.length - 1) == START.length && SecureWebAddress.isOne(url)
}

/**
 * The addresses in a text that are written with their scheme, so that no mention stands over a part of one. The iPhone asks the system's
 * `NSDataDetector`, which Android does not have. These rules are read from its answers (text-rules.json, "links"), and written here so that every
 * Android version answers alike.
 *
 * Anybody can send such a text, so the work is bound by its length: whatever can refuse an address is asked before its path is read, and no path is
 * read much further than an address may be long.
 */
internal object WebAddresses {
    private val scheme = Regex("https?://", RegexOption.IGNORE_CASE)
    private val hostAndPort = Regex("""(\[[^\]]*\]|[^:\[\]]*)(:[0-9]*)?""")
    private val label = Regex("""[\p{L}\p{N}_-]+""")
    private const val NEVER_AT_THE_END = ".,!;\u2026\u201D"
    private const val NEVER_IN_A_HOST = "|\\^`%\u2026"
    private const val AFTER_A_HOST = "/?#"
    private const val MAX_LENGTH = 2048

    fun explicit(text: CharSequence): List<IntRange> {
        if ("://" !in text) return emptyList()
        val found = ArrayList<IntRange>()
        var words = Words(text, 0)
        var from = 0
        while (true) {
            val match = scheme.find(text, from) ?: return found
            val authority = match.range.last + 1
            if (authority > words.end) words = Words(text, authority)
            val address = address(text, match.range.first, authority, from, words)
            if (address != null) found += address
            from = if (address == null) authority else address.last + 1
        }
    }

    /** What stands from [start] to the next blank or quotation mark, and where the last bracket of each kind closes in it. */
    private class Words(text: CharSequence, start: Int) {
        val end: Int
        private val lastClosed = intArrayOf(-1, -1, -1)

        init {
            var at = start
            while (at < text.length) {
                val c = text[at]
                if (isStop(c)) break
                val kind = CLOSING.indexOf(c)
                if (kind >= 0) lastClosed[kind] = at
                at++
            }
            end = at
        }

        /** Whether the bracket at [at] has another half after it. */
        fun closes(kind: Int, at: Int) = lastClosed[kind] > at
    }

    /** The address whose scheme begins at [start] and ends before [authority]; nothing before [from] belongs to it. */
    private fun address(text: CharSequence, start: Int, authority: Int, from: Int, words: Words): IntRange? {
        if (start > 0 && Character.isLetterOrDigit(Character.codePointBefore(text, start))) return null
        val path = Path(text, words, authority, closing = if (start == 0) null else mapOf('[' to ']', '\'' to '\'')[text[start - 1]])
        val goesOn = path.read { it in AFTER_A_HOST }
        val hostEnd = if (goesOn) path.at else path.kept
        if (!goesOn && hostEnd == authority || !isAuthority(text.substring(authority, hostEnd))) return null

        // "a.com/https://b.com" is one address, and "mailto:a@b.com?x=http://c" is none of the web.
        var word = start
        while (word > from && !isStop(text[word - 1])) word--
        val before = text.substring(word, start)
        if (before.startsWith("mailto:", ignoreCase = true)) return null
        // The system gives up on a very long one after its host.
        path.read { path.kept - start > MAX_LENGTH }
        val end = if (path.kept - start > MAX_LENGTH) hostEnd else path.kept
        return (if (isSiteAndPath(before)) word else start) until end
    }

    private fun isAuthority(text: String): Boolean {
        val user = text.substringBeforeLast('@', "")
        val host = text.substringAfterLast('@')
        if ('.' in user) return false
        return text.none { it in NEVER_IN_A_HOST } && (text.isEmpty() || hostAndPort.matches(host)) && host.split('.').none(::joinsWhatIsBefore)
    }

    /** Whether [label] begins with a mark or a joiner, which belongs to the point or slash before it. */
    private fun joinsWhatIsBefore(label: String): Boolean = label.isNotEmpty() && label.codePointAt(0).let {
        it == 0x200C || it == 0x200D || it == 0x2060 || when (Character.getType(it).toByte()) {
            Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK -> true
            else -> false
        }
    }

    /** `a.com/` and what may follow it, up to a slash. */
    private fun isSiteAndPath(text: String): Boolean =
        text.endsWith('/') && text.substringBefore('/').split('.').let { labels -> labels.size > 1 && labels.all(label::matches) }

    /**
     * An address from its host on. It stops at a blank, a quotation mark, the [closing] of what stood before it, or a bracket without its other
     * half, and a full stop or the like at its end is not its own.
     */
    private class Path(private val text: CharSequence, private val words: Words, start: Int, private val closing: Char?) {
        private val opened = BooleanArray(CLOSING.length)

        /** What closes the bracket that was opened last. Until it comes, no other bracket counts. */
        private var inside: Char? = null

        var at = start
            private set

        /** The end of what was read, without the signs that no address ends with. */
        var kept = start
            private set

        /** Reads on to where the address stops, or to the first sign of which [isLast] is true; whether it was that one. */
        fun read(isLast: (Char) -> Boolean): Boolean {
            while (at < words.end) {
                val c = text[at]
                if (c == closing) return false
                if (isLast(c)) return true
                val opens = OPENING.indexOf(c)
                if (inside != null) {
                    if (c == inside) inside = null
                } else if (opens >= 0) {
                    if (!words.closes(opens, at)) return false
                    opened[opens] = true
                    inside = CLOSING[opens]
                } else {
                    val closes = CLOSING.indexOf(c)
                    if (closes >= 0 && !opened[closes]) return false
                }
                at++
                if (c !in NEVER_AT_THE_END) kept = at
            }
            return false
        }
    }

    private const val OPENING = "({<"
    private const val CLOSING = ")}>"

    private fun isStop(c: Char) = c <= ' ' || c in '\u007F'..'\u00A0' || c in "\"\u200B\u3001\u3002" || MessageText.isBlank(c) || c == '\u2028' || c == '\u2029'
}
