package com.plainbrowser.core.messagescore

/** The derived ids of protocol 4. */
object Identifiers {
    /**
     * A conversation of two: `SHA-256(label("plain.dm.v1") || min(a, b) || max(a, b))[0:16]` with the version 8 and the variant of a UUID. Two
     * people who open one at the same moment get the same id.
     */
    fun dmConversationID(a: ID16, b: ID16): ID16 {
        val hash = first16(ByteWriter().apply { label("plain.dm.v1"); id(minOf(a, b)); id(maxOf(a, b)) })
        return ID16(hash.hi and 0xF000uL.inv() or 0x8000uL, hash.lo and LOW_62 or VARIANT)
    }

    /** `SHA-256(label("plain.prekeyid.v1") || prekey_pub)[0:16]`. */
    fun prekeyID(prekey: Bytes32): ID16 = first16(ByteWriter().apply { label("plain.prekeyid.v1"); b32(prekey) })

    private fun first16(input: ByteWriter): ID16 = ByteReader(Crypto.sha256(input.data).raw).id()

    /** A new message id: a UUIDv7 of the time that the caller gives. */
    fun makeClientID(nowMs: ULong): ID16 = clientID(nowMs, secureRandom.nextInt(), secureRandom.nextLong().toULong())

    /** 48 bits of milliseconds, version 7, 12 bits of [randomA], the variant, 62 bits of [randomB]. */
    fun clientID(timestampMs: ULong, randomA: Int, randomB: ULong): ID16 =
        ID16(timestampMs shl 16 or 0x7000uL or (randomA and 0xFFF).toULong(), randomB and LOW_62 or VARIANT)

    /** The time inside a UUIDv7; null for an id of another version or variant. */
    fun clientIDTimestamp(id: ID16): ULong? =
        if (id.hi shr 12 and 0xFuL == 7uL && id.lo and LOW_62.inv() == VARIANT) id.hi shr 16 else null

    private const val LOW_62 = 0x3FFF_FFFF_FFFF_FFFFuL
    private const val VARIANT = 0x8000_0000_0000_0000uL
}
