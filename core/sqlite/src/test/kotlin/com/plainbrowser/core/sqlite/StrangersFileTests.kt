package com.plainbrowser.core.sqlite

import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StrangersFileTests {
    /** A file that Plain's own writer made with [sql]: in WAL mode, as Firefox's are, and closed. */
    private fun TestFolder.made(sql: String, name: String = "made.sqlite"): File {
        DatabasePool.bootstrapOpen(file(name), { throw it }).use2 { it.bootstrapWrite { db -> db.execute(sql) } }
        return File(file(name)).also { assertEquals(2, it.readBytes()[18].toInt(), "its header says that it has a log") }
    }

    private fun <T> read(file: File, body: (Database) -> T): T = runBlocking { readStrangersFile(file, time = 10.seconds, body) }

    private fun fails(file: File, body: (Database) -> Any?) = assertThrows(DatabaseException::class.java) { read(file, body) }

    @Test fun aFileInAnyPlaceIsReadAndStaysAsItIs(): Unit = TestFolder().use { folder ->
        val place = File(folder.file("a %20?mode=rw#ü'")).also { it.mkdir() }
        val file = File(place, "copy.sqlite")
        folder.made("CREATE TABLE t (id INTEGER PRIMARY KEY, x); INSERT INTO t (x) VALUES ('one'), (2)").copyTo(file)
        // The header says that the file has a log, as Firefox's does.
        val before = file.readBytes().also { it[18] = 2; it[19] = 2 }
        file.writeBytes(before)
        assertEquals(listOf("one", "2"), assertDoesNotThrow<List<String?>> { read(file) { db -> db.fetchAll("SELECT x FROM t ORDER BY id") { it.text(0) } } })
        fails(file) { it.execute("INSERT INTO t (x) VALUES (3)") }
        fails(file) { it.execute("CREATE TABLE more (x)") }
        assertArrayEquals(before, file.readBytes())
        assertEquals(listOf("copy.sqlite"), place.list()!!.toList(), "nothing was made beside it")
    }

    @Test fun nothingOfItsSchemaRuns(): Unit = TestFolder().use { folder ->
        val file = folder.made(
            """
            CREATE TABLE t (id INTEGER PRIMARY KEY, x);
            INSERT INTO t (x) VALUES (1);
            CREATE VIEW v AS SELECT x FROM t;
            CREATE VIRTUAL TABLE f USING fts5(x);
            CREATE TRIGGER g AFTER INSERT ON t BEGIN DELETE FROM t; END;
            """,
        )
        read(file) { db ->
            assertEquals(listOf(true, false, false, false, false, false), listOf("t", "v", "f", "f_data", "g", "none").map { db.isPlainTable(it, "id") })
            assertEquals(1L, db.long("SELECT count(*) FROM t"))
            assertEquals(0L, db.long("PRAGMA trusted_schema"))
            assertEquals(1L, db.long("PRAGMA query_only"))
            assertEquals(0L, db.long("PRAGMA automatic_index"))
            db.execute("PRAGMA writable_schema = ON")
            assertEquals(0L, db.long("PRAGMA writable_schema"), "defensive")
        }
        assertEquals(ResultCode.ERROR, fails(file) { db -> db.fetchAll("SELECT x FROM v") { it.long(0) } }.resultCode)
    }

    @Test fun aValueThatWouldFillTheMemoryIsAnError(): Unit = TestFolder().use { folder ->
        val file = folder.made(
            """
            CREATE TABLE t (id INTEGER PRIMARY KEY, x, big AS (hex(zeroblob(id * 600000))));
            INSERT INTO t (x) VALUES (zeroblob(1000000)), (zeroblob(1100000));
            """,
        )
        assertEquals(1_000_000L, read(file) { it.long("SELECT length(CAST(x AS BLOB)) FROM t WHERE id = 1") })
        fails(file) { db -> db.fetchAll("SELECT x FROM t WHERE id = 2") { it.blob(0) } }
        val tooBig = fails(file) { db -> db.fetchAll("SELECT big FROM t WHERE id = 1") { it.text(0) } }
        assertEquals(18, tooBig.resultCode, "SQLITE_TOOBIG")
    }

    @Test fun aTableIsPlainWithItsKeyAndNothingThatIsWorkedOut(): Unit = TestFolder().use { folder ->
        val good = listOf("id INTEGER PRIMARY KEY, x", "ID integer primary key autoincrement, x UNIQUE", "x, id INTEGER, y, PRIMARY KEY (id)")
        val bad = listOf(
            "id INTEGER PRIMARY KEY, y AS (id)", "id INTEGER PRIMARY KEY, x, y GENERATED ALWAYS AS (x) STORED", "id INTEGER, x", "id INT PRIMARY KEY", "x INTEGER PRIMARY KEY, id",
            "id INTEGER, x, PRIMARY KEY (id, x)", "id INTEGER PRIMARY KEY, rowid", "id INTEGER PRIMARY KEY, _ROWID_ TEXT", "id INTEGER PRIMARY KEY, oid",
        )
        val sql = (good + bad).mapIndexed { index, columns -> "CREATE TABLE t$index ($columns);" }.joinToString("")
        val file = folder.made("$sql CREATE TABLE w (id INTEGER PRIMARY KEY) WITHOUT ROWID;")
        assertEquals(good.map { true } + bad.map { false } + false, read(file) { db -> ((good + bad).indices.map { "t$it" } + "w").map { db.isPlainTable(it, "id") } })
    }

    /** Seconds of work, where a tenth of one is too much. */
    @Test fun aLongReadEndsWithItsTime(): Unit = TestFolder().use { folder ->
        val file = folder.made("CREATE TABLE t (x)")
        val error = assertThrows(DatabaseException::class.java) {
            runBlocking { readStrangersFile(file, time = 50.milliseconds) { it.long("WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n LIMIT 20000000) SELECT count(*) FROM n") } }
        }
        assertEquals(ResultCode.INTERRUPT, error.resultCode)
    }

    /** SQLite reads the whole schema into memory before it answers anything. */
    @Test fun aSchemaThatIsTooLargeIsAnError(): Unit = TestFolder().use { folder ->
        fun tables(count: Int) = folder.made((1..count).joinToString("") { "CREATE TABLE t$it (x);" }, "tables$count.sqlite")
        assertEquals(1L, read(tables(300)) { it.long("SELECT count(*) + 1 FROM t300") })
        assertEquals(ResultCode.INTERRUPT, fails(tables(3_000)) { it.long("SELECT count(*) FROM t1") }.resultCode)
        fun columns(count: Int) = folder.made("CREATE TABLE t (" + (1..count).joinToString { "column$it" } + ")", "columns$count.sqlite")
        assertEquals(0L, read(columns(500)) { it.long("SELECT count(*) FROM t") })
        fails(columns(1_500)) { it.long("SELECT count(*) FROM t") }
    }

    @Test fun aDamagedFileIsAnError(): Unit = TestFolder().use { folder ->
        val whole = folder.made("CREATE TABLE t (x); WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n LIMIT 5000) INSERT INTO t SELECT hex(randomblob(20)) FROM n")
        val bytes = whole.readBytes()
        val count = { db: Database -> db.fetchAll("SELECT x FROM t") { it.text(0) }.size }
        assertEquals(5000, read(whole, count))
        for (length in listOf(0, 10, 100, 4096, bytes.size / 2)) {
            val cut = File(folder.file("cut")).also { it.writeBytes(bytes.copyOf(length)) }
            fails(cut, count)
        }
        val text = File(folder.file("text")).also { it.writeText("SQLite format 3\u0000" + "x".repeat(8000)) }
        assertEquals(DatabaseErrorKind.CORRUPT, fails(text, count).kind)
        fails(File(folder.file("missing")), count)
        assertFalse(File(folder.file("missing")).exists())
    }

    @Test fun aCancelEndsAReadWithoutAnEnd(): Unit = TestFolder().use { folder ->
        val file = folder.made("CREATE TABLE t (x)")
        assertThrows(CancellationException::class.java) {
            runBlocking {
                withTimeout(200.milliseconds) {
                    readStrangersFile(file, time = 10.seconds) { it.long("WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n) SELECT count(*) FROM n") }
                }
            }
        }
        assertTrue(file.delete())
    }
}
