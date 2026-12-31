package com.plainbrowser.engine.browserimport

import com.plainbrowser.core.storage.ImportedPage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows

/** The moment of the made files, and of `contract/vectors/storage/import.json`. */
internal val now = Instant.fromEpochSeconds(1_790_000_000)

internal fun micros(date: Instant): Long = date.epochSeconds * 1_000_000 + date.nanosecondsOfSecond / 1_000
internal fun ago(days: Int): Long = micros(now - days.days)

internal fun picked(name: String?, bytes: ByteArray) = ImportFile(name) { ByteArrayInputStream(bytes) }
internal fun picked(name: String?, text: String) = picked(name, text.toByteArray())

/** A stream that is as long as asked for and is never in memory. */
internal fun endless(head: String, piece: (Int) -> String, count: Int, tail: String) = object : InputStream() {
    private var index = -1
    private var part = ByteArrayInputStream(head.toByteArray())

    override fun read(): Int = throw UnsupportedOperationException()
    override fun read(into: ByteArray, from: Int, length: Int): Int {
        while (part.available() == 0) {
            index++
            if (index > count) return -1
            part = ByteArrayInputStream((if (index == count) tail else buildString { while (index < count && this.length < 60_000) append(piece(index++)) }.also { index-- }).toByteArray())
        }
        return part.read(into, from, length)
    }
}

/** A folder that is gone afterwards. */
internal fun <T> inFolder(use: (File) -> T): T {
    val folder = Files.createTempDirectory("plain-import").toFile()
    try {
        return use(folder)
    } finally {
        folder.deleteRecursively()
    }
}

/** Reads as the app does, and looks each time that no copy is left and nothing was written beside the folder of the copies. */
internal fun read(vararg files: ImportFile): ImportContents = inFolder { folder ->
    val work = File(folder, "work")
    try {
        runBlocking { ImportReader.read(files.asList(), work, now) }
    } finally {
        assertEquals(emptyList<File>(), folder.walk().filter { it != folder && it != work }.toList(), "left behind")
    }
}

internal fun refusal(vararg files: ImportFile): ImportFailure = assertThrows(ImportException::class.java) { read(*files) }.failure

/** The pages of the one history there is. */
internal val ImportContents.pages: List<ImportedPage> get() = historySources.single().pages

internal fun safari(entries: String) = """{"metadata":{"data_type":"history"},"history":[$entries]}"""
internal fun takeout(entries: String) = """{"Browser History":[$entries]}"""

/** What a zip says of a file, which need not be true. */
internal class Packed(val name: String, val data: ByteArray, val isDeflated: Boolean = true, val saysSize: Long = data.size.toLong(), val flags: Int = 0)

/** Written by hand, for the JDK's writer makes no false one. */
internal fun zip(vararg files: Packed): ByteArray {
    val out = ByteArrayOutputStream()
    fun number(value: Long, bytes: Int) = repeat(bytes) { out.write((value shr (8 * it)).toInt()) }
    val headers = files.map { file ->
        val name = file.name.toByteArray()
        val data = if (file.isDeflated) deflated(file.data) else file.data
        val sum = CRC32().also { it.update(file.data) }.value
        val at = out.size()
        number(0x04034B50, 4); number(20, 2); number(file.flags.toLong(), 2); number(if (file.isDeflated) 8 else 0, 2); number(0, 4)
        number(sum, 4); number(data.size.toLong(), 4); number(file.saysSize, 4); number(name.size.toLong(), 2); number(0, 2)
        out.write(name); out.write(data)
        Triple(at, sum, data.size)
    }
    val directory = out.size()
    files.forEachIndexed { index, file ->
        val name = file.name.toByteArray()
        val (at, sum, size) = headers[index]
        number(0x02014B50, 4); number(20, 2); number(20, 2); number(file.flags.toLong(), 2); number(if (file.isDeflated) 8 else 0, 2); number(0, 4)
        number(sum, 4); number(size.toLong(), 4); number(file.saysSize, 4); number(name.size.toLong(), 2)
        number(0, 2); number(0, 2); number(0, 2); number(0, 2); number(0, 4); number(at.toLong(), 4)
        out.write(name)
    }
    val length = out.size() - directory
    number(0x06054B50, 4); number(0, 4); number(files.size.toLong(), 2); number(files.size.toLong(), 2)
    number(length.toLong(), 4); number(directory.toLong(), 4); number(0, 2)
    return out.toByteArray()
}

/** A zip whose files, one for each of [names], all lie in the same place. */
internal fun overlapping(names: List<String>, packed: ByteArray, method: Int, size: Long, sum: Long): ByteArray {
    val out = ByteArrayOutputStream()
    fun number(value: Long, bytes: Int) = repeat(bytes) { out.write((value shr (8 * it)).toInt()) }
    fun common() {
        number(0, 2)
        number(method.toLong(), 2)
        number(0, 4)
        number(sum, 4)
        number(packed.size.toLong(), 4)
        number(size, 4)
    }
    number(0x0403_4B50, 4)
    number(20, 2)
    common()
    number(0, 4)
    out.write(packed)
    val start = out.size().toLong()
    for (name in names) {
        number(0x0201_4B50, 4)
        number(20, 2)
        number(20, 2)
        common()
        val bytes = name.toByteArray()
        number(bytes.size.toLong(), 2)
        number(0, 14)
        number(0, 2)
        out.write(bytes)
    }
    val length = out.size() - start
    number(0x0605_4B50, 4)
    number(0, 4)
    number(names.size.toLong(), 2)
    number(names.size.toLong(), 2)
    number(length, 4)
    number(start, 4)
    number(0, 2)
    return out.toByteArray()
}

internal fun sum(data: ByteArray): Long = CRC32().also { it.update(data) }.value

internal fun deflated(data: ByteArray): ByteArray {
    val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
    deflater.setInput(data)
    deflater.finish()
    val out = ByteArrayOutputStream()
    val block = ByteArray(8192)
    while (!deflater.finished()) out.write(block, 0, deflater.deflate(block))
    deflater.end()
    return out.toByteArray()
}
