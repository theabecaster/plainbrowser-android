package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** `wire-values.json`: the values inside the JSON of the wire and of bodies. */
class WireTests {
    /** One read of the member [name] by its kind. */
    private fun read(kind: String, reader: JSONObjectReader, name: String): Any = when (kind) {
        "string" -> reader.string(name)
        "int" -> reader.int(name)
        "bool" -> reader.bool(name)
        "id" -> reader.id(name)
        "data" -> reader.data(name)
        "bytes32" -> reader.bytes32(name)
        "array" -> reader.array(name)
        "ids" -> reader.ids(name)
        "object" -> reader.obj(name)
        else -> error("an unknown kind of member: $kind")
    }

    private fun reader(json: String) = JSONObjectReader(StrictJSON.parse(json.toByteArray()))

    /** What [read] gives, or "refused" when it throws the one refusal it may. */
    private fun answer(name: String, read: () -> Any?): Any? = try {
        read()
    } catch (refused: MemberException) {
        assertEquals(name, refused.member)
        "refused"
    }

    @Test fun everyValueIsReadAsTheIPhoneReadsIt() = vectors("wire-values.json") { file ->
        file.each("base64url") { case ->
            val text = case.text("text")
            assertEquals(case.textOrNull("bytes"), Base64URL.decode(text)?.let(::hexOf), text)
            if (!case.isNull("bytes")) assertEquals(text, Base64URL.encode(case.hex("bytes")))
        }
        file.each("base64") { case ->
            val text = case.text("text")
            assertEquals(case.textOrNull("bytes"), Base64Padded.decode(text)?.let(::hexOf), text)
            if (!case.isNull("bytes")) assertEquals(text, Base64Padded.encode(case.hex("bytes")))
        }
        file.each("uuid") { case ->
            val text = case.text("text")
            assertEquals(case.textOrNull("id"), ID16.parse(text)?.hex, text)
        }
        file.each("members") { case ->
            val kind = case.text("as")
            val reader = reader("""{"m":${case.text("json")}}""")
            assertEquals(case.on("accepted"), answer("m") { read(kind, reader, "m") } != "refused", "$case")
        }
        file.each("nullable") { case ->
            val reader = reader(case.text("json"))
            assertEquals(case.text("is"), answer("v") { reader.nullable("v", reader::int) }?.toString() ?: "null", "$case")
        }
        file.each("optional_members") { case ->
            val reader = reader(case.text("json"))
            val kind = case.text("as")
            val found = answer("m") { reader.optional("m", case.on("null_is_absent")) { read(kind, reader, it) } }
            assertEquals(case.text("is"), found?.toString() ?: "absent", "$case")
        }
    }

    @Test fun aMemberIsReadAsWhatItIs() {
        val reader = reader("""{"s":"é","n":7,"b":false,"i":"0a0b0c0d-1112-2314-8516-1718191a1b1c","d":"-_8","o":{"x":1},"a":[1],"e":[]}""")
        assertEquals("é", reader.string("s"))
        assertEquals(7uL, reader.int("n"))
        assertEquals(false, reader.bool("b"))
        assertEquals(uuid("0a0b0c0d-1112-2314-8516-1718191a1b1c"), reader.id("i"))
        assertEquals("fbff", hexOf(reader.data("d")))
        assertEquals(1uL, reader.obj("o").int("x"))
        assertEquals(listOf(JSONValue.Whole(1u)), reader.array("a"))
        assertEquals(emptyList<ID16>(), reader.ids("e"))
        expect(reader.has("s") && !reader.has("S"))
        for (kind in listOf("string", "int", "bool", "id", "data", "bytes32", "array", "ids", "object")) {
            assertEquals("absent", assertThrows<MemberException> { read(kind, reader, "absent") }.member)
        }
        for (other in listOf("[]", "\"x\"", "1", "null", "true")) assertThrows<MemberException> { reader(other) }
    }

    /** Members in the order of their names at every depth, no space, no escaped slash. */
    @Test fun whatIsSentIsWrittenInOrder() {
        val value = StrictJSON.parse("""{ "b" : "a/b", "a" : [ { "d":null, "c":true } ], "a_b":1 }""".toByteArray())
        assertEquals("""{"a":[{"c":true,"d":null}],"a_b":1,"b":"a/b"}""", String(value.sorted().serialized()))
    }
}
