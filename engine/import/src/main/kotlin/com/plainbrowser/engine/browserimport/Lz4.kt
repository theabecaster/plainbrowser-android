package com.plainbrowser.engine.browserimport

import java.io.OutputStream

/**
 * Firefox's `.jsonlz4`: eight signs, the size of what is in it, and one block of LZ4 (https://github.com/lz4/lz4/blob/dev/doc/lz4_Block_format.md).
 * Unpacks with 64 KB in memory, which is as far as the format looks back, and never writes more than the size that the file says.
 */
internal object Lz4 {
    val magic = "mozLz40\u0000".toByteArray()

    /** Refuses a file that says more than [limit], before the first byte is written. */
    fun unpack(bytes: Bytes, out: OutputStream, limit: Long) {
        if (!bytes.has(magic.size.toLong(), 4)) refuse()
        val size = bytes.u32(magic.size)
        if (size > limit) throw ImportException(ImportFailure.TooLarge)
        Block(bytes, magic.size + 4, out, size).unpack()
    }

    private class Block(private val bytes: Bytes, private var at: Int, private val out: OutputStream, private val size: Long) {
        /** What was unpacked last, over and over. */
        private val window = ByteArray(WINDOW)
        private var written = 0L

        fun unpack() {
            while (true) {
                val token = next()
                val literals = length(token shr 4)
                if (!bytes.has(at.toLong(), literals)) refuse()
                room(literals)
                repeat(literals.toInt()) { put(next()) }
                // The last piece has letters only.
                if (at == bytes.size) break
                val back = next() or (next() shl 8)
                if (back == 0 || back > written) refuse()
                val copies = length(token and 15) + 4
                room(copies)
                // One by one: a piece may repeat what it has just written.
                for (index in 0 until copies) put(window[((written - back) and MASK).toInt()].toInt())
            }
            if (written != size) refuse()
            out.write(window, 0, (written and MASK).toInt())
        }

        private fun next(): Int = if (at < bytes.size) bytes[at++] else refuse()

        private fun length(short: Int): Long {
            var length = short.toLong()
            if (short == 15) do {
                val more = next()
                length += more
            } while (more == 255)
            return length
        }

        private fun room(count: Long) {
            if (count > size - written) refuse()
        }

        private fun put(byte: Int) {
            val place = (written and MASK).toInt()
            window[place] = byte.toByte()
            written++
            if (place == WINDOW - 1) {
                // A few bytes can say to write for minutes.
                bytes.work.add(WINDOW)
                out.write(window)
            }
        }
    }

    private const val WINDOW = 64 * 1024
    private const val MASK = WINDOW - 1L
}
