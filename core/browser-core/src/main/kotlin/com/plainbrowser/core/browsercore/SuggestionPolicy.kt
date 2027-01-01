package com.plainbrowser.core.browsercore

/**
 * What typed text may go to the search engine for suggestions.
 *
 * Suggestions are for searches. An address on its way to being typed or pasted says where someone is going, and an intranet name, an IP address or
 * `localhost` says something about their network. An e-mail address, a login or a long number is personal wherever it stands. None of it is the
 * engine's business.
 */
object SuggestionPolicy {
    private val schemes = listOf("about:", "file:", "data:", "javascript:", "mailto:", "tel:", "blob:")

    /** Digits in a row that make a card or phone number. A date or a range of years has eight. */
    private const val LONG_NUMBER = 9

    /**
     * Whether [text] may be sent. It runs on every key press. Held back are:
     * - text that [AddressBarInput] would open as a page;
     * - anything with a scheme (`://`, `about:`, `mailto:`), so a pasted address never leaks;
     * - a host still being typed (`github.`, `www.`), a name with a port or a path (`intranet/`, `nas:8080`), an IPv6 address, and numbers shaped
     *   like an IP address (`192.168.`);
     * - an e-mail address, a login or a long number, wherever it stands ([hasPersonalText]).
     *
     * Text with a space in it is a search, but an address followed by words is still held back.
     */
    fun allowsRemote(text: String): Boolean {
        val trimmed = text.swiftTrimmed()
        if (trimmed.isEmpty() || hasPersonalText(trimmed)) return false
        // By Swift's characters: a sign that nobody sees must not make something else of a machine's name.
        val lower = trimmed.swiftLowercase().oneSignEach()
        if (hasScheme(lower) || isIPv6(lower) || lower.startsWith('[')) return false
        val space = lower.indexOfFirst(::isSwiftWhitespace)
        if (space >= 0) {
            // Held back when the address before the words names a path, a query, a port or a local machine ("nas:8080 login"). A public name
            // followed by words ("github.com down") is a search about that site.
            val first = lower.substring(0, space)
            return !(isLocal(first) || first.any { it in "/:?#" } && looksLikeHost(first))
        }
        return AddressBarInput.pageAddress(trimmed) == null && !lower.startsWith("www.") && !looksLikeHost(lower)
    }

    /**
     * A word with something before its `@` (`ana@`, `user:pass@host`; a bare `@name` is a search), or a long number, whatever spaces, hyphens, round
     * brackets and dots between two digits it is written with. By code points, and without an allocation: it reads the whole text on every key press.
     */
    internal fun hasPersonalText(text: String): Boolean {
        var digits = 0
        var isInWord = false
        var endsInDigit = false
        var endsInDot = false
        var at = 0
        while (at < text.length) {
            val point = text.codePointAt(at)
            at += Character.charCount(point)
            if (point == '@'.code && isInWord) return true
            isInWord = point > 0xFFFF || !isSwiftWhitespace(point.toChar())
            if (Character.isDigit(point)) {
                if (++digits == LONG_NUMBER) return true
                endsInDigit = true
                endsInDot = false
                continue
            }
            val isDot = point == '.'.code && endsInDigit
            val keepsRun = isDot || !isInWord || point == '('.code || point == ')'.code || Character.getType(point) == Character.DASH_PUNCTUATION.toInt()
            if (endsInDot || !keepsRun) digits = 0
            endsInDigit = false
            endsInDot = isDot
        }
        return false
    }

    /** `localhost` or an IP address, with or without a port, path or query. */
    private fun isLocal(token: String): Boolean {
        val start = token.indexOfFirst { it !in "/:?#" }
        val host = if (start < 0) token else token.substring(start).let { rest -> rest.substring(0, rest.indexOfFirst { it in "/:?#" }.let { if (it < 0) rest.length else it }) }
        if (host == "localhost" || host.endsWith(".localhost") || isIPv6(token)) return true
        if (host.count { it == '.' } != 3) return false
        val parts = host.split('.')
        return parts.size == 4 && parts.all { part -> part.length in 1..3 && part.all { isSwiftNumber(it.code) } }
    }

    /** A bare IPv6 address (`::1`, `fe80::1%en0`): two colons or more, and nothing else but hexadecimal digits and dots before the interface. */
    private fun isIPv6(token: String): Boolean {
        val start = token.indexOfFirst { it != '%' }.coerceAtLeast(0)
        val end = token.indexOf('%', start).let { if (it < 0) token.length else it }
        var colons = 0
        for (at in start until end) if (token[at] == ':') colons++ else if (token[at] != '.' && !isHexDigit(token[at])) return false
        return colons >= 2
    }

    /** Swift's `isHexDigit`, which takes the wide forms too. */
    internal fun isHexDigit(c: Char) = when (if (c >= '\uFF10') c - 0xFEE0 else c) {
        in '0'..'9', in 'a'..'f', in 'A'..'F' -> true
        else -> false
    }

    /** `scheme:` at the start with something after it. "define:" is a search. */
    private fun hasScheme(text: String): Boolean = "://" in text || schemes.any { text.length > it.length && text.startsWith(it) }

    /** A host, possibly with a port and a path, as people type it on the way to an address. */
    private fun looksLikeHost(text: String): Boolean {
        val end = text.indexOfFirst { it in "/?#" }.let { if (it < 0) text.length else it }
        val hasPath = end < text.length
        val colon = text.lastIndexOf(':', end - 1)
        // "define:" is a search; "nas:8080" is a host.
        if (colon >= 0 && (colon + 1 == end || (colon + 1 until end).any { text[it] !in '0'..'9' })) return false
        val host = text.substring(0, if (colon >= 0) colon else end)
        if (host.isEmpty() || !host.all { it == '.' || it == '-' || isSwiftLetter(it.code) || isSwiftNumber(it.code) }) return false

        val goesOn = colon >= 0 || hasPath
        // "intranet/", "wiki/team", "nas:8080": a word that goes on like an address is a host, except two short words around a slash.
        if ('.' !in host) return goesOn && !isShortPair(host, text.substring(end))
        if (host.all { it == '.' || isSwiftNumber(it.code) }) {
            // "3.14" is a number; "192.168." and "10.0.0" are addresses being typed.
            return host.count { it == '.' } >= 2 || goesOn || host.endsWith('.')
        }
        // "github.", "github.c", "nas.local": the last label is letters, or not typed yet. "v1.2" ends in a digit: a search.
        return !host.startsWith('.') && (goesOn || host.substringAfterLast('.').isAllLetters())
    }

    /** "and/or", "AC/DC", "24/7", "tcp/ip": common in searches, rare as paths of an intranet. */
    private fun isShortPair(host: String, rest: String): Boolean =
        rest.startsWith('/') && rest.length > 1 && host.length < 4 && rest.length < 5 && rest.drop(1).none { it in "/?#" }
}
