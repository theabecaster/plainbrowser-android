package com.plainbrowser.core.browsercore

/**
 * An address in its parts, read as Foundation's `URL(string:)` and `URLComponents` read it on the iPhone, where the address rules are written with
 * them. `java.net.URI` refuses what they repair and knows no international host. Checked against Foundation's own answers (AddressTraceTests).
 *
 * [text] is the address as it is written out: what is not allowed in a part is percent-encoded there ("/a b" is "/a%20b"), and a host typed in
 * other letters is in its ASCII form. An address that was fine is kept letter for letter. It is only cut into its parts: nothing is decoded or
 * copied until a part is asked for.
 */
internal class WebAddress private constructor(
    val text: String,
    /** Where the colon of the scheme is; -1 without one. */
    private val schemeEnd: Int,
    /** Where the authority begins, after its two slashes; -1 without one. */
    private val authority: Int,
    /** Where the `@` after the user is; -1 without one. */
    private val userEnd: Int,
    private val hostEnd: Int,
    private val pathStart: Int,
    /** Where the `?` is; -1 without one. */
    private val queryMark: Int,
    /** Where the `#` is; -1 without one. */
    private val fragmentMark: Int,
) {
    private val hostStart get() = if (userEnd >= 0) userEnd + 1 else authority
    private val queryEnd get() = if (fragmentMark >= 0) fragmentMark else text.length
    private val pathEnd get() = if (queryMark >= 0) queryMark else queryEnd

    val scheme: String? get() = if (schemeEnd < 0) null else text.substring(0, schemeEnd)

    /** Whether the scheme is [name], in letters of any size. */
    fun hasScheme(name: String): Boolean = schemeEnd == name.length && text.startsWith(name, ignoreCase = true)
    val isWeb: Boolean get() = hasScheme("https") || hasScheme("http")

    /** Whether a user or a password stands before the host, be it an empty one. */
    val hasUser: Boolean get() = userEnd >= 0

    /** The host as it is written, an IPv6 address in its brackets. Null without an authority; empty for "https:///a". */
    val encodedHost: String? get() = if (authority < 0) null else text.substring(hostStart, hostEnd)

    /** Whether there is a host to go to. As on the iPhone, a port or a user makes one of an empty one. */
    val hasHost: Boolean get() = authority >= 0 && (hostEnd > hostStart || hostEnd < pathStart || hasUser)

    /** The host as it is read: "bücher.de" for "xn--bcher-kva.de". Null also when it can't be read ("xn--a.com"). */
    val host: String? get() = encodedHost?.let(::readableHost)

    /** Null without one, and for one that no number holds. */
    val port: Long? get() = if (authority < 0 || hostEnd + 1 >= pathStart) null else text.substring(hostEnd + 1, pathStart).toLongOrNull()

    /** Still encoded, as are [query] and [fragment]. */
    val path: String get() = text.substring(pathStart, pathEnd)
    val query: String? get() = if (queryMark < 0) null else text.substring(queryMark + 1, queryEnd)
    val hasFragment: Boolean get() = fragmentMark >= 0
    val fragment: String? get() = if (fragmentMark < 0) null else text.substring(fragmentMark + 1)

    /** This address with another query; null takes the `?` away too. */
    fun withQuery(query: String?): String =
        (if (authority < 0) text.substring(0, pathEnd) else text.substring(0, hostEnd) + keptPort() + text.substring(pathStart, pathEnd)) + (if (query == null) "" else "?$query") + text.substring(queryEnd)

    fun withoutFragment(): String = if (fragmentMark < 0) text else text.substring(0, fragmentMark)

    /** What stands before the path: scheme, user, password, host and port. */
    val beforePath: String get() = text.substring(0, pathStart)

    /** The front page of this address's site: no user, path, query or fragment. */
    fun origin(): String = text.substring(0, authority) + text.substring(hostStart, pathStart) + "/"

    /** This address with the path "/" where it has a host and no path: "https://a.com" and "https://a.com/" are one page. */
    fun withRootPath(): String =
        if (authority < 0 || pathEnd > pathStart) text else text.substring(0, hostEnd) + keptPort() + "/" + text.substring(pathEnd)

    /** This address with another host, which is in its ASCII form. Null when a host can't stand before its path. */
    fun withHost(host: String): String? = when {
        authority >= 0 -> text.substring(0, hostStart) + host + keptPort() + text.substring(pathStart)
        pathEnd == pathStart || text[pathStart] == '/' -> text.substring(0, pathStart) + "//" + host + text.substring(pathStart)
        else -> null
    }

    /** This address with another scheme. It is written again, so its port is too (see [keptPort]). */
    fun withScheme(scheme: String): String =
        if (authority < 0) scheme + text.substring(schemeEnd) else scheme + text.substring(schemeEnd, hostEnd) + keptPort() + text.substring(pathStart)

    /** The same without its port, which was the one of the old [scheme]. */
    fun withoutPort(scheme: String): String = scheme + text.substring(schemeEnd, hostEnd) + text.substring(pathStart)

    /** The port from its number: "080" is 80, and a colon with nothing after it goes. */
    private fun writtenPort(): String = port?.let { ":$it" }.orEmpty()

    /** The same when only another part changes: then a number too big for a port stays as it is, and the address opens nothing. */
    private fun keptPort(): String = if (port == null && hostEnd + 1 < pathStart) text.substring(hostEnd, pathStart) else writtenPort()

    // Making one from any text

    /** This address with all its parts allowed, or null when its host is none. */
    private fun cleaned(): String? {
        val isIPv6 = authority >= 0 && hostEnd > hostStart && text[hostStart] == '['
        val hostFits = authority < 0 || isIPv6 || isAllowed(hostStart, hostEnd, HOST)
        // The network interface after an IPv6 address: "%en0" is written "%25en0".
        val zone = if (isIPv6) text.indexOf('%', hostStart).let { if (it < hostEnd) it else -1 } else -1
        val userFits = userEnd < 0 || isUserAllowed()
        val pathFits = isAllowed(pathStart, pathEnd, PATH)
        val queryFits = queryMark < 0 || isAllowed(queryMark + 1, queryEnd, QUERY)
        val fragmentFits = fragmentMark < 0 || isAllowed(fragmentMark + 1, text.length, QUERY)
        val zoneFits = zone < 0 || text.startsWith("%25", zone) && isAllowed(zone, hostEnd - 1, ZONE)
        if (hostFits && zoneFits && userFits && pathFits && queryFits && fragmentFits) return text

        val out = StringBuilder(text.length + 16)
        out.append(text, 0, maxOf(authority, schemeEnd + 1))
        if (authority >= 0) {
            if (userEnd >= 0) {
                if (userFits) out.append(text, authority, userEnd) else appendUser(out)
                out.append('@')
            }
            when {
                !hostFits -> {
                    out.append(Idna.toAscii(text.substring(hostStart, hostEnd)) ?: return null)
                }
                zoneFits -> out.append(text, hostStart, hostEnd)
                else -> out.append(text, hostStart, zone).also { encode(it, zone, hostEnd - 1, ZONE) }.append(']')
            }
            out.append(writtenPort())
        }
        when {
            pathFits -> out.append(text, pathStart, pathEnd)
            // "a:b" would begin with a scheme.
            authority < 0 && text[pathStart] != '/' -> {
                val first = text.indexOf('/', pathStart).let { if (it < 0 || it > pathEnd) pathEnd else it }
                encode(out, pathStart, first, FIRST)
                encode(out, first, pathEnd, PATH)
            }
            else -> encode(out, pathStart, pathEnd, PATH)
        }
        if (queryMark >= 0) {
            out.append('?')
            if (queryFits) out.append(text, queryMark + 1, queryEnd) else encode(out, queryMark + 1, queryEnd, QUERY)
        }
        if (fragmentMark >= 0) {
            out.append('#')
            if (fragmentFits) out.append(text, fragmentMark + 1, text.length) else encode(out, fragmentMark + 1, text.length, QUERY)
        }
        return out.toString()
    }

    /** The colon between the user and the password; [userEnd] without a password. */
    private val passwordMark get() = text.indexOf(':', authority).let { if (it < 0 || it > userEnd) userEnd else it }

    private fun isUserAllowed() = passwordMark.let { isAllowed(authority, it, USER) && (it == userEnd || isAllowed(it + 1, userEnd, USER)) }

    private fun appendUser(out: StringBuilder) {
        val colon = passwordMark
        if (isAllowed(authority, colon, USER)) out.append(text, authority, colon) else encode(out, authority, colon, USER)
        if (colon == userEnd) return
        out.append(':')
        if (isAllowed(colon + 1, userEnd, USER)) out.append(text, colon + 1, userEnd) else encode(out, colon + 1, userEnd, USER)
    }

    private fun isAllowed(start: Int, end: Int, part: Int) = isAllowed(text, start, end, part)

    /** Adds a part with every sign that is not allowed there encoded, and every `%` too: a part with one mistake has no encoding of its own. */
    private fun encode(out: StringBuilder, start: Int, end: Int, part: Int) = appendEncoded(out, text.substring(start, end)) { isAllowedSign(it, part) }

    companion object {
        /** The address in [text], or null when it is none. */
        fun of(text: String): WebAddress? {
            val cut = cut(text) ?: return null
            val clean = cut.cleaned() ?: return null
            return if (clean === text) cut else cut(clean)
        }

        private fun cut(text: String): WebAddress? {
            if (text.isEmpty()) return null
            var at = 0
            while (at < text.length && text[at] != ':' && text[at] != '/' && text[at] != '?' && text[at] != '#') at++
            val schemeEnd = if (at < text.length && text[at] == ':') at else -1
            if (schemeEnd >= 0 && !AddressBarSuggestions.isScheme(text, schemeEnd)) return null
            val fragmentMark = text.indexOf('#')
            val end = if (fragmentMark < 0) text.length else fragmentMark
            val queryMark = text.indexOf('?').let { if (it > end) -1 else it }
            val pathEnd = if (queryMark < 0) end else queryMark
            val start = schemeEnd + 1
            if (!text.startsWith("//", start)) return WebAddress(text, schemeEnd, -1, -1, start, start, queryMark, fragmentMark)

            val authority = start + 2
            val pathStart = text.indexOf('/', authority).let { if (it < 0 || it > pathEnd) pathEnd else it }
            val userEnd = if (pathStart == authority) -1 else text.lastIndexOf('@', pathStart - 1).let { if (it < authority) -1 else it }
            val hostStart = if (userEnd < 0) authority else userEnd + 1
            val hostEnd = if (hostStart < pathStart && text[hostStart] == '[') {
                val bracket = text.indexOf(']', hostStart)
                if (bracket < 0 || bracket >= pathStart) return null
                val zone = text.indexOf('%', hostStart).let { if (it < 0 || it > bracket) bracket else it }
                if ((hostStart + 1 until zone).any { !isIPv6Sign(text[it]) }) return null
                bracket + 1
            } else {
                text.indexOf(':', hostStart).let { if (it < 0 || it > pathStart) pathStart else it }
            }
            if (hostEnd < pathStart && (text[hostEnd] != ':' || (hostEnd + 1 until pathStart).any { text[it] !in '0'..'9' })) return null
            return WebAddress(text, schemeEnd, authority, userEnd, hostEnd, pathStart, queryMark, fragmentMark)
        }

        /** Whether an ASCII host has only signs that a host may have. */
        fun isHost(text: String): Boolean = isAllowed(text, 0, text.length, HOST)

        /** What Foundation lets stand between the brackets; whether it is an address of six is not asked there. */
        private fun isIPv6Sign(c: Char) = isAllowedSign(c, FIRST) || c == ':'

        /** A host of an address as it is read (see [host]). */
        fun readableHost(encoded: String): String? = when {
            '%' in encoded -> percentDecoded(encoded)
            Idna.hasEncodedLabel(encoded) -> Idna.toUnicode(encoded)
            else -> encoded
        }

        // Which ASCII signs may stand in which part (RFC 3986).
        private const val HOST = 1
        private const val USER = 2
        private const val PATH = 4
        private const val QUERY = 8
        /** The piece of a path before its first slash, where nothing else tells a colon from a scheme's. */
        private const val FIRST = 16
        /** The network interface after an IPv6 address. */
        private const val ZONE = 32
        private val allowed = ByteArray(128).also { signs ->
            fun add(text: String, parts: Int) = text.forEach { signs[it.code] = (signs[it.code].toInt() or parts).toByte() }
            add("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._~", HOST or USER or PATH or QUERY or FIRST or ZONE)
            add("!$&'()*+,;=", HOST or USER or PATH or QUERY or FIRST)
            add("@", PATH or QUERY or FIRST)
            add(":/", PATH or QUERY)
            add("?", QUERY)
        }

        private fun isAllowedSign(c: Char, part: Int) = c.code < 128 && allowed[c.code].toInt() and part != 0

        /** Whether a part can stand as it is: signs that are allowed there, and every `%` with its two digits. */
        private fun isAllowed(text: String, start: Int, end: Int, part: Int): Boolean {
            var at = start
            while (at < end) {
                if (text[at] == '%') {
                    if (at + 2 >= end || hexValue(text[at + 1]) < 0 || hexValue(text[at + 2]) < 0) return false
                    at += 3
                } else {
                    if (!isAllowedSign(text[at], part)) return false
                    at++
                }
            }
            return true
        }
    }
}

/** Swift's `addingPercentEncoding`: the UTF-8 bytes of what [isKept] refuses. */
internal fun String.percentEncoded(isKept: (Char) -> Boolean): String =
    if (all(isKept)) this else StringBuilder(length + 16).also { appendEncoded(it, this, isKept) }.toString()

private const val HEX = "0123456789ABCDEF"

private inline fun appendEncoded(out: StringBuilder, text: String, isKept: (Char) -> Boolean) {
    var at = 0
    while (at < text.length) {
        val c = text[at]
        if (isKept(c)) {
            out.append(c)
            at++
            continue
        }
        val length = Character.charCount(text.codePointAt(at))
        for (byte in text.substring(at, at + length).toByteArray()) out.append('%').append(HEX[(byte.toInt() shr 4) and 15]).append(HEX[byte.toInt() and 15])
        at += length
    }
}

private fun hexValue(c: Char): Int = when (c) {
    in '0'..'9' -> c - '0'
    in 'a'..'f' -> c - 'a' + 10
    in 'A'..'F' -> c - 'A' + 10
    else -> -1
}

/** Swift's `removingPercentEncoding`: null when a `%` has no two digits after it, or when the bytes are no UTF-8. */
internal fun percentDecoded(text: String): String? {
    if ('%' !in text) return text
    val out = java.io.ByteArrayOutputStream(text.length)
    var at = 0
    while (at < text.length) {
        if (text[at] != '%') {
            val length = Character.charCount(text.codePointAt(at))
            out.write(text.substring(at, at + length).toByteArray())
            at += length
            continue
        }
        val high = if (at + 2 < text.length) hexValue(text[at + 1]) else -1
        val low = if (at + 2 < text.length) hexValue(text[at + 2]) else -1
        if (high < 0 || low < 0) return null
        out.write(high * 16 + low)
        at += 3
    }
    return strictText(out.toByteArray(), Charsets.UTF_8)
}

/** The text of [bytes], or null when they are none in this [charset]. Kotlin's own puts a question mark there instead. */
internal fun strictText(bytes: ByteArray, charset: java.nio.charset.Charset): String? = try {
    charset.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
} catch (_: java.nio.charset.CharacterCodingException) {
    null
}
