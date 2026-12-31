package com.plainbrowser.core.messagescore

import java.io.ByteArrayOutputStream
import java.security.SecureRandom

/**
 * `id` of the protocol: 16 raw bytes, of an account, device, conversation, message or prekey. Ordered as bytes without a sign, which is how
 * every sorted list of the protocol is ordered.
 */
data class ID16(val hi: ULong, val lo: ULong) : Comparable<ID16> {
    val bytes: ByteArray get() = ByteWriter(SIZE).also { it.id(this) }.data
    val hex: String get() = Hex.encode(bytes)

    /** Small letters with hyphens, the only form of an id in JSON. */
    val uuidString: String
        get() = hex.let { "${it.substring(0, 8)}-${it.substring(8, 12)}-${it.substring(12, 16)}-${it.substring(16, 20)}-${it.substring(20)}" }

    override fun compareTo(other: ID16): Int = if (hi != other.hi) hi.compareTo(other.hi) else lo.compareTo(other.lo)
    override fun toString() = uuidString

    companion object {
        const val SIZE = 16
        val zero = ID16(0u, 0u)

        /** Null unless there are 16 bytes. */
        fun of(bytes: ByteArray): ID16? = if (bytes.size == SIZE) ByteReader(bytes).id() else null

        /** Reads [uuidString] and no other form: `UUID.fromString` takes capitals and missing zeros. */
        fun parse(text: String): ID16? {
            if (text.length != 36) return null
            for (at in text.indices) {
                val c = text[at]
                val fits = if (at == 8 || at == 13 || at == 18 || at == 23) c == '-' else c in '0'..'9' || c in 'a'..'f'
                if (!fits) return null
            }
            return Hex.decode(text.replace("-", ""))?.let(::of)
        }

        fun random(): ID16 = ID16(secureRandom.nextLong().toULong(), secureRandom.nextLong().toULong())
    }
}

/** The system's generator, for everything here that must not be guessed. */
internal val secureRandom = SecureRandom()

/**
 * `key` and `hash` of the protocol: 32 raw bytes that are no secret, a public key or a SHA-256. It is not printed, so that a key in the wrong
 * place does not reach a log; who wants its text asks for [hex].
 */
class Bytes32 private constructor(private val value: ByteArray) {
    val raw: ByteArray get() = value.clone()
    val hex: String get() = Hex.encode(value)
    val isZero: Boolean get() = value.all { it == 0.toByte() }

    override fun equals(other: Any?) = other is Bytes32 && value.contentEquals(other.value)
    override fun hashCode() = value.contentHashCode()
    override fun toString() = "Bytes32"

    companion object {
        const val SIZE = 32
        val zero = Bytes32(ByteArray(SIZE))

        /** Null unless there are 32 bytes. */
        fun of(bytes: ByteArray): Bytes32? = if (bytes.size == SIZE) Bytes32(bytes.clone()) else null
    }
}

object Hex {
    private const val DIGITS = "0123456789abcdef"

    fun encode(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (b in bytes) append(DIGITS[b.toInt() shr 4 and 15]).append(DIGITS[b.toInt() and 15])
    }

    /** Takes capitals too. Null when a character is no digit or one is missing. */
    fun decode(text: String): ByteArray? {
        if (text.length % 2 != 0 || !text.all { nibble(it) >= 0 }) return null
        return ByteArray(text.length / 2) { (nibble(text[it * 2]) shl 4 or nibble(text[it * 2 + 1])).toByte() }
    }

    /** -1 for anything but a digit of ASCII; `Character.digit` takes those of other scripts. */
    internal fun nibble(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }
}

/**
 * Writes the encoding of protocol 3: big-endian numbers of a fixed width, raw ids, keys, signatures and hashes, and labels. For public bytes:
 * the buffer grows and is not cleared.
 */
class ByteWriter(capacity: Int = 256) {
    private val out = ByteArrayOutputStream(capacity)
    val data: ByteArray get() = out.toByteArray()

    fun u8(value: Int) { require(value in 0..0xFF); out.write(value) }
    fun u16(value: Int) { require(value in 0..0xFFFF); bigEndian(value.toULong(), 2) }
    fun u32(value: UInt) = bigEndian(value.toULong(), 4)
    fun u64(value: ULong) = bigEndian(value, 8)
    fun id(value: ID16) { u64(value.hi); u64(value.lo) }
    fun b32(value: Bytes32) = bytes(value.raw)
    fun bytes(value: ByteArray) = out.write(value, 0, value.size)

    /** `label(s)`: its length in one byte, then ASCII. */
    fun label(text: String) {
        require(text.length < 256 && text.all { it.code < 0x80 }) { "a label is short ASCII" }
        u8(text.length)
        bytes(text.toByteArray(Charsets.US_ASCII))
    }

    private fun bigEndian(value: ULong, width: Int) {
        for (at in width - 1 downTo 0) out.write((value shr (at * 8)).toInt() and 0xFF)
    }
}

/**
 * Reads the same, strictly: every read checks what is left, [finish] refuses trailing bytes, and all refusals are [CanonicalException]. It
 * keeps [data], which nobody may change meanwhile.
 */
class ByteReader(private val data: ByteArray) {
    private var offset = 0
    val remaining: Int get() = data.size - offset

    fun u8(): Int = bigEndian(1).toInt()
    fun u16(): Int = bigEndian(2).toInt()
    fun u32(): UInt = bigEndian(4).toUInt()
    fun u64(): ULong = bigEndian(8)
    fun id(): ID16 { need(ID16.SIZE); return ID16(u64(), u64()) }
    fun b32(): Bytes32 = checkNotNull(Bytes32.of(bytes(Bytes32.SIZE)))

    fun bytes(count: Int): ByteArray {
        need(count)
        return data.copyOfRange(offset, offset + count).also { offset += count }
    }

    fun label(text: String) {
        if (!bytes(u8()).contentEquals(text.utf8())) throw CanonicalException(CanonicalError.BadLabel)
    }

    fun finish() {
        if (remaining != 0) throw CanonicalException(CanonicalError.TrailingBytes)
    }

    private fun need(count: Int) {
        if (count < 0 || remaining < count) throw CanonicalException(CanonicalError.Truncated)
    }

    private fun bigEndian(width: Int): ULong {
        need(width)
        var value = 0uL
        repeat(width) { value = value shl 8 or data[offset++].toUByte().toULong() }
        return value
    }
}
