package com.plainbrowser.engine.webwebview.scripts

import com.plainbrowser.engine.web.scripts.ScriptAnswer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class BridgeWordsTests {
    private val token = "0123456789abcdef0123456789abcdef"
    private val key = "f".repeat(32)

    @Test fun eachWordIsRead() {
        assertEquals(BridgeWord.Hello(token, null), BridgeWord.read("h$token", false))
        assertEquals(BridgeWord.Hello(token, key), BridgeWord.read("h$token\n$key", false))
        assertEquals(BridgeWord.Goodbye(token), BridgeWord.read("b$token", false))
        assertEquals(BridgeWord.Field(token), BridgeWord.read("f$token", false))
        assertEquals(BridgeWord.Message(token, "plainMedia", null, """{"a":1}"""), BridgeWord.read("m$token\nplainMedia\n\n{\"a\":1}", false))
        assertEquals(BridgeWord.Message(token, "plainTranslate", 7, "1"), BridgeWord.read("m$token\nplainTranslate\n7\n1", false))
        assertEquals(BridgeWord.Answer(token, 12, true, "null"), BridgeWord.read("a$token\n12\n1\nnull", false))
        assertEquals(BridgeWord.Answer(token, 12, false, "no\n"), BridgeWord.read("a$token\n12\n0\n\"no\\n\"", false))
        assertEquals(BridgeWord.Popup(token, "https://example.com/\n", "a"), BridgeWord.read("p$token\n\"https://example.com/\\n\"\n\"a\"", false))
    }

    @Test fun theFirstWordsComeTogether() {
        assertEquals(listOf("h$token", "m$token\nplainMedia\n\n\"\\u0000\""), BridgeWord.split("h$token\u0000m$token\nplainMedia\n\n\"\\u0000\""))
        assertEquals(listOf("b$token"), BridgeWord.split("b$token"))
        val message = "m$token\nplainMedia\n\n1\u0000b$token"
        assertEquals(listOf(message), BridgeWord.split(message), "only a hello has others behind it")
    }

    @Test fun thePagesWorldSaysHelloAndNothingElse() {
        assertEquals(BridgeWord.Hello(token, null), BridgeWord.read("h$token", true))
        for (word in listOf("h$token\n$key", "b$token", "f$token", "m$token\nplainMedia\n\n1", "a$token\n1\n1\ntrue", "p$token\n\"https://example.com/\"\n\"\"")) assertNull(BridgeWord.read(word, true), word)
    }

    @Test fun whatNoBridgeWritesIsNothing() {
        for (word in listOf("", "h", "b$token\n1", "f$token\n1", "h$token\n", "h$token\nk", "hxyz", "h${token}0", "h${token}0$token", "m${token}0plainMedia\n1\n1", "h${token.uppercase()}", "x$token", "m$token\nplainMedia\n1", "m$token\na\nb\nc", "a$token\nx\n1\n1", " h$token"))
            assertNull(BridgeWord.read(word, false), word)
        for (word in listOf("p$token", "p$token\n\"a\"", "p$token\n\"a\"\n\"b\"\n\"c\"", "p$token\n1\n\"b\"", "p$token\na\nb", "p$token\n{\"url\":\"a\"}\n\"\"")) assertNull(BridgeWord.read(word, false), word)
    }

    @Test fun aLongTextOfAPageIsNotRead() {
        val long = "\"" + "a".repeat(150_000) + "\""
        assertNull(BridgeWord.read("p$token\n$long\n\"\"", false))
        val longest = "p$token\n\"${"\\u0001".repeat(8192)}\"\n\"${"\\u0001".repeat(16_384)}\""
        assertNotNull(BridgeWord.read(longest, false))
    }

    @Test fun aCallThatNeverBeganIsToldAtOnce() {
        assertNull(refusedCall("true"))
        assertEquals(ScriptAnswer.Why.GONE, refusedCall("false")?.why)
        // A body that is no script: the engine gives null for the whole text, and no answer would ever come.
        for (nothing in listOf("null", null, "")) assertEquals(ScriptAnswer.Why.THREW, refusedCall(nothing)?.why)
    }

    @Test fun aValueOfEvaluateIsHandedOnAsItIs() {
        val deep = "[".repeat(200) + "]".repeat(200)
        // Not even looked at: that a text is no JSON would only show if somebody read it here, on the main thread.
        for (given in listOf("null", "true", "\"a\"", "[\"a\"]", "1.0", deep, "[" + "1,".repeat(100_000))) assertSame(given, (evaluated(given) as ScriptAnswer.Value).json)
        assertEquals(ScriptAnswer.Value("null"), evaluated(null))
        assertEquals(ScriptAnswer.Why.THREW, (evaluated("") as? ScriptAnswer.Failed)?.why)
    }
}
