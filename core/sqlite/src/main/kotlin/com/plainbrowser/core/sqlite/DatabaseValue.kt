package com.plainbrowser.core.sqlite

import java.nio.ByteBuffer
import java.util.UUID
import kotlin.time.Instant

/** One value as SQLite stores it. */
sealed interface DatabaseValue {
    data object Null : DatabaseValue

    data class Integer(val value: Long) : DatabaseValue

    /** Equal by its bits, as `Double.equals` compares. */
    data class Real(val value: Double) : DatabaseValue

    data class Text(val value: String) : DatabaseValue

    class Blob(val bytes: ByteArray) : DatabaseValue {
        override fun equals(other: Any?) = other is Blob && bytes.contentEquals(other.bytes)

        override fun hashCode() = bytes.contentHashCode()

        override fun toString() = "Blob(${bytes.size} bytes)"
    }

    companion object {
        /**
         * From null, `Boolean`, `Int`, `Long`, `Double`, `String`, `ByteArray`, an `Instant` (text, to the millisecond, in UTC), a
         * `UUID` (16 bytes) or a [DatabaseValue]. Plain's tables keep ids as text in upper case: there, bind that text.
         */
        fun of(value: Any?): DatabaseValue = when (value) {
            null -> Null
            is DatabaseValue -> value
            is Long -> Integer(value)
            is Int -> Integer(value.toLong())
            is Boolean -> Integer(if (value) 1 else 0)
            is Double -> Real(value)
            is String -> Text(value)
            is ByteArray -> Blob(value)
            is Instant -> Text(DateCoding.text(value))
            is UUID -> Blob(ByteBuffer.allocate(16).putLong(value.mostSignificantBits).putLong(value.leastSignificantBits).array())
            else -> throw IllegalArgumentException("SQLite cannot hold a ${value::class}")
        }
    }
}

/** SQLite's types, as `sqlite3_column_type` numbers them. */
enum class ColumnType {
    INTEGER, REAL, TEXT, BLOB, NULL;

    internal companion object {
        private val all = entries

        fun of(code: Int) = all[code - 1]
    }
}
