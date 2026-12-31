package com.plainbrowser.core.storage

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.util.UUID
import kotlin.time.Instant

// The form of what Plain's own small files hold: the number of the form, then the values one after another, each text and list with its length.

/** The file is of a later Plain. It may be read again by that one, so it is not damaged. */
internal class NewerFormException : Exception()

internal class ByteWriter(private val form: Int) {
    private val bytes = ByteArrayOutputStream()
    private val out = DataOutputStream(bytes)

    init {
        int(form)
    }

    fun int(value: Int) = out.writeInt(value)
    fun long(value: Long) = out.writeLong(value)
    fun double(value: Double) = out.writeDouble(value)
    fun flag(value: Boolean) = out.writeBoolean(value)

    fun bytes(value: ByteArray) {
        int(value.size)
        out.write(value)
    }

    fun text(value: String) = bytes(value.encodeToByteArray())

    fun id(value: UUID) {
        long(value.mostSignificantBits)
        long(value.leastSignificantBits)
    }

    fun time(value: Instant) {
        long(value.epochSeconds)
        int(value.nanosecondsOfSecond)
    }

    fun <T : Any> optional(value: T?, write: (T) -> Unit) {
        flag(value != null)
        if (value != null) write(value)
    }

    fun <T> list(values: Collection<T>, write: (T) -> Unit) {
        int(values.size)
        values.forEach(write)
    }

    fun toByteArray(): ByteArray = bytes.toByteArray()
}

internal class ByteReader private constructor(private val content: ByteArray) {
    private val data = DataInputStream(ByteArrayInputStream(content))

    fun int() = data.readInt()
    fun long() = data.readLong()
    fun double() = data.readDouble()
    fun flag() = when (data.readUnsignedByte()) {
        0 -> false
        1 -> true
        else -> throw IllegalArgumentException("neither yes nor no")
    }

    fun bytes(): ByteArray = ByteArray(size()).also(data::readFully)
    fun text() = bytes().decodeToString(throwOnInvalidSequence = true)
    fun id() = UUID(long(), long())
    fun time() = Instant.fromEpochSeconds(long(), int())
    fun <T : Any> optional(read: () -> T): T? = if (flag()) read() else null
    fun <T> list(read: () -> T): List<T> = List(size()) { read() }

    /** No list and no text is longer than what is left: a damaged length must not ask for memory. */
    private fun size() = int().also { require(it in 0..data.available()) }

    companion object {
        /** What [read] makes of [content]; null when it is damaged. Throws [NewerFormException] for a form above [form]. */
        fun <T : Any> read(content: ByteArray, form: Int, read: ByteReader.() -> T): T? {
            val reader = ByteReader(content)
            return try {
                val found = reader.int()
                if (found > form) throw NewerFormException()
                require(found == form)
                reader.read().also { require(reader.data.available() == 0) }
            } catch (_: EOFException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: CharacterCodingException) {
                null
            }
        }
    }
}
