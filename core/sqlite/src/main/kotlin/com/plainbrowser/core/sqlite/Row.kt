package com.plainbrowser.core.sqlite

/**
 * One row, borrowed: it is valid until its cursor moves, or until the block that received it returns. [copy] keeps it.
 *
 * A row read by column converts as SQLite does (text 'abc' reads as the number 0). A copy converts
 * only what iOS converts ([DatabaseType]), and refuses the rest with [ResultCode.MISMATCH].
 */
interface Row {
    val columnCount: Int

    fun columnName(column: Int): String

    fun type(column: Int): ColumnType

    fun isNull(column: Int): Boolean = type(column) == ColumnType.NULL

    /** 0 for NULL. */
    fun long(column: Int): Long

    /** 0 for NULL. */
    fun double(column: Int): Double

    fun text(column: Int): String?

    fun blob(column: Int): ByteArray?

    fun value(column: Int): DatabaseValue = when (type(column)) {
        ColumnType.INTEGER -> DatabaseValue.Integer(long(column))
        ColumnType.REAL -> DatabaseValue.Real(double(column))
        ColumnType.TEXT -> DatabaseValue.Text(text(column).orEmpty())
        ColumnType.BLOB -> DatabaseValue.Blob(blob(column) ?: ByteArray(0))
        ColumnType.NULL -> DatabaseValue.Null
    }
}

fun Row.longOrNull(column: Int): Long? = if (isNull(column)) null else long(column)

fun Row.doubleOrNull(column: Int): Double? = if (isNull(column)) null else double(column)

val Row.columnNames: List<String> get() = List(columnCount, ::columnName)

/** The first column with this name, in any case, or -1. */
fun Row.index(name: String): Int = (0 until columnCount).firstOrNull { columnName(it).equals(name, ignoreCase = true) } ?: -1
