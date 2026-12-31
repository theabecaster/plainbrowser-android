package com.plainbrowser.core.messagescore

import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow

/** `text-rules.json`, the parts of this step. */
class TextRulesTests {
    @Test fun everyTextIsJudgedAsTheIPhoneJudgesIt() = vectors("text-rules.json") { file ->
        file.each("sanitized") {
            val clean = MessageText.sanitized(points(it.text("text")))
            assertEquals(it.text("is"), pointsOf(clean), "$it")
            assertEquals(it.int("scalars"), clean.codePointCount(0, clean.length), "$it")
        }
        file.each("mentions") { assertEquals(it.on("is"), MessageText.mentions(points(it.text("handle")), points(it.text("text"))), "$it") }
        file.each("report_notes") {
            assertEquals(it.text("is"), pointsOf(ReportNote.normalized(points(it.text("note")))), "$it")
            assertEquals(it.text("is"), pointsOf(ReportNote.checked(points(it.text("note")))), "$it")
        }
        file.each("note_limits") {
            val note = points(it.text("of")).repeat(it.int("count"))
            when (val verdict = it.text("is")) {
                "accepted" -> assertEquals(note, assertDoesNotThrow<String>(it.text("name")) { ReportNote.checked(note) }, it.text("name"))
                "badLength" -> refuses(CanonicalError.BadLength, it.text("name")) { ReportNote.checked(note) }
                else -> error("an unknown verdict: $verdict")
            }
        }
        file.each("text_limits") {
            val name = it.text("name")
            val text = points(it.text("of")).repeat(it.int("count")) + points(it.text("then"))
            val clean = MessageText.sanitized(text)
            assertEquals(it.int("scalars"), text.codePointCount(0, text.length), name)
            assertEquals(it.int("sanitized_scalars"), clean.codePointCount(0, clean.length), name)
            val fits = clean.codePointCount(0, clean.length) <= MessagesRules.maxTextScalars
            assertEquals(it.text("is"), if (fits) "accepted" else "malformed", name)
            assertEquals(fits, phoneBodies.orNull(String(objectOf("t" to jsonOf("text"), "text" to jsonOf(text)).serialized())) != null, name)
            assertEquals(it.int("body_length"), BodyEncoder.text(text).size, name)
            // Around these texts, which need no escapes, a body has 22 bytes; one over 15,000 is not sealed.
            assertEquals(it.int("body_length"), 22 + clean.toByteArray().size, name)
            assertEquals(it.on("sealed"), it.int("body_length") <= 15_000, name)
            if (it.has("server_accepts")) assertEquals(!fits, it.on("server_accepts"), name)
        }
        file.each("shown_names") {
            val name = it.textOrNull("name")?.let(::points)
            assertEquals(it.textOrNull("given"), ShownName.given(name)?.let(::pointsOf), "$it")
            assertEquals(it.text("is"), pointsOf(ShownName.of(name, points(it.text("handle")))), "$it")
        }
        file.each("reactions") { assertEquals(it.textOrNull("is"), ReactionEmoji(IPhoneEmoji).single(points(it.text("text")))?.let(::pointsOf), "$it") }
        // MentionTests reads these.
        file.unused("mention_ranges", "mention_words", "handle_ranges", "unseen", "links")
    }

    /** The whole of Unicode, character by character: exactly these go, and nothing else goes or stays by mistake. */
    @Test fun exactlyTheseCharactersGo() {
        // The last two are the characters that Unicode has for no use: a strict reader refuses them.
        val gone = ((0..0x1F) - 0x0A) + (0x80..0x9F) + 0x61C + listOf(0x200E, 0x200F) + (0x202A..0x202E) + (0x2066..0x2069) +
            (0xFDD0..0xFDEF) + (0..16).flatMap { listOf(it * 0x10000 + 0xFFFE, it * 0x10000 + 0xFFFF) }
        val found = (0..0x10FFFF).filter { it !in 0xD800..0xDFFF && MessageText.sanitized("a" + Character.toString(it) + "a") == "aa" }
        assertEquals(gone.sorted(), found)
        val fromNotes = (0..0x10FFFF).filter { it !in 0xD800..0xDFFF && ReportNote.normalized("a" + Character.toString(it) + "a") == "aa" }
        assertEquals((gone + 0x0A + 0xFEFF).sorted(), fromNotes)
        val trimmed = (0..0x10FFFF).filter { it !in 0xD800..0xDFFF && it !in fromNotes && ReportNote.normalized(Character.toString(it) + "a" + Character.toString(it)) == "a" }
        assertEquals(listOf(0x20, 0xA0, 0x1680) + (0x2000..0x200A) + listOf(0x2028, 0x2029, 0x202F, 0x205F, 0x3000), trimmed)
    }

    /** Taking out comes before putting together, so a letter and its accent find each other; and twice is the same as once. */
    @Test fun theOrderAndTheSecondTimeDoNotMatter() {
        assertEquals("é", MessageText.sanitized("e\u200E\u0301"))
        assertEquals("a\u0327\u0301", MessageText.sanitized("a\u0301\u0327").let { java.text.Normalizer.normalize(it, java.text.Normalizer.Form.NFD) })
        val random = Random(5)
        val parts = listOf(0x61, 0x65, 0x301, 0x327, 0x200E, 0x0A, 0x09, 0x1100, 0x1161, 0x11A8, 0xAC00, 0x212B, 0x958, 0x1F600, 0x340, 0xFB1D)
        repeat(20_000) {
            val text = (0..<random.nextInt(8)).joinToString("") { Character.toString(parts[random.nextInt(parts.size)]) }
            val once = MessageText.sanitized(text)
            assertEquals(once, MessageText.sanitized(once))
            expect(java.text.Normalizer.isNormalized(once, java.text.Normalizer.Form.NFC))
        }
    }

    /** Swift's strings cannot hold half a pair; it becomes U+FFFD, as when Swift takes over such a text. */
    @Test fun halfAPairBecomesTheReplacementCharacter() {
        assertEquals("a\uFFFDb\uFFFD", MessageText.sanitized("a\uD83Db\uDE00"))
        assertEquals("\uFFFD😀", MessageText.sanitized("\uD83D\uD83D\uDE00"))
        assertEquals("efbfbd61efbfbdf09f9880", hexOf("\uD83Da\uDE00\uD83D\uDE00".utf8()))
        assertEquals("\uFFFD", ReportNote.normalized("\uDC00 "))
    }

    /** A message has at most 4,000 characters of Unicode, counted after this rule: not UTF-16 (8,000 here), and not before NFC (twice as many). */
    @Test fun theLimitOfAMessageCountsWhatIsLeft() {
        fun count(text: String) = MessageText.sanitized(text).let { it.codePointCount(0, it.length) }
        assertEquals(4000, MessagesRules.maxTextScalars)
        for (n in listOf(4000, 4001)) {
            assertEquals(n, count("😀".repeat(n)))
            assertEquals(n, count("e\u0301".repeat(n)))
            assertEquals(n, count("\u200Ea".repeat(n)))
        }
    }

    /** `MessageText.mentions` against a slow and plain reading of the rule. */
    @Test fun aMentionStandsAlone() {
        val random = Random(9)
        val signs = "@anA._9 é-"
        var found = 0
        repeat(100_000) {
            val text = String(CharArray(random.nextInt(9)) { signs[random.nextInt(signs.length)] })
            val slow = Regex("(?<![A-Za-z0-9._])@[aA][nN](?![A-Za-z0-9_])").containsMatchIn(text)
            assertEquals(slow, MessageText.mentions("aN", text), text)
            if (slow) found++
        }
        expect(found > 100)
        expect(!MessageText.mentions("", "@"))
        expect(!MessageText.mentions("", "@ a"))
    }
}
