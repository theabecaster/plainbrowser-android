package com.plainbrowser.engine.browserimport

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/**
 * A file of any size, read a block at a time, so that its size never lands on the heap.
 *
 * Not mapped into memory: a mapped file that shrinks ends the process. The files here are Plain's own copies, in a folder that nobody else writes to.
 */
internal class Bytes(file: File, val work: Work = Work()) : Closeable {
    private val source = RandomAccessFile(file, "r")

    /** No file is larger than `importMaxTotalBytes`, which an Int holds. */
    val size = Math.toIntExact(source.length())
    private val block = ByteArray(BLOCK)
    private var start = -1
    private var end = -1

    /** 0 to 255. What is not there is no fault of Plain's: a size or an offset in the file was wrong. */
    operator fun get(at: Int): Int {
        if (at < start || at >= end) load(at)
        return block[at - start].toInt() and 0xFF
    }

    /** -1 at the end. */
    fun orEnd(at: Int): Int = if (at < size) get(at) else -1

    private fun load(at: Int) {
        if (at !in 0 until size) refuse()
        start = -1
        end = -1
        val from = at and (BLOCK - 1).inv()
        val length = minOf(BLOCK, size - from)
        work.add(length)
        source.seek(from.toLong())
        source.readFully(block, 0, length)
        start = from
        end = from + length
    }

    /** The first [byte] from [from] on, before [to]; -1 without one. */
    fun find(byte: Int, from: Int, to: Int = size): Int {
        val wanted = byte.toByte()
        var at = from
        while (at < to) {
            if (at < start || at >= end) load(at)
            val stop = minOf(end, to) - start
            var index = at - start
            while (index < stop && block[index] != wanted) index++
            work.add(index - (at - start))
            if (index < stop) return start + index
            at = start + stop
        }
        return -1
    }

    /** Into memory: the caller knows that it is little. */
    fun copy(from: Int, to: Int): ByteArray {
        work.add(to - from)
        val bytes = ByteArray(to - from)
        source.seek(from.toLong())
        source.readFully(bytes)
        return bytes
    }

    /** What is no UTF-8 is a replacement sign, as in Swift. */
    fun text(from: Int, to: Int): String = String(copy(from, to), Charsets.UTF_8)

    /**
     * The text there in pieces of [PIECE] bytes at most, so that it may be of any length. No letter is cut, and [cut] may say that a piece from one place
     * to another has to end earlier.
     */
    inline fun eachPiece(from: Int, to: Int, cut: (Int, Int) -> Int = { _, end -> end }, use: (String) -> Unit) {
        var at = from
        while (at < to) {
            var end = minOf(to, at + PIECE)
            if (end < to) {
                // A letter has four bytes at most; what has more of its later ones is no UTF-8.
                repeat(3) { if (get(end) and 0xC0 == 0x80) end-- }
                end = cut(at, end)
            }
            use(text(at, end))
            at = end
        }
    }

    /** Fills [into] from [from] on. Says how many bytes there were, 0 at the end. */
    fun read(from: Int, into: ByteArray, atMost: Int): Int {
        val length = minOf(into.size, atMost, size - from)
        work.add(length)
        source.seek(from.toLong())
        source.readFully(into, 0, length)
        return length
    }

    fun startsWith(signs: ByteArray): Boolean = size >= signs.size && copy(0, signs.size).contentEquals(signs)

    fun has(from: Long, length: Long): Boolean = from >= 0 && length >= 0 && from <= size && length <= size - from

    // Numbers with their low end first. The caller has asked whether they are inside.
    fun u16(at: Int): Int = get(at) or (get(at + 1) shl 8)
    fun u32(at: Int): Long = u16(at).toLong() or (u16(at + 2).toLong() shl 16)

    /** Held to the largest Long, so that nothing overflows into a small number. */
    fun u64(at: Int): Long = (u32(at) or (u32(at + 4) shl 32)).let { if (it < 0) Long.MAX_VALUE else it }

    override fun close() = source.close()

    companion object {
        private const val BLOCK = 64 * 1024
        const val PIECE = 8 * 1024
    }
}
