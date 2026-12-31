package com.plainbrowser.core.sqlite

import com.plainbrowser.core.sqlitenative.SQLiteNative
import kotlin.time.Duration

/**
 * One connection, inside one operation. A block receives it and must not keep it: any use after its operation fails.
 */
class Database internal constructor(private val connection: Connection) {
    /** Runs every statement of [sql] in order. Each takes the positional values it needs, and none may be left over. */
    fun execute(sql: String, arguments: StatementArguments = StatementArguments.none) = live.execute(sql, arguments)

    /** Prepares exactly one statement, outside the cache. */
    fun makeStatement(sql: String): Statement = live.makeStatement(sql, isPersistent = false)

    /** The connection's own statement for this exact text, prepared once. */
    fun cachedStatement(sql: String): Statement = live.cachedStatement(sql)

    /** The same from a cache of its own, for the statements of [Records]. */
    internal fun recordStatement(sql: String): Statement = live.recordStatement(sql)

    inline fun <T> fetchAll(sql: String, arguments: StatementArguments = StatementArguments.none, read: (Row) -> T): List<T> =
        makeStatement(sql).use { it.fetchAll(arguments, read) }

    inline fun <T> fetchOne(sql: String, arguments: StatementArguments = StatementArguments.none, read: (Row) -> T): T? =
        makeStatement(sql).use { it.fetchOne(arguments, read) }

    /** Rows changed by the last INSERT, UPDATE or DELETE. */
    val changesCount: Int get() = SQLiteNative.changes(live.handle)
    val totalChangesCount: Int get() = SQLiteNative.totalChanges(live.handle)
    val lastInsertedRowID: Long get() = SQLiteNative.lastInsertRowID(live.handle)
    val isInsideTransaction: Boolean get() = live.isInsideTransaction

    /**
     * One transaction around [body], which can neither end it nor go on after SQLite ended it. For a block outside any
     * ([DatabaseWriter.writeWithoutTransaction]) that has to do something on the same connection before and after.
     */
    fun <T> transaction(body: () -> T): T = live.transaction(body)

    /** Whether a table has this name, in any case, in any schema. A view and `sqlite_master` are not tables. */
    fun tableExists(name: String): Boolean = live.tableExists(name)

    /**
     * Runs [onCommit] after the next transaction commits, or [onRollback] after it rolls back. A cancel does not stop SQL
     * in them. An empty COMMIT counts.
     */
    fun afterNextTransaction(onCommit: (Database) -> Unit, onRollback: (Database) -> Unit = {}) =
        live.afterNextTransaction(onCommit, onRollback)

    /** Registers a function on this connection. */
    fun add(function: DatabaseFunction) = live.add(function)

    /** Never waits: with a reader or writer in its way it does what it can ([CheckpointMode.PASSIVE]) or fails as busy. */
    fun checkpoint(mode: CheckpointMode) = live.checkpoint(mode, waitMilliseconds = 0)

    /** [DatabaseWriter.makeDurable], for a caller that is on the writer already. */
    fun makeDurable(wait: Duration) = live.checkpoint(CheckpointMode.FULL, wait.inWholeMilliseconds.toInt())

    /**
     * Brings every commit into the database file and empties the log, so that nothing of what was deleted stays in it. As [makeDurable] it waits
     * for readers with an older view, and fails as busy when one of them takes longer.
     */
    fun emptyLog(wait: Duration) = live.checkpoint(CheckpointMode.TRUNCATE, wait.inWholeMilliseconds.toInt())

    /** Reports every statement as it starts, until called with null. [body] must not use the database. For tests. */
    fun trace(body: ((TraceEvent) -> Unit)?) = live.trace(body)

    /** The memory of the page cache, for measuring. */
    val cacheBytes: Long get() = SQLiteNative.cacheBytes(live.handle)

    /** [Connection.allow]. */
    internal fun allow(time: Duration) = live.allow(time)

    private val live: Connection
        get() {
            check(connection.isLive) { "a Database was used outside its operation, or on another thread" }
            return connection
        }
}

/** The modes of `sqlite3_wal_checkpoint_v2`. */
enum class CheckpointMode { PASSIVE, FULL, RESTART, TRUNCATE }

/** One statement that ran: its text, and the text with its values. */
data class TraceEvent(val sql: String, val expandedSQL: String)

/**
 * A scalar SQL function. It is refused the database, since it runs inside a statement. A [DatabaseException] fails the calling
 * statement with its code and message, any other exception with [ResultCode.ERROR].
 */
class DatabaseFunction(
    val name: String,
    val argumentCount: Int,
    /** The same arguments always give the same result. */
    val isPure: Boolean = false,
    /** Returns what [DatabaseValue.of] takes. */
    val body: (List<DatabaseValue>) -> Any?,
)
