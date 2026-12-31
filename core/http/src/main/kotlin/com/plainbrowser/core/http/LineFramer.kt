package com.plainbrowser.core.http

import okio.BufferedSource
import okio.ByteString.Companion.encodeUtf8

/**
 * Cuts a stream into lines (the iPhone's `SSEStreamHandler`): LF, CRLF and a bare CR end one, and each comes out with one LF. A line of more than
 * [longest] bytes ends the stream with [HttpFailure.Kind.TOO_LONG]; the lines before it have been given out. Only the line that is on its way is held.
 */
internal class LineFramer(private val source: BufferedSource, private val longest: Int) {
    /** How much of what is held has no end of a line in it. */
    private var searched = 0L
    /** The last line ended with CR: a LF that follows belongs to it. It is not waited for. */
    private var afterReturn = false

    /** The next line if all of it is here. Never waits. */
    fun arrived(): ByteArray? {
        val held = source.buffer
        if (afterReturn && held.size > 0) {
            afterReturn = false
            if (held[0] == LF) held.skip(1)
        }
        val end = held.indexOfElement(ENDS, searched)
        if ((if (end < 0) held.size else end) > longest) throw HttpFailure(HttpFailure.Kind.TOO_LONG)
        if (end < 0) {
            searched = held.size
            return null
        }
        searched = 0
        val line = held.readByteArray(end + 1)
        afterReturn = line[end.toInt()] == CR
        line[end.toInt()] = LF
        return line
    }

    /** The next line, waited for. Null when the stream ended in order and nothing is left. */
    fun next(): ByteArray? {
        while (true) {
            arrived()?.let { return it }
            if (!source.request(source.buffer.size + 1)) {
                searched = 0
                return source.buffer.readByteArray().takeIf { it.isNotEmpty() }
            }
        }
    }

    private companion object {
        const val LF = '\n'.code.toByte()
        const val CR = '\r'.code.toByte()
        val ENDS = "\n\r".encodeUtf8()
    }
}
