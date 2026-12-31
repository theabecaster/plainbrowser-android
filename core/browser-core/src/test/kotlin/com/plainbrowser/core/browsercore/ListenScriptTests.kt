package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** A page's text as the voice reads it (Swift: `ListenScriptTests`). */
class ListenScriptTests {
    private fun script(text: String, title: String? = null) = ListenScript.of(title, text)
    private val ListenScript.texts get() = sentences.map { it.text }

    @Test fun titleComesFirstUnlessTheTextStartsWithIt() {
        val script = script("They are back. Europe loves them.\n\nTickets sell out.", "Night Trains")
        assertEquals(listOf("Night Trains", "They are back.", "Europe loves them.", "Tickets sell out."), script.texts)
        assertEquals(listOf(0, 1, 3), script.paragraphStarts)
        assertEquals(listOf("Night Trains", "They are back."), script("Night Trains\n\nThey are back.", "night trains").texts, "the title is not read twice")
        assertEquals(listOf("One."), script("One.", "  ").texts)
    }

    /** Android's own: an accent with no letter before it is a sign of the text, for Foundation too. */
    @Test fun aMarkInFrontMakesAnotherText() {
        assertEquals(listOf("Hello", "\u0301Hello"), script("\u0301Hello", "Hello").texts)
        assertEquals(listOf("\u0301Hello", "Hello"), script("Hello", "\u0301Hello").texts)
        assertEquals(listOf("\u0308\u0301Hello", "\u0308Hello"), script("\u0308Hello", "\u0308\u0301Hello").texts)
        assertEquals(listOf("\u0903Hello"), script("\u0903Hello", "\u0308\u0301\u0903Hello").texts, "a sign that joins what stands before it")
        assertEquals(listOf("\u0301H\u00E9llo"), script("\u0301H\u00E9llo", "\u0301hello").texts)
        assertEquals(listOf("He\u0301llo"), script("He\u0301llo", "Hello").texts)
    }

    @Test fun blocksBecomeOneLineAndEmptyOnesGo() {
        val script = script("\n\nA line\nthat wraps.\n\n   \n\nNext  one.")
        assertEquals(listOf("A line that wraps.", "Next one."), script.texts)
        assertEquals(listOf(0, 1), script.sentences.map { it.paragraph })
        expect(script(" \n\n ").isEmpty)
    }

    @Test fun abbreviationsAndOtherLanguagesKeepTheirSentences() {
        assertEquals(2, script("Mr. Smith arrived at 3 p.m. today. He left.").sentences.size)
        assertEquals(listOf("¿Dónde está?", "Aquí.", "¡Qué bien!"), script("¿Dónde está? Aquí. ¡Qué bien!").texts)
        assertEquals(2, script("今日は晴れです。明日は雨です。").sentences.size)
    }

    @Test fun aRunOnSentenceIsCutAtSpaces() {
        val long = List(30) { "word" }.joinToString(" ")
        val script = ListenScript.of(null, long, maxSentenceLength = 40)
        expect(script.sentences.size > 1)
        expect(script.sentences.all { it.text.length <= 40 })
        assertEquals(long, script.texts.joinToString(" "), "nothing is lost")
        assertEquals(setOf(0), script.sentences.map { it.paragraph }.toSet(), "the parts stay one paragraph")
        assertEquals(listOf("xxxxxxxxxx", "xxxxxxxxxx", "xxxxx"), ListenScript.split("x".repeat(25), 10))
    }

    @Test fun forwardGoesToTheNextParagraphAndBackActsAsPrevious() {
        // Paragraphs: [0, 1], [2], [3, 4, 5]
        val script = script("Alpha one. Beta two.\n\nGamma three.\n\nDelta four. Echo five. Foxtrot six.")
        assertEquals(listOf(0, 2, 3), script.paragraphStarts)
        assertEquals(2, script.nextParagraph(0))
        assertEquals(2, script.nextParagraph(1))
        assertEquals(3, script.nextParagraph(2))
        assertNull(script.nextParagraph(4), "nothing after the last paragraph")
        assertEquals(3, script.previousParagraph(5), "later in a paragraph: its start")
        assertEquals(2, script.previousParagraph(3), "at its start: the one before")
        assertEquals(0, script.previousParagraph(0), "the first stays the first")
        assertEquals(0, script.previousParagraph(99))
    }

    @Test fun progressAndTimesFollowTheCharacters() {
        val script = script("Aaaa. Bbbb.")
        assertEquals(0.0, script.progress(0))
        expect(script.progress(1) > 0.4 && script.progress(1) < 0.6)
        val times = script.estimatedTimes(1)
        assertEquals(11 / 14.5, times.duration)
        expect(times.elapsed > 0 && times.elapsed < times.duration)
        assertEquals(1.0, ListenScript.seconds(29, speed = 2.0))
    }

    // Android's own

    /** The class of every sign that this JVM knows is the one that Unicode's own table has for sentences. */
    @Test fun everySignCountsAsUnicodeSays() {
        val classes = HashMap<Int, String>()
        need(javaClass.getResource("/sentence-signs.txt")).readText().lineSequence().filter { it.isNotEmpty() && it[0] != '#' }.forEach { line ->
            val (range, name) = line.split(' ')
            for (point in range.substringBefore('-').toInt(16)..range.substringAfter('-').toInt(16)) classes[point] = name
        }
        // How often the text is cut, and whether that is before the sign or after it, tells the classes apart.
        fun breaks(before: String, sign: String, after: String) =
            SentenceBreaks.of("en").cut(before + sign + after).let { it.size to (it.size > 1 && it[0].length <= before.length) }
        fun answers(sign: String) = listOf(
            breaks("5. ", sign, " z"), breaks("5? ", sign, " Z"), breaks("5?", sign, " Z"), breaks("5? ", sign, "Z"), breaks("z.", sign, "Z"), breaks("5.", sign, "Z"),
            breaks("5", sign, "Z"), breaks("5", sign, "9"), breaks("", sign, ".Z"),
        )
        val typical = mapOf("S" to " ", "l" to "a", "U" to "B", "O" to "\u05D0", "N" to "7", "A" to ".", "T" to "!", "C" to "(", "G" to ",", "M" to "\u0301", "-" to "$")
            .mapValues { answers(it.value) }
        assertEquals(typical.size, typical.values.toSet().size, "two classes have the same answers: $typical")
        val wrong = (1..0x10FFFF).filter { point ->
            // Two letters became small ones after the Unicode of this JVM.
            val isKnown = Character.isDefined(point) && point !in 0xD800..0xDFFF && point != 0x10FC && point != 0xAB69
            isKnown && answers(Character.toString(point)) != typical[classes[point] ?: "-"]
        }
        expect(wrong.isEmpty(), "${wrong.size}: ${wrong.take(40).map { it.toString(16) }}")
    }

    /** Abbreviations are those of Plain's own language, as on the iPhone. */
    @Test fun theAbbreviationsAreThoseOfPlainsLanguage() {
        fun texts(text: String, language: String) = ListenScript.of(null, text, language).texts
        assertEquals(listOf("El Sr.", "García llegó.", "Fin."), texts("El Sr. García llegó. Fin.", "en"))
        assertEquals(listOf("El Sr. García llegó.", "Fin."), texts("El Sr. García llegó. Fin.", "es-MX"))
        assertEquals(listOf("Cap.", "Smith left."), texts("Cap. Smith left.", "es"))
        assertEquals(listOf("Cap. Smith left."), texts("Cap. Smith left.", "en"))
    }

    /** The longest abbreviation counts, and none that is the end of a word. */
    @Test fun theEndOfAWordIsNoAbbreviation() {
        fun texts(text: String) = ListenScript.of(null, text).texts
        assertEquals(listOf("UNESCO.", "It is here."), texts("UNESCO. It is here."))
        assertEquals(listOf("The U.S.A. Team won."), texts("The U.S.A. Team won."))
        assertEquals(listOf("5U.S. Dollars."), texts("5U.S. Dollars."))
        assertEquals(listOf("(Mr. Smith)"), texts("(Mr. Smith)"))
    }

    /** A page can hold anything: no letter is lost or doubled, and no part is empty or too long. */
    @Test fun anyTextIsReadWhole() {
        val pieces = listOf(
            "Mr. ", "U.S. ", "e.g. ", "a", "Z", "z", ". ", "! ", "? ", "...", "(", ")", "\"", "«", "»", " ", "  ", "\n", "\n\n", "\r\n", "\u00A0", "\u200B", "\u0301", "\u2029",
            "。", "日", "ة", "؟ ", "\uD83D\uDC68\u200D\uD83D\uDC69", "\uD83D", "9", "3.14", ",", ";", "-", "word word word", "\u0000", "\u0085", "\u2026",
        )
        val random = java.util.Random(11)
        repeat(20_000) {
            val text = (0..random.nextInt(25)).joinToString("") { pieces[random.nextInt(pieces.size)] }
            // An accent written on a space goes with it.
            val limit = 1 + random.nextInt(12)
            val script = ListenScript.of(null, text, if (it % 2 == 0) "en" else "es", limit)
            fun bare(value: String) = value.filterNot { c -> isSwiftWhitespace(c) || c == '\u200B' }
            assertEquals(bare(text.replace(Regex("(?<=[ \u00A0])\u0301+"), "")), bare(script.texts.joinToString("")), text)
            expect(script.sentences.all { part -> part.text.isNotEmpty() && part.text.characterCount() <= limit }, text)
            for (index in -1..script.sentences.size) {
                expect(script.previousParagraph(index) in 0..maxOf(0, index), text)
                expect((script.nextParagraph(index) ?: Int.MAX_VALUE) > index, text)
                expect(script.progress(index) in 0.0..1.0, text)
            }
        }
    }

    /** The most of a page that is read is cut in a moment, also where one sentence runs on without an end. */
    @Test fun aLongPageIsCutInOneGo() {
        for (piece in listOf("Word. ", ". ", "a ", "5. $ ", "U.", "?\"", "x")) {
            val text = piece.repeat(120_000 / piece.length)
            val start = System.nanoTime()
            ListenScript.of(null, text)
            expect(System.nanoTime() - start < 5_000_000_000, piece)
        }
    }

    /** The text of a page is private, also in a log. */
    @Test fun theTextIsNeverInItsDescription() {
        val script = script("A secret page.")
        expect("secret" !in "$script ${script.sentences} ${ListenRules.Event.Prepared(script, 0)}")
    }
}
