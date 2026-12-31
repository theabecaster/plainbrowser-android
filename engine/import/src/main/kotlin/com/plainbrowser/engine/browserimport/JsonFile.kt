package com.plainbrowser.engine.browserimport

import com.plainbrowser.core.browsercore.ImportRules
import java.io.File
import java.io.InputStreamReader
import java.io.Reader
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * A JSON file of any size, read where it lies: a value is a place in the file until somebody takes it out, so neither a million entries nor one text of
 * many megabytes is ever in memory. (kotlinx.serialization reads whole values into memory; a test compares the two.)
 *
 * It takes what the iPhone's `JSONSerialization` takes: JSON in UTF-8, a comma behind the last value too, and the first of two members with one name.
 * Like the iPhone it refuses a number beyond the largest Double; one of more than 18 digits that is too large or too small for Foundation's Decimal, which the
 * iPhone refuses too, is read here. Not more than [DEEPEST] levels, and the rest as strictly as JSON is written down: no half pair of surrogates, no bytes that are no UTF-8.
 */
internal class JsonFile(private val bytes: Bytes) {
    /** The place of the one value in the file. The whole file has been checked, so what follows needs no doubt. */
    val root: Int = Checker().check()

    fun isObject(at: Int) = bytes[at] == '{'.code
    fun isList(at: Int) = bytes[at] == '['.code
    fun isText(at: Int) = bytes[at] == '"'.code

    /** The value of the member [name] of the object at [at]; null without one, and when it is no object. */
    fun member(at: Int, name: String): Int? {
        eachMember(at) { found, value -> if (found == name) return value }
        return null
    }

    /** Every member in its order; the first of two with one name comes first. A name too long to be known is null. */
    inline fun eachMember(at: Int, use: (String?, Int) -> Unit) {
        if (!isObject(at)) return
        var next = space(at + 1)
        while (bytes[next] != '}'.code) {
            val value = space(space(skip(next)) + 1)
            use(text(next, LONGEST_NAME), value)
            next = afterComma(skip(value))
        }
    }

    inline fun eachElement(at: Int, use: (Int) -> Unit) {
        if (!isList(at)) return
        var next = space(at + 1)
        while (bytes[next] != ']'.code) {
            use(next)
            next = afterComma(skip(next))
        }
    }

    /** The text at [at]; null for one of more than [longest] bytes, and for another kind of value. */
    fun text(at: Int, longest: Int): String? {
        val end = if (isText(at)) skip(at) - 1 else return null
        return if (end - at - 1 > longest) null else unescaped(bytes.text(at + 1, end))
    }

    /** The title at [at], however long it is: see [Title]. Null for another kind of value, and for an empty one. */
    fun title(at: Int, hasTags: Boolean = true): String? {
        val end = if (isText(at)) skip(at) - 1 else return null
        if (end - at - 1 <= Title.LONGEST) return unescaped(bytes.text(at + 1, end)).let { if (hasTags) ImportRules.title(it) else ImportRules.plainTitle(it) }
        val title = Title(hasTags)
        bytes.eachPiece(at + 1, end, ::behindEscapes) { title.add(unescaped(it)) }
        return title.text()
    }

    /** The last place up to [end] where no escape and no pair of two is cut. [from] is such a place. */
    private fun behindEscapes(from: Int, end: Int): Int {
        var at = from
        while (at < end) {
            if (bytes[at] != '\\'.code) {
                at++
                continue
            }
            val isLetter = bytes.orEnd(at + 1) == 'u'.code
            val isFirstOfTwo = isLetter && bytes.orEnd(at + 2) or 0x20 == 'd'.code && bytes.orEnd(at + 3).toChar().lowercaseChar() in "89ab"
            if (at + (if (isFirstOfTwo) 12 else if (isLetter) 6 else 2) > end) return at
            at += if (isLetter) 6 else 2
        }
        return end
    }

    /** Null for another kind of value. True and false are 1 and 0, as in Foundation. */
    fun number(at: Int): Double? = when (bytes[at]) {
        't'.code -> 1.0
        'f'.code -> 0.0
        '-'.code, in '0'.code..'9'.code -> double(at, skip(at))
        else -> null
    }

    /** The number written there, however long it is: more digits than [MOST_DIGITS] never change it, but for whether one of them is above zero. */
    private fun double(from: Int, to: Int): Double {
        if (to - from <= MOST_DIGITS) return bytes.text(from, to).toDouble()
        val digits = StringBuilder()
        var power = 0L
        var isBehindPoint = false
        var rest = false
        var at = if (bytes[from] == '-'.code) from + 1 else from
        while (at < to && bytes[at] or 0x20 != 'e'.code) {
            val byte = bytes[at++]
            if (byte == '.'.code) {
                isBehindPoint = true
                continue
            }
            if (digits.length < MOST_DIGITS) {
                if (byte != '0'.code || digits.isNotEmpty()) digits.append(byte.toChar())
                if (isBehindPoint) power--
            } else {
                rest = rest || byte != '0'.code
                if (!isBehindPoint) power++
            }
        }
        if (at < to) {
            val isBelow = bytes[at + 1] == '-'.code
            var written = 0L
            // Far beyond every size of a file, so that no digits before it make up for it.
            for (index in at + 1 until to) if (bytes[index] >= '0'.code) written = minOf(written * 10 + bytes[index] - '0'.code, 100_000_000_000)
            power += if (isBelow) -written else written
        }
        if (digits.isEmpty()) return 0.0
        // No Double has a power of ten beyond this once its digits are counted.
        val size = "${if (bytes[from] == '-'.code) "-" else ""}$digits${if (rest) "1" else ""}e${(power - if (rest) 1 else 0).coerceIn(-100_000, 100_000)}"
        return size.toDouble()
    }

    fun isTrue(at: Int): Boolean = number(at) == 1.0

    private fun unescaped(text: String): String {
        if ('\\' !in text) return text
        val out = StringBuilder(text.length)
        var at = 0
        while (at < text.length) {
            val sign = text[at++]
            if (sign != '\\' || at >= text.length) {
                if (sign != '\\') out.append(sign)
                continue
            }
            when (val kind = text[at++]) {
                'b' -> out.append('\b')
                'f' -> out.append('\u000C')
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                'u' -> {
                    // Only a text that was cut can end inside one.
                    if (at + 4 <= text.length) out.append(text.substring(at, at + 4).toInt(16).toChar())
                    at += 4
                }
                else -> out.append(kind)
            }
        }
        return out.toString()
    }

    fun space(from: Int): Int {
        var at = from
        while (isSpace(bytes.orEnd(at))) at++
        return at
    }

    fun afterComma(from: Int): Int = space(from).let { if (bytes[it] == ','.code) space(it + 1) else it }

    /** Behind the value at [at], for one that was checked. */
    fun skip(at: Int): Int = when (bytes[at]) {
        '"'.code -> skipText(at)
        '{'.code, '['.code -> {
            var open = 0
            var next = at
            do {
                when (bytes[next]) {
                    '"'.code -> next = skipText(next) - 1
                    '{'.code, '['.code -> open++
                    '}'.code, ']'.code -> open--
                }
                next++
            } while (open > 0)
            next
        }
        else -> {
            var next = at
            while (bytes.orEnd(next).let { it >= 0 && !isSpace(it) && it != ','.code && it != ']'.code && it != '}'.code }) next++
            next
        }
    }

    private fun skipText(at: Int): Int {
        var next = at + 1
        while (bytes[next] != '"'.code) next += if (bytes[next] == '\\'.code) 2 else 1
        return next + 1
    }

    private fun isSpace(byte: Int) = byte == 0x20 || byte == 0x0A || byte == 0x0D || byte == 0x09

    /** Goes through the whole file once, without recursion, and refuses what is no JSON. */
    private inner class Checker {
        private var at = if (bytes.startsWith(UTF8_MARK)) 3 else 0

        fun check(): Int {
            val root = space(at)
            at = root
            // Of each open value whether it is an object.
            val open = BooleanArray(DEEPEST)
            var depth = 0
            while (true) {
                // A value begins here.
                val isObject = bytes.orEnd(at) == '{'.code
                if (isObject || bytes.orEnd(at) == '['.code) {
                    if (depth == DEEPEST) refuse()
                    open[depth++] = isObject
                    at = space(at + 1)
                    if (!closes(open[depth - 1])) {
                        if (isObject) name()
                        continue
                    }
                } else {
                    single()
                }
                // A value has ended here: so may those around it.
                while (true) {
                    if (depth == 0) {
                        if (space(at) != bytes.size) refuse()
                        return root
                    }
                    at = space(at)
                    if (!closes(open[depth - 1])) {
                        if (bytes.orEnd(at) != ','.code) refuse()
                        at = space(at + 1)
                        if (!closes(open[depth - 1])) break
                    }
                    depth--
                    at++
                }
                if (open[depth - 1]) name()
            }
        }

        private fun closes(isObject: Boolean) = bytes.orEnd(at) == if (isObject) '}'.code else ']'.code

        private fun name() {
            if (bytes.orEnd(at) != '"'.code) refuse()
            text()
            at = space(at)
            if (bytes.orEnd(at) != ':'.code) refuse()
            at = space(at + 1)
        }

        private fun single() = when (bytes.orEnd(at)) {
            '"'.code -> text()
            't'.code -> word("true")
            'f'.code -> word("false")
            'n'.code -> word("null")
            else -> number()
        }

        private fun word(word: String) {
            for (sign in word) if (bytes.orEnd(at++) != sign.code) refuse()
        }

        private fun number() {
            val from = at
            if (bytes.orEnd(at) == '-'.code) at++
            if (bytes.orEnd(at) == '0'.code) at++ else digits()
            if (bytes.orEnd(at) == '.'.code) {
                at++
                digits()
            }
            if (bytes.orEnd(at) == 'e'.code || bytes.orEnd(at) == 'E'.code) {
                at++
                if (bytes.orEnd(at) == '+'.code || bytes.orEnd(at) == '-'.code) at++
                digits()
            }
            // Foundation refuses the file for one beyond the largest Double, but not for one below the smallest. Few digits are never beyond it.
            if (at - from >= 4 && bytes[from] != '-'.code && double(from, at).isInfinite()) refuse()
        }

        private fun digits() {
            val from = at
            while (bytes.orEnd(at) in '0'.code..'9'.code) at++
            if (at == from) refuse()
        }

        private fun text() {
            at++
            while (true) {
                val byte = bytes.orEnd(at)
                when {
                    byte < 0x20 -> refuse()
                    byte == '"'.code -> {
                        at++
                        return
                    }
                    byte == '\\'.code -> escape()
                    byte < 0x80 -> at++
                    else -> letter(byte)
                }
            }
        }

        private fun escape() {
            when (bytes.orEnd(at + 1)) {
                '"'.code, '\\'.code, '/'.code, 'b'.code, 'f'.code, 'n'.code, 'r'.code, 't'.code -> at += 2
                'u'.code -> {
                    val unit = unit(at + 2)
                    at += 6
                    if (unit in 0xD800..0xDFFF) {
                        if (unit >= 0xDC00 || bytes.orEnd(at) != '\\'.code || bytes.orEnd(at + 1) != 'u'.code || unit(at + 2) !in 0xDC00..0xDFFF) refuse()
                        at += 6
                    }
                }
                else -> refuse()
            }
        }

        private fun unit(from: Int): Int {
            var value = 0
            for (index in from until from + 4) value = value * 16 + when (val byte = bytes.orEnd(index)) {
                in '0'.code..'9'.code -> byte - '0'.code
                in 'a'.code..'f'.code -> byte - 'a'.code + 10
                in 'A'.code..'F'.code -> byte - 'A'.code + 10
                else -> refuse()
            }
            return value
        }

        /** One letter of UTF-8 in two to four bytes, in its shortest form, and no surrogate. */
        private fun letter(first: Int) {
            val second = bytes.orEnd(at + 1)
            val fits = when (first) {
                in 0xC2..0xDF, in 0xE1..0xEC, 0xEE, 0xEF, in 0xF1..0xF3 -> second in 0x80..0xBF
                0xE0 -> second in 0xA0..0xBF
                0xED -> second in 0x80..0x9F
                0xF0 -> second in 0x90..0xBF
                0xF4 -> second in 0x80..0x8F
                else -> false
            }
            if (!fits) refuse()
            val length = if (first < 0xE0) 2 else if (first < 0xF0) 3 else 4
            for (index in 2 until length) if (bytes.orEnd(at + index) !in 0x80..0xBF) refuse()
            at += length
        }
    }

    companion object {
        /** Real exports have four or five. Firefox's bookmarks have two for each folder. */
        const val DEEPEST = 64

        /** Bytes. Every letter of a name may be an escape of six. */
        const val LONGEST_NAME = 256

        /** A Double is settled by its first 767. */
        private const val MOST_DIGITS = 800
        private val UTF8_MARK = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

        /** The other forms that the iPhone reads, by their mark or by where the zeros of the first sign are; null for UTF-8. */
        fun otherCharset(bytes: Bytes): Charset? {
            val head = List(4) { bytes.orEnd(it) }
            return when {
                head == listOf(0xFF, 0xFE, 0, 0) || head[0] > 0 && head.drop(1) == listOf(0, 0, 0) -> Charsets.UTF_32LE
                head == listOf(0, 0, 0xFE, 0xFF) || head[3] > 0 && head.take(3) == listOf(0, 0, 0) -> Charsets.UTF_32BE
                head[0] == 0xFF && head[1] == 0xFE || head[0] > 0 && head[1] == 0 -> Charsets.UTF_16LE
                head[0] == 0xFE && head[1] == 0xFF || head[0] == 0 && head[1] > 0 -> Charsets.UTF_16BE
                else -> null
            }
        }

        /** Writes [source] to [target] in UTF-8, without its mark: up to half as large again, and no more than [limit]. Refuses what is no text in that [charset]. */
        fun rewrite(source: File, charset: Charset, target: File, limit: Long, work: Work) {
            val decoder = charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            try {
                InputStreamReader(source.inputStream(), decoder).use { reader -> LimitedOutput(target.outputStream(), limit, work).bufferedWriter().use { out -> copy(reader, out::write) } }
            } catch (_: java.nio.charset.CharacterCodingException) {
                refuse()
            }
        }

        private fun copy(reader: Reader, write: (CharArray, Int, Int) -> Unit) {
            val block = CharArray(16 * 1024)
            var isStart = true
            while (true) {
                val count = reader.read(block)
                if (count < 0) return
                val from = if (isStart && count > 0 && block[0] == '\uFEFF') 1 else 0
                write(block, from, count - from)
                isStart = isStart && count == 0
            }
        }
    }
}
