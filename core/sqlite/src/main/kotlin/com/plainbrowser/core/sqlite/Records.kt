package com.plainbrowser.core.sqlite

import java.util.concurrent.ConcurrentHashMap

/** `?,?,?` */
fun questionMarks(count: Int): String = List(count) { "?" }.joinToString(",")

/** As a name in SQL, in double quotes. */
fun quotedIdentifier(name: String): String = "\"" + name.replace("\"", "\"\"") + "\""

/**
 * A record's table and the SQL made from it, which is GRDB's and so iOS's to the letter:
 *
 * ```
 * insert: INSERT INTO "t" ("a", "b", "c") VALUES (?,?,?)
 * update: UPDATE "t" SET "b"=?, "c"=? WHERE "a"=?
 * upsert: INSERT INTO "t" ("a", "b", "c") VALUES (?,?,?) ON CONFLICT DO UPDATE SET "b" = "excluded"."b", "c" = "excluded"."c"
 * delete: DELETE FROM "t" WHERE "a" = ?
 * select: SELECT "a", "b", "c" FROM "t" WHERE "a" = ?
 * ```
 */
class RecordTable(
    val name: String,
    /** In the order in which records are written and read. */
    val columns: List<String>,
    val primaryKey: List<String>,
    /** All others, in the order of the table itself (`PRAGMA table_xinfo`), which a test of each record checks. */
    val updateColumns: List<String>,
) {
    init {
        require(primaryKey.isNotEmpty()) { "$name: a record's table needs a primary key" }
        require((updateColumns + primaryKey).sorted() == columns.sorted()) {
            "$name: updateColumns must be every column outside the key, once"
        }
    }

    /** Places in [columns]. */
    internal val keyPlaces = primaryKey.map(columns::indexOf)
    internal val updatePlaces = updateColumns.map(columns::indexOf) + keyPlaces

    /** `"a", "b", "c"`: what a query of one's own selects for this record. */
    val projection = columns.joinToString(transform = ::quotedIdentifier)

    private val table = quotedIdentifier(name)
    val insertSQL = "INSERT INTO $table ($projection) VALUES (${questionMarks(columns.size)})"
    val updateSQL = "UPDATE $table SET ${updateColumns.joinToString { "${quotedIdentifier(it)}=?" }}" +
        " WHERE ${primaryKey.joinToString(" AND ") { "${quotedIdentifier(it)}=?" }}"
    val upsertSQL = "$insertSQL ON CONFLICT DO UPDATE SET " +
        (columns - primaryKey.toSet()).joinToString { "${quotedIdentifier(it)} = \"excluded\".${quotedIdentifier(it)}" }
    private val keyMatch = primaryKey.joinToString(" AND ") { "${quotedIdentifier(it)} = ?" }
    val deleteByKeySQL = "DELETE FROM $table WHERE $keyMatch"
    val selectByKeySQL = "SELECT $projection FROM $table WHERE $keyMatch"

    /** `"i"."a", "i"."b"`: the same for a table that the query calls [alias]. */
    fun projection(alias: String) = columns.joinToString { "${quotedIdentifier(alias)}.${quotedIdentifier(it)}" }
}

/** No row has the record's key. */
class RecordNotFound(val table: String, val key: List<DatabaseValue>) : Exception("no such record in $table")

/**
 * How records of one type are kept in one table. Written by hand, as the companion of the record's class:
 *
 * ```
 * data class Pair(val a: String, val b: Int) {
 *     companion object : Records<Pair>(RecordTable("pair", listOf("a", "b"), listOf("a"), listOf("b"))) {
 *         override fun decode(row: Row) = Pair(row.decode(DatabaseType.text, 0), row.decode(DatabaseType.int, 1))
 *         override fun encode(record: Pair) = listOf(record.a, record.b)
 *     }
 * }
 * Pair.insert(db, Pair("x", 1))
 * ```
 */
abstract class Records<R : Any>(val table: RecordTable) {
    /** From a row with the table's columns in their order. */
    abstract fun decode(row: Row): R

    /** One value for each column, in their order, of the types that [DatabaseValue.of] takes. */
    abstract fun encode(record: R): List<Any?>

    /** The record as it is stored now. */
    protected open fun inserted(record: R, rowID: Long): R = record

    /** Returns the record as it is stored: with its new row id, where that is its key ([RowIDRecords]). */
    @IgnorableReturnValue
    fun insert(db: Database, record: R): R {
        db.recordStatement(table.insertSQL).execute(StatementArguments.of(encoded(record)))
        return inserted(record, db.lastInsertedRowID)
    }

    /** Fails with [RecordNotFound] when no row has its key. */
    fun update(db: Database, record: R) {
        val values = encoded(record)
        db.recordStatement(table.updateSQL).execute(StatementArguments.of(table.updatePlaces.map(values::get)))
        if (db.changesCount == 0) throw RecordNotFound(table.name, key(values))
    }

    /** Inserts it, or takes the place of the row that is in its way. */
    fun upsert(db: Database, record: R) = db.recordStatement(table.upsertSQL).execute(StatementArguments.of(encoded(record)))

    /** Updates the row with its key, or inserts it when there is none or it has no key yet. Returns what [insert] does. */
    @IgnorableReturnValue
    fun save(db: Database, record: R): R {
        if (key(encoded(record)).all { it == DatabaseValue.Null }) return insert(db, record)
        return try {
            update(db, record)
            record
        } catch (_: RecordNotFound) {
            insert(db, record)
        }
    }

    /** By a key of one column. Returns whether there was such a row. */
    @IgnorableReturnValue
    fun deleteByKey(db: Database, key: Any): Boolean {
        db.recordStatement(table.deleteByKeySQL).execute(arguments(key))
        return db.changesCount > 0
    }

    /** By a key of one column. */
    fun fetchByKey(db: Database, key: Any): R? = db.recordStatement(table.selectByKeySQL).fetchOne(arguments(key), ::decode)

    /** [sql] selects the table's [RecordTable.projection]. */
    fun fetchOne(db: Database, sql: String, arguments: StatementArguments): R? =
        db.makeStatement(sql).use { checked(it).fetchOne(arguments, ::decode) }

    /** [sql] selects the table's [RecordTable.projection]. */
    fun fetchAll(db: Database, sql: String, arguments: StatementArguments = StatementArguments.none): List<R> =
        db.makeStatement(sql).use { fetchAll(it, arguments) }

    fun fetchAll(statement: Statement, arguments: StatementArguments = StatementArguments.none): List<R> =
        checked(statement).fetchAll(arguments, ::decode)

    private fun encoded(record: R): List<DatabaseValue> = encode(record).map(DatabaseValue::of).also {
        check(it.size == table.columns.size) { "${table.name}: a record has ${it.size} values for ${table.columns.size} columns" }
    }

    private fun key(values: List<DatabaseValue>) = table.keyPlaces.map(values::get)

    /** Where the JVM checks assertions, as in tests: that a query of one's own selects the right columns. Once for each text. */
    private fun checked(statement: Statement) = statement.also {
        if (areAssertionsOn && (table.name to statement.sql) !in checkedQueries) {
            val names = List(statement.columnCount, statement::columnName)
            check(names.map(String::lowercase) == table.columns.map(String::lowercase)) {
                "${table.name}: the query must select ${table.columns}, not $names"
            }
            checkedQueries += table.name to statement.sql
        }
    }

    private companion object {
        val areAssertionsOn = Records::class.java.desiredAssertionStatus()
        val checkedQueries: MutableSet<Pair<String, String>> = ConcurrentHashMap.newKeySet()
    }
}

/** Records whose key is the row id: a new one has none, and gets it from the insert. */
abstract class RowIDRecords<R : Any>(table: RecordTable) : Records<R>(table) {
    protected abstract fun withRowID(record: R, rowID: Long): R

    final override fun inserted(record: R, rowID: Long): R = withRowID(record, rowID)
}
