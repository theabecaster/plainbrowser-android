package com.plainbrowser.core.sqlitenative

import dalvik.annotation.optimization.FastNative

/**
 * The calls into `plain_sqlite.c`. Only `:core:sqlite` uses them.
 *
 * A connection and a statement are addresses. A connection's address must be a live one. A statement's may be 0, which
 * SQLite answers with an error or an empty value. Both belong to one thread at a time; [interrupt] alone may come from
 * another, while the connection is open.
 *
 * Calls that run or prepare SQL return SQLite's extended result code. [step] and [reset] return more in one
 * number once a statement ended: see [EndedResult].
 *
 * `@FastNative` (Android only) is on calls that read one field: the garbage collector waits for them, so they must be short
 * whatever the data. It is not on those that copy text or a blob, on [columnLong] and [columnDouble], which read a number out
 * of a text of any length when that is what the column holds, or on a bind, which may free a large earlier value. They, [step], [reset],
 * [finalizeStatement], [prepare] and everything that may read, write or wait for a lock is an ordinary call.
 */
object SQLiteNative {
    init {
        NativeLibraryLoader.load()
    }

    @JvmStatic external fun version(): String

    @JvmStatic external fun errorString(code: Int): String

    /** Writes the connection to `out[0]`, also after an error (0 when memory is short): read [errorMessage], then [close] it. */
    @JvmStatic external fun open(path: String, flags: Int, tracksChanges: Boolean, out: LongArray): Int

    /** After anything but 0 the connection is still open. */
    @JvmStatic external fun close(connection: Long): Int

    @JvmStatic external fun errorMessage(connection: Long): String

    @JvmStatic external fun busyTimeout(connection: Long, milliseconds: Int)

    /** A [close] then neither writes the write-ahead log into the database nor deletes it. */
    @JvmStatic external fun keepLog(connection: Long)

    /**
     * For a file that a stranger made, before its first statement: no trigger, no view and no unsafe function of its schema runs, nothing can write to
     * its inner tables, and a value or row of more than [longest] bytes is an error, as is a statement of its schema of more than [longestSQL]. After
     * [turns] times a hundred steps a statement ends with SQLITE_INTERRUPT, unless [allowTime] comes before.
     */
    @JvmStatic external fun distrust(connection: Long, longest: Int, longestSQL: Int, turns: Int): Int

    /** From now on such a connection may work for this long on the calling thread. Then its statements end with SQLITE_INTERRUPT. */
    @JvmStatic external fun allowTime(connection: Long, nanoseconds: Long)

    @JvmStatic external fun interrupt(connection: Long)

    @FastNative @JvmStatic external fun changes(connection: Long): Int

    @FastNative @JvmStatic external fun totalChanges(connection: Long): Int

    @FastNative @JvmStatic external fun lastInsertRowID(connection: Long): Long

    @JvmStatic external fun checkpoint(connection: Long, mode: Int): Int

    @JvmStatic external fun releaseMemory(connection: Long)

    /** The memory of the connection's page cache. */
    @JvmStatic external fun cacheBytes(connection: Long): Long

    /** Names the table of a slot (0 to 63), or frees the slot with null, and forgets the slot's changes. */
    @JvmStatic external fun setObservedTable(connection: Long, slot: Int, name: String?): Int

    /** Bit n: the table of slot n changed since the last call. */
    @FastNative @JvmStatic external fun takeDirty(connection: Long): Long

    @JvmStatic external fun createFunction(
        connection: Long, name: String, argumentCount: Int, isDeterministic: Boolean, function: NativeFunction,
    ): Int

    @JvmStatic external fun setTrace(connection: Long, trace: NativeTrace?)

    /**
     * Compiles the first statement at [offset] of [sql] (UTF-8). `out`: the statement (0 when there is none), the offset
     * after it, and what the statement does ([StatementTraits]).
     */
    @JvmStatic external fun prepare(connection: Long, sql: ByteArray, offset: Int, isPersistent: Boolean, out: LongArray): Int

    @JvmStatic external fun finalizeStatement(statement: Long)

    @JvmStatic external fun step(connection: Long, statement: Long): Int

    /**
     * After a step that failed, that step's error once more. After a row, an error of its own: a statement that writes and
     * was stopped on a row commits here.
     */
    @JvmStatic external fun reset(connection: Long, statement: Long): Int

    @JvmStatic external fun isBusy(statement: Long): Boolean

    @JvmStatic external fun isReadOnly(statement: Long): Boolean

    @JvmStatic external fun parameterCount(statement: Long): Int

    /** With its `:`, `@`, `$` or `?`; null for a plain `?`. The first index is 1. */
    @JvmStatic external fun parameterName(statement: Long, index: Int): String?

    @JvmStatic external fun bindNull(statement: Long, index: Int): Int

    @JvmStatic external fun bindLong(statement: Long, index: Int, value: Long): Int

    @JvmStatic external fun bindDouble(statement: Long, index: Int, value: Double): Int

    @JvmStatic external fun bindText(statement: Long, index: Int, value: String): Int

    @JvmStatic external fun bindBlob(statement: Long, index: Int, value: ByteArray): Int

    @FastNative @JvmStatic external fun columnCount(statement: Long): Int

    @JvmStatic external fun columnName(statement: Long, column: Int): String?

    @FastNative @JvmStatic external fun columnType(statement: Long, column: Int): Int

    @JvmStatic external fun columnLong(statement: Long, column: Int): Long

    @JvmStatic external fun columnDouble(statement: Long, column: Int): Double

    @JvmStatic external fun columnText(statement: Long, column: Int): String?

    @JvmStatic external fun columnBlob(statement: Long, column: Int): ByteArray?
}

/** A scalar SQL function. Arguments and result: null, `Long`, `Double`, `String` or `ByteArray`. */
fun interface NativeFunction {
    /** Never throws: an error is a [NativeFailure] as the result. */
    fun call(arguments: Array<Any?>): Any?
}

/** What a function returns to make its statement fail. */
class NativeFailure(@JvmField val code: Int, @JvmField val message: String?)

/** Hears every statement as it starts: its text, and the text with its values. For tests. */
fun interface NativeTrace {
    fun statement(sql: String, expandedSQL: String)
}

/** Reads what `step` and `reset` return when no row is waiting. */
object EndedResult {
    fun code(result: Int): Int = result and 0xFFFFFF

    /** Whether the connection is outside any transaction. */
    fun isAutocommit(result: Int): Boolean = result and (1 shl 24) != 0

    /** How a transaction ended since the last result: 0 none did, 1 commit, 2 rollback. */
    fun transactionEnd(result: Int): Int = result ushr 25
}

/** Bits that `prepare` reports. They depend on the text of the statement only. */
object StatementTraits {
    const val INVALIDATES_SCHEMA = 1
    const val BEGINS = 2
    const val COMMITS = 4
    const val ROLLS_BACK = 8
    const val IS_QUERY_ONLY_PRAGMA = 16
}
