package com.plainbrowser.core.sqlite

import java.io.File
import kotlin.time.Duration
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Reads a database that another program made, such as another browser's. [file] is a copy of Plain's own that nobody writes: SQLite takes it as
 * unchangeable, asks for no lock and looks for no log beside it.
 *
 * Nothing in the file runs: no trigger, no view, no function of its schema that SQLite does not know as harmless. A value or row of more than one
 * megabyte is an error, as is a file that is damaged. [body] still has to ask whether what it reads [isPlainTable], and has to count the rows: a made
 * file can give more of them than it has bytes. A cancel ends a statement that runs, and so does the end of [time], which only counts work: then it is
 * an error too. The schema has a limit of its own, for SQLite reads all of it into memory.
 */
suspend fun <T> readStrangersFile(file: File, time: Duration, body: (Database) -> T): T {
    val connection = SerialConnection.open { Connection.open(file.path, ConnectionRole.STRANGER, onCallbackFailure = { throw it }, prepare = {}) }
    try {
        return connection.run(OperationKind.READ) { db ->
            db.allow(time)
            body(db)
        }
    } finally {
        withContext(NonCancellable) { connection.onView { it.close() } }
    }
}

/**
 * Whether [name] is a table with rows of its own: no view, no virtual table, which is a program behind a name, nor a table that belongs to one, and no
 * column that is worked out (GENERATED ALWAYS) while it is read. [key] is its INTEGER PRIMARY KEY, which is what `rowid` says too, so that SQLite finds a row by it at once and
 * has the rows in its order.
 */
fun Database.isPlainTable(name: String, key: String): Boolean =
    fetchOne("SELECT 1 FROM pragma_table_list(?) WHERE schema = 'main' AND type = 'table' AND wr = 0", arguments(name)) { true } == true &&
        fetchAll("SELECT name = ? COLLATE NOCASE AND type = 'INTEGER' COLLATE NOCASE, pk, hidden <> 0 OR lower(name) IN ('rowid', '_rowid_', 'oid') FROM pragma_table_xinfo(?)", arguments(key, name)) { row ->
            // The key and nothing else is the primary key.
            if (row.long(2) != 0L) 2 else if ((row.long(1) != 0L) != (row.long(0) != 0L)) 2 else row.long(1).toInt()
        }.let { columns -> 2 !in columns && 1 in columns }
