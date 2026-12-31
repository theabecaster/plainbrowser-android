package com.plainbrowser.core.sqlite

import com.plainbrowser.core.sqlite.DatabaseValue.Blob
import com.plainbrowser.core.sqlite.DatabaseValue.Integer
import com.plainbrowser.core.sqlite.DatabaseValue.Null
import com.plainbrowser.core.sqlite.DatabaseValue.Real
import com.plainbrowser.core.sqlite.DatabaseValue.Text
import java.util.UUID
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * iOS's `ValueConversionTests`: binding, reading by column (iOS's fast path) and from a copy (its strict path), and text in both
 * directions. Dates are in DateCodingTests. Addresses are text here, and an enum's record writes its raw value itself.
 */
class ValueConversionTests {
    /** Runs [body] with a row that holds the SQL [literal] in a column without affinity, read by column. */
    private fun <T> byColumn(literal: String, body: (Row) -> T): T = reading(literal) { it.fetchOne(read = body)!! }

    private fun <T> fromACopy(literal: String, body: (Row) -> T): T = body(reading(literal) { it.fetchOne(read = Row::copy)!! })

    private fun <T> reading(literal: String, body: (Statement) -> T): T {
        val database = InMemoryDatabase.bootstrapOpen()
        try {
            return database.bootstrapWrite { db ->
                db.execute("CREATE TABLE p (v); INSERT INTO p VALUES ($literal)")
                body(db.makeStatement("SELECT v FROM p"))
            }
        } finally {
            database.bootstrapClose()
        }
    }

    /** Binds every value and returns its `typeof` and what comes back, by column and from a copy, which must agree. */
    private fun bind(values: List<Any?>): List<Pair<String, DatabaseValue>> {
        val database = InMemoryDatabase.bootstrapOpen()
        try {
            return database.bootstrapWrite { db ->
                db.execute("CREATE TABLE p (v)")
                val insert = db.makeStatement("INSERT INTO p VALUES (?)")
                values.forEach { insert.execute(arguments(it)) }
                val select = db.makeStatement("SELECT typeof(v), v FROM p ORDER BY rowid")
                val read = { row: Row -> row.text(0)!! to row.value(1) }
                select.fetchAll(read = read).also { assertEquals(it, select.fetchAll(read = Row::copy).map(read)) }
            }
        } finally {
            database.bootstrapClose()
        }
    }

    @Test
    fun bindingStorageClasses() = assertEquals(
        listOf(
            "integer" to Integer(42), "integer" to Integer(Long.MAX_VALUE), "integer" to Integer(Long.MIN_VALUE), "real" to Real(1.5),
            "integer" to Integer(1), "integer" to Integer(0), "text" to Text("hé"), "blob" to Blob(byteArrayOf(1, 2)), "null" to Null,
        ),
        bind(listOf(42, Long.MAX_VALUE, Long.MIN_VALUE, 1.5, true, false, "hé", byteArrayOf(1, 2), null)),
    )

    @Test
    fun nanBindsNull() = assertEquals(listOf("null" to Null), bind(listOf(Double.NaN)))

    @Test
    fun emptyDataBindsAZeroLengthBlob() =
        assertEquals(listOf("blob" to Blob(ByteArray(0)), "text" to Text("")), bind(listOf(ByteArray(0), "")))

    @Test
    fun doublesKeepEveryBit() {
        val values = listOf(1.0000000000000002, Math.PI, -0.0, Double.MIN_VALUE, Double.MAX_VALUE, Double.NEGATIVE_INFINITY)
        assertEquals(values.map { "real" to Real(it) }, bind(values))
    }

    @Test
    fun embeddedNULsSurviveEveryPath() {
        val blob = byteArrayOf(0x61, 0, 0x62)
        assertEquals(listOf("text" to Text("a\u0000b"), "blob" to Blob(blob)), bind(listOf("a\u0000b", blob)))
        // SQLite sees one byte, not Java's two for U+0000.
        val database = InMemoryDatabase.bootstrapOpen()
        assertEquals(3, database.bootstrapRead { it.long("SELECT length(CAST(? AS BLOB))", "a\u0000b") })
        database.bootstrapClose()
    }

    /** Text of every length around the codec's own buffer, in every plane, and the halves of surrogate pairs. */
    @Test
    fun textSurvivesEveryPath() {
        val random = Random(7)
        val alphabets = listOf("az 09", "éñß", "中文", "\uD83D\uDE00\uD83C\uDDEA", "\u0000\u007F\u0080\u07FF\u0800\uFFFF")
        val texts = buildList {
            for (length in (0..40) + (500..520) + (1015..1030) + listOf(5_000, 100_000)) {
                val mixed = random.nextBoolean()
                add(
                    buildString {
                        while (this.length < length) {
                            val alphabet = if (mixed) alphabets.random(random) else alphabets[0]
                            appendCodePoint(alphabet.codePoints().toArray().random(random))
                        }
                    },
                )
            }
        }
        assertEquals(texts.map { "text" to Text(it) }, bind(texts))
        // A half of a pair has no UTF-8: it becomes U+FFFD.
        assertEquals(
            listOf("a\uFFFDb", "\uFFFD", "\uFFFD\uD83D\uDE00").map { "text" to Text(it) },
            bind(listOf("a\uD83Db", "\uDE00", "\uD83D\uD83D\uDE00")),
        )
    }

    /** Broken UTF-8 in a file reads as Java's decoder reads it. */
    @Test
    fun brokenTextReadsAsJavaReadsIt() {
        val random = Random(11)
        val pieces = listOf(0x41, 0x7F, 0x80, 0xBF, 0xC0, 0xC3, 0xE0, 0xE2, 0xA0, 0x9F, 0xF0, 0xF4, 0x90, 0xF8, 0xFF, 0xC2, 0xEF)
        val blobs = List(20_000) { ByteArray(1 + random.nextInt(8)) { pieces.random(random).toByte() } }
        val database = InMemoryDatabase.bootstrapOpen()
        val texts = database.bootstrapWrite { db ->
            db.execute("CREATE TABLE p (v)")
            val insert = db.makeStatement("INSERT INTO p VALUES (CAST(? AS TEXT))")
            blobs.forEach { insert.execute(arguments(it)) }
            val select = db.makeStatement("SELECT v FROM p ORDER BY rowid")
            select.fetchAll { it.text(0) }
        }
        database.bootstrapClose()
        for ((index, blob) in blobs.withIndex()) {
            val java = String(blob, Charsets.UTF_8)
            assertEquals(java, texts[index]) { blob.joinToString(" ") { "%02X".format(it) } }
        }
    }

    /**
     * A surrogate written as three bytes. By column it reads as on iOS: one U+FFFD for each byte. The JVM's own decoder
     * takes several bytes for one.
     */
    @Test
    fun surrogatesInUTF8ReadAsOnIOS() {
        assertEquals("a\uFFFD\uFFFD\uFFFDb", byColumn("CAST(x'61EDA0BD62' AS TEXT)") { it.text(0) })
        assertEquals("\uFFFD\uFFFDb", byColumn("CAST(x'EDBF62' AS TEXT)") { it.text(0) })
    }

    // MARK: Numbers

    @Test
    fun integersFromReals() {
        assertEquals(2, byColumn("2.9") { it.long(0) })
        assertEquals(2, fromACopy("2.9") { it.long(0) })
        assertEquals(-2, fromACopy("-2.9") { it.long(0) })
    }

    @Test
    fun integerOutOfRangeRealThrowsOnTheStrictPath() {
        for (literal in listOf("1e30", "-1e30", "9.223372036854775808e18")) {
            val error = assertThrows<DatabaseException> { fromACopy(literal) { it.long(0) } }
            assertEquals(ResultCode.MISMATCH, error.resultCode)
        }
    }

    @Test
    fun doubleFromInteger() {
        assertEquals(7.0, byColumn("7") { it.double(0) })
        assertEquals(7.0, fromACopy("7") { it.double(0) })
    }

    // MARK: Text, blobs and NULL

    @Test
    fun stringFastPathConvertsAnyType() =
        assertEquals(listOf("5", "1.5", "hi"), listOf("5", "1.5", "x'6869'").map { literal -> byColumn(literal) { it.text(0) } })

    @Test
    fun stringStrictPath() {
        for (literal in listOf("5", "1.5", "x'ff'")) assertThrows<DatabaseException> { fromACopy(literal) { it.text(0) } }
        for (literal in listOf("'5'", "x'35'")) assertThrows<DatabaseException> { fromACopy(literal) { it.long(0) } }
    }

    @Test
    fun dataFromText() {
        assertArrayEquals("hi".encodeToByteArray(), byColumn("'hi'") { it.blob(0) })
        assertArrayEquals("hi".encodeToByteArray(), fromACopy("'hi'") { it.blob(0) })
        assertThrows<DatabaseException> { fromACopy("5") { it.blob(0) } }
    }

    // MARK: Types. Under a cursor SQLite converts; a copied row converts only what iOS converts.

    private fun <T : Any> byCursor(literal: String, type: DatabaseType<T>) = byColumn(literal) { it.decode(type, 0) }

    private fun <T : Any> strictly(literal: String, type: DatabaseType<T>) = fromACopy(literal) { it.decode(type, 0) }

    private fun assertMismatch(body: () -> Unit) = assertEquals(ResultCode.MISMATCH, assertThrows<DatabaseException>(body).resultCode)

    @Test
    fun aBooleanUnderACursorIsSQLitesNumber() = assertEquals(
        listOf(true, false, false, true), listOf("'1'", "'abc'", "0.5", "2").map { byCursor(it, DatabaseType.boolean) },
    )

    @Test
    fun aBooleanFromACopyIsAnyNumberButZero() {
        assertEquals(listOf(true, false), listOf("0.5", "0").map { strictly(it, DatabaseType.boolean) })
        for (literal in listOf("'1'", "x'01'")) assertMismatch { val _ = strictly(literal, DatabaseType.boolean) }
    }

    @Test
    fun aUUIDIsTextInAnyCaseOrSixteenBytes() {
        val id = UUID.fromString("5b1e9c1a-7c55-4c3a-9f00-1d2e3f405060")
        for (literal in listOf("'5b1e9c1a-7c55-4c3a-9f00-1d2e3f405060'", "'5B1E9C1A-7C55-4C3A-9F00-1D2E3F405060'", "x'5B1E9C1A7C554C3A9F001D2E3F405060'")) {
            assertEquals(listOf(id, id), listOf(byCursor(literal, DatabaseType.uuid), strictly(literal, DatabaseType.uuid)))
        }
        // `1-2-3-4-5` is a UUID for Java and not on iOS.
        for (literal in listOf("'nope'", "'1-2-3-4-5'", "x'00'", "5")) {
            assertMismatch { val _ = byCursor(literal, DatabaseType.uuid) }
            assertMismatch { val _ = strictly(literal, DatabaseType.uuid) }
        }
    }

    @Test
    fun nullIsNullOnlyWhereItMayBe() {
        assertEquals(null, byColumn("NULL") { it.decodeOrNull(DatabaseType.uuid, 0) to 1 }.first)
        assertMismatch { val _ = byCursor("NULL", DatabaseType.int) }
        assertMismatch { val _ = strictly("NULL", DatabaseType.int) }
        assertMismatch { val _ = byColumn("'nope'") { it.decodeOrNull(DatabaseType.uuid, 0) to 1 } }
    }

    @Test
    fun scalarFetchOneIsNilForNoRowAndForNull() {
        val read = { row: Row -> listOf(row.longOrNull(0), row.doubleOrNull(0), row.text(0), row.blob(0), row.long(0), row.double(0)) }
        val nothing = listOf(null, null, null, null, 0L, 0.0)
        assertEquals(nothing, byColumn("NULL", read))
        assertEquals(nothing, fromACopy("NULL", read))
    }

    // MARK: Whole tables

    /** Rows of every shape and size come back as they were written, in the order the query names its columns. */
    @Test
    fun rowsOfEveryShapeReadAsTheyWereWritten() {
        val random = Random(3)
        val database = InMemoryDatabase.bootstrapOpen()
        database.bootstrapWrite { db ->
            db.execute("CREATE TABLE t (a, b, c)")
            val insert = db.makeStatement("INSERT INTO t VALUES (?, ?, ?)")
            fun value(): Any? = when (random.nextInt(6)) {
                0 -> null
                1 -> random.nextLong()
                2 -> random.nextDouble()
                3 -> "é".repeat(random.nextInt(60))
                4 -> random.nextBytes(random.nextInt(200))
                // Now and then a value over many pages.
                else -> random.nextBytes(if (random.nextInt(200) == 0) 64 * 1024 + random.nextInt(-3, 90_000) else 3)
            }
            val written = List(5_000) { List(3) { value() } }
            for (row in written) insert.execute(arguments(*row.toTypedArray()))
            val expected = written.map { row -> row.map(DatabaseValue::of) }
            val read = { row: Row -> List(row.columnCount, row::value) }
            assertEquals(expected, db.makeStatement("SELECT * FROM t ORDER BY rowid").fetchAll(read = read))
            assertEquals(expected.map { (a, b, c) -> listOf(a, c, b, a, b) }, db.makeStatement("SELECT a, c, b, a, b FROM t ORDER BY rowid").fetchAll(read = read))
            assertEquals(emptyList<Any>(), db.makeStatement("SELECT 1 WHERE 0").fetchAll(read = read))
        }
        database.bootstrapClose()
    }

    @Test
    fun aWideRow() {
        val database = InMemoryDatabase.bootstrapOpen()
        val columns = 1_900
        database.bootstrapRead { db ->
            // 32,766 terms are allowed in one row only by a larger limit; a compound of wide rows is enough.
            val statement = db.makeStatement("SELECT " + (1..columns).joinToString { "'$it'" })
            assertEquals((1..columns).map { "$it" }, statement.fetchAll { row -> List(columns) { row.text(it) } }.single())
        }
        database.bootstrapClose()
    }

    /** Rows read for each row of a read. A function cannot do it: it is refused the database. */
    @Test
    fun aReadInsideARead() {
        val database = InMemoryDatabase.bootstrapOpen()
        val rows = database.bootstrapRead { db ->
            db.makeStatement("SELECT x, x FROM (SELECT 'a' AS x UNION ALL SELECT 'b')").fetchAll { row ->
                val inner = db.makeStatement("SELECT value || ? FROM (SELECT 1 AS value UNION ALL SELECT 2)")
                    .fetchAll(arguments(row.text(0))) { it.text(0) }.joinToString("+")
                inner to row.text(1)
            }
        }
        assertEquals(listOf("1a+2a" to "a", "1b+2b" to "b"), rows)
        database.bootstrapClose()
    }
}
