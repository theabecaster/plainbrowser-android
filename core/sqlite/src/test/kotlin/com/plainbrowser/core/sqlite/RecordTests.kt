package com.plainbrowser.core.sqlite

import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Its key is the row id, and the table has its columns in another order than the record. */
data class Item(val id: Long? = null, val name: String, val score: Double? = null, val tag: UUID) {
    companion object : RowIDRecords<Item>(
        RecordTable("item", listOf("id", "name", "score", "tag"), listOf("id"), updateColumns = listOf("tag", "name", "score")),
    ) {
        override fun decode(row: Row) = Item(
            row.decodeOrNull(DatabaseType.long, 0), row.decode(DatabaseType.text, 1),
            row.decodeOrNull(DatabaseType.double, 2), row.decode(DatabaseType.uuid, 3),
        )

        override fun encode(record: Item) = listOf(record.id, record.name, record.score, record.tag)

        override fun withRowID(record: Item, rowID: Long) = record.copy(id = rowID)
    }
}

/** With a key of two columns, which is not the row id. */
data class Keyed(val a: String, val b: Int, val value: String) {
    companion object : Records<Keyed>(RecordTable("pair", listOf("a", "b", "value"), listOf("a", "b"), listOf("value"))) {
        override fun decode(row: Row) =
            Keyed(row.decode(DatabaseType.text, 0), row.decode(DatabaseType.int, 1), row.decode(DatabaseType.text, 2))

        override fun encode(record: Keyed) = listOf(record.a, record.b, record.value)
    }
}

class RecordTests {
    private val tag = UUID.fromString("00000000-0000-0000-0000-0000000000AA")

    private fun with(body: suspend CoroutineScope.(TestDatabase) -> Unit) = withDatabase(
        WriterKind.MEMORY,
        """
        CREATE TABLE item (id INTEGER PRIMARY KEY, tag TEXT NOT NULL, name TEXT NOT NULL, score REAL);
        CREATE TABLE pair (a TEXT NOT NULL, b INTEGER NOT NULL, value TEXT, PRIMARY KEY (a, b)) WITHOUT ROWID
        """,
        body = body,
    )

    @Test
    fun generatedSQLHasGRDBsShapes() {
        val item = Item.table
        assertEquals("""INSERT INTO "item" ("id", "name", "score", "tag") VALUES (?,?,?,?)""", item.insertSQL)
        assertEquals("""UPDATE "item" SET "tag"=?, "name"=?, "score"=? WHERE "id"=?""", item.updateSQL)
        assertEquals(
            """INSERT INTO "item" ("id", "name", "score", "tag") VALUES (?,?,?,?) ON CONFLICT DO UPDATE SET """ +
                """"name" = "excluded"."name", "score" = "excluded"."score", "tag" = "excluded"."tag"""",
            item.upsertSQL,
        )
        assertEquals("""DELETE FROM "item" WHERE "id" = ?""", item.deleteByKeySQL)
        assertEquals("""SELECT "id", "name", "score", "tag" FROM "item" WHERE "id" = ?""", item.selectByKeySQL)
        assertEquals(""""id", "name", "score", "tag"""", item.projection)
        assertEquals(""""i"."id", "i"."name", "i"."score", "i"."tag"""", item.projection("i"))
        val pair = Keyed.table
        assertEquals("""UPDATE "pair" SET "value"=? WHERE "a"=? AND "b"=?""", pair.updateSQL)
        assertEquals("""DELETE FROM "pair" WHERE "a" = ? AND "b" = ?""", pair.deleteByKeySQL)
        assertEquals(
            """INSERT INTO "pair" ("a", "b", "value") VALUES (?,?,?) ON CONFLICT DO UPDATE SET "value" = "excluded"."value"""",
            pair.upsertSQL,
        )
    }

    @Test
    fun helpers() {
        assertEquals("?,?,?", questionMarks(3))
        assertEquals("", questionMarks(0))
        assertEquals("\"a\"\"b\"", quotedIdentifier("a\"b"))
    }

    @Test
    fun aTableNamesEveryColumnOnce() {
        assertThrows<IllegalArgumentException> { RecordTable("t", listOf("a", "b"), listOf("a"), emptyList()) }
        assertThrows<IllegalArgumentException> { RecordTable("t", listOf("a", "b"), listOf("a"), listOf("b", "b")) }
        assertThrows<IllegalArgumentException> { RecordTable("t", listOf("a"), emptyList(), listOf("a")) }
    }

    /** What a test of every record of Storage's does. */
    @Test
    fun updateColumnsFollowPhysicalOrder() = with { database ->
        val physical = database.writer.read { db -> db.fetchAll("SELECT name FROM pragma_table_xinfo('item')") { it.text(0) } }
        assertEquals(Item.table.updateColumns, physical - "id")
    }

    @Test
    fun insertReportsTheRowIDAndFetchesBack() = with { database ->
        val (inserted, fetched) = database.writer.write { db ->
            val item = Item.insert(db, Item(name = "a", score = 1.5, tag = tag))
            item to Item.fetchByKey(db, item.id!!)
        }
        assertEquals(1, inserted.id)
        assertEquals(inserted, fetched)
    }

    @Test
    fun updateAndRecordNotFound() = with { database ->
        val item = database.writer.write { db ->
            val item = Item.insert(db, Item(name = "a", tag = tag))
            Item.update(db, item.copy(name = "renamed", score = 9.0))
            Item.fetchByKey(db, item.id!!)
        }
        assertEquals(Item(1, "renamed", 9.0, tag), item)
        val missing = assertThrowsSuspending<RecordNotFound> {
            database.writer.write { db -> Item.update(db, Item(42, "secret name", tag = tag)) }
        }
        assertEquals("item" to listOf(DatabaseValue.Integer(42)), missing.table to missing.key)
        assertFalse("42" in missing.toString(), "a message can go to a log")
    }

    @Test
    fun saveInsertsOrUpdates() = with { database ->
        val items = database.writer.write { db ->
            val fresh = Item.save(db, Item(name = "fresh", tag = tag))
            Item.save(db, fresh.copy(name = "updated"))
            Item.save(db, Item(10, "explicit", tag = tag))
            Item.fetchAll(db, "SELECT ${Item.table.projection} FROM item ORDER BY id")
        }
        assertEquals(listOf(1L to "updated", 10L to "explicit"), items.map { it.id to it.name })
    }

    @Test
    fun upsertAndDelete() = with { database ->
        val (pairs, deleted) = database.writer.write { db ->
            Keyed.upsert(db, Keyed("x", 1, "one"))
            Keyed.upsert(db, Keyed("x", 1, "uno"))
            Keyed.insert(db, Keyed("x", 2, "two"))
            Keyed.save(db, Keyed("x", 2, "dos"))
            Item.insert(db, Item(5, "gone", tag = UUID.randomUUID()))
            Keyed.fetchAll(db, "SELECT a, b, value FROM pair ORDER BY b") to listOf(Item.deleteByKey(db, 5), Item.deleteByKey(db, 5))
        }
        assertEquals(listOf("uno", "dos"), pairs.map { it.value })
        assertEquals(listOf(true, false), deleted)
    }

    @Test
    fun fetchFromCallerSQLWithAnAlias() = with { database ->
        database.writer.write { db ->
            for (name in listOf("a", "b")) Item.insert(db, Item(name = name, tag = tag))
            val statement = db.cachedStatement("SELECT ${Item.table.projection("i")} FROM item i WHERE i.name = ?")
            assertEquals(listOf("a"), Item.fetchAll(statement, arguments("a")).map { it.name })
            assertEquals("b", Item.fetchOne(db, "SELECT ${Item.table.projection} FROM item WHERE name = ?", arguments("b"))?.name)
            assertNull(Item.fetchOne(db, "SELECT ${Item.table.projection} FROM item WHERE name = ?", arguments("c")))
        }
    }

    /** Android's own: a query with the columns in the table's order would give a record with its values changed round. */
    @Test
    @Tag("host") // The check needs assertions, and Android runs without them.
    fun aQueryWithOtherColumnsIsRefused() = with { database ->
        database.writer.write { db ->
            val error = assertThrows<IllegalStateException> { Item.fetchAll(db, "SELECT * FROM item") }
            assertTrue("the query must select" in error.message!!)
        }
    }

    @Test
    fun decodeFailuresThrow() = with { database ->
        val error = assertThrowsSuspending<DatabaseException> {
            database.writer.write { db ->
                db.execute("INSERT INTO item (id, tag, name) VALUES (1, 'not a uuid', 'x')")
                Item.fetchByKey(db, 1)
            }
        }
        assertEquals(ResultCode.MISMATCH, error.resultCode)
        assertFalse("not a uuid" in error.toString())
    }
}
