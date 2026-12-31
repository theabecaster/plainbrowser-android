package com.plainbrowser.core.http

import kotlin.random.Random
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class LineFramerTests {
    /** Gives [pieces] one read at a time. */
    private class Pieces(pieces: List<String>) : Source {
        private val left = ArrayDeque(pieces)
        override fun read(sink: Buffer, byteCount: Long): Long {
            val piece = left.removeFirstOrNull()?.encodeToByteArray() ?: return -1
            sink.write(piece)
            return piece.size.toLong()
        }
        override fun timeout() = Timeout.NONE
        override fun close() = Unit
    }

    private fun lines(pieces: List<String>, longest: Int = 100): List<String> {
        val framer = LineFramer(Pieces(pieces).buffer(), longest)
        return generateSequence { framer.next()?.decodeToString() }.toList()
    }

    /** The rule in one line: CRLF, CR and LF are one end each. */
    private fun expected(text: String): List<String> = text.replace("\r\n", "\n").replace('\r', '\n').let { plain ->
        plain.split('\n').let { parts -> parts.dropLast(1).map { "$it\n" } + listOfNotNull(parts.last().ifEmpty { null }) }
    }

    @Test fun everyCutGivesTheSameLines() {
        val random = Random(51)
        repeat(20_000) {
            val text = String(CharArray(random.nextInt(14)) { "ab\r\n\n\r".random(random) })
            val pieces = buildList { var at = 0; while (at < text.length) { val to = random.nextInt(at + 1, text.length + 1); add(text.substring(at, to)); at = to } }
            assertEquals(expected(text), lines(pieces), pieces.toString())
        }
    }

    @Test fun aLineThatIsHereNeedsNoWait() {
        val source = Pieces(listOf("one\r", "\ntwo\nthr", "ee")).buffer()
        val framer = LineFramer(source, 100)
        assertNull(framer.arrived())
        assertEquals("one\n", framer.next()?.decodeToString())
        assertNull(framer.arrived())
        source.request(1)
        assertEquals("two\n", framer.arrived()?.decodeToString())
        assertNull(framer.arrived())
        assertEquals("three", framer.next()?.decodeToString())
        assertNull(framer.next())
    }

    @Test fun theLongestLine() {
        for (pieces in listOf(listOf("12345\n"), listOf("123", "45", "\n"), listOf("12345\r", "\n"))) assertEquals(listOf("12345\n"), lines(pieces, 5))
        for (pieces in listOf(listOf("a\n123456\n"), listOf("a\n123", "456"), listOf("a\n12345", "6\n"))) {
            val framer = LineFramer(Pieces(pieces).buffer(), 5)
            assertEquals("a\n", framer.next()?.decodeToString())
            assertEquals(HttpFailure.Kind.TOO_LONG, assertThrows(HttpFailure::class.java) { framer.next() }.kind)
        }
    }
}
