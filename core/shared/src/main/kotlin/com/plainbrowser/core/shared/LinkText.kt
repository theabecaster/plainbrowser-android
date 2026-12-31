package com.plainbrowser.core.shared

/**
 * An address taken apart and written the way the iPhone's `URL(string:)` does it, so both phones open the same page for one link and refuse the
 * same links. Checked against it with 57,000 addresses, damaged ones among them.
 *
 * A part that holds a character it may not have is percent-encoded as a whole, a `%` in it too; a part without one stays as it is. The host, the
 * port and the scheme are never repaired: an address that is wrong there is none.
 *
 * [host] is only for telling a web page and a command of Plain. What a person sees or a site is allowed comes from the page the engine committed.
 */
internal class LinkText private constructor(
    /** As written, in any case. */
    val scheme: String,
    /** Without percent escapes, an IP address with its brackets. Null when the address has none, or one whose escapes are no text. */
    val host: String?,
    /** Still percent-encoded. */
    val query: String?,
    /** The whole address, as it may leave this module: the raw text never does, an engine could read another host in it. */
    val text: String,
) {
    val isWebPage: Boolean get() = (scheme.equals("http", ignoreCase = true) || scheme.equals("https", ignoreCase = true)) && !host.isNullOrEmpty()

    /** The value of the first part of the query with this name; null when there is none, when it has no `=`, and when its escapes are no text. */
    fun value(name: String): String? = item(name)?.value

    /** Whether the query has a part with this name, with a value or not. */
    fun has(name: String): Boolean = item(name) != null

    /** Whether the first part of the query with this name has a value whose escapes are no text. */
    fun isUnreadable(name: String): Boolean = item(name)?.run { hasValue && value == null } == true

    private class Item(val hasValue: Boolean, val value: String?)

    private fun item(name: String): Item? {
        for (part in (query ?: return null).splitToSequence('&')) {
            val equals = part.indexOf('=')
            if (decoded(if (equals < 0) part else part.substring(0, equals)) != name) continue
            return Item(equals >= 0, if (equals < 0) null else decoded(part.substring(equals + 1)))
        }
        return null
    }

    companion object {
        /** Null for whatever is no whole address with a scheme. Never throws, and takes time in step with the length. */
        fun parse(text: String, hostNames: HostNames): LinkText? {
            val colon = text.indexOfAny(charArrayOf(':', '/', '?', '#'))
            if (colon < 0 || text[colon] != ':' || !isScheme(text, colon) || hasHalfCharacter(text)) return null
            val fragmentStart = text.indexOf('#', colon).let { if (it < 0) text.length else it }
            val queryStart = text.indexOf('?', colon).let { if (it < 0 || it > fragmentStart) fragmentStart else it }
            val out = StringBuilder(text.length + 16).append(text, 0, colon + 1)
            var host: String? = null
            var port = out.length
            var portEnd = port
            var pathStart = colon + 1
            if (text.startsWith("//", pathStart)) {
                val start = pathStart + 2
                pathStart = text.indexOf('/', start).let { if (it < 0 || it > queryStart) queryStart else it }
                out.append("//")
                val authority = text.substring(start, pathStart)
                host = decoded(authority(authority, hostNames, out) ?: return null)
                portEnd = out.length
                port = portEnd - portLength(authority)
            }
            out.append(repaired(text.substring(pathStart, queryStart), IN_PATH))
            val query = if (queryStart < fragmentStart) repaired(text.substring(queryStart + 1, fragmentStart), IN_QUERY) else null
            if (query != null) out.append('?').append(query)
            if (fragmentStart < text.length) out.append('#').append(repaired(text.substring(fragmentStart + 1), IN_QUERY))
            // Once a part was changed, the iPhone writes the port as a number: without zeros in front, and not at all when it is none.
            if (port < portEnd && !out.contentEquals(text)) {
                out.replace(port, portEnd, out.substring(port + 1, portEnd).toLongOrNull()?.let { ":$it" }.orEmpty())
            }
            return LinkText(text.substring(0, colon), host, query, out.toString())
        }

        /** The length of the port of a good [authority], with its colon; 0 without one. */
        private fun portLength(authority: String): Int {
            val colon = authority.lastIndexOf(':')
            return if (colon > maxOf(authority.lastIndexOf('@'), authority.lastIndexOf(']'))) authority.length - colon else 0
        }

        /** [text] as one value of a query. */
        fun encodedValue(text: String): String = encoded(text, IN_VALUE)

        /** Writes name, password, host and port to [out] and returns the host still percent-encoded; null when it is none. */
        private fun authority(text: String, hostNames: HostNames, out: StringBuilder): String? {
            val at = text.lastIndexOf('@')
            if (at >= 0) {
                val colon = text.indexOf(':')
                if (colon in 0 until at) {
                    out.append(repaired(text.substring(0, colon), IN_NAME)).append(':').append(repaired(text.substring(colon + 1, at), IN_NAME))
                } else {
                    out.append(repaired(text.substring(0, at), IN_NAME))
                }
                out.append('@')
            }
            val rest = text.substring(at + 1)
            val host: String
            val end: Int
            if (rest.startsWith('[')) {
                end = rest.lastIndexOf(']') + 1
                if (end == 0) return null
                val literal = literal(rest.substring(1, end - 1)) ?: return null
                out.append('[').append(literal).append(']')
                host = if (literal.isEmpty()) "" else "[$literal]"
            } else {
                end = rest.indexOf(':').let { if (it < 0) rest.length else it }
                val written = rest.substring(0, end)
                host = if (written.all { it < '\u0080' }) written else hostNames.toASCII(written) ?: return null
                if (!isValid(host, IN_NAME)) return null
                out.append(host)
            }
            if (end < rest.length && (rest[end] != ':' || (end + 1 until rest.length).any { rest[it] !in '0'..'9' })) return null
            out.append(rest, end, rest.length)
            return host
        }

        /** What stands between the brackets: an IP address, and behind a `%` the name of a network, which alone is encoded where it must be. */
        private fun literal(text: String): String? {
            val zone = text.indexOf('%').let { if (it < 0) text.length else it }
            if ((0 until zone).any { text[it] != ':' && !isIn(text[it], IN_NAME) }) return null
            if (zone == text.length) return text
            val name = text.substring(zone)
            if (name.startsWith("%25") && isValid(name, IN_ZONE)) return text
            return text.substring(0, zone) + "%25" + encoded(name.removePrefix(if (name.startsWith("%25")) "%25" else "%"), IN_ZONE)
        }

        private fun isScheme(text: String, end: Int) = end > 0 && isLetter(text[0]) &&
            (1 until end).all { isLetter(text[it]) || text[it] in '0'..'9' || text[it] in "+-." }

        private fun isLetter(c: Char) = c in 'a'..'z' || c in 'A'..'Z'

        /** Half of a character outside the first 65,536: a text on the iPhone cannot hold one. */
        private fun hasHalfCharacter(text: String): Boolean {
            var at = 0
            while (at < text.length) {
                val point = text.codePointAt(at)
                if (point in 0xD800..0xDFFF) return true
                at += Character.charCount(point)
            }
            return false
        }

        private fun repaired(text: String, allowed: BooleanArray) = if (isValid(text, allowed)) text else encoded(text, allowed)

        private fun isIn(c: Char, allowed: BooleanArray) = c.code < allowed.size && allowed[c.code]

        /** Only allowed characters and whole percent escapes. */
        private fun isValid(text: String, allowed: BooleanArray): Boolean {
            var at = 0
            while (at < text.length) {
                if (text[at] == '%') {
                    if (escapedByte(text, at) < 0) return false
                    at += 3
                } else {
                    if (!isIn(text[at], allowed)) return false
                    at++
                }
            }
            return true
        }

        private fun encoded(text: String, allowed: BooleanArray): String {
            if (text.all { isIn(it, allowed) }) return text
            val out = StringBuilder(text.length + 16)
            for (byte in text.toByteArray()) {
                val c = (byte.toInt() and 0xFF).toChar()
                if (isIn(c, allowed)) out.append(c) else out.append('%').append(HEX[c.code shr 4]).append(HEX[c.code and 15])
            }
            return out.toString()
        }

        /** The byte of the escape at [at], or -1 when it is broken. */
        internal fun escapedByte(text: String, at: Int): Int {
            if (at + 2 >= text.length) return -1
            val high = hexValue(text[at + 1])
            val low = hexValue(text[at + 2])
            return if (high < 0 || low < 0) -1 else high * 16 + low
        }

        private fun hexValue(c: Char) = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> -1
        }

        /** Without percent escapes, or null when the bytes are no UTF-8. A byte order mark in front goes, as on the iPhone. */
        private fun decoded(text: String): String? {
            if ('%' !in text) return text
            val bytes = java.io.ByteArrayOutputStream(text.length)
            var at = 0
            while (at < text.length) {
                if (text[at] == '%') {
                    val byte = escapedByte(text, at)
                    if (byte < 0) return null
                    bytes.write(byte)
                    at += 3
                } else {
                    // Everything here is ASCII: what is not was encoded before.
                    bytes.write(text[at].code)
                    at++
                }
            }
            return try {
                Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())).toString().removePrefix("\uFEFF")
            } catch (_: java.nio.charset.CharacterCodingException) {
                null
            }
        }

        private const val HEX = "0123456789ABCDEF"

        private fun allowed(marks: String) = BooleanArray(128) { it.toChar().let { c -> isLetter(c) || c in '0'..'9' || c in marks } }

        private val IN_ZONE = allowed("-._~")
        private val IN_NAME = allowed("-._~!$&'()*+,;=")
        private val IN_PATH = allowed("-._~!$&'()*+,;=:@/")
        private val IN_QUERY = allowed("-._~!$&'()*+,;=:@/?")
        private val IN_VALUE = allowed("-._~!$'()*+,;:@/?")
    }
}
