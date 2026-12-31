package com.plainbrowser.bench.sqlite

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_NOMUTEX
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabasePool
import com.plainbrowser.core.sqlite.Row
import com.plainbrowser.core.sqlite.StatementArguments
import com.plainbrowser.core.sqlite.arguments
import java.util.concurrent.ConcurrentLinkedDeque
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the measured queries need of a layer, so that every layer runs the same Kotlin around it. */
interface Queries {
    /** Every row of a cached statement. */
    fun <T> all(sql: String, vararg values: Any?, read: (Columns) -> T): List<T>

    /** Rows one at a time until [read] says false. */
    fun walk(sql: String, vararg values: Any?, read: (Columns) -> Boolean)
}

interface Columns {
    fun long(column: Int): Long
    fun double(column: Int): Double
    fun text(column: Int): String?
}

/** A layer: reads in a transaction, each on a connection of its own. */
interface Source {
    val name: String

    suspend fun <T> read(body: (Queries) -> T): T

    fun close()
}

class PlainSource(override val name: String, private val pool: DatabasePool) : Source {
    override suspend fun <T> read(body: (Queries) -> T): T = pool.read { body(PlainQueries(it)) }

    override fun close() = pool.bootstrapClose()
}

private class PlainColumns : Columns {
    lateinit var row: Row

    override fun long(column: Int) = row.long(column)
    override fun double(column: Int) = row.double(column)
    override fun text(column: Int) = row.text(column)
}

class PlainQueries(private val db: Database) : Queries {
    private val columns = PlainColumns()

    private fun bound(values: Array<out Any?>) = if (values.isEmpty()) StatementArguments.none else arguments(*values)

    override fun <T> all(sql: String, vararg values: Any?, read: (Columns) -> T): List<T> {
        return db.cachedStatement(sql).fetchAll(bound(values)) { row ->
            columns.row = row
            read(columns)
        }
    }

    override fun walk(sql: String, vararg values: Any?, read: (Columns) -> Boolean) = db.cachedStatement(sql).cursor(bound(values)).use { rows ->
        columns.row = rows
        while (rows.next()) if (!read(columns)) break
    }
}

/** The plan's fallback: androidx.sqlite's bundled driver under the smallest pool that does the same work for a read. */
class AndroidxSource(private val path: String) : Source {
    override val name = "androidx.sqlite bundled"
    private val idle = ConcurrentLinkedDeque<AndroidxConnection>()
    private val all = ConcurrentLinkedDeque<AndroidxConnection>()

    override suspend fun <T> read(body: (Queries) -> T): T {
        val connection = idle.pollLast() ?: AndroidxConnection(path).also { all += it }
        return withContext(connection.view) {
            try {
                connection.read(body)
            } finally {
                idle += connection
            }
        }
    }

    override fun close() = all.forEach(AndroidxConnection::close)
}

class AndroidxConnection(path: String, flags: Int = SQLITE_OPEN_READONLY) : Queries {
    val view = Dispatchers.IO.limitedParallelism(1)
    val connection: SQLiteConnection = BundledSQLiteDriver().open(path, flags or SQLITE_OPEN_NOMUTEX)
    private val statements = HashMap<String, SQLiteStatement>()

    init {
        // Without it a second reader fails as busy while the first one reads the WAL in (SQLITE_BUSY_RECOVERY).
        connection.prepare("PRAGMA busy_timeout = 10000").use { it.step() }
    }

    fun <T> read(body: (Queries) -> T): T {
        run("BEGIN DEFERRED TRANSACTION")
        walk("PRAGMA schema_version") { it.long(0) >= 0 }
        return body(this).also { run("COMMIT TRANSACTION") }
    }

    fun run(sql: String) = connection.prepare(sql).use { while (it.step()) {} }

    private inline fun <T> start(sql: String, values: Array<out Any?>, use: (SQLiteStatement) -> T): T {
        val statement = statements.getOrPut(sql) { connection.prepare(sql) }
        values.forEachIndexed { index, value ->
            when (value) {
                null -> statement.bindNull(index + 1)
                is Long -> statement.bindLong(index + 1, value)
                is Int -> statement.bindLong(index + 1, value.toLong())
                is String -> statement.bindText(index + 1, value)
                else -> error("not used")
            }
        }
        try {
            return use(statement)
        } finally {
            statement.reset()
        }
    }

    private class StatementColumns(private val statement: SQLiteStatement) : Columns {
        override fun long(column: Int) = if (statement.isNull(column)) 0 else statement.getLong(column)
        override fun double(column: Int) = statement.getDouble(column)
        override fun text(column: Int) = if (statement.isNull(column)) null else statement.getText(column)
    }

    override fun <T> all(sql: String, vararg values: Any?, read: (Columns) -> T): List<T> = start(sql, values) { statement ->
        val columns = StatementColumns(statement)
        buildList { while (statement.step()) add(read(columns)) }
    }

    override fun walk(sql: String, vararg values: Any?, read: (Columns) -> Boolean) = start(sql, values) { statement ->
        val columns = StatementColumns(statement)
        while (statement.step()) if (!read(columns)) break
    }

    fun close() {
        statements.values.forEach { it.close() }
        connection.close()
    }
}
