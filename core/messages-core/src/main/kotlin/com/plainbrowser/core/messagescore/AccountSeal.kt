package com.plainbrowser.core.messagescore

/** What came of opening something that the account keeps on the server. The server can give anything back, so nothing of it is an exception. */
sealed interface AccountOpened<out T : Any> {
    class Read<T : Any>(val value: T) : AccountOpened<T> {
        override fun toString() = "Read"
    }

    /** Sealed under an account key that this device does not hold: the key was replaced (protocol 6). */
    data object OtherKey : AccountOpened<Nothing>

    /** Written by a newer Plain. It is left alone. */
    data object NewerVersion : AccountOpened<Nothing>

    data object Unreadable : AccountOpened<Nothing>
}

/**
 * The form that everything has which the server keeps for an account (protocol 9A to 9C): `u8 1 || key_id || nonce || ciphertext || tag` with
 * ChaCha20-Poly1305. Every key is derived from the account key under a label of its own, so only the account's devices open it.
 */
internal object AccountSeal {
    const val VERSION = 1
    private const val NONCE_SIZE = 12

    /** The version, the key id, the nonce and the tag. */
    const val MIN_BYTES = 1 + ID16.SIZE + NONCE_SIZE + 16

    /** Which account key it is: `SHA-256(label || account_key)[0:16]`. */
    fun keyID(label: String, accountKey: Bytes32): ID16 =
        ByteReader(Crypto.sha256(ByteWriter(64).apply { label(label); b32(accountKey) }.data).raw).id()

    fun key(label: String, accountKey: AccountKey, account: ID16): Secret =
        Crypto.derive(accountKey, account.bytes, ByteWriter(32).apply { label(label) }.data)

    /** What the blob is bound to: its purpose, whose it is, for a record of the history its id, and the key. */
    fun aad(label: String, account: ID16, record: ID16?, keyID: ID16): ByteArray = ByteWriter(96).apply {
        label(label)
        id(account)
        record?.let(::id)
        id(keyID)
        u8(VERSION)
    }.data

    /** Seals [plain] with a new nonce, and clears it. */
    fun seal(plain: ByteArray, key: Secret, keyID: ID16, aad: ByteArray): ByteArray =
        try {
            val nonce = ByteArray(NONCE_SIZE).also(secureRandom::nextBytes)
            ByteWriter(MIN_BYTES + plain.size).apply {
                u8(VERSION)
                id(keyID)
                bytes(nonce)
                bytes(Crypto.sealBox(key, nonce, aad, plain))
            }.data
        } finally {
            plain.fill(0)
        }

    /**
     * Lends the plaintext to [read], which refuses it with null or with a [MessagesRefusal], and clears it. A [key] that is cleared is a mistake of
     * the caller whatever the [blob] is.
     */
    fun <T : Any> open(blob: ByteArray, key: Secret, keyID: ID16, aad: ByteArray, maxBytes: Int, read: (ByteArray) -> T?): AccountOpened<T> {
        key.read { }
        if (blob.isEmpty()) return AccountOpened.Unreadable
        val r = ByteReader(blob)
        val version = r.u8()
        if (version > VERSION) return AccountOpened.NewerVersion
        if (version != VERSION || blob.size !in MIN_BYTES..maxBytes) return AccountOpened.Unreadable
        if (r.id() != keyID) return AccountOpened.OtherKey
        val plain = Crypto.openBox(key, r.bytes(NONCE_SIZE), aad, r.bytes(r.remaining)) ?: return AccountOpened.Unreadable
        return try {
            read(plain)?.let { AccountOpened.Read(it) } ?: AccountOpened.Unreadable
        } catch (_: MessagesRefusal) {
            AccountOpened.Unreadable
        } finally {
            plain.fill(0)
        }
    }

    /** [size], or as much more as makes it a multiple of [padding]. */
    fun padded(size: Long, padding: Int): Long = (size + padding - 1) / padding * padding
}

/** Everything that is left has to be zero: the padding hides a length and nothing else. */
internal fun ByteReader.padding() {
    if (bytes(remaining).any { it != 0.toByte() }) throw CanonicalException(CanonicalError.TrailingBytes)
}
