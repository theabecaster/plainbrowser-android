package com.plainbrowser.core.messagescore

import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** A refusal names its reason, never what was refused; and nothing prints a message by accident. */
class RefusalTests {
    private val content = "hunter2"

    private fun silent(thrown: Throwable) {
        expect(thrown is MessagesRefusal, "$thrown")
        assertEquals(null, thrown.cause)
        expect(content !in thrown.stackTraceToString())
    }

    /** A mistake of the code, an index out of range say, is no refusal: [work] has to throw one of ours. */
    private fun silently(work: () -> Unit) = silent(assertThrows<MessagesRefusal> { work() })

    @Test fun aRefusalCarriesNoContent() {
        val broken = listOf(
            "\"$content", "\"$content\\x\"", "\"$content\\ud800\"", "{\"$content\":1,\"$content\":2}", "\"$content\uFFFF\"", "[\"$content\"",
        )
        for (json in broken) silently { StrictJSON.parse(json.toByteArray()) }
        val number = assertThrows<JSONException> { StrictJSON.parseWire("[\"$content\",1234567890.5]".toByteArray()) }
        silent(number)
        expect("1234567890" !in number.stackTraceToString())
        val reader = JSONObjectReader(StrictJSON.parse("""{"m":"$content"}""".toByteArray()))
        for (read in listOf<(String) -> Unit>({ reader.int(it) }, { reader.id(it) }, { reader.bytes32(it) }, { reader.ids(it) }, { reader.obj(it) })) {
            silently { read("m") }
        }
        silently { ReportNote.checked(content.repeat(100)) }
        silently { ByteReader(("\u0008x$content").toByteArray()).label("plain.x.") }
    }

    @Test fun nothingPrintsWhatItHolds() {
        val value = StrictJSON.parse("""{"$content":["$content",1.5,77,true,null]}""".toByteArray())
        val inner = need(value.member(content))
        for (printed in listOf(value, inner, JSONObjectReader(value)) + (inner as JSONValue.Array).items + (value as JSONValue.Object).members) {
            expect(listOf(content, "1.5", "77", "true").none { it in printed.toString() }, printed.toString())
        }
        assertEquals("Bytes32", need(Bytes32.of(Random(1).nextBytes(32))).toString())
    }
}
