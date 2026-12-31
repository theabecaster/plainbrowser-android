package com.plainbrowser.engine.browserimport

import com.plainbrowser.core.browsercore.FixedChoices
import java.io.File
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * The files in a zip that an import may open (iOS: BrowserCore/ZipReader.swift): the central directory, stored and deflated files, 64-bit sizes, and
 * the check of each file's sum. A name in a zip is never a path here: whoever unpacks a file says where to.
 *
 * The JDK's own reader is not used. It takes the sizes in a zip as they are said, and refuses other files than the iPhone does.
 */
internal class ZipFile(private val bytes: Bytes) {
    class Entry(val name: String, val method: Int, val isEncrypted: Boolean, val crc: Long, val packedSize: Long, val size: Long, val header: Long)

    /** Reads the whole directory, which has to be in order, and keeps the first [limit] files that [isWanted]. */
    fun entries(limit: Int = FixedChoices.importMaxZipEntries, isWanted: (String) -> Boolean): List<Entry> {
        val end = directoryEnd()
        var count = bytes.u16(end + 10).toLong()
        var at = bytes.u32(end + 16)
        // In a large zip a second record stands before the last one and says where the third is, which has the true numbers.
        if (end >= 20 && bytes.u32(end - 20) == LOCATOR_64) {
            val record = bytes.u64(end - 12)
            if (!bytes.has(record, 56) || bytes.u32(record.toInt()) != END_64) refuse()
            count = bytes.u64(record.toInt() + 32)
            at = bytes.u64(record.toInt() + 48)
        }
        if (count > MOST_ENTRIES) refuse()
        val found = ArrayList<Entry>()
        repeat(count.toInt()) {
            if (!bytes.has(at, 46) || bytes.u32(at.toInt()) != IN_DIRECTORY) refuse()
            val start = at.toInt()
            val name = start + 46
            val extra = name + bytes.u16(start + 28)
            val comment = extra + bytes.u16(start + 30)
            at = comment.toLong() + bytes.u16(start + 32)
            if (at > bytes.size) refuse()
            if (found.size < limit) bytes.text(name, extra).let { if (isWanted(it)) found += entry(start, it, extra, comment) }
        }
        return found
    }

    /** A comment may follow it, so it is looked for from the end. */
    private fun directoryEnd(): Int {
        val last = bytes.size - 22
        for (at in last downTo maxOf(0, last - 65_535)) if (bytes[at] == 0x50 && bytes.u32(at) == END) return at
        refuse()
    }

    private fun entry(start: Int, name: String, extra: Int, extraEnd: Int): Entry {
        var packed = bytes.u32(start + 20)
        var size = bytes.u32(start + 24)
        var header = bytes.u32(start + 42)
        var field = extra
        while (field + 4 <= extraEnd) {
            val end = field + 4 + bytes.u16(field + 2)
            if (bytes.u16(field) == 1) {
                // Each number that did not fit above, in this order.
                var next = field + 4
                fun take(short: Long): Long {
                    if (short != 0xFFFF_FFFF || next + 8 > end || end > bytes.size) return short
                    return bytes.u64(next).also { next += 8 }
                }
                size = take(size)
                packed = take(packed)
                header = take(header)
            }
            field = end
        }
        return Entry(name, bytes.u16(start + 10), bytes.u16(start + 8) and 1 != 0, bytes.u32(start + 16), packed, size, header)
    }

    /** Writes the file to [target], which never grows beyond the size that the zip says, and that not beyond [limit]. */
    fun unpack(entry: Entry, target: File, limit: Long) {
        if (entry.isEncrypted) refuse()
        if (entry.size > limit) throw ImportException(ImportFailure.TooLarge)
        if (!bytes.has(entry.header, 30) || bytes.u32(entry.header.toInt()) != AT_FILE) refuse()
        val header = entry.header.toInt()
        val start = header + 30L + bytes.u16(header + 26) + bytes.u16(header + 28)
        if (!bytes.has(start, entry.packedSize)) refuse()
        val from = start.toInt()
        val to = from + entry.packedSize.toInt()
        val sum = CRC32()
        var written = 0L
        target.outputStream().use { out ->
            fun write(block: ByteArray, count: Int) {
                written += count
                if (written > entry.size) refuse()
                bytes.work.add(count)
                sum.update(block, 0, count)
                out.write(block, 0, count)
            }
            when (entry.method) {
                0 -> eachBlock(from, to) { block, count -> write(block, count) }
                8 -> inflate(from, to, ::write)
                else -> refuse()
            }
        }
        if (written != entry.size || sum.value != entry.crc) refuse()
    }

    private inline fun eachBlock(from: Int, to: Int, use: (ByteArray, Int) -> Unit) {
        val block = ByteArray(BLOCK)
        var at = from
        while (at < to) {
            val count = bytes.read(at, block, to - at)
            use(block, count)
            at += count
        }
    }

    private fun inflate(from: Int, to: Int, write: (ByteArray, Int) -> Unit) {
        val inflater = Inflater(true)
        try {
            val out = ByteArray(BLOCK)
            eachBlock(from, to) { block, count ->
                inflater.setInput(block, 0, count)
                while (true) {
                    val produced = inflater.inflate(out)
                    if (produced > 0) write(out, produced)
                    if (inflater.finished()) return
                    if (inflater.needsDictionary()) refuse()
                    if (produced == 0) break
                }
            }
            // The data is over and its end did not come.
            refuse()
        } catch (_: DataFormatException) {
            refuse()
        } finally {
            inflater.end()
        }
    }

    companion object {
        private const val AT_FILE = 0x0403_4B50L
        private const val IN_DIRECTORY = 0x0201_4B50L
        private const val END = 0x0605_4B50L
        private const val END_64 = 0x0606_4B50L
        private const val LOCATOR_64 = 0x0706_4B50L
        private const val MOST_ENTRIES = 65_535L * 16
        private const val BLOCK = 64 * 1024

        fun isZip(bytes: Bytes): Boolean = bytes.size >= 4 && bytes.u32(0) == AT_FILE
    }
}

internal fun refuse(): Nothing = throw ImportException(ImportFailure.Unreadable)
