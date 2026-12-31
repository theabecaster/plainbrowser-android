package com.plainbrowser.core.messagescore

import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.assertTimeout

/** `strict-json.json`, and input that nobody sends in good faith. */
class StrictJSONTests {
    private fun value(tree: Any?): JSONValue {
        if (tree == null) return JSONValue.Null
        val (kind, content) = (tree as Map<*, *>).entries.single()
        return when (kind) {
            "object" -> JSONValue.Object((content as List<*>).map {
                val member = it as Map<*, *>
                assertEquals(setOf("name", "value"), member.keys)
                JSONValue.Member(member["name"] as String, value(member["value"]))
            })
            "array" -> JSONValue.Array((content as List<*>).map(::value))
            "string" -> JSONValue.Text(content as String)
            "int" -> JSONValue.Whole((content as Digits).text.toULong())
            "other_number" -> JSONValue.OtherNumber(content as String)
            "bool" -> JSONValue.Bool(content as Boolean)
            else -> error("an unknown kind of value: $kind")
        }
    }

    private val errors = mapOf(
        "syntax" to JSONError.Syntax, "invalidUTF8" to JSONError.InvalidUTF8,
        "duplicateMember" to JSONError.DuplicateMember, "tooDeep" to JSONError.TooDeep,
    )

    @Test fun everyCaseIsReadAsTheIPhoneReadsIt() = vectors("strict-json.json") { file ->
        file.each("cases") { case ->
            val name = case.text("name")
            val bytes = case.hex("bytes")
            if (case.has("refused")) {
                val error = errors.getValue(case.text("refused"))
                // Only where the server decides otherwise, which changes nothing here: the phone's rule is this one.
                if (case.has("server_accepts")) expect(case.on("server_accepts"), name)
                refuses(error, name) { StrictJSON.parse(bytes) }
                refuses(error, name) { StrictJSON.parseWire(bytes) }
                return@each
            }
            val read = StrictJSON.parse(bytes)
            assertEquals(value(case.raw("value")), read, name)
            assertEquals(case.on("only_integers"), !read.hasOtherNumber, name)
            if (case.on("only_integers")) assertEquals(read, StrictJSON.parseWire(bytes), name)
            else refuses(JSONError.BadNumber, name) { StrictJSON.parseWire(bytes) }
            assertEquals(case.text("written"), hexOf(read.serialized()), name)
        }
        file.each("relevance_score") { case ->
            val json = case.text("json")
            fun taken(allow: Boolean) = try {
                StrictJSON.parseWire(json.toByteArray(), allow)
                true
            } catch (refused: JSONException) {
                assertEquals(JSONError.BadNumber, refused.error)
                false
            }
            assertEquals(case.on("accepted"), taken(true), json)
            assertEquals(case.on("accepted_without_the_exception"), taken(false), json)
        }
    }

    /** A random tree, and one of the many ways to write it. */
    private fun random(random: Random, depth: Int, out: StringBuilder): JSONValue {
        fun space() = repeat(random.nextInt(3)) { out.append(" \t\r\n"[random.nextInt(4)]) }
        fun string(): String {
            val text = StringBuilder()
            out.append('"')
            repeat(random.nextInt(8)) {
                val point = when (random.nextInt(5)) {
                    0 -> random.nextInt(0x20)
                    1 -> random.nextInt(0x20, 0x80)
                    2 -> random.nextInt(0x80, 0xD800)
                    3 -> random.nextInt(0xE000, 0xFDD0)
                    else -> random.nextInt(0x10000, 0x10FFFE).let { if (it and 0xFFFE == 0xFFFE) 0x1F600 else it }
                }
                text.appendCodePoint(point)
                if (point < 0x20 || point == '"'.code || point == '\\'.code || random.nextInt(4) == 0) {
                    for (c in Character.toChars(point)) out.append("\\u").append("%04x".format(c.code).let { if (random.nextBoolean()) it.uppercase() else it })
                } else out.appendCodePoint(point)
            }
            out.append('"')
            return text.toString()
        }
        space()
        return when (random.nextInt(if (depth < 6) 7 else 5)) {
            0 -> JSONValue.Null.also { out.append("null") }
            1 -> random.nextBoolean().let { out.append(it); JSONValue.Bool(it) }
            2 -> random.nextLong(0, 1L shl random.nextInt(1, 54)).let { out.append(it); JSONValue.Whole(it.toULong()) }
            3 -> JSONValue.OtherNumber("-${random.nextInt(99)}.${random.nextInt(99)}e+${random.nextInt(9)}").also { out.append(it.text) }
            4 -> JSONValue.Text(string())
            5 -> {
                out.append('[')
                val items = List(random.nextInt(4)) { if (it > 0) out.append(','); random(random, depth + 1, out).also { space() } }
                space()
                out.append(']')
                JSONValue.Array(items)
            }
            else -> {
                out.append('{')
                val names = HashSet<String>()
                val members = ArrayList<JSONValue.Member>()
                space()
                for (n in 0..<random.nextInt(4)) {
                    val before = out.length
                    if (n > 0) out.append(',')
                    space()
                    val name = string()
                    if (!names.add(name)) { out.setLength(before); break }
                    space()
                    out.append(':')
                    members += JSONValue.Member(name, random(random, depth + 1, out))
                    space()
                }
                out.append('}')
                JSONValue.Object(members)
            }
        }
    }

    @Test fun anyTreeIsReadBackHoweverItIsWritten() {
        val random = Random(2)
        repeat(4000) {
            val text = StringBuilder()
            val tree = random(random, 0, text)
            val read = StrictJSON.parse(text.toString().toByteArray())
            assertEquals(tree, read)
            assertEquals(tree, StrictJSON.parse(read.serialized()))
        }
    }

    /** Whatever the bytes are, there is a value or one of the refusals, never another exception; a value is written and read again the same. */
    @Test fun brokenBytesAreReadOrRefusedAndNothingElse() {
        val random = Random(3)
        val seen = HashSet<JSONError>()
        repeat(40_000) { round ->
            val bytes = if (round % 4 == 0) random.nextBytes(random.nextInt(24)) else {
                val text = StringBuilder()
                random(random, 3, text)
                text.toString().toByteArray()
            }
            if (bytes.isNotEmpty()) repeat(random.nextInt(3)) {
                bytes[random.nextInt(bytes.size)] = if (random.nextBoolean()) random.nextInt().toByte() else "{}[]\",:\\u0-.e"[random.nextInt(13)].code.toByte()
            }
            val cut = if (random.nextInt(4) == 0) bytes.copyOf(random.nextInt(bytes.size + 1)) else bytes
            val read = try { StrictJSON.parse(cut) } catch (refused: JSONException) { seen += refused.error; return@repeat }
            assertEquals(read, StrictJSON.parse(read.serialized()))
        }
        expect(seen.containsAll(listOf(JSONError.Syntax, JSONError.InvalidUTF8)), "$seen")
    }

    /** The JDK's own strict decoder judges which bytes are UTF-8: every pair and triple around the borders, inside a string. */
    @Test fun theUTF8CheckIsRFC3629() {
        val edges = listOf(0x00, 0x7F, 0x80, 0x8F, 0x90, 0x9F, 0xA0, 0xBF, 0xC0, 0xC1, 0xC2, 0xDF, 0xE0, 0xE1, 0xEC, 0xED, 0xEE, 0xEF, 0xF0, 0xF1, 0xF3, 0xF4, 0xF5, 0xFF, 0x41)
        fun check(vararg inner: Int) {
            val bytes = ByteArray(inner.size) { inner[it].toByte() }
            val valid = runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)) }.getOrNull()
            // Outside a string, so that anything but bad UTF-8 is a syntax error.
            val error = assertThrows<JSONException> { StrictJSON.parse(byteArrayOf('x'.code.toByte()) + bytes) }.error
            assertEquals(if (valid == null) JSONError.InvalidUTF8 else JSONError.Syntax, error, hexOf(bytes))
        }
        for (a in 0..255) check(a)
        for (a in edges) for (b in 0..255) check(a, b)
        for (a in edges) for (b in edges) for (c in edges) {
            check(a, b, c)
            for (d in listOf(0x41, 0x7F, 0x80, 0xBF, 0xC0)) check(a, b, c, d)
        }
    }

    /** Every noncharacter there is, raw and as an escape, and its neighbours, which are taken. */
    @Test fun everyNoncharacterIsRefused() {
        val none = (0xFDD0..0xFDEF) + (0..16).flatMap { listOf(it * 0x10000 + 0xFFFE, it * 0x10000 + 0xFFFF) }
        assertEquals(66, none.size)
        fun raw(point: Int) = "\"${Character.toString(point)}\"".toByteArray()
        fun escaped(point: Int) = Character.toChars(point).joinToString("", "\"", "\"") { "\\u%04x".format(it.code) }.toByteArray()
        for (point in none) for (bytes in listOf(raw(point), escaped(point))) refuses(JSONError.InvalidUTF8, "%x".format(point)) { StrictJSON.parse(bytes) }
        for (point in listOf(0xFDCF, 0xFDF0, 0xFFFD, 0x10000, 0x1FFFD, 0x20000, 0xFFFFD, 0x10FFFD, 0x2FFBE)) {
            for (bytes in listOf(raw(point), escaped(point))) assertEquals(JSONValue.Text(Character.toString(point)), StrictJSON.parse(bytes))
        }
    }

    @Test fun depthAndSizeNeverOverflowTheStack() {
        for (open in listOf("[", "{\"a\":", "[{\"a\":")) refuses(JSONError.TooDeep) { StrictJSON.parse(open.repeat(200_000).toByteArray()) }
        val wide = "[" + "0,".repeat(200_000) + "0]"
        assertArrayEquals(wide.toByteArray(), StrictJSON.parse(wide.toByteArray()).serialized())
    }

    /** Names made to have one hash: the check for a second one stays fast. */
    @Tag("timing")
    @Test fun namesOfOneHashAreReadFast() {
        val alike = (0..<4096).map { n -> (0..<12).joinToString("") { if (n shr it and 1 == 0) "Aa" else "BB" } }
        assertEquals(1, alike.map { it.hashCode() }.toSet().size)
        val text = alike.joinToString(",", "{", "}") { "\"$it\":0" }.toByteArray()
        assertTimeout(java.time.Duration.ofSeconds(5)) { StrictJSON.parse(text) }
    }

    /** Swift's strings cannot hold half a surrogate pair; the JVM's can. It is written as U+FFFD, as Swift does when it gets one. */
    @Test fun halfAPairIsWrittenAsTheReplacementCharacter() {
        assertEquals("22" + "61" + "efbfbd" + "62" + "efbfbd" + "22", hexOf(JSONValue.Text("a\uD83Db\uDE00").serialized()))
        assertEquals("22" + "f09f9880" + "22", hexOf(JSONValue.Text("\uD83D\uDE00").serialized()))
    }

    /** The head of a refusal alone, as the iPhone's system reader takes it. Everything else in it is as strict as ever. */
    @Test fun aRefusalMayNameAMemberTwiceAndTheFirstCounts() {
        fun code(text: String) = try { (StrictJSON.parseRefusal(text.toByteArray()).member("error") as? JSONValue.Text)?.text } catch (_: JSONException) { "refused" }
        assertEquals("a", code("""{"error":"a","error":"b"}"""))
        assertThrows<JSONException> { StrictJSON.parse("""{"error":"a","error":"b"}""".toByteArray()) }
        for (text in listOf("""{"error":"a"} x""", """{"error":"a",}""", "{\"error\":\"a", "[".repeat(100_000))) assertEquals("refused", code(text))
    }
}
