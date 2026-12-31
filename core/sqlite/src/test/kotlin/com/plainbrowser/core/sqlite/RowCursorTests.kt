package com.plainbrowser.core.sqlite

import kotlinx.coroutines.CoroutineScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * iOS's `RowCursorTests`: rows, cursors and the life of a statement. Not ported: `manualRowsDecodeStrictly` (there is no
 * row without a statement here). Owned rows are what the caller's block builds, so the tests of copies became batches.
 */
class RowCursorTests {
    private fun withRows(body: suspend CoroutineScope.(TestDatabase) -> Unit) = withDatabase(
        WriterKind.MEMORY,
        "CREATE TABLE t (id INTEGER PRIMARY KEY, name TEXT, score REAL); INSERT INTO t (name, score) VALUES ('a', 0.5), ('b', 1.5), ('c', 2.5)",
        prepare = {},
        body,
    )

    @Test
    fun cursorYieldsBorrowedRowsAndCopiesSurvive() = withRows { database ->
        val names = database.writer.read { db ->
            db.makeStatement("SELECT id, name FROM t ORDER BY id").cursor().use { rows ->
                buildList {
                    while (rows.next()) add(rows.text(1))
                    assertFalse(rows.next())
                }
            }
        }
        assertEquals(listOf("a", "b", "c"), names)
    }

    @Test
    fun nameLookupIsCaseInsensitiveAndFirstMatchWins() = withRows { database ->
        val sql = "SELECT 1 AS a, 2 AS A, 3 AS Name"
        val find = { row: Row -> listOf("a", "A", "NAME", "missing").map(row::index) }
        database.writer.read { db ->
            assertEquals(listOf(0, 0, 2, -1), db.fetchOne(sql, read = find))
            assertEquals(listOf(listOf(0, 0, 2, -1)), db.makeStatement(sql).fetchAll { find(it.copy()) })
        }
    }

    @Test
    fun columnNames() = withRows { database ->
        val names = database.writer.read { db -> db.fetchOne("SELECT id, name AS Label FROM t") { it.columnNames } }
        assertEquals(listOf("id", "Label"), names)
    }

    @Test
    fun copiesOfEveryRowStay() = withRows { database ->
        val rows = database.writer.read { db ->
            db.makeStatement("SELECT id, name, score FROM t ORDER BY id").fetchAll(read = Row::copy)
        }
        assertEquals(3, rows.size)
        assertEquals(listOf(3L, "c", 2.5).map(DatabaseValue::of), List(3, rows[2]::value))
    }

    /** Every way a use ends leaves the statement reset. */
    @Test
    fun statementsAreResetWhenTheirUseEnds() = withRows { database ->
        val busy = database.writer.read { db ->
            val statement = db.cachedStatement("SELECT id FROM t ORDER BY id")
            buildList {
                statement.fetchOne { it.long(0) }
                add(statement.isBusy)
                statement.fetchAll { it.long(0) }
                add(statement.isBusy)
                statement.cursor().use { partial ->
                    partial.next()
                    add(statement.isBusy)
                }
                add(statement.isBusy)
                // Whatever the reading block throws.
                val _ = runCatching { statement.fetchAll { error("stop") } }
                statement.reset()
                statement.reset()
                add(statement.isBusy)
            }
        }
        assertEquals(listOf(false, false, true, false, false), busy)
    }

    @Test
    fun aStepErrorResetsTheStatementAndEndsTheCursor() = withDatabase(WriterKind.MEMORY, prepare = { db ->
        db.add(DatabaseFunction("failOnTwo", 1) { if (it[0] == DatabaseValue.Integer(2)) throw DatabaseException("two") else it[0] })
    }) { database ->
        database.writer.read { db ->
            val sql = "SELECT failOnTwo(value) FROM (SELECT 1 AS value UNION ALL SELECT 2 UNION ALL SELECT 3)"
            val statement = db.cachedStatement(sql)
            val rows = statement.cursor()
            val seen = mutableListOf<Long>()
            val error = assertThrows<DatabaseException> { while (rows.next()) seen += rows.long(0) }
            assertEquals("two", error.detail)
            assertEquals(listOf(1L), seen)
            assertFalse(rows.next())
            assertFalse(statement.isBusy)
            // A failed statement leaves the cache.
            assertFalse(statement === db.cachedStatement(sql))
        }
    }

    @Test
    fun cachedStatementsRebindEveryUse() = withRows { database ->
        val names = database.writer.read { db ->
            val statement = db.cachedStatement("SELECT name FROM t WHERE id = ?")
            listOf(1, 3, 2).map { id -> statement.fetchOne(arguments(id)) { it.text(0) } }
        }
        assertEquals(listOf("a", "c", "b"), names)
    }

    @Test
    fun statementMetadata() = withRows { database ->
        database.writer.read { db ->
            val select = db.makeStatement("SELECT id, name FROM t")
            val insert = db.makeStatement("INSERT INTO t (name) VALUES (?)")
            assertEquals(2 to "name", select.columnCount to select.columnName(1))
            assertTrue(select.isReadOnly)
            assertFalse(insert.isReadOnly)
            assertEquals(0, insert.columnCount)
        }
    }

    @Test
    fun columnTypeWhilePositioned() = withRows { database ->
        val types = database.writer.read { db -> db.fetchOne("SELECT 1, 1.5, 'x', x'00', NULL") { row -> List(5, row::type) } }
        assertEquals(listOf(ColumnType.INTEGER, ColumnType.REAL, ColumnType.TEXT, ColumnType.BLOB, ColumnType.NULL), types)
    }

    /** Swift's types stop these at compile time or keep the cursor alive. Here they must fail, never read freed memory. */
    @Test
    fun aCursorCannotBeReadAfterItsEnd() = withRows { database ->
        lateinit var leaked: Database
        lateinit var statement: Statement
        lateinit var rows: RowCursor
        database.writer.read { db ->
            leaked = db
            statement = db.makeStatement("SELECT id FROM t")
            statement.cursor().let { ended ->
                assertThrows<IllegalStateException> { ended.long(0) }
                while (ended.next()) {}
                assertThrows<IllegalStateException> { ended.long(0) }
            }
            rows = statement.cursor()
            rows.next()
        }
        assertThrows<IllegalStateException> { rows.long(0) }
        assertThrows<IllegalStateException> { rows.next() }
        rows.close()
        assertThrows<IllegalStateException> { statement.fetchAll { it.long(0) } }
        statement.close()
        assertThrows<IllegalStateException> { leaked.execute("SELECT 1") }
    }

    /** A closed statement that was cached works on: the cache owns it. */
    @Test
    fun closingACachedStatementKeepsIt() = withRows { database ->
        database.writer.read { db ->
            repeat(2) { db.cachedStatement("SELECT count(*) FROM t").use { s -> assertEquals(3, s.fetchOne { it.long(0) }) } }
        }
    }

    // MARK: The review of the layer (docs/reviews/sqlite-r1-codex.md), point 8

    /** Outside a transaction the reset commits the row. Another step would insert a second one. */
    @Test
    fun aResetEndsTheCursor() = withRows { database ->
        val insert = "INSERT INTO t (name) VALUES ('d') RETURNING id"
        database.writer.writeWithoutTransaction { db ->
            val statement = db.makeStatement(insert)
            val rows = statement.cursor()
            assertTrue(rows.next())
            statement.reset()
            assertThrows<IllegalStateException> { rows.next() }
            assertThrows<IllegalStateException> { rows.long(0) }
            rows.close()
            // Before its first step too.
            val unused = statement.cursor()
            statement.reset()
            assertThrows<IllegalStateException> { unused.next() }
        }
        assertEquals(4, database.count())
    }

    /** What a callback leaves on a row is reset once it returned. */
    @Test
    fun theCursorOfACallbackEndsWithIt() = withRows { database ->
        database.writer.writeWithoutTransaction { db ->
            lateinit var left: RowCursor
            db.afterNextTransaction({ left = it.makeStatement("INSERT INTO t (name) VALUES ('e') RETURNING id").cursor().also(RowCursor::next) })
            db.execute("INSERT INTO t (name) VALUES ('d')")
            assertThrows<IllegalStateException> { left.next() }
            left.close()
        }
        assertEquals(5, database.count())
    }

    @Test
    fun aResetWhileItsRowsAreReadEndsTheReading() = withRows { database ->
        database.writer.read { db ->
            val statement = db.makeStatement("WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c LIMIT 20000) SELECT x FROM c")
            var reads = 0
            assertThrows<IllegalStateException> {
                statement.fetchAll {
                    if (++reads > 20_000) throw AssertionError("it reads from the start again")
                    statement.reset()
                }
            }
            assertEquals(1, statement.fetchOne { it.long(0) })
        }
    }
}
