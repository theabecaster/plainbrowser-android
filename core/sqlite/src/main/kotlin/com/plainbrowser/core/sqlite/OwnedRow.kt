package com.plainbrowser.core.sqlite

/** A copy of a row, valid for good. It converts as iOS's owned rows do ([DatabaseType]), and refuses the rest. */
private class OwnedRow(private val names: List<String>, private val values: List<DatabaseValue>) : Row {
    override val columnCount: Int get() = values.size

    override fun columnName(column: Int) = names[column]

    override fun type(column: Int) = when (values[column]) {
        is DatabaseValue.Integer -> ColumnType.INTEGER
        is DatabaseValue.Real -> ColumnType.REAL
        is DatabaseValue.Text -> ColumnType.TEXT
        is DatabaseValue.Blob -> ColumnType.BLOB
        DatabaseValue.Null -> ColumnType.NULL
    }

    override fun value(column: Int) = values[column]

    override fun long(column: Int) = decodeOrNull(DatabaseType.long, column) ?: 0

    override fun double(column: Int) = decodeOrNull(DatabaseType.double, column) ?: 0.0

    override fun text(column: Int) = decodeOrNull(DatabaseType.text, column)

    override fun blob(column: Int) = decodeOrNull(DatabaseType.blob, column)
}

/** A copy that stays when the cursor moves on. */
fun Row.copy(): Row = this as? OwnedRow ?: OwnedRow(columnNames, List(columnCount, ::value))
