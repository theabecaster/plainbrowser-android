package com.plainbrowser.core.sqlite

import com.plainbrowser.core.signposts.CodedError
import com.plainbrowser.core.signposts.ErrorDomain
import com.plainbrowser.core.sqlitenative.SQLiteNative

/** SQLite's primary result codes that Plain names. */
object ResultCode {
    const val OK = 0
    const val ERROR = 1
    const val ABORT = 4
    const val BUSY = 5
    const val LOCKED = 6
    const val NOMEM = 7
    const val READONLY = 8
    const val INTERRUPT = 9
    const val IOERR = 10
    const val CORRUPT = 11
    const val FULL = 13
    const val CANTOPEN = 14
    const val TOOBIG = 18
    const val CONSTRAINT = 19
    const val MISMATCH = 20
    const val MISUSE = 21
    const val NOTADB = 26
    const val ROW = 100
    const val DONE = 101
}

/** What an error means to a caller, from its result code. */
enum class DatabaseErrorKind {
    /** Another connection holds a lock. Trying again later can work. */
    BUSY,

    /** No space is left. The data that was there is safe. */
    DISK_FULL,

    /** The file is damaged, or it is not a database. */
    CORRUPT,

    /** A unique key, a foreign key, NOT NULL or CHECK. [DatabaseException.extendedResultCode] tells which. */
    CONSTRAINT,

    /** The file cannot be opened, read or written. */
    INPUT_OUTPUT,

    /** A write on a connection that only reads. */
    READ_ONLY,

    OUT_OF_MEMORY,

    /** The database was closed before the operation began. */
    CLOSED,

    /** The SQL, its arguments or a value that does not convert: a fault in the caller. */
    INVALID,
}

/**
 * An SQLite error, or a misuse of this layer reported with an SQLite result code. The twin of iOS's `DatabaseError`.
 *
 * Its message and its text can go to a log: they hold the code and fixed words. [sql] and [detail] can not.
 */
class DatabaseException(
    /** With SQLite's detail in the upper bits: 1555 and 787 are both [ResultCode.CONSTRAINT]. */
    val extendedResultCode: Int,
    /** Fixed words, never a value or SQL. Without them, SQLite's own for the code. */
    message: String? = null,
    /** The statement that failed. Bound values are not in it, but literals are. */
    val sql: String? = null,
    /** SQLite's words for this one failure, or a [DatabaseFunction]'s. They can quote SQL and values. */
    val detail: String? = null,
) : Exception(message ?: SQLiteNative.errorString(extendedResultCode)), CodedError {
    override val domain: ErrorDomain get() = ErrorDomain.sqlite
    override val code: Int get() = extendedResultCode

    /** What a failing [DatabaseFunction] throws. The statement's own exception has the message as its [detail]. */
    constructor(message: String) : this(ResultCode.ERROR, message)

    private var isOfClosedDatabase = false

    /** The primary result code. */
    val resultCode: Int get() = extendedResultCode and 0xFF

    val kind: DatabaseErrorKind
        get() = if (isOfClosedDatabase) DatabaseErrorKind.CLOSED else when (resultCode) {
            ResultCode.BUSY, ResultCode.LOCKED -> DatabaseErrorKind.BUSY
            ResultCode.FULL -> DatabaseErrorKind.DISK_FULL
            ResultCode.CORRUPT, ResultCode.NOTADB -> DatabaseErrorKind.CORRUPT
            ResultCode.CONSTRAINT -> DatabaseErrorKind.CONSTRAINT
            ResultCode.IOERR, ResultCode.CANTOPEN -> DatabaseErrorKind.INPUT_OUTPUT
            ResultCode.READONLY -> DatabaseErrorKind.READ_ONLY
            ResultCode.NOMEM -> DatabaseErrorKind.OUT_OF_MEMORY
            else -> DatabaseErrorKind.INVALID
        }

    override fun toString(): String = "SQLite error $extendedResultCode: $message"

    internal companion object {
        fun closed() = DatabaseException(ResultCode.MISUSE, "Connection is closed").also { it.isOfClosedDatabase = true }

        /** C ends a text at a NUL, so the rest of it would be lost without a word. [what] is for the message. */
        fun refuseNUL(text: String, what: String) {
            if ('\u0000' in text) throw DatabaseException(ResultCode.MISUSE, "a NUL in $what")
        }
    }
}
