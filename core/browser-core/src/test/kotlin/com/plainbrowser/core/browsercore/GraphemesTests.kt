package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** What Swift counts as one character. The iPhone's answers for some 150,000 texts are in the long run of [AddressTraceTests]. */
class GraphemesTests {
    /** The number of code points in each character. */
    private fun sizes(vararg points: Int): List<Int> {
        val text = String(points, 0, points.size)
        val found = ArrayList<Int>()
        var at = 0
        while (at < text.length) at = Graphemes.end(text, at).also { found += text.codePointCount(at, it) }
        return found
    }

    @Test fun signsThatBelongToTheOneBefore() {
        // An accent, a tag, a joiner, a non-joiner, a variation selector, a spacing vowel sign.
        for (sign in listOf(0x301, 0xE0061, 0x200D, 0x200C, 0xFE0F, 0x903)) assertEquals(listOf(2, 1), sizes(0x61, sign, 0x62), sign.toString(16))
        // A soft hyphen, a zero-width space, the mark of a byte order, the sign that begins tags.
        for (sign in listOf(0xAD, 0x200B, 0xFEFF, 0xE0001)) assertEquals(listOf(1, 1, 1), sizes(0x61, sign, 0x301), sign.toString(16))
    }

    @Test fun lineEnds() {
        assertEquals(listOf(2, 1), sizes(0xD, 0xA, 0x301))
        assertEquals(listOf(1, 1, 1), sizes(0xD, 0x61, 0xA))
    }

    /** The Arabic number sign takes what follows it, but no control character. */
    @Test fun signsThatTakeTheNext() {
        assertEquals(listOf(2, 1), sizes(0x600, 0x2E, 0x61))
        assertEquals(listOf(1, 1), sizes(0x600, 0xAD))
    }

    @Test fun koreanSyllables() {
        assertEquals(listOf(3, 1), sizes(0x1100, 0x1161, 0x11A8, 0x1100))
        assertEquals(listOf(2, 1), sizes(0xAC00, 0x11A8, 0x1161))
        assertEquals(listOf(1, 1), sizes(0xAC01, 0x1161))
        assertEquals(listOf(2, 1), sizes(0x1100, 0xAC01, 0xAC00))
    }

    @Test fun flagsAndPictures() {
        assertEquals(listOf(2, 1), sizes(0x1F1E6, 0x1F1E7, 0x1F1E6))
        assertEquals(listOf(4, 1), sizes(0x1F468, 0x1F3FB, 0x200D, 0x1F469, 0x1F469))
        assertEquals(listOf(2, 1), sizes(0x61, 0x200D, 0x1F469))
    }

    @Test fun consonantsBoundByASign() {
        assertEquals(listOf(3), sizes(0x915, 0x94D, 0x937))
        assertEquals(listOf(4), sizes(0x915, 0x94D, 0x200D, 0x937))
        assertEquals(listOf(3, 1), sizes(0x915, 0x94D, 0x200C, 0x937))
        assertEquals(listOf(2, 1), sizes(0x915, 0x200D, 0x937))
    }

    @Test fun aBeginningEndsWithItsLastCharacter() {
        for (sign in listOf("\uDB40\uDC61", "\u0903", "\u0301")) expect(!"www.${sign}goo".beginsWith("www."), sign)
        expect("www.goo".beginsWith("www."))
        expect(!"\u0915\u094D\u0937".beginsWith("\u0915\u094D"))
        expect("a\uD83C\uDDE6\uD83C\uDDE7\uD83C\uDDE8".beginsWith("a\uD83C\uDDE6\uD83C\uDDE7"))
    }

    @Test fun oneSignForEachCharacter() {
        assertEquals("plain text", "plain text".oneSignEach())
        // A dot with an accent is no dot, and a letter with a tag is one letter that equals no other.
        assertEquals("a\uFFFDb", "a.\u0301b".oneSignEach())
        assertEquals("na\u00E4:80", "nas\uDB40\uDC61:80".oneSignEach())
        assertEquals("\u00B2\u00A0\u4E09\u00A0", "1\u20E3 \u0301\u4E09\uFE00\r\n".oneSignEach())
        assertEquals("\u4E09\u00E4", "\u4E09\uD842\uDFB7".oneSignEach())
    }

    @Test fun theTextInItsCharacters() {
        assertEquals(listOf("a\u0301", "b", "\uD83D\uDC68\u200D\uD83D\uDC69"), "a\u0301b\uD83D\uDC68\u200D\uD83D\uDC69".characters())
        assertEquals(emptyList<String>(), "".characters())
    }
}
