package com.plainbrowser.core.browsercore

import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import java.util.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/** International hosts that somebody made to break a reader. What the iPhone answers for 40,000 more of them is in the long run of [AddressTraceTests]. */
@Timeout(120)
class IdnaTests {
    private fun staysASearch(text: String) {
        assertEquals(AddressBarInput.Search(text), AddressBarInput.of(text), text.take(80))
        expect(!SuggestionPolicy.allowsRemote(text), text.take(80))
    }

    /** Its number is the largest an Int holds, and the first code point to add it to is 128. */
    @Test fun aNumberPastTheLastCodePointIsNoName() = staysASearch("xn--w416146o.com")

    /** Two halves of a letter, encoded one by one, are no letter; the letter itself is. */
    @Test fun halvesOfALetterDoNotJoin() {
        staysASearch("xn--jb9b09e.com")
        assertEquals(AddressBarInput.Url("https://xn--hj8c.com"), AddressBarInput.of("xn--hj8c.com"))
    }

    /** A Latin letter and a Hebrew one in one label: the rule of directions counts for a name in its ASCII form too. */
    @Test fun directionsAreCheckedInAnEncodedName() {
        for (host in listOf("xn--a-0hc.com", "xn--4db.xn--a-0hc.com", "xn--4db.1a.com")) staysASearch(host)
        assertEquals(AddressBarInput.Url("https://xn--4db.a1.com"), AddressBarInput.of("xn--4db.a1.com"))
    }

    /** Every sign before the last hyphen of an encoded name is an ASCII one. */
    @Test fun anEncodedNameIsAscii() {
        for (host in listOf("xn--b\u0301cher-kva.de", "xn--b\u0903cher-kva.de")) staysASearch(host)
    }

    /** Foundation asks nothing about hyphens in a name it only reads. */
    @Test fun hyphensInANameThatIsRead() {
        for (host in listOf("xn----fda27oq45dca6qx2ba.com", "xn--11--4ka4cxg.com")) assertEquals(AddressBarInput.Url("https://$host"), AddressBarInput.of(host))
        assertEquals(null, Idna.toAscii("\u00FC-.com"))
    }

    /** What is read must fit into 2048 bytes too. */
    @Test fun aHostHasRoom() {
        for ((times, isPage) in listOf(1021 to true, 1022 to false)) {
            val host = "xn--tda${"a".repeat(times)}.com"
            assertEquals(isPage, AddressBarInput.of(host) is AddressBarInput.Url, "$times")
        }
        for ((times, isPage) in listOf(2040 to true, 2041 to false)) {
            assertEquals(isPage, WebAddress.readableHost("${"a".repeat(times)}.xn--tda") != null, "$times")
        }
        assertEquals("xn--tda.com", Idna.toAscii("\u00AD".repeat(1021) + "\u00FC.com"))
        assertEquals(null, Idna.toAscii("\u00AD".repeat(1022) + "\u00FC.com"))
    }

    /** Ten thousand different letters pasted before ".com" are told from a name before they are encoded. */
    @Test fun aLongPasteCostsLittle() {
        val han = String(IntArray(10_000) { 0x4E00 + it }, 0, 10_000)
        val memory = ManagementFactory.getThreadMXBean() as ThreadMXBean
        for (text in listOf("$han.com", "${han.take(600)}.com", "https://$han.com/", "xn--${"9".repeat(10_000)}.com", "xn--${"a".repeat(10_000)}-tda.com", "\u00FC.".repeat(5_000) + "com", "xn--tda.".repeat(1_250) + "com")) {
            val before = memory.currentThreadAllocatedBytes
            val start = System.nanoTime()
            AddressBarInput.of(text)
            SuggestionPolicy.allowsRemote(text)
            val bytes = memory.currentThreadAllocatedBytes - before
            println("COST addressRules.paste ${text.take(8)} bytes=$bytes nanos=${System.nanoTime() - start}")
            expect(bytes < 3_000_000, "${text.take(8)}: $bytes bytes")
        }
        staysASearch("$han.com")
    }

    /** Whatever is typed or pasted is a page, a search or nothing: no text ends the app. */
    @Test fun noTextThrows() {
        val random = Random(5)
        val code = "abcdefghijklmnopqrstuvwxyz0123456789-99999zzzz"
        val points = intArrayOf(
            0x61, 0x31, 0x2D, 0x2E, 0x2F, 0x3A, 0x3F, 0x23, 0x25, 0x40, 0x5B, 0x5D, 0x20, 0x0, 0xAD, 0xFC, 0x301, 0x5D0, 0x627, 0x661, 0x915, 0x94D, 0x200C, 0x200D, 0x3002, 0xD800, 0xDC00,
            0xE0061, 0xFE0F, 0x600, 0x1F1E6, 0x1F600, 0x10FFFF, 0x378, 0x4E00, 0xAC00, 0x1100, 0xFFFF, 0xD,
        )
        repeat(60_000) { round ->
            val text = buildString {
                repeat(1 + random.nextInt(3)) {
                    if (random.nextBoolean()) {
                        append("xn--")
                        repeat(random.nextInt(14)) { append(code[random.nextInt(code.length)]) }
                    } else {
                        repeat(random.nextInt(8)) { appendCodePoint(points[random.nextInt(points.size)]) }
                    }
                    append(if (random.nextInt(4) == 0) ":80/a" else ".com".take(1 + random.nextInt(4)))
                }
            }
            for (typed in listOf(text, "https://$text/a?utm_source=b", "$text note")) {
                try {
                    AddressBarInput.of(typed)
                    SuggestionPolicy.allowsRemote(typed)
                    HostDisplay.split(typed)
                    LinkTracking.cleaned(typed, LinkTracking.Use.Sharing)
                    HostCorrection.isPublicName(typed)
                    AddressBarSuggestions.merge(typed, listOf(page("https://example.com/", "Page", 1.0)), emptyList(), emptyList(), listOf(typed))
                } catch (e: RuntimeException) {
                    throw AssertionError("round $round: ${typed.map { it.code.toString(16) }}", e)
                }
            }
        }
    }
}
