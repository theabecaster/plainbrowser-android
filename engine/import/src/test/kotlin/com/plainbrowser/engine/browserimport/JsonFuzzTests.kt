package com.plainbrowser.engine.browserimport

import java.io.File
import kotlin.random.Random
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Plain's own JSON reader against kotlinx.serialization, over made texts: the same yes or no, and the same values.
 *
 * Where the judge is known to answer otherwise than the iPhone, whose answers are in the vectors, [Strict] comes first: the tree of
 * kotlinx.serialization takes any word as a value, half pairs and unescaped control signs, and no comma behind the last value.
 */
class JsonFuzzTests {
    private val rounds = Integer.getInteger("plain.fuzz", 10_000)
    private val judge = Json

    @Test fun theSameYesOrNoAndTheSameValues() = inFolder { folder ->
        val file = File(folder, "0")
        var good = 0
        var broken = 0
        for (seed in 0 until rounds) {
            val random = Random(seed)
            val whole = Maker(random).also { it.value(0) }.text.toString()
            val text = if (random.nextInt(3) == 0) whole else damaged(whole, random)
            // What cannot be a text at all is for the tests of the vectors.
            if (text.hasHalfPair()) continue
            file.writeText(text)
            val theirs = judged(text)
            val mine = try {
                Bytes(file).use { bytes -> JsonFile(bytes).let { it.tree(it.root) } }
            } catch (_: ImportException) {
                null
            }
            assertEquals(theirs == null, mine == null, "seed $seed: $text")
            // Of two members with one name the judge knows the last alone.
            if (mine == null || !mine.hasNameTwice()) assertEquals(theirs, mine, "seed $seed: $text")
            if (theirs == null) broken++ else good++
        }
        assertTrue(good > rounds / 4 && broken > rounds / 8, "$good good, $broken broken")
    }

    /** Numbers of up to several thousand digits, against the JDK's exact ones. */
    @Test fun aNumberOfAnyLengthIsTheSame() = inFolder { folder ->
        val file = File(folder, "0")
        for (seed in 0 until rounds / 20) {
            val random = Random(seed)
            fun digits(most: Int) = String(CharArray(1 + random.nextInt(most)) { if (random.nextInt(8) == 0) '1' + random.nextInt(9) else '0' })
            val whole = if (random.nextInt(3) == 0) "0" else "${1 + random.nextInt(9)}" + digits(if (random.nextBoolean()) 320 else 3_000)
            val text = (if (random.nextBoolean()) "-" else "") + whole + (if (random.nextInt(3) > 0) "." + digits(3_000) else "") +
                if (random.nextInt(3) > 0) "e" + (if (random.nextInt(3) > 0) "-" else "") + random.nextInt(4_000) else ""
            file.writeText(text)
            val exact = java.math.BigDecimal(text).toDouble()
            val mine = try { Bytes(file).use { bytes -> JsonFile(bytes).let { it.number(it.root) } } } catch (_: ImportException) { null }
            assertEquals(if (exact == Double.POSITIVE_INFINITY) null else exact + 0.0, mine?.plus(0.0), "seed $seed: $text")
        }
    }

    /** In the middle between two Doubles, so that the last digit of a thousand decides. */
    @Test fun aDigitFarBehindIsHeard() = inFolder { folder ->
        val file = File(folder, "0")
        for ((end, number) in listOf("0" to 9_007_199_254_740_992.0, "1" to 9_007_199_254_740_994.0)) {
            file.writeText("9007199254740993." + "0".repeat(1_000) + end)
            assertEquals(number, Bytes(file).use { bytes -> JsonFile(bytes).let { it.number(it.root) } })
        }
    }

    /** Null for no JSON. */
    private fun judged(text: String): Any? = try {
        Strict(text).judgeable()?.let { tree(judge.parseToJsonElement(it)) }?.takeUnless { it.hasEndlessNumber() }
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun tree(element: JsonElement): Any = when (element) {
        is JsonNull -> "null"
        is JsonPrimitive -> when {
            element.isString -> "text ${element.content}"
            element.content == "true" -> "number 1.0"
            element.content == "false" -> "number 0.0"
            else -> "number ${element.content.toDouble()}"
        }
        is JsonArray -> element.map(::tree)
        is JsonObject -> element.map { (name, value) -> name to tree(value) }
    }

    private fun JsonFile.tree(at: Int): Any = when {
        isObject(at) -> buildList { eachMember(at) { name, value -> add(name to tree(value)) } }
        isList(at) -> buildList { eachElement(at) { add(tree(it)) } }
        isText(at) -> "text ${text(at, 10_000)}"
        else -> number(at)?.let { "number $it" } ?: "null"
    }

    private fun Any.hasNameTwice(): Boolean = when (this) {
        is List<*> -> filterIsInstance<Pair<*, *>>().let { members -> members.map { it.first }.toSet().size < members.size } || any { it!!.hasNameTwice() }
        is Pair<*, *> -> second!!.hasNameTwice()
        else -> false
    }

    private fun Any.hasEndlessNumber(): Boolean = when (this) {
        is List<*> -> any { it!!.hasEndlessNumber() }
        is Pair<*, *> -> second!!.hasEndlessNumber()
        else -> this == "number Infinity"
    }

    /** What the judge lets pass and JSON does not: words that are no value, and the signs in a text. Everything else it says itself. */
    private class Strict(private val text: String) {
        private val number = Regex("""-?(0|[1-9]\d*)(\.\d+)?([eE][+-]?\d+)?""")

        /** The text for the judge, without the commas behind a last value; null when it is no JSON for sure. */
        fun judgeable(): String? {
            val out = StringBuilder()
            var last = ' '
            var comma = -1
            var at = 0
            while (at < text.length) {
                val from = at
                val sign = text[at]
                when (sign) {
                    '"' -> at = end(at + 1) ?: return null
                    ' ', '\n', '\r', '\t', '{', '}', '[', ']', ':', ',' -> at++
                    else -> {
                        while (at < text.length && text[at] !in " \n\r\t{}[]:,\"") at++
                        val word = text.substring(from, at)
                        if (word != "true" && word != "false" && word != "null" && !number.matches(word)) return null
                    }
                }
                if ((sign == ']' || sign == '}') && comma >= 0) out[comma] = ' '
                if (sign !in " \n\r\t") {
                    comma = if (sign == ',' && last !in "[{,:") out.length else -1
                    last = sign
                }
                out.append(text, from, at)
            }
            return out.toString()
        }

        /** Behind the text that begins at [from]; null for one that is none. */
        private fun end(from: Int): Int? {
            var at = from
            while (at < text.length) {
                when (text[at]) {
                    '"' -> return at + 1
                    in '\u0000'..'\u001F' -> return null
                    '\\' -> {
                        val kind = text.getOrNull(at + 1) ?: return null
                        if (kind == 'u') {
                            val unit = unit(at) ?: return null
                            at += 6
                            if (unit in 0xD800..0xDFFF) {
                                if (unit >= 0xDC00 || unit(at) !in 0xDC00..0xDFFF) return null
                                at += 6
                            }
                        } else {
                            if (kind !in "\"\\/bfnrt") return null
                            at += 2
                        }
                    }
                    else -> at++
                }
            }
            return null
        }

        private fun unit(at: Int): Int? = Regex("""\\u([0-9a-fA-F]{4})""").matchAt(text, at)?.groupValues?.get(1)?.toInt(16)
    }

    private class Maker(private val random: Random) {
        val text = StringBuilder()

        private fun space() = repeat(if (random.nextInt(4) == 0) random.nextInt(3) else 0) { text.append(" \n\r\t"[random.nextInt(4)]) }

        fun value(depth: Int) {
            space()
            when (random.nextInt(if (depth > 5) 4 else 7)) {
                0 -> text.append(listOf("true", "false", "null")[random.nextInt(3)])
                1 -> number()
                2, 3 -> text()
                4, 5 -> {
                    text.append('{')
                    val count = random.nextInt(4)
                    for (index in 0 until count) {
                        if (index > 0) text.append(',')
                        space()
                        // Each name once: of two with one name the judge keeps the last.
                        text.append("\"").append(index).append(piece()).append("\"")
                        space()
                        text.append(':')
                        value(depth + 1)
                    }
                    space()
                    text.append('}')
                }
                else -> {
                    text.append('[')
                    repeat(random.nextInt(4)) {
                        if (it > 0) text.append(',')
                        value(depth + 1)
                    }
                    space()
                    text.append(']')
                }
            }
            space()
        }

        private fun number() {
            if (random.nextInt(3) == 0) text.append('-')
            text.append(if (random.nextInt(4) == 0) "0" else (1 + random.nextInt(9)).toString() + digits(0))
            if (random.nextInt(3) == 0) text.append('.').append(digits(1))
            if (random.nextInt(4) == 0) text.append("eE"[random.nextInt(2)]).append(listOf("", "+", "-")[random.nextInt(3)]).append(random.nextInt(290))
        }

        private fun digits(least: Int) = String(CharArray(least + random.nextInt(18)) { '0' + random.nextInt(10) })

        private fun text() {
            text.append('"')
            repeat(random.nextInt(6)) { text.append(piece()) }
            text.append('"')
        }

        private fun piece(): String = when (random.nextInt(8)) {
            0 -> listOf("\\\"", "\\\\", "\\/", "\\b", "\\f", "\\n", "\\r", "\\t")[random.nextInt(8)]
            1 -> "\\u%04x".format(random.nextInt(0xD800))
            2 -> "\\u%04X".format(0xE000 + random.nextInt(0x2000))
            3 -> "\\u%04x\\u%04X".format(0xD800 + random.nextInt(0x400), 0xDC00 + random.nextInt(0x400))
            4 -> String(Character.toChars(0x10000 + random.nextInt(0x100000)))
            5 -> listOf("é", "日", "\u007F", "\u2028", "\u0800", "\uFFFF", "\uE000")[random.nextInt(7)]
            else -> listOf("a", "bc", " ", "{", "]", ",", ":", "0")[random.nextInt(8)]
        }
    }

    private companion object {
        fun String.hasHalfPair(): Boolean {
            var at = 0
            while (at < length) {
                if (this[at].isSurrogate()) {
                    if (!this[at].isHighSurrogate() || at + 1 == length || !this[at + 1].isLowSurrogate()) return true
                    at++
                }
                at++
            }
            return false
        }

        fun damaged(whole: String, random: Random): String {
            var text = whole
            repeat(1 + random.nextInt(2)) {
                val at = random.nextInt(text.length + 1)
                val sign = "{}[]:,\"\\ntfue0123456789.-+E \u0000\u0001x/".random(random)
                text = when (random.nextInt(4)) {
                    0 -> text.substring(0, at)
                    1 -> text.substring(0, at) + sign + text.substring(at)
                    2 -> if (at < text.length) text.substring(0, at) + sign + text.substring(at + 1) else text
                    else -> if (at < text.length) text.removeRange(at, at + 1) else text
                }
            }
            return text
        }
    }
}
