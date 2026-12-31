package com.plainbrowser.core.sqlite

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AtRestTests {
    /** A file with one row that is in the database itself, and with [hasLog] one more that only the log of a process that died has. */
    private fun TestFolder.left(place: File, hasLog: Boolean): File {
        val path = file("open.sqlite")
        DatabasePool.bootstrapOpen(path, { throw it }).use2 { it.bootstrapWrite { db -> db.execute("CREATE TABLE t (id INTEGER PRIMARY KEY, x); INSERT INTO t (x) VALUES ('one')") } }
        val file = place.resolve("left.sqlite")
        if (hasLog) DatabasePool.bootstrapOpen(path, { throw it }).use2 { pool ->
            pool.bootstrapWrite { db -> db.execute("INSERT INTO t (x) VALUES ('two')") }
            for (end in listOf("", "-wal")) { val _ = File(path + end).copyTo(File(file.path + end)) }
        } else {
            val _ = File(path).copyTo(file)
        }
        assertEquals(2, file.readBytes()[18].toInt(), "its header says that it has a log")
        return file
    }

    private fun <T> read(file: File, body: (Database) -> T): T = runBlocking { readAtRest(file, body) }
    private fun rows(file: File) = read(file) { db -> db.fetchAll("SELECT x FROM t ORDER BY id") { it.text(0) } }
    private fun File.all() = listFiles()!!.associate { it.name to it.readBytes().toList() }

    /** Also where nothing may be written, as when there is no room. */
    @Test fun aFileInAnyPlaceIsReadWithItsLogAndNothingChanges() {
        for (hasLog in listOf(false, true)) for (isShut in listOf(false, true)) TestFolder().use { folder ->
            val place = File(folder.file("a %20?mode=rw#ü'")).also { it.mkdir() }
            val file = folder.left(place, hasLog)
            val before = place.all()
            if (isShut) assertTrue(place.listFiles()!!.all { it.setWritable(false) } && place.setWritable(false))
            val found = runCatching { List(2) { rows(file) } }
            for (sql in listOf("INSERT INTO t (x) VALUES (3)", "CREATE TABLE more (x)", "PRAGMA user_version = 7")) {
                val _ = assertThrows(DatabaseException::class.java) { read(file) { it.execute(sql) } }
            }
            assertTrue(place.setWritable(true))
            assertEquals(List(2) { if (hasLog) listOf("one", "two") else listOf("one") }, found.getOrThrow(), "a log $hasLog, shut $isShut")
            assertEquals(before, place.all(), "a log $hasLog, shut $isShut")
        }
    }

    /** SQLite takes such a log for none, and what the database itself has counts. */
    @Test fun aLogWithoutACommitCountsForNothing(): Unit = TestFolder().use { folder ->
        val file = folder.left(File(folder.file("place")).also { it.mkdir() }, hasLog = false)
        File("${file.path}-wal").writeBytes(ByteArray(5_000) { 7 })
        assertEquals(listOf("one"), rows(file))
        assertEquals(5_000L, File("${file.path}-wal").length())
    }

    /** A link that leads to itself, and one that nobody may read: the commits in it are not to be passed over. */
    @Test fun aLogThatCannotBeAskedIsAnError(): Unit = TestFolder().use { folder ->
        val file = folder.left(File(folder.file("place")).also { it.mkdir() }, hasLog = true)
        val log = File("${file.path}-wal")
        assertTrue(log.setReadable(false))
        assertEquals(DatabaseErrorKind.INPUT_OUTPUT, assertThrows(DatabaseException::class.java) { rows(file) }.kind)
        assertTrue(log.delete())
        val _ = Files.createSymbolicLink(log.toPath(), log.toPath())
        assertEquals(DatabaseErrorKind.INPUT_OUTPUT, assertThrows(DatabaseException::class.java) { rows(file) }.kind)
    }

    @Test fun whatIsNoDatabaseSaysSo(): Unit = TestFolder().use { folder ->
        val file = File(folder.file("text")).also { it.writeText("no database at all".repeat(100)) }
        assertEquals(DatabaseErrorKind.CORRUPT, assertThrows(DatabaseException::class.java) { rows(file) }.kind)
        assertEquals(DatabaseErrorKind.INPUT_OUTPUT, assertThrows(DatabaseException::class.java) { rows(File(folder.file("none"))) }.kind)
        assertEquals(listOf("text"), File(folder.file("text")).parentFile.list()!!.toList())
    }
}
