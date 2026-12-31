package com.plainbrowser.engine.web.scripts

import com.plainbrowser.core.browsercore.JsonText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ScriptTextTests {
    @Test fun aTextCannotLeaveItsQuotes() {
        for (text in listOf("\"", "\\\"", "\\", "\n\r\t", "</script>", "<!--", "\u2028\u2029", "\u0000\u001f", "'`\${1}", "ü 👍", "\ud83d")) {
            val literal = ScriptText.literal(text)
            assertEquals(text, runCatching { JsonText(literal, keepsHalves = true).read() }.getOrElse { "$literal: $it" })
            assertTrue(literal.none { it < ' ' || it == '<' || it == '\u2028' || it == '\u2029' || it.isSurrogate() }, literal)
        }
    }

    @Test fun valuesAreJson() {
        assertEquals("""[null,true,1,-2,1.5,"a",{"b":[]}]""", ScriptText.literal(listOf(null, true, 1, -2L, 1.5, "a", mapOf("b" to emptyList<Any>()))))
        for (value in listOf(Double.NaN, Double.POSITIVE_INFINITY, 1f, Any())) assertThrows(IllegalArgumentException::class.java) { ScriptText.literal(value) }
    }

    @Test fun aBodyMayEndInAComment() {
        val (function, values) = ScriptText.function("return a // the end", linkedMapOf("a" to "x", "b" to 2))
        assertEquals("async (a, b) => {\nreturn a // the end\n}", function)
        assertEquals("""["x",2]""", values)
    }

    @Test fun anArgumentHasAName() {
        for (name in listOf("", "a b", "1a", "a=alert()", "a){")) assertThrows(IllegalArgumentException::class.java) { ScriptText.function("", mapOf(name to 1)) }
    }
}
