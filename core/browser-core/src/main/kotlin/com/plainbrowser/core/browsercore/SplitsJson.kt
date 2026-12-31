package com.plainbrowser.core.browsercore

/**
 * A window's splits as the database keeps them, in the iPhone's form: `[{"id":"...","tabs":["...","..."],"focused":0}]`, with no splits written
 * as an empty text. The iPhone's encoder writes an object's keys in an order that changes from one launch to the next, so the two phones' texts
 * are the same up to that order; here it is always id, tabs, focused.
 */
object SplitsJson {
    fun encode(splits: List<TabSplit>): String {
        if (splits.isEmpty()) return ""
        return splits.joinToString(",", "[", "]") { split ->
            val tabs = split.tabs.joinToString(",") { "\"${it.iosText}\"" }
            """{"id":"${split.id.iosText}","tabs":[$tabs],"focused":${split.focused}}"""
        }
    }

    /**
     * The splits in [text]; none when it is empty or any part of it is not as it should be. A focus that is neither half is the left one: the
     * iPhone keeps the number and its store then makes it 0. `TabStore` checks the rest.
     */
    fun decode(text: String): List<TabSplit> = try {
        (JsonText(text).read() as List<*>).map { item ->
            val fields = item as Map<*, *>
            val focused = requireNotNull((fields["focused"] as JsonNumber).whole)
            TabSplit(id(fields["id"]), (fields["tabs"] as List<*>).map(::id), if (focused == 1L) 1 else 0)
        }
    } catch (_: IllegalArgumentException) {
        emptyList()
    } catch (_: ClassCastException) {
        emptyList()
    } catch (_: NullPointerException) {
        emptyList()
    }

    private fun id(value: Any?): TabID = requireNotNull(uuidOrNull(value as String))
}

/** A number as it was written: a `Double` would round it. */
internal class JsonNumber(private val text: String) {
    /**
     * The number as the iPhone's decoder makes an `Int` of it, or null where that fails: written as a whole number it is exact and must fit 64
     * bits; written with a point or an exponent it is read as a `Double` first, which must be whole and fit.
     */
    val whole: Long?
        get() {
            if (text.none { it == '.' || it == 'e' || it == 'E' }) return text.toLongOrNull()
            val read = text.toDouble()
            // 2^63 itself does not fit.
            return if (read == Math.rint(read) && read >= Long.MIN_VALUE.toDouble() && read < -Long.MIN_VALUE.toDouble()) read.toLong() else null
        }

    override fun toString() = text
}

/**
 * Reads one JSON text into maps, lists, texts, numbers ([JsonNumber]), booleans and null. Throws `IllegalArgumentException` when it is not JSON.
 * [maxDepth] is how deep lists and maps may be in each other. Half of a character, which the iPhone's readers refuse, is one more fault unless
 * [keepsHalves].
 */
class JsonText(private val text: String, private val maxDepth: Int = 64, private val keepsHalves: Boolean = false) {
    private var at = 0

    fun read(): Any? {
        val value = value(0)
        space()
        require(at == text.length)
        return value
    }

    private fun value(depth: Int): Any? {
        require(depth < maxDepth)
        space()
        return when (peek()) {
            '{' -> {
                val fields = LinkedHashMap<String, Any?>()
                items('}') {
                    space()
                    val name = string()
                    space()
                    take(':')
                    fields.putIfAbsent(name, value(depth + 1))
                }
                fields
            }
            '[' -> ArrayList<Any?>().also { list -> items(']') { list += value(depth + 1) } }
            '"' -> string()
            't' -> word("true", true)
            'f' -> word("false", false)
            'n' -> word("null", null)
            else -> number()
        }
    }

    private inline fun items(end: Char, item: () -> Unit) {
        at++
        space()
        if (peek() == end) {
            at++
            return
        }
        while (true) {
            item()
            space()
            if (peek() == end) break
            take(',')
            // The iPhone's reader takes a comma after the last item.
            space()
            if (peek() == end) break
        }
        at++
    }

    private fun string(): String {
        take('"')
        val out = StringBuilder()
        while (true) {
            val c = peek()
            at++
            when {
                c == '"' -> {
                    require(keepsHalves || out.indices.none { out[it].isSurrogate() && !isHalfOfPair(out, it) })
                    return out.toString()
                }
                c < ' ' -> throw IllegalArgumentException("a control character in a text")
                c != '\\' -> out.append(c)
                else -> out.append(escaped())
            }
        }
    }

    private fun isHalfOfPair(text: CharSequence, at: Int) = if (text[at].isHighSurrogate()) at + 1 < text.length && text[at + 1].isLowSurrogate()
    else at > 0 && text[at - 1].isHighSurrogate()

    private fun escaped(): Char {
        val c = peek()
        at++
        return when (c) {
            '"', '\\', '/' -> c
            'b' -> '\b'
            'f' -> '\u000C'
            'n' -> '\n'
            'r' -> '\r'
            't' -> '\t'
            'u' -> {
                require(at + 4 <= text.length)
                val digits = text.substring(at, at + 4)
                require(digits.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' })
                at += 4
                digits.toInt(16).toChar()
            }
            else -> throw IllegalArgumentException("an unknown escape")
        }
    }

    private fun number(): JsonNumber {
        val match = NUMBER.matchAt(text, at) ?: throw IllegalArgumentException("not a value")
        at += match.value.length
        require(!match.value.toDouble().isInfinite()) { "a number that no Double holds" }
        return JsonNumber(match.value)
    }

    private fun word(word: String, value: Any?): Any? {
        require(text.startsWith(word, at))
        at += word.length
        return value
    }

    private fun take(c: Char) {
        require(peek() == c)
        at++
    }

    private fun peek(): Char {
        require(at < text.length)
        return text[at]
    }

    private fun space() {
        while (at < text.length && text[at] in " \t\n\r") at++
    }

    private companion object {
        val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")
    }
}
