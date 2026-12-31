package com.plainbrowser.core.sqlite

import com.plainbrowser.core.sqlitenative.SQLiteNative
import com.plainbrowser.core.sqlitenative.StatementTraits

/**
 * One prepared statement, for use inside the operation that made it.
 *
 * [close] is optional. The connection closes what an operation leaves behind, and keeps the statements of its cache.
 */
class Statement internal constructor(
    private val connection: Connection,
    handle: Long,
    /** Its own text, without white space and `;` at both ends. */
    val sql: String,
    private val traits: Int,
    internal var isCached: Boolean,
) : AutoCloseable {
    /** 0 once closed: every native call takes that. */
    internal var handle = handle
        private set

    /** Stepped since its last reset. */
    internal var isActive = false
    internal var wasInTransaction = false

    /** The callback that started it, 0 for the operation's own block ([Connection.runCallback]). */
    internal var callback = 0L

    /** The operation in which it was started and not yet ended. Meanwhile the cache lends its text to nobody else. */
    internal var leasedIn = 0L

    /** Counts its starts and its resets: a cursor is over after either. Another step would run the statement again. */
    internal var generation = 0L

    /** For each parameter, its name without the first character, or null for `?`. */
    private val parameterNames: List<String?> by lazy(LazyThreadSafetyMode.NONE) {
        List(SQLiteNative.parameterCount(this.handle)) { SQLiteNative.parameterName(this.handle, it + 1)?.substring(1) }
    }

    val columnCount: Int get() = SQLiteNative.columnCount(liveHandle)

    fun columnName(column: Int): String = SQLiteNative.columnName(liveHandle, column).orEmpty()

    /** Whether it changes nothing in the database. */
    val isReadOnly: Boolean get() = SQLiteNative.isReadOnly(liveHandle)

    /** For a caller that may be out of its operation, or on another thread. */
    private val liveHandle: Long
        get() {
            connection.checkUse(this)
            return handle
        }

    internal val isBusy: Boolean get() = SQLiteNative.isBusy(handle)
    internal val invalidatesSchema: Boolean get() = traits and StatementTraits.INVALIDATES_SCHEMA != 0

    /** BEGIN, COMMIT, END or ROLLBACK. */
    internal val controlsTransaction: Boolean
        get() = traits and (StatementTraits.BEGINS or StatementTraits.COMMITS or StatementTraits.ROLLS_BACK) != 0

    /** A cancelled operation still runs these: they are how it ends. */
    internal fun runsWhenCancelled(isReadOnly: Boolean): Boolean =
        traits and (StatementTraits.ROLLS_BACK or StatementTraits.IS_QUERY_ONLY_PRAGMA) != 0 ||
            (isReadOnly && traits and StatementTraits.COMMITS != 0)

    /** Runs it to its end, with every one of [arguments]. */
    fun execute(arguments: StatementArguments = StatementArguments.none) {
        start(arguments)
        while (step()) {}
    }

    /** Its rows, one at a time. Closing the cursor resets the statement. */
    fun cursor(arguments: StatementArguments = StatementArguments.none): RowCursor {
        start(arguments)
        return RowCursor(this)
    }

    /** Every row, read column by column. */
    inline fun <T> fetchAll(arguments: StatementArguments = StatementArguments.none, read: (Row) -> T): List<T> =
        cursor(arguments).use { rows -> buildList { while (rows.next()) add(read(rows)) } }

    /** The first row, or null when there is none. The rest is not read. */
    inline fun <T> fetchOne(arguments: StatementArguments = StatementArguments.none, read: (Row) -> T): T? =
        cursor(arguments).use { rows -> if (rows.next()) read(rows) else null }

    /** Resets and binds. Returns how many positional values it took. */
    internal fun start(arguments: StatementArguments, from: Int = 0, allowsRemaining: Boolean = false): Int {
        connection.checkUse(this)
        reset()
        val bindings = arguments.bindings(parameterNames, sql, from, allowsRemaining)
        bindings.values.forEachIndexed { index, value ->
            val code = when (value) {
                DatabaseValue.Null -> SQLiteNative.bindNull(handle, index + 1)
                is DatabaseValue.Integer -> SQLiteNative.bindLong(handle, index + 1, value.value)
                is DatabaseValue.Real -> SQLiteNative.bindDouble(handle, index + 1, value.value)
                is DatabaseValue.Text -> SQLiteNative.bindText(handle, index + 1, value.value)
                is DatabaseValue.Blob -> SQLiteNative.bindBlob(handle, index + 1, value.bytes)
            }
            if (code != ResultCode.OK) throw DatabaseException(code, sql = sql, detail = connection.errorMessage(code))
        }
        generation++
        leasedIn = connection.operation
        return bindings.used
    }

    /** True on a row. At the end, and after an error, the statement is reset. */
    internal fun step(): Boolean = connection.step(this)

    /**
     * Ends any reading of its rows. May run more than once. It can fail: outside a transaction, an INSERT … RETURNING that
     * was not read to its end commits here.
     */
    fun reset() {
        connection.checkUse(this)
        if (isActive) return connection.reset(this)
        leasedIn = 0
        generation++
    }

    /** Fails as [reset] does, and is closed then too. */
    override fun close() {
        if (handle == 0L) return
        // Before anything else: a refused caller must not free it.
        connection.checkUse(this)
        try {
            reset()
        } finally {
            if (!isCached) connection.finalize(this)
        }
    }

    internal fun checkLive() = connection.checkLive()

    internal fun checkGeneration(own: Long) = check(generation == own) { "the cursor's statement was reset or started again" }

    internal fun isOver(operation: Long) = connection.operation != operation

    internal fun finalizeNow() {
        SQLiteNative.finalizeStatement(handle)
        handle = 0
    }
}

/** A statement's rows, column by column. */
class RowCursor internal constructor(private val statement: Statement) : Row, AutoCloseable {
    private val handle = statement.handle
    private val generation = statement.generation
    private val operation = statement.leasedIn
    private var isDone = false

    /** Moves to the next row. After the end or an error it is always false. */
    fun next(): Boolean {
        statement.checkLive()
        if (isDone) return false
        statement.checkGeneration(generation)
        // True until the step returned: it stays so when the step throws.
        isDone = true
        isDone = !statement.step()
        return !isDone
    }

    override val columnCount: Int get() = statement.columnCount

    override fun columnName(column: Int) = statement.columnName(column)

    override fun type(column: Int) = ColumnType.of(SQLiteNative.columnType(rowHandle(), column))

    override fun long(column: Int) = SQLiteNative.columnLong(rowHandle(), column)

    override fun double(column: Int) = SQLiteNative.columnDouble(rowHandle(), column)

    override fun text(column: Int) = SQLiteNative.columnText(rowHandle(), column)

    override fun blob(column: Int) = SQLiteNative.columnBlob(rowHandle(), column)

    /** Fails for a cursor used after its end, after its statement was closed, or after its operation. */
    private fun rowHandle(): Long {
        statement.checkLive()
        check(!isDone && statement.handle == handle && statement.isActive) { "the cursor is not on a row" }
        statement.checkGeneration(generation)
        return handle
    }

    /** Fails as [Statement.reset] does. After its operation there is nothing left to close. */
    override fun close() {
        if (isDone || statement.isOver(operation)) return
        statement.checkLive()
        isDone = true
        // Its statement may be closed, or serve another cursor now.
        if (statement.handle == handle && statement.generation == generation) statement.reset()
    }
}
