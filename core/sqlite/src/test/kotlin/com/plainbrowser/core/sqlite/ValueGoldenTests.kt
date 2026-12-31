package com.plainbrowser.core.sqlite

import java.util.Collections
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What GRDB 7.12 gave for 34 stored values, for the bindings and for dates, as iOS recorded it (`contract/vectors/sqlite`):
 * the same here, in each way to read a column.
 *
 * The ways: iOS's `fetchOne`, `fetchAll`, `optionalFetchAll`, `cursorRow` and both of its records read under a cursor, its
 * `copiedRow` reads a copy, and a batch reads as a copy does. Two differences: a date is compared to the millisecond
 * (DateCodingTests), and there is no type for a URL, which is a text here (docs/plan/01, 2.5).
 */
class ValueGoldenTests {
    private class Way(val nullable: Boolean, val isCopy: Boolean)

    private val ways = mapOf(
        "fetchOne" to Way(nullable = true, isCopy = false),
        "fetchAll" to Way(nullable = false, isCopy = false),
        "optionalFetchAll" to Way(nullable = true, isCopy = false),
        "cursorRow" to Way(nullable = true, isCopy = false),
        "copiedRow" to Way(nullable = true, isCopy = true),
        "record" to Way(nullable = true, isCopy = false),
        "recordRequired" to Way(nullable = false, isCopy = false),
    )

    private val types = mapOf(
        "Int" to DatabaseType.long, "Int64" to DatabaseType.long, "Double" to DatabaseType.double, "Bool" to DatabaseType.boolean,
        "String" to DatabaseType.text, "Data" to DatabaseType.blob, "Date" to DatabaseType.instant, "UUID" to DatabaseType.uuid,
    )

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    private fun bits(value: Double) = "%016x".format(value.toRawBits())

    private fun rendered(value: Any?): String = when (value) {
        null -> "nil"
        is Long, is Boolean -> value.toString()
        is Double -> "real:" + bits(value)
        is String -> "text:" + hex(value.encodeToByteArray())
        is ByteArray -> "blob:" + hex(value)
        is UUID -> "uuid:" + value.toString().uppercase()
        else -> error("$value")
    }

    private fun cell(value: DatabaseValue) = when (value) {
        DatabaseValue.Null -> "null"
        is DatabaseValue.Integer -> "integer:${value.value}"
        is DatabaseValue.Real -> rendered(value.value)
        is DatabaseValue.Text -> rendered(value.value)
        is DatabaseValue.Blob -> rendered(value.bytes)
    }

    private fun Row.read(type: DatabaseType<*>, nullable: Boolean): Any? =
        if (nullable) decodeOrNull(type, 0) else decode(type, 0)

    /** [read] gives [expected], in iOS's words. */
    private fun assertReads(expected: String, what: String, read: () -> Any?) {
        val value = try {
            read()
        } catch (_: DatabaseException) {
            return assertEquals(expected, "throws", what)
        }
        if (value !is Instant) return assertEquals(expected, rendered(value), what)
        assertTrue(expected.startsWith("date:"), "$what: $value instead of $expected")
        val seconds = Double.fromBits(expected.removePrefix("date:").toULong(16).toLong())
        val wanted = DateCoding.fromSeconds(seconds)
        // Swift counts seconds from 2001 in a double: a tenth of a microsecond off at best, 31 microseconds in the year 9999.
        if (abs(seconds) < 1e12) assertTrue((value - wanted).absoluteValue <= Math.ulp(max(abs(seconds), 978_307_200.0)).seconds, "$what: $value instead of $wanted")
        else assertEquals(wanted, value, what)
    }

    @Test
    fun storedValuesReadAsGRDBReadThem() = withDatabase(WriterKind.MEMORY, "CREATE TABLE p (v)") { database ->
        val stored = Json.resource("values.json")["stored"].list
        assertEquals(34, stored.size)
        var count = 0
        for (probe in stored) database.writer.write { db ->
            val literal = probe["literal"].text
            db.execute("DELETE FROM p; INSERT INTO p (rowid, v) VALUES (1, $literal)")
            val statement = db.makeStatement("SELECT v FROM p")
            assertEquals(probe["cell"].text, cell(statement.fetchOne { it.value(0) }!!), literal)
            for ((name, reads) in probe["reads"].entries) {
                val type = types[name] ?: continue
                val isTrap = "all" in reads.entries
                for ((path, way) in ways) {
                    // GRDB stops the app at a NUL in a date.
                    val expected = if (isTrap) "throws" else reads[path].text
                    val what = "$literal $name $path"
                    assertReads(expected, what) {
                        statement.fetchOne { row -> Read((if (way.isCopy) row.copy() else row).read(type, way.nullable)) }!!.value
                    }
                    count++
                }
            }
        }
        assertEquals(34 * 8 * 7, count)
    }

    /** So that a null that was read is not taken for a missing row. */
    private class Read(val value: Any?)

    @Test
    fun valuesBindAsGRDBBoundThem() = withDatabase(WriterKind.MEMORY, "CREATE TABLE p (v)") { database ->
        fun date(seconds: Double) = DateCoding.fromSeconds(seconds)
        val values = mapOf(
            "Int 0" to 0, "Int64.min" to Long.MIN_VALUE, "Int64.max" to Long.MAX_VALUE,
            "Double.nan" to Double.NaN, "Double.infinity" to Double.POSITIVE_INFINITY, "-Double.infinity" to Double.NEGATIVE_INFINITY,
            "Double -0.0" to -0.0, "Double 0.1" to 0.1, "Double 1.0000000000000002" to 1.0000000000000002,
            "Double.greatestFiniteMagnitude" to Double.MAX_VALUE, "Double.leastNonzeroMagnitude" to Double.MIN_VALUE,
            "Bool true" to true, "Bool false" to false,
            "String empty" to "", "String NUL" to "a\u0000b", "String é" to "é", "String emoji" to "🌞",
            "Data empty" to ByteArray(0), "Data NUL" to ByteArray(1), "Data abc" to "abc".encodeToByteArray(),
            "Date 1.0015" to date(1.0015), "Date 1.9996" to date(1.9996), "Date -1.0005" to date(-1.0005), "Date 0.0004" to date(0.0004),
            "Date 1709251200.123" to date(1_709_251_200.123), "Date year 1" to date(-62_135_596_800.0 + 86_400),
            "Date year 9999" to date(253_402_300_000.0), "UUID" to UUID.fromString("e621e1f8-c36c-495a-93fc-0c247a3e6e5f"),
            "URL" to "https://a.example/%C3%A9?x=1#y",
        )
        val bindings = Json.resource("values.json")["bindings"].list
        assertEquals(values.keys, bindings.map { it["label"].text }.toSet())
        for (probe in bindings) database.writer.write { db ->
            val label = probe["label"].text
            val expanded = Collections.synchronizedList(mutableListOf<String>())
            db.execute("DELETE FROM p")
            db.trace { expanded += it.expandedSQL }
            db.execute("INSERT INTO p (rowid, v) VALUES (1, ?)", arguments(values.getValue(label)))
            db.trace(null)
            assertEquals(listOf(probe["expanded"].text), expanded, label)
            assertEquals(probe["cell"].text, cell(db.fetchOne("SELECT v FROM p") { it.value(0) }!!), label)
            val back = probe.entries["readBack"]?.text ?: return@write
            val type = if (values[label] is Instant) DatabaseType.instant else DatabaseType.double
            assertReads(back, label) { db.fetchOne("SELECT v FROM p") { Read(it.decodeOrNull(type, 0)) }!!.value }
        }
    }

    @Test
    fun dateParserMatchesGRDB() = withDatabase(WriterKind.MEMORY) { database ->
        val probes = Json.resource("date-parser.json").list
        assertEquals(33, probes.size)
        database.writer.read { db ->
            for (probe in probes) {
                val text = probe["text"].text
                fun read(change: (Row) -> Row) =
                    db.fetchOne("SELECT ?", arguments(text)) { change(it).decode(DatabaseType.instant, 0) }
                assertReads(probe["fast"].text, text) { read { it } }
                assertReads(probe["strict"].text, text) { read(Row::copy) }
            }
        }
    }
}
