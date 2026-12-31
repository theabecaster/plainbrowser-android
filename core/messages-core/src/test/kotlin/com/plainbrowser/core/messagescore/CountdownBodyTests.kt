package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** `CountdownBodyTests.swift`. `textLimitReservesLine` is in [BodyEncoderTests], where Android counts otherwise. */
class CountdownBodyTests {
    private val bodies = phoneBodies
    private val target = "0193a2b4-1c2d-7e3f-8a9b-0c1d2e3f4a5b"
    private fun json(text: String) = StrictJSON.parse(text.toByteArray())
    private fun countdown(text: String) = CountdownBody.countdown(json(text))
    private fun change(text: String) = CountdownBody.change(json(text))

    @Test fun memberShapes() {
        same(CountdownBody.Countdown(600u, null), countdown("""{"t":"text","text":"I'm on","countdown":{"duration_s":600}}"""), "600")
        assertEquals(60uL, countdown("""{"t":"card","url":"https://a.b","countdown":{"duration_s":60}}""")?.durationS)
        assertEquals(14_400uL, countdown("""{"t":"text","text":"x","countdown":{"duration_s":14400}}""")?.durationS)
        for (bad in listOf(
            """{"duration_s":59}""", """{"duration_s":14401}""", """{"duration_s":0}""", """{"duration_s":-600}""", """{"duration_s":"600"}""",
            """{"duration_s":null}""", """{"duration_s":true}""", "{}", "600", "[600]", """{"duration_s":600,"line":0}""", """{"duration_s":600,"line":"9"}""",
        )) assertNull(countdown("""{"t":"text","text":"x","countdown":$bad}"""), bad)
        assertNull(countdown("""{"t":"media","items":[],"countdown":{"duration_s":600}}"""))
        assertNull(countdown("""{"t":"reaction","countdown":{"duration_s":600}}"""))
        // The text itself still reads.
        same(Body.Text("I'm on"), bodies.orNull("""{"t":"text","text":"I'm on","countdown":{"duration_s":"x"}}"""), "the text")
    }

    @Test fun fractionIsMalformed() = assertNull(bodies.orNull("""{"t":"text","text":"x","countdown":{"duration_s":600.5}}"""))

    @Test fun oldBuildReadsText() =
        same(Body.Text("I'm on\n\u23F1 10 min"), bodies.orNull("""{"t":"text","text":"I'm on\n\u23F1 10 min","countdown":{"duration_s":600,"line":9}}"""), "the text")

    @Test fun lineStrippedOnlyWhenMarked() {
        fun shown(text: String, line: Int?) = CountdownBody.display(text, line, JvmCharacters)
        val suffix = CountdownBody.line("10 min")
        assertEquals("\n\u23F1 10 min", suffix)
        assertEquals("I'm on", shown("I'm on$suffix", 9))
        assertEquals("I'm on$suffix", shown("I'm on$suffix", null))
        assertEquals("I'm on, really", shown("I'm on, really", 9))
        assertEquals("Go\n\u23F1 now", shown("Go\n\u23F1 now", null))
        assertEquals("Hi", shown("Hi", 40))
        assertEquals("\uD83C\uDFAE\uD83C\uDFAE", shown("\uD83C\uDFAE\uD83C\uDFAE$suffix", 9))
        // Nothing would be left of it.
        assertEquals(suffix, shown(suffix, 9))
        assertEquals("a\n\u23F1", shown("a\n\u23F1", 1))
        for (line in listOf(0, -1, Int.MIN_VALUE, Int.MAX_VALUE)) assertEquals("a$suffix", shown("a$suffix", line))
    }

    @Test fun changeShapes() {
        fun of(change: String, more: String = "") = change("""{"t":"text","text":"x"$more,"countdown_change":{"target":"$target",$change}}""")
        same(CountdownBody.Change.Extend(uuid(target)), of(""""add_s":300"""), "more time")
        same(CountdownBody.Change.Cancel(uuid(target)), of(""""cancel":true"""), "cancelled")
        for (bad in listOf(""""add_s":600""", """"add_s":300,"cancel":true""", """"x":1""", """"cancel":false""", """"cancel":1""", """"add_s":300,"cancel":null""")) {
            assertNull(of(bad), bad)
        }
        assertNull(change("""{"t":"text","text":"x","countdown_change":{"target":"${target.uppercase()}","cancel":true}}"""))
        assertNull(of(""""cancel":true""", ""","mentions":[]"""))
        assertNull(of(""""cancel":true""", ""","mention_ranges":[]"""))
        assertNull(change("""{"t":"card","url":"https://a.b","countdown_change":{"target":"$target","cancel":true}}"""))
    }

    @Test fun answerShapes() {
        fun answer(emoji: String, said: String?, remove: Boolean = false): CountdownAnswer? {
            val member = said?.let { ""","answer":$it""" }.orEmpty()
            val body = json("""{"t":"reaction","target":"$target","target_author":"$target","emoji":"$emoji","remove":$remove$member}""")
            return CountdownBody.answer(body, emoji, remove)
        }
        val heart = "\u2764\uFE0F"
        for ((answer, emoji) in listOf(CountdownAnswer.In to "\uD83D\uDC4D", CountdownAnswer.Late to "\u23F3", CountdownAnswer.Out to "\uD83D\uDC4E")) {
            assertEquals(answer, answer(emoji, "\"${answer.wireName}\""))
            assertEquals(answer, answer(emoji, null))
        }
        assertNull(answer(heart, "\"in\""))
        assertNull(answer(heart, null))
        for (said in listOf("\"late\"", "\"maybe\"", "1", "null")) assertNull(answer("\uD83D\uDC4D", said), said)
        assertNull(answer("\uD83D\uDC4D", "\"in\"", remove = true))
        assertNull(answer("\uD83D\uDC4D", null, remove = true))
    }

    @Test fun bothMembersAreNeither() {
        val both = """{"t":"text","text":"x","countdown":{"duration_s":600},"countdown_change":{"target":"$target","add_s":300}}"""
        assertNull(countdown(both))
        assertNull(change(both))
    }

    @Test fun keyIsPerMessage() {
        val a = ID16(1u, 2u)
        val b = ID16(3u, 4u)
        val c = ID16(5u, 6u)
        val k = CountdownBody.key(a, b, c)
        assertEquals(22, k.length)
        assertEquals(k, CountdownBody.key(a, b, c))
        expect(k != CountdownBody.key(a, c, b) && k != CountdownBody.key(b, a, c))
    }
}
