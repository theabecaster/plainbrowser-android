package com.plainbrowser.core.sqlite

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.util.UUID
import kotlin.time.Instant

/**
 * A type that a column is read as, with the rules of iOS (its `DatabaseValueConvertible` and `StatementColumnDecodable`).
 * [DatabaseValue.of] is the way back.
 */
class DatabaseType<T : Any> private constructor(
    internal val name: String,
    /** Under a cursor, never for NULL: SQLite converts, so the text 'abc' is the number 0 and a number has a text. */
    internal val fromColumn: (Row, Int) -> T?,
    /** From a copied row: only between the storage classes that iOS converts. Null when it does not convert. */
    internal val fromValue: (DatabaseValue) -> T?,
) {
    companion object {
        /** A real is cut toward zero. */
        val long = DatabaseType("Long", Row::long, ::longFrom)

        /** As [long], and refused when it does not fit. */
        val int = DatabaseType("Int", { row, column -> exactInt(row.long(column)) }, { value -> longFrom(value)?.let(::exactInt) })
        val double = DatabaseType("Double", Row::double, ::doubleFrom)
        val boolean = DatabaseType(
            "Boolean",
            { row, column -> row.long(column) != 0L },
            { value ->
                when (value) {
                    is DatabaseValue.Integer -> value.value != 0L
                    is DatabaseValue.Real -> value.value != 0.0
                    else -> null
                }
            },
        )
        val text = DatabaseType("String", Row::text, ::textFrom)
        val blob = DatabaseType("ByteArray", Row::blob) { value ->
            when (value) {
                is DatabaseValue.Blob -> value.bytes
                is DatabaseValue.Text -> value.value.encodeToByteArray()
                else -> null
            }
        }

        /** Text as [DatabaseValue.of] writes it and some shorter forms, or a number: the seconds since 1970. */
        val instant = DatabaseType("Instant", ::instantAt) { value ->
            textFrom(value)?.let(DateCoding::instant) ?: doubleFrom(value)?.let(DateCoding::fromSeconds)
        }

        /** Text of 36 characters in any case, or 16 bytes. */
        val uuid = DatabaseType("UUID", { row, column -> uuidFrom(row.value(column)) }, ::uuidFrom)

        private fun exactInt(value: Long): Int? = value.toInt().takeIf { it.toLong() == value }

        private fun longFrom(value: DatabaseValue): Long? = when (value) {
            is DatabaseValue.Integer -> value.value
            // 2^63 itself is out of range.
            is DatabaseValue.Real -> value.value.takeIf { it >= -TWO_TO_63 && it < TWO_TO_63 }?.toLong()
            else -> null
        }

        private fun doubleFrom(value: DatabaseValue): Double? = when (value) {
            is DatabaseValue.Integer -> value.value.toDouble()
            is DatabaseValue.Real -> value.value
            else -> null
        }

        /** The bytes of a blob only when they are UTF-8. */
        private fun textFrom(value: DatabaseValue): String? = when (value) {
            is DatabaseValue.Text -> value.value
            is DatabaseValue.Blob -> try {
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(value.bytes)).toString()
            } catch (_: CharacterCodingException) {
                null
            }
            else -> null
        }

        private fun instantAt(row: Row, column: Int): Instant? = when (row.type(column)) {
            ColumnType.INTEGER, ColumnType.REAL -> DateCoding.fromSeconds(row.double(column))
            ColumnType.TEXT -> row.text(column)?.let(DateCoding::instant)
            else -> null
        }

        private fun uuidFrom(value: DatabaseValue): UUID? = when (value) {
            is DatabaseValue.Text -> value.value.takeIf(uuidText::matches)?.let(UUID::fromString)
            is DatabaseValue.Blob -> value.bytes.takeIf { it.size == 16 }?.let(ByteBuffer::wrap)?.let { UUID(it.getLong(), it.getLong()) }
            else -> null
        }

        /** `UUID.fromString` reads shorter forms too. */
        private val uuidText = Regex("[0-9A-Fa-f]{8}(-[0-9A-Fa-f]{4}){3}-[0-9A-Fa-f]{12}")

        internal const val TWO_TO_63 = 9.223372036854775808E18
    }
}

/** Fails with [ResultCode.MISMATCH] on NULL and on a value that does not convert. */
fun <T : Any> Row.decode(type: DatabaseType<T>, column: Int): T =
    decodeOrNull(type, column) ?: throw DatabaseException(ResultCode.MISMATCH, "column $column is NULL, not a ${type.name}")

/** Null for NULL. Fails with [ResultCode.MISMATCH] on a value that does not convert. */
fun <T : Any> Row.decodeOrNull(type: DatabaseType<T>, column: Int): T? {
    val stored = type(column)
    if (stored == ColumnType.NULL) return null
    return (if (this is RowCursor) type.fromColumn(this, column) else type.fromValue(value(column)))
        ?: throw DatabaseException(ResultCode.MISMATCH, "column $column is $stored and does not convert to a ${type.name}")
}
