package com.plainbrowser.engine.browserimport

import com.plainbrowser.core.browsercore.FixedChoices
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Files that a real Firefox wrote, from made-up data (tools/firefox-fixtures/): the current one and the one with long support. */
class FirefoxFileTests {
    private class Made(val name: String) {
        private fun packed(file: String) = checkNotNull(FirefoxFileTests::class.java.getResourceAsStream("/firefox/$name/$file")) { "$name/$file" }

        fun bytes(file: String): ByteArray =
            (if (file == "places.sqlite") GZIPInputStream(packed("$file.gz")) else packed(file)).use { it.readBytes() }

        /** When Firefox wrote them: its visits are counted from there. */
        val at = Instant.fromEpochMilliseconds(Json.parseToJsonElement(bytes("made.json").decodeToString()).jsonObject.getValue("made").jsonPrimitive.long)

        fun read(file: String, name: String = file): ImportContents = inFolder { folder ->
            runBlocking { ImportReader.read(listOf(picked(name, bytes(file))), File(folder, "work"), at) }
        }
    }

    private val versions = listOf(Made("current"), Made("esr"))

    private val favorites = listOf(
        "https://xn--bcher-kva.example/caf%C3%A9?q=1#top" to "Toolbar \uD83D\uDE80 日本",
        "https://toolbar.example/no-title" to null,
        "https://menu.example/1" to "Menu <first> & more",
        "https://menu.example/inside" to "Inside",
        "https://menu.example/deepest" to "Deepest",
        "https://menu.example/2" to "Behind the folder",
        "https://other.example/" to "Other",
        "https://menu.example/1" to "The same page again",
        "https://phone.example/" to "Phone",
    )

    @Test fun theBackupsAndTheDatabaseGiveTheSameBookmarks() {
        for (made in versions) for (file in listOf("bookmarks.json", "bookmarks.jsonlz4", "places.sqlite")) {
            // By what is in it, not by its name.
            val contents = made.read(file, name = "x")
            assertEquals(favorites, contents.favorites.map { it.url to it.title }, "${made.name} $file")
            assertEquals(0, contents.readingList.size)
        }
    }

    @Test fun theBookmarkFileIsReadAsThatOfAnyBrowser() {
        for (made in versions) {
            // Firefox leaves the phone's bookmarks out of this file.
            assertEquals(favorites.dropLast(1), made.read("bookmarks.html").favorites.map { it.url to it.title }, made.name)
        }
    }

    @Test fun theDatabaseGivesTheVisitsOfTheLastYear() {
        for (made in versions) {
            val source = made.read("places.sqlite").historySources.single()
            assertEquals(null, source.name)
            fun days(count: Int) = made.at.toEpochMilliseconds() - count * 86_400_000L
            val expected = listOf(
                Triple("https://news.example/", "News <today> & more", days(1)),
                Triple("https://news.example/", "News <today> & more", days(2)),
                Triple("https://no-title.example/", null, days(4)),
                Triple("https://menu.example/1", "Menu page", days(5)),
                Triple("https://old.example/", "Older than a year", days(20)),
                Triple("https://news.example/", "News <today> & more", days(30)),
            )
            assertEquals(expected, source.pages.map { Triple(it.url, it.title, it.date.toEpochMilliseconds()) }, made.name)
            assertTrue(source.pages.all { it.count == null })
        }
    }

    @Test fun aCutOrDamagedFileIsRefused() {
        val made = versions[0]
        val packed = made.bytes("bookmarks.jsonlz4")
        for (length in packed.indices) assertEquals(ImportFailure.Unreadable, refusal(picked("a", packed.copyOf(length))), "$length")
        val database = made.bytes("places.sqlite")
        for (length in listOf(16, 100, 5_000, database.size / 2)) assertEquals(ImportFailure.Unreadable, refusal(picked("a", database.copyOf(length))), "$length")
        val random = kotlin.random.Random(7)
        repeat(300) {
            val bytes = database.copyOf()
            repeat(200) { bytes[100 + random.nextInt(bytes.size - 100)] = random.nextInt().toByte() }
            try {
                val _ = read(picked("a", bytes))
            } catch (_: ImportException) {
                // Read or refused, and nothing else.
            }
        }
    }

    // LZ4

    private fun packed(size: Long, block: ByteArray): ByteArray = ByteArrayOutputStream().also { out ->
        out.write(Lz4.magic)
        repeat(4) { out.write((size shr (8 * it)).toInt()) }
        out.write(block)
    }.toByteArray()

    private fun bytesOf(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test fun aPackedFileThatLiesIsRefused() {
        assertEquals(ImportFailure.TooLarge, refusal(picked("a", packed(FixedChoices.importMaxEntryBytes + 1, bytesOf(0)))))
        assertEquals(ImportFailure.TooLarge, refusal(picked("a", packed(0xFFFF_FFFF, bytesOf(0)))))
        val lies = mapOf(
            "a step back before the start" to packed(100, bytesOf(0x14, 'a'.code, 2, 0, 0x10, 'b'.code)),
            "a step back of nothing" to packed(100, bytesOf(0x14, 'a'.code, 0, 0, 0x10, 'b'.code)),
            "more letters than there are" to packed(100, bytesOf(0xF0, 80, 'a'.code)),
            "more than it says" to packed(3, bytesOf(0x40, 1, 2, 3, 4)),
            "less than it says" to packed(5, bytesOf(0x40, 1, 2, 3, 4)),
            "a copy beyond its size" to packed(50, bytesOf(0x1F, 'a'.code, 1, 0, 255, 255, 0, 0x10, 'b'.code)),
            "a length without an end" to packed(100, ByteArray(100_000) { -1 }),
            "nothing" to packed(0, ByteArray(0)),
        )
        for ((lie, bytes) in lies) assertEquals(ImportFailure.Unreadable, refusal(picked("a", bytes)), lie)
    }

    /** Copies that overlap themselves and lie at the far end of the 64 KB behind. */
    @Test fun lz4LooksBackAsFarAsItMay() = inFolder { folder ->
        val head = ByteArray(65_535) { (it * 31 % 251).toByte() }
        val block = ByteArrayOutputStream()
        block.write(0xFF)
        var more = head.size - 15
        while (more >= 255) { block.write(255); more -= 255 }
        block.write(more)
        block.write(head)
        // 65,535 back, 19 and 5 more; then 1 back, 4 signs; then the last letter.
        block.write(bytesOf(0xFF, 0xFF, 5, 0x00, 1, 0, 0x10, 'z'.code))
        val expected = head + head.copyOf(24) + ByteArray(4) { head[23] } + 'z'.code.toByte()
        val file = File(folder, "0").also { it.writeBytes(packed(expected.size.toLong(), block.toByteArray())) }
        val out = ByteArrayOutputStream()
        Bytes(file).use { Lz4.unpack(it, out, 1_000_000) }
        assertTrue(expected.contentEquals(out.toByteArray()))
    }
}
