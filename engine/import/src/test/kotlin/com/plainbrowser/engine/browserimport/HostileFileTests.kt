package com.plainbrowser.engine.browserimport

import com.plainbrowser.core.browsercore.FixedChoices
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.concurrent.CancellationException
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow

/** Files that are made to harm. The heap of these tests is that of an app (build.gradle.kts). */
class HostileFileTests {
    private val bookmarks = "<!DOCTYPE NETSCAPE-Bookmark-file-1><DL><DT><A HREF=\"https://a.example/\">A</A></DL>"
    private val history = safari("""{"url":"https://a.example/","title":"A","time_usec":${ago(1)},"visits_count":2}""")

    // Zips

    @Test fun aZipThatUnpacksWithoutEndStopsAtTheLimit() {
        val much = ByteArray(8 * 1024 * 1024)
        assertEquals(ImportFailure.TooLarge, refusal(picked("a.zip", zip(Packed("a.html", much, saysSize = FixedChoices.importMaxEntryBytes + 1)))))
        assertEquals(ImportFailure.TooLarge, refusal(picked("a.zip", zip(Packed("a.html", much, saysSize = 0xFFFF_FFFE)))))
        // One that lies stops where its lie ends.
        assertEquals(ImportFailure.Unreadable, refusal(picked("a.zip", zip(Packed("a.html", much, saysSize = 1000)))))
        assertEquals(ImportFailure.Unreadable, refusal(picked("a.zip", zip(Packed("a.html", much, saysSize = much.size + 1L)))))
    }

    @Test fun allFilesTogetherStayInTheBudget() {
        // Nine times 60 MB of spaces in a zip of half a megabyte.
        val large = ByteArray(60 * 1024 * 1024) { ' '.code.toByte() }
        assertEquals(ImportFailure.TooLarge, refusal(picked("a.zip", zip(*Array(9) { Packed("$it.html", large) }))))
        val stream = ImportFile("a.html") { endless(bookmarks, { " ".repeat(60_000) }, Int.MAX_VALUE, "") }
        assertEquals(ImportFailure.TooLarge, refusal(stream))
    }

    @Test fun aZipInAZipInAZipIsNotOpened() {
        val once = zip(Packed("a.json", zip(Packed("b.html", bookmarks.toByteArray()))))
        assertEquals(1, read(picked("a.zip", once)).favorites.size)
        assertEquals(ImportFailure.NothingToImport, refusal(picked("a.zip", zip(Packed("c.json", once)))))
    }

    @Test fun aNameThatLeadsOutLeadsNowhere() {
        val names = listOf("../../../a.html", "/tmp/plain-import-a.html", "C:\\a.html", "a/../../b.html", "a\\..\\c.html", "d\u0000.html", "x".repeat(60_000) + ".html")
        // `read` looks that nothing was written beside the folder of the copies.
        assertEquals(names.size, read(picked("../../../../e", zip(*names.map { Packed(it, bookmarks.toByteArray()) }.toTypedArray()))).favorites.size)
        assertFalse(File("/tmp/plain-import-a.html").exists())
    }

    @Test fun aZipWithAMillionNamesIsRefusedOrReadInTime() {
        val name = "a.txt".toByteArray()
        val entry = ByteArray(46 + name.size).also { byteArrayOf(0x50, 0x4B, 1, 2).copyInto(it); it[28] = name.size.toByte(); name.copyInto(it, 46) }
        val end = ByteArray(22).also { byteArrayOf(0x50, 0x4B, 5, 6).copyInto(it); it[10] = -1; it[11] = -1; it[16] = 4 }
        val start = byteArrayOf(0x50, 0x4B, 3, 4)
        val names = ByteArray(65_535 * entry.size) { entry[it % entry.size] }
        assertEquals(ImportFailure.NothingToImport, refusal(picked("a.zip", start + names + end)))
        // The third kind of record counts in 64 bits.
        val record = ByteArray(56).also { byteArrayOf(0x50, 0x4B, 6, 6).copyInto(it); it.fill(0x7F, 32, 40); it[48] = 4 }
        val locator = ByteArray(20).also { byteArrayOf(0x50, 0x4B, 6, 7).copyInto(it); it[8] = 4 }
        assertEquals(ImportFailure.Unreadable, refusal(picked("a.zip", start + record + locator + end)))
        // As an Int this one is nothing.
        record.fill(0, 32, 40)
        record[36] = 1
        assertEquals(ImportFailure.Unreadable, refusal(picked("a.zip", start + record + locator + end)))
    }

    @Test fun nothingBeyondTheSizeThatAZipSaysIsWritten() = inFolder { folder ->
        val file = File(folder, "a.zip").also { it.writeBytes(zip(Packed("a.html", ByteArray(1_000_000), saysSize = 100_000))) }
        val target = File(folder, "0")
        Bytes(file).use { bytes ->
            val entry = ZipFile(bytes).entries { true }.single()
            assertThrows(ImportException::class.java) { ZipFile(bytes).unpack(entry, target, 1_000_000) }
        }
        assertTrue(target.length() <= 100_000)
    }

    // Cut and damaged

    @Test fun aFileThatIsCutAnywhereIsReadOrRefused() {
        val whole = listOf(bookmarks.toByteArray(), history.toByteArray(), zip(Packed("Bookmarks.html", bookmarks.toByteArray()), Packed("History.json", history.toByteArray())))
        for (bytes in whole) for (length in bytes.indices) {
            val cut = picked("a", bytes.copyOf(length))
            // Bookmarks may be read up to the cut; the others are whole or nothing.
            if (bytes === whole[0]) refused(cut) else assertEquals(ImportFailure.Unreadable, refusal(cut), "$length bytes")
        }
    }

    @Test fun aDamagedFileIsReadOrRefused() {
        val whole = listOf(bookmarks.toByteArray(), history.toByteArray(), zip(Packed("Bookmarks.html", bookmarks.toByteArray()), Packed("History.json", history.toByteArray(), isDeflated = false)))
        for (seed in 0 until 6_000) {
            val random = Random(seed)
            val bytes = whole.random(random).copyOf()
            repeat(1 + random.nextInt(4)) { bytes[random.nextInt(bytes.size)] = random.nextInt().toByte() }
            try {
                refused(picked("a", bytes))
            } catch (failure: Throwable) {
                throw AssertionError("seed $seed", failure)
            }
        }
    }

    /** Null when it was read. Anything but an [ImportException] fails the test. */
    private fun refused(file: ImportFile): ImportFailure? = try {
        val _ = read(file)
        null
    } catch (refused: ImportException) {
        refused.failure
    }

    @Test fun anAppThatFailsWhileItGivesTheFileIsAFileNobodyCanRead() {
        assertEquals(ImportFailure.Unreadable, refusal(ImportFile("a") { throw IOException() }))
        assertEquals(ImportFailure.Unreadable, refusal(ImportFile("a") { throw SecurityException() }))
        assertEquals(ImportFailure.Unreadable, refusal(ImportFile("a") { endless(bookmarks, { if (it > 9) throw IOException() else "x" }, 100_000, "") }))
    }

    // Large

    @Test fun aMillionRowsOfHistoryFitInMemory() {
        val rows = 1_000_000
        fun entry(index: Int) = """{"url":"https://site$index.example/a/page/with/a/name/$index","title":"The title of page $index","time_usec":${ago(1) - index},"visits_count":2},"""
        val file = ImportFile("History.json") { endless("""{"metadata":{"data_type":"history"},"history":[""", ::entry, rows, "]}") }
        val pages = read(file).pages
        assertEquals(FixedChoices.historyMaxPlaces, pages.size)
        assertEquals("https://site0.example/a/page/with/a/name/0", pages.first().url)
        assertEquals(ago(1) - FixedChoices.historyMaxPlaces + 1, micros(pages.last().date))
    }

    @Test fun moreVisitsThanFitAreRefusedAndTenYearsOfHistoryAreNot() {
        // 300 visits a day to pages that come again, for ten years: Plain keeps the last one.
        fun visit(index: Int) = """{"url":"https://site${index % 9_000}.example/some/path/${index % 9_000}","title":"A title of usual length, number ${index % 9_000}","time_usec":${ago(3650) + index * 288_000_000L}},"""
        val years = ImportFile("BrowserHistory.json") { endless("""{"Browser History":[""", ::visit, 3650 * 300, "]}") }
        val pages = read(years).pages
        // The iPhone and Plain read no more than the first million rows of one file.
        assertTrue(pages.size in 14_000..110_000, "${pages.size}")

        val title = "t".repeat(900)
        val made = ImportFile("a") { endless("""{"Browser History":[""", { """{"url":"https://a.example/$it","title":"$title","time_usec":${ago(1) - it}},""" }, 250_000, "]}") }
        assertEquals(ImportFailure.TooLarge, refusal(made))
    }

    @Test fun aMillionBookmarksAreReadOrRefusedInTime() {
        val short = ImportFile("a.html") { endless("<DL>", { "<A HREF=https://a.example/$it></A>" }, 1_100_000, "") }
        assertEquals(ImportFailure.TooLarge, refusal(short))
        val folders = ImportFile("a.html") { endless(bookmarks, { "<DL>" }, 10_000_000, "") }
        assertEquals(ImportFailure.TooLarge, refusal(folders))
        // Tags that end nowhere, and quotes that never close: each must be looked at once.
        for (piece in listOf("<a =\">\"", "<", "<a ", "<a href=\"", "<a href='>", "<dt><a =\"", "<a>", "<h3 =\">\">", "&#", "<a x=1 ")) {
            val length = 24_000_000 / piece.length
            val broken = refused(ImportFile("a.html") { endless(bookmarks, { piece }, length, "") })
            assertTrue(broken == null || broken == ImportFailure.TooLarge, "$piece: $broken")
        }
    }

    @Test fun oneTextOfManyMegabytesIsNeverInMemory() {
        val large = 200_000_000 / 1_000
        fun long(head: String, tail: String) = ImportFile("a") { endless(head, { "x".repeat(1_000) }, large, tail) }
        val title = read(long(safari("""{"url":"https://a.example/","time_usec":${ago(1)},"title":"""").removeSuffix("]}"), "\"}]}")).pages.single()
        assertEquals("x".repeat(FixedChoices.importMaxTitleLength), title.title)
        assertEquals(ImportFailure.NothingToImport, refusal(long(safari("""{"time_usec":${ago(1)},"url":"https://a.example/""").removeSuffix("]}"), "\"}]}")))
        assertEquals(1, read(long("""{"more":"""", "\"," + history.drop(1))).pages.size)
        assertEquals(1, read(long("$bookmarks<DT><A HREF=\"https://a.example/", "\">B</A>")).favorites.size)
        assertEquals("x".repeat(FixedChoices.importMaxTitleLength), read(long("<DL><DT><A HREF=\"https://b.example/\">", "</A>")).favorites.single().title)
        val (head, tail) = safari("""{"url":"https://a.example/","time_usec":${ago(1)}.|}""").split('|')
        assertEquals(1, read(ImportFile("a") { endless(head, { "0".repeat(1_000) }, large, tail) }).pages.size)
    }

    @Test fun aJsonWithoutABottomIsRefused() {
        val deep = 5_000_000
        assertEquals(ImportFailure.Unreadable, refusal(ImportFile("a") { endless("", { "[" }, deep, "") }))
        assertEquals(ImportFailure.Unreadable, refusal(ImportFile("a") { endless("", { "{\"a\":" }, deep, "") }))
        fun nested(levels: Int) = history.dropLast(1) + ",\"more\":" + "[".repeat(levels) + "]".repeat(levels) + "}"
        assertEquals(1, read(picked("a", nested(JsonFile.DEEPEST - 1))).pages.size)
        assertEquals(ImportFailure.Unreadable, refusal(picked("a", nested(JsonFile.DEEPEST))))
    }

    // Encodings

    @Test fun textInAnotherEncodingIsReadOrRefused() {
        for (charset in listOf(Charsets.UTF_16LE, Charsets.UTF_16BE, Charsets.UTF_32LE, Charsets.UTF_32BE)) {
            assertEquals(1, read(picked("a", history.toByteArray(charset))).pages.size, "$charset")
            assertEquals(1, read(picked("a", ("\uFEFF" + history).toByteArray(charset))).pages.size, "$charset with its mark")
            assertEquals(ImportFailure.Unreadable, refusal(picked("a", history.toByteArray(charset).dropLast(1).toByteArray())), "$charset, cut")
        }
        // The first and the second half of a pair, each alone.
        for (half in listOf(0xD8, 0xDC)) {
            val text = (history.dropLast(1) + ",\"t\":\"").toByteArray(Charsets.UTF_16LE) + byteArrayOf(0, half.toByte()) + "x\"}".toByteArray(Charsets.UTF_16LE)
            assertEquals(ImportFailure.Unreadable, refusal(picked("a", text)), "$half")
        }
        val latin = "<DL><DT><A HREF=\"https://a.example/\">Caf\u00E9</A>".toByteArray(Charsets.ISO_8859_1)
        assertEquals("Caf\uFFFD", read(picked("a", latin)).favorites.single().title)
    }

    /** Every letter of two bytes, and the borders of those of three and four, against the JDK's strict decoder. */
    @Test fun whatIsNoUtf8IsNoJson() = inFolder { folder ->
        val file = File(folder, "0")
        val borders = listOf(0x7F, 0x80, 0x8F, 0x90, 0x9F, 0xA0, 0xBF, 0xC0)
        val letters = (0x80..0xFF).flatMap { first ->
            listOf(listOf(first)) + borders.flatMap { second -> listOf(listOf(first, second), listOf(first, second, 0x80), listOf(first, second, 0x80, 0xBF), listOf(first, second, 0xBF, 0x7F)) }
        }
        for (letter in letters) {
            val bytes = letter.map { it.toByte() }.toByteArray()
            file.writeBytes("\"".toByteArray() + bytes + "\"".toByteArray())
            val isLetter = runCatching { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)) }.isSuccess
            val isTaken = runCatching { Bytes(file).use { JsonFile(it).root } }.isSuccess
            assertEquals(isLetter, isTaken, letter.joinToString(" ") { it.toString(16) })
        }
    }

    // Passwords

    @Test fun filesWithPasswordsAreNotOpened() {
        for (name in listOf("Passwords.csv", "PASSWORDS.CSV", "logins.json", "logins-backup.json", "key4.db", "signons.sqlite")) {
            assertEquals(ImportFailure.Unreadable, refusal(ImportFile(name) { throw AssertionError("$name was opened") }))
        }
        val content = bookmarks.toByteArray()
        assertEquals(ImportFailure.NothingToImport, refusal(picked("a.zip", zip(Packed("Passwords.csv", content), Packed("a/logins.json", content)))))
    }

    // Ending

    @Test fun aCancelIsHeardInTheMiddleAndLeavesNothing() {
        val sources = listOf<() -> InputStream>(
            { endless(bookmarks, { "<p>" }, Int.MAX_VALUE, "") },
            { endless("{\"a\":[", { "[1]," }, 60_000_000, "1]}") },
        )
        for (source in sources) inFolder { folder ->
            assertThrows(CancellationException::class.java) {
                runBlocking { withTimeout(300.milliseconds) { ImportReader.read(listOf(ImportFile("a", source)), folder, now) } }
            }
            assertEquals(0, folder.list()!!.size)
        }
    }

    @Test fun theClearingLeavesAnImportOfItsOwnProcessAlone() = inFolder { folder ->
        val files = listOf("a", "b").map { name -> ImportFile(name) { ImportReader.clear(folder); bookmarks.byteInputStream() } }
        val contents = assertDoesNotThrow<ImportContents> { runBlocking { ImportReader.read(files, folder, now) } }
        assertEquals(2, contents.favorites.size)
        assertEquals(0, folder.list()!!.size)
    }

    // Memory

    /** 100,000 pages stay of each. The 150,000 of the first file and the 100,000 of the second would not fit together. */
    @Test fun historyThatIsDroppedAgainCountsNoLonger() {
        val address = "x".repeat(420)
        for (form in listOf(::safari, ::takeout)) {
            fun file(count: Int, site: String) = ImportFile(site) {
                val (head, tail) = form("|").split("|")
                endless(head, { "{\"url\":\"https://$site$it.example/$address\",\"time_usec\":${ago(1) - it}}," }, count, "{}$tail")
            }
            assertEquals(listOf(100_000, 100_000), read(file(150_000, "a"), file(100_000, "b")).historySources.map { it.pages.size })
        }
    }

    /** Three million names in one tag. */
    @Test fun theNamesInATagStayInTheLimit() {
        val file = ImportFile("a") { endless("<DL><A HREF=x><DT><H3 ", { "name$it=com.apple.ReadingList " }, 3_000_000, "></H3><DL>") }
        assertEquals(ImportFailure.TooLarge, refusal(file))
    }

    @Test fun theFoldersOfABackupTakeNoMemory() {
        val head = "{\"type\":\"text/x-moz-place-container\",\"children\":["
        val child = "{\"type\":\"text/x-moz-place-container\",\"root\":\"bookmarksMenuFolder\",\"children\":[{\"type\":\"text/x-moz-place\",\"uri\":\"https://a.example/\"}]}"
        assertEquals(1, read(ImportFile("a") { endless(head, { "{\"root\":\"folder$it\"}," }, 5_000_000, "$child]}") }).favorites.size)
    }

    /** 4,096 names of 60,000 letters: from a zip of four megabytes, 64 times in another one. */
    @Test fun theNamesOfTheSourcesStayInTheLimit() {
        val nothing = safari("").toByteArray()
        val inner = overlapping(List(64) { "$it".padEnd(60_000, 'x') + ".json" }, nothing, 0, nothing.size.toLong(), sum(nothing))
        assertEquals(ImportFailure.TooLarge, refusal(picked("a", overlapping(List(64) { "$it.json" }, inner, 0, inner.size.toLong(), sum(inner)))))
    }

    // Work

    private fun work(limit: Long, bytes: ByteArray, total: Long = 1L shl 28) = inFolder { folder ->
        assertThrows(ImportException::class.java) { runBlocking { ImportReader.read(listOf(picked("a", bytes)), folder, now, Limits(total = total, work = limit)) } }.failure
    }

    /** Four megabytes that unpack to nothing, 64 times in a zip that is 64 times in another: 16 GB to go through. */
    @Test fun filesInTheSamePlaceEndAtTheLimitOfWork() {
        val nothing = ByteArray(4_000_000) { if (it % 5 >= 3) -1 else if (it == 3_999_995) 1 else 0 }
        val inner = overlapping(List(64) { "$it.json" }, nothing, 8, 0, 0)
        val outer = overlapping(List(64) { "$it.json" }, deflated(inner), 8, inner.size.toLong(), sum(inner))
        assertEquals(ImportFailure.TooLarge, work(100_000_000, outer, total = 1L shl 30))
    }

    @Test fun aFileInUtf16MayNotGrowBeyondTheBudget() {
        val text = "{\"history\":[],\"t\":\"" + "\u65E5".repeat(500_000) + "\"}"
        assertEquals(ImportFailure.TooLarge, work(1L shl 30, text.toByteArray(Charsets.UTF_16LE), total = 2_300_000))
        assertEquals(ImportFailure.Unreadable, work(1L shl 30, text.toByteArray(Charsets.UTF_16LE), total = 2_700_000))
    }

    /** How often a bookmark file is gone through. */
    private fun rounds(text: String): Long = inFolder { folder ->
        val file = File(folder, "0").also { it.writeText(text) }
        val work = Work(Long.MAX_VALUE)
        Bytes(file, work).use { NetscapeBookmarks(it, now, Kept()).links() }
        work.done / file.length()
    }

    @Test fun aFileOfTagsIsReadOnce() {
        val far = " ".repeat(1_000_000)
        val rounds = listOf(
            "tags that end behind a quoted sign" to "<DL>" + ("<a x=\">\">".repeat(100) + far).repeat(4) + "<b ",
            "no tag behind the last one" to "<DL><a " + "x=\"\" ".repeat(90) + far + ">",
        ).map { (name, text) -> name to rounds(text) }
        assertTrue(rounds.all { it.second < 10 }, "$rounds")
    }

    /** Each has its end in the quotes of the next one, up to the last, which has none. A tag is followed through a hundred values. */
    @Test fun tagsThatReachThroughAllOthersAreGivenUp() {
        val rounds = rounds("<DL>" + "<a =\">\"".repeat(10_000))
        assertTrue(rounds < 2_000, "$rounds")
    }

    /** Eight signs from a place before the first one, from the place itself, more than the file says, and fewer. */
    @Test fun aRunThatLiesIsRefused() = inFolder { folder ->
        fun unpacked(back: Int, size: Int): String {
            val file = File(folder, "0").also { it.writeBytes(Lz4.magic + byteArrayOf(size.toByte(), 0, 0, 0, 0x24, 'a'.code.toByte(), 'b'.code.toByte(), back.toByte(), 0, 0x10, 'c'.code.toByte())) }
            return ByteArrayOutputStream().also { out -> Bytes(file).use { Lz4.unpack(it, out, 100) } }.toString()
        }
        assertEquals("ababababab" + "c", unpacked(back = 2, size = 11))
        for ((back, size) in listOf(3 to 11, 0 to 11, 2 to 10, 2 to 9, 2 to 12)) {
            assertEquals(ImportFailure.Unreadable, assertThrows(ImportException::class.java) { unpacked(back, size) }.failure, "$back, $size")
        }
    }

    /** Twenty bytes that say to write 16 MB. */
    @Test fun aCancelIsHeardWhileARunIsWritten() = inFolder { folder ->
        val size = 16 * 1024 * 1024
        val run = size - 1 - 4 - 15
        val file = File(folder, "0").also { file ->
            file.writeBytes(Lz4.magic + ByteArray(4) { (size shr (8 * it)).toByte() } + byteArrayOf(0x1F, 'x'.code.toByte(), 1, 0) + ByteArray(run / 255) { -1 } + (run % 255).toByte() + 0)
        }
        var heard = 0
        Bytes(file, Work(checkpoint = { heard++ })).use { bytes -> File(folder, "1").outputStream().use { Lz4.unpack(bytes, it, 1L shl 28) } }
        assertEquals(size.toLong(), File(folder, "1").length())
        assertTrue(heard > 100, "$heard")
    }

    // Names

    @Test fun namesInTwoSpellingsAreOne() {
        val long = "e\u0301e\u0301"
        val short = "\u00E9\u00E9"
        for ((base, other) in listOf(long to short, short to long)) {
            assertEquals(listOf(null, "x"), read(picked("$base.json", safari(entry)), picked("$other x.json", safari(entry))).historySources.map { it.name })
            assertEquals(listOf(null, "x"), read(picked("$base.json", safari(entry)), picked("${other}x.json", safari(entry))).historySources.map { it.name })
        }
    }

    private val entry = "{\"url\":\"https://a.example/\",\"time_usec\":${ago(1)}}"

    // Titles

    /** Rockets that are joined are one character, however many there are, and the size that is read ends in the middle of one. */
    @Test fun aTitleEndsBehindAWholeLetter() {
        val rocket = "\uD83D\uDE80\u200D"
        assertEquals(1, Title.LONGEST % rocket.length)
        assertEquals(rocket.repeat(Title.LONGEST / rocket.length), read(picked("a", "<DL><A HREF=https://a.example/>${rocket.repeat(30_000)}</A>")).favorites.single().title)
    }

    /** Beyond the size that is read in one piece. The shorter ones are compared with the iPhone's. */
    @Test fun aWordBehindAnyNumberOfSpacesOrTagsIsTheTitle() {
        fun titles(raw: String, escaped: String = raw) = listOf(
            read(picked("a", "<DL><DT><A HREF=\"https://a.example/\">$raw</A>")).favorites.single().title,
            read(picked("a", safari("{\"url\":\"https://a.example/\",\"title\":\"$escaped\",\"time_usec\":${ago(1)}}"))).historySources.single().pages.single().title,
        )
        for (count in listOf(8_190, 65_535, 65_536, 65_537, 300_000)) {
            assertEquals(listOf("word", "word"), titles(" ".repeat(count) + "word"), "$count spaces")
            assertEquals(listOf("two words", "two words"), titles("two" + "\u2003".repeat(count) + "words"), "$count wide spaces")
            assertEquals(listOf("word", "word"), titles("<b>".repeat(count) + "word"), "$count tags")
            assertEquals("< word", titles(" ".repeat(count) + "< word")[1], "$count spaces and no tag")
        }
        // A piece may end at any byte of a letter, and at any sign of an escape.
        for (shift in 1..13) {
            val spaces = " ".repeat(70_000)
            assertEquals("x".repeat(shift) + " " + "\uD83D\uDE80".repeat(999 - shift), titles("x".repeat(shift) + spaces + "\uD83D\uDE80".repeat(5_000))[0], "$shift")
            val rockets = titles("", "x".repeat(shift) + "\\ud83d\\ude80".repeat(20_000))[1]
            assertEquals("x".repeat(shift) + "\uD83D\uDE80".repeat(1_000 - shift), rockets, "$shift")
            assertEquals("x".repeat(shift) + "\\".repeat(1_000 - shift), titles("", "x".repeat(shift) + "\\\\".repeat(50_000))[1], "$shift")
        }
    }

    @Test fun theNextLaunchClearsWhatAnEndedProcessLeft() = inFolder { folder ->
        File(folder, "some/copy").also { it.parentFile.mkdirs() }.writeText("x")
        ImportReader.clear(folder)
        assertEquals(0, folder.list()!!.size)
        ImportReader.clear(File(folder, "none"))
    }
}
