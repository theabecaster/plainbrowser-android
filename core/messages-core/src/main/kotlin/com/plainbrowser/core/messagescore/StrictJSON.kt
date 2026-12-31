package com.plainbrowser.core.messagescore

/**
 * The one reader of JSON of all of Messages (protocol 9, wire 3): I-JSON, RFC 7493. The JSON of a body is signed, so two phones must never
 * read it in two ways; every library reads some of what is refused here.
 *
 * Refused, each with a [JSONException]: what is not UTF-8, halves of surrogate pairs and noncharacters, a name twice in one object, more than
 * 32 levels, anything after the value.
 */
object StrictJSON {
    internal const val MAX_DEPTH = 32
    /** The greatest number of the wire. No version, place or time of the server is above it. */
    const val MAX_WHOLE = (1uL shl 53) - 1uL

    /** Every number that is not whole, or too large, stays a [JSONValue.OtherNumber]; the caller refuses it. */
    fun parse(bytes: ByteArray): JSONValue = parse(bytes, isStrict = true)

    /**
     * The head of a refusal, and nothing else: a name may be there twice, and [JSONValue.member] gives the first, as the iPhone reads it. Nothing
     * in it is signed or kept.
     */
    fun parseRefusal(bytes: ByteArray): JSONValue = parse(bytes, isStrict = false)

    private fun parse(bytes: ByteArray, isStrict: Boolean): JSONValue {
        // What is checked is what is read, also when the caller's array changes meanwhile.
        val own = bytes.clone()
        if (!isUTF8(own)) throw JSONException(JSONError.InvalidUTF8)
        return Parser(own, isStrict).document()
    }

    /**
     * An answer of the server, or a push payload: every number must be whole, 0 to 2^53 - 1. With [allowRelevanceScore] the member
     * `relevance-score` of `aps` is a number of 0 to 1 instead, whole or not.
     */
    fun parseWire(bytes: ByteArray, allowRelevanceScore: Boolean = false): JSONValue {
        val value = parse(bytes)
        val score = if (allowRelevanceScore) value.member("aps")?.member("relevance-score") else null
        if (!hasOnlyWhole(value, score) || !isScore(score)) throw JSONException(JSONError.BadNumber)
        return value
    }

    /** [exempt] is one place in the tree, not every number that is equal to it. */
    private fun hasOnlyWhole(value: JSONValue, exempt: JSONValue?): Boolean = when (value) {
        is JSONValue.Object -> value.members.all { hasOnlyWhole(it.value, exempt) }
        is JSONValue.Array -> value.items.all { hasOnlyWhole(it, exempt) }
        is JSONValue.OtherNumber -> value === exempt
        else -> true
    }

    /** A score that is no number is not judged here: the iPhone's reader lets the type of the payload do that. */
    private fun isScore(score: JSONValue?): Boolean = when (score) {
        is JSONValue.Whole -> score.number <= 1uL
        is JSONValue.OtherNumber -> score.text.toDouble() in 0.0..1.0
        else -> true
    }

    /** RFC 3629: no overlong forms, no surrogates, nothing above U+10FFFF. The JDK's decoders replace what is wrong, or need a buffer. */
    private fun isUTF8(bytes: ByteArray): Boolean {
        fun at(i: Int) = if (i < bytes.size) bytes[i].toInt() and 0xFF else -1
        var i = 0
        while (i < bytes.size) {
            val first = at(i)
            // How many bytes follow the first, and where the second may lie; the others are 80 to BF.
            val more = when (first) {
                in 0x00..0x7F -> 0
                in 0xC2..0xDF -> 1
                in 0xE0..0xEF -> 2
                in 0xF0..0xF4 -> 3
                else -> return false
            }
            val low = if (first == 0xE0) 0xA0 else if (first == 0xF0) 0x90 else 0x80
            val high = if (first == 0xED) 0x9F else if (first == 0xF4) 0x8F else 0xBF
            if (more > 0 && at(i + 1) !in low..high) return false
            for (rest in 2..more) if (at(i + rest) !in 0x80..0xBF) return false
            i += more + 1
        }
        return true
    }

    /** Reads bytes that are known to be UTF-8. */
    private class Parser(private val bytes: ByteArray, private val isStrict: Boolean) {
        private var at = 0

        fun document(): JSONValue {
            space()
            val value = value(0)
            space()
            if (at != bytes.size) refuse()
            return value
        }

        private fun refuse(error: JSONError = JSONError.Syntax): Nothing = throw JSONException(error)

        private fun space() {
            while (at < bytes.size && (bytes[at] == SPACE || bytes[at] == TAB || bytes[at] == LF || bytes[at] == CR)) at++
        }

        private fun peek(): Char = if (at < bytes.size) (bytes[at].toInt() and 0xFF).toChar() else refuse()

        private fun take(c: Char) {
            if (peek() != c) refuse()
            at++
        }

        private fun value(depth: Int): JSONValue {
            if (depth >= MAX_DEPTH) refuse(JSONError.TooDeep)
            return when (peek()) {
                '{' -> {
                    val members = ArrayList<JSONValue.Member>()
                    // Many names with one hash do not make it slow: such a set sorts them. Texts are equal only char by char.
                    val names = HashSet<String>()
                    items('}') {
                        val name = string()
                        if (!names.add(name) && isStrict) refuse(JSONError.DuplicateMember)
                        space()
                        take(':')
                        space()
                        members += JSONValue.Member(name, value(depth + 1))
                    }
                    JSONValue.Object(members)
                }
                '[' -> JSONValue.Array(ArrayList<JSONValue>().also { items -> items(']') { items += value(depth + 1) } })
                '"' -> JSONValue.Text(string())
                't' -> word("true", JSONValue.Bool(true))
                'f' -> word("false", JSONValue.Bool(false))
                'n' -> word("null", JSONValue.Null)
                else -> number()
            }
        }

        private inline fun items(end: Char, item: () -> Unit) {
            at++
            space()
            if (peek() != end) {
                while (true) {
                    space()
                    item()
                    space()
                    if (peek() == end) break
                    take(',')
                }
            }
            at++
        }

        private fun word(word: String, value: JSONValue): JSONValue {
            for (c in word) take(c)
            return value
        }

        private fun number(): JSONValue {
            val start = at
            if (peek() == '-') at++
            val whole = at
            digits()
            if (bytes[whole] == ZERO && at - whole > 1) refuse()
            val end = at
            if (at < bytes.size && peek() == '.') {
                at++
                digits()
            }
            if (at < bytes.size && (peek() == 'e' || peek() == 'E')) {
                at++
                if (peek() == '+' || peek() == '-') at++
                digits()
            }
            val text = String(bytes, start, at - start, Charsets.US_ASCII)
            // 16 digits are enough for 2^53 - 1, and too few to pass 2^64.
            val number = if (start == whole && at == end && text.length <= 16) text.toULong() else null
            return if (number != null && number <= MAX_WHOLE) JSONValue.Whole(number) else JSONValue.OtherNumber(text)
        }

        private fun digits() {
            val start = at
            while (at < bytes.size && bytes[at] in ZERO..NINE) at++
            if (at == start) refuse()
        }

        /** A noncharacter is refused at the end of its string, so that another fault in the string is named first, as on the iPhone. */
        private fun string(): String {
            take('"')
            var start = at
            var built: StringBuilder? = null
            while (true) {
                when (val c = peek()) {
                    '"' -> {
                        val rest = String(bytes, start, at - start, Charsets.UTF_8)
                        at++
                        val text = built?.append(rest)?.toString() ?: rest
                        if (hasNoncharacter(text)) refuse(JSONError.InvalidUTF8)
                        return text
                    }
                    '\\' -> {
                        val out = built ?: StringBuilder().also { built = it }
                        out.append(String(bytes, start, at - start, Charsets.UTF_8))
                        at++
                        escaped(out)
                        start = at
                    }
                    else -> if (c < ' ') refuse() else at++
                }
            }
        }

        private fun escaped(out: StringBuilder) {
            val c = peek()
            at++
            when (c) {
                '"', '\\', '/' -> out.append(c)
                'b' -> out.append('\b')
                'f' -> out.append('\u000C')
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                'u' -> {
                    val unit = hex4()
                    if (unit.isLowSurrogate()) refuse(JSONError.InvalidUTF8)
                    out.append(unit)
                    if (!unit.isHighSurrogate()) return
                    // The other half has to follow at once, as an escape too.
                    if (at + 2 > bytes.size || bytes[at] != BACKSLASH || bytes[at + 1] != SMALL_U) refuse(JSONError.InvalidUTF8)
                    at += 2
                    val low = hex4()
                    if (!low.isLowSurrogate()) refuse(JSONError.InvalidUTF8)
                    out.append(low)
                }
                else -> refuse()
            }
        }

        private fun hex4(): Char {
            var unit = 0
            repeat(4) {
                val digit = Hex.nibble(peek())
                if (digit < 0) refuse()
                unit = unit shl 4 or digit
                at++
            }
            return unit.toChar()
        }

        private fun hasNoncharacter(text: String): Boolean {
            for (i in text.indices) {
                val c = text[i]
                if (c < '\uD800') continue
                if (c in '\uFDD0'..'\uFDEF' || c >= '\uFFFE') return true
                // The last two of every plane above the first: the low half ends on FE or FF, the high half on the last bits of its plane.
                if (c.isLowSurrogate() && Character.toCodePoint(text[i - 1], c) and 0xFFFE == 0xFFFE) return true
            }
            return false
        }
    }

    private const val SPACE = 0x20.toByte()
    private const val TAB = 0x09.toByte()
    private const val LF = 0x0A.toByte()
    private const val CR = 0x0D.toByte()
    private const val ZERO = 0x30.toByte()
    private const val NINE = 0x39.toByte()
    private const val BACKSLASH = 0x5C.toByte()
    private const val SMALL_U = 0x75.toByte()
}
