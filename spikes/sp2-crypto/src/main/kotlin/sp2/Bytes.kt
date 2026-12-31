package sp2

import java.security.MessageDigest

/** Raw bytes with the equality of a value. For public values: ids, public keys, hashes. */
class Bytes(raw: ByteArray) {
    private val value = raw.clone()
    val raw: ByteArray get() = value.clone()
    val size: Int get() = value.size
    val hex: String get() = value.toHex()

    override fun equals(other: Any?) = other is Bytes && MessageDigest.isEqual(value, other.value)
    override fun hashCode() = value.contentHashCode()
    override fun toString() = hex
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

fun sha256(data: ByteArray): Bytes = Bytes(MessageDigest.getInstance("SHA-256").digest(data))

/** Why canonical bytes were refused. The callers turn it into their own reason. */
class CanonicalException(message: String) : Exception(message)

/** The encoding primitives of protocol 3: big-endian integers, raw ids and keys, `label(s)`. */
class ByteWriter private constructor(private val buffer: java.nio.ByteBuffer) {
    constructor(capacity: Int) : this(java.nio.ByteBuffer.allocate(capacity))

    /** Writes into an array of the caller and makes no other. The caller clears it. */
    constructor(into: ByteArray) : this(java.nio.ByteBuffer.wrap(into))

    fun u8(v: Int) = apply { require(v in 0..255); buffer.put(v.toByte()) }
    fun u32(v: Int) = apply { buffer.putInt(v) }
    fun u64(v: ULong) = apply { buffer.putLong(v.toLong()) }
    fun id(v: Bytes) = apply { require(v.size == 16); buffer.put(v.raw) }
    fun b32(v: Bytes) = apply { require(v.size == 32); buffer.put(v.raw) }
    fun secret(v: Secret) = apply { v.read { buffer.put(it) } }
    fun bytes(v: ByteArray) = apply { buffer.put(v) }
    fun label(s: String) = apply {
        require(s.length < 256 && s.all { it.code < 0x80 })
        u8(s.length).bytes(s.toByteArray(Charsets.US_ASCII))
    }

    /** A copy of what was written. For public bytes. */
    fun done(): ByteArray = buffer.array().copyOf(buffer.position())

    /** The caller's array has to be full. */
    fun full() = check(!buffer.hasRemaining()) { "${buffer.remaining()} bytes were not written" }
}

/** Reads the same primitives. Every read checks what is left. */
class ByteReader(private val data: ByteArray) {
    var offset = 0
        private set
    val remaining: Int get() = data.size - offset

    fun bytes(n: Int): ByteArray {
        if (n < 0 || n > remaining) throw CanonicalException("truncated")
        return data.copyOfRange(offset, offset + n).also { offset += n }
    }

    private fun be(width: Int): ULong = bytes(width).fold(0uL) { v, b -> (v shl 8) or b.toUByte().toULong() }
    fun u8(): Int = be(1).toInt()
    fun u32(): UInt = be(4).toUInt()
    fun u64(): ULong = be(8)
    fun id(): Bytes = Bytes(bytes(16))
    fun b32(): Bytes = Bytes(bytes(32))
    fun secret(): Secret = Secret.owning(bytes(Secret.SIZE))
    fun finish() { if (remaining != 0) throw CanonicalException("trailing bytes") }
}

/**
 * Base64url without padding, and only the one spelling of each byte string (Base64URL in the pinned Bytes.swift). It is used for a
 * code with a secret in it, so every array made here is cleared, apart from the result. A `String` cannot be cleared.
 */
object Base64Url {
    fun encode(data: ByteArray): String {
        val text = spell(data)
        return String(text, Charsets.ISO_8859_1).also { text.fill(0) }
    }

    fun decode(s: String): ByteArray? {
        if (!s.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' } || s.length % 4 == 1) return null
        val text = ByteArray(s.length) { s[it].code.toByte() }
        val raw = ByteArray(s.length / 4 * 3 + maxOf(0, s.length % 4 - 1))
        java.util.Base64.getUrlDecoder().decode(text, raw)
        val again = spell(raw)
        val one = again.contentEquals(text)
        text.fill(0)
        again.fill(0)
        if (!one) raw.fill(0)
        return raw.takeIf { one }
    }

    private fun spell(data: ByteArray): ByteArray = java.util.Base64.getUrlEncoder().withoutPadding().encode(data)
}
