package com.plainbrowser.core.sqlite

import com.plainbrowser.core.sqlite.DatabaseValue.Integer
import com.plainbrowser.core.sqlite.DatabaseValue.Null
import com.plainbrowser.core.sqlite.DatabaseValue.Real
import com.plainbrowser.core.sqlite.DatabaseValue.Text
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** iOS's `ArgumentTests`: named and positional values, a name used twice, missing names, leftovers and `?NNN`. */
class ArgumentTests {
    private fun named(vararg values: Pair<String, Any?>) = StatementArguments.named(*values)

    @Test
    fun namedTakesItsValueFirstThenTheNextPositional() {
        val bindings = (arguments(1, 2) + named("b" to "B")).bindings(listOf("a", null, "b"), "s")
        assertEquals(listOf(Integer(1), Integer(2), Text("B")), bindings.values)
        assertEquals(2, bindings.used)
    }

    @Test
    fun missingNameThrowsMisuse() {
        val error = assertThrows<DatabaseException> { named("x" to 1).bindings(listOf("a"), "SELECT :a") }
        assertEquals(ResultCode.MISUSE to "SELECT :a", error.resultCode to error.sql)
        assertEquals("missing statement argument: a", error.message)
    }

    @Test
    fun tooFewPositionalValuesThrow() {
        val error = assertThrows<DatabaseException> { arguments(1).bindings(listOf(null, null), "s", allowsRemaining = true) }
        assertEquals("wrong number of statement arguments: 1", error.message)
    }

    @Test
    fun leftoverValuesThrowUnlessAllowed() {
        val error = assertThrows<DatabaseException> { arguments(1, 2, 3).bindings(listOf(null), "s") }
        assertEquals("wrong number of statement arguments: 3", error.message)
        val first = arguments(1, 2, 3).bindings(listOf(null), "s", allowsRemaining = true)
        assertEquals(listOf(Integer(1)) to 1, first.values to first.used)
        val rest = arguments(1, 2, 3).bindings(listOf(null, null), "s", from = 1)
        assertEquals(listOf(Integer(2), Integer(3)), rest.values)
    }

    @Test
    fun plusEqualsConcatenatesAndMerges() {
        val both = arguments(1) + arguments(2, 3) + named("a" to "x")
        assertEquals(listOf(Integer(1), Integer(2), Integer(3)), both.values)
        assertEquals(mapOf("a" to Text("x")), both.namedValues)
        assertThrows<IllegalArgumentException> { both + named("a" to 1) }
    }

    @Test
    fun initializers() {
        assertEquals(listOf(Text("a"), Null), StatementArguments.of(listOf("a", null)).values)
        assertEquals(listOf(Integer(1), Integer(1), Real(2.5)), arguments(1, true, 2.5).values)
        assertEquals(mapOf("k" to Integer(1)), named("k" to 1).namedValues)
        assertTrue(arguments().isEmpty)
        assertThrows<IllegalArgumentException> { arguments(StringBuilder()) }
    }

    // MARK: Through SQLite

    private fun assertValues(expected: List<Any?>, sql: String, arguments: StatementArguments) =
        withDatabase(WriterKind.MEMORY) { database ->
            val values = database.writer.read { db -> db.fetchOne(sql, arguments) { row -> List(row.columnCount, row::value) } }
            assertEquals(expected.map(DatabaseValue::of), values)
        }

    @Test
    fun aNameUsedTwiceBindsOnce() = assertValues(listOf("x", "y", "x"), "SELECT :a, ?, :a", arguments("x", "y"))

    @Test
    fun mixedNamedAndPositional() =
        assertValues(listOf(1, 20, 30, 2), "SELECT ?, :b, @c, \$d", arguments(1, 2) + named("b" to 20) + named("c" to 30))

    @Test
    fun numberedParameters() = assertValues(listOf(20, 10), "SELECT ?2, ?1", arguments(10, 20))

    @Test
    fun multiStatementExecuteConsumesPositionalValuesInOrder() = withDatabase(WriterKind.MEMORY) { database ->
        val rows = database.writer.write { db ->
            db.execute("CREATE TABLE t (a, b)")
            db.execute(
                "INSERT INTO t (a) VALUES (?); INSERT INTO t (a, b) VALUES (?, :x); -- done",
                arguments(1, 2) + named("x" to "X"),
            )
            db.fetchAll("SELECT a, b FROM t ORDER BY rowid") { row -> List(2, row::value) }
        }
        assertEquals(listOf(listOf(Integer(1), Null), listOf(Integer(2), Text("X"))), rows)
    }

    @Test
    fun multiStatementLeftoversThrow() = withDatabase(WriterKind.MEMORY) { database ->
        val error = assertThrowsSuspending<DatabaseException> {
            database.writer.write { it.execute("CREATE TABLE t (a); INSERT INTO t VALUES (?)", arguments(1, 2)) }
        }
        assertEquals(ResultCode.MISUSE to "wrong number of statement arguments: 2", error.resultCode to error.message)
        // The write rolled back.
        assertFalse(database.writer.read { it.tableExists("t") })
    }

    @Test
    fun statementExecuteRejectsLeftovers() = withDatabase(WriterKind.MEMORY, "CREATE TABLE t (a)") { database ->
        assertThrowsSuspending<DatabaseException> {
            database.writer.write { it.makeStatement("INSERT INTO t VALUES (?)").execute(arguments(1, 2)) }
        }
    }

    @Test
    fun makeStatementRefusesMultipleStatements() = withDatabase(WriterKind.MEMORY) { database ->
        val error = assertThrowsSuspending<DatabaseException> { database.writer.read { it.makeStatement("SELECT 1; SELECT 2") } }
        assertEquals(ResultCode.MISUSE, error.resultCode)
        assertTrue(error.message!!.startsWith("Multiple statements found"))
        assertEquals("SELECT 1", database.writer.read { it.makeStatement("SELECT 1; -- comment").sql })
    }

    @Test
    fun syntaxErrorsCarryTheirSQL() = withDatabase(WriterKind.MEMORY) { database ->
        val error = assertThrowsSuspending<DatabaseException> { database.writer.read { it.makeStatement("SELEC 1") } }
        assertEquals("near \"SELEC\": syntax error" to "SELEC 1", error.detail to error.sql)
    }
}
