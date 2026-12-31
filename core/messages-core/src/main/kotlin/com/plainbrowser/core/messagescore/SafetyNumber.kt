package com.plainbrowser.core.messagescore

/** The number two people compare, and the fingerprint in a Passport code (protocol 13). */
object SafetyNumber {
    /**
     * One side's 30 digits: `SHA-512(label("plain.safety.v1") || account_id || account_key)`, of whose first 30 bytes every 5 are a
     * big-endian number, and its last 5 digits are shown.
     */
    fun fingerprint(account: ID16, accountKey: Bytes32): String {
        val digest = ByteReader(Crypto.sha512(ByteWriter().apply { label("plain.safety.v1"); id(account); b32(accountKey) }.data))
        return buildString {
            repeat(6) {
                val number = digest.bytes(5).fold(0L) { sum, byte -> sum shl 8 or (byte.toLong() and 0xFF) }
                append((number % 100_000).toString().padStart(5, '0'))
            }
        }
    }

    /** 60 digits: the two fingerprints in the order of the account ids, so that both people see one number. */
    fun number(accountA: ID16, keyA: Bytes32, accountB: ID16, keyB: Bytes32): String {
        val a = fingerprint(accountA, keyA)
        val b = fingerprint(accountB, keyB)
        return if (accountA < accountB) a + b else b + a
    }

    /** `#k=` of a Passport link: base64url of `SHA-256(label("plain.keyfp.v1") || account_key)[0:16]`. */
    fun codeFingerprint(accountKey: Bytes32): String =
        Base64URL.encode(Crypto.sha256(ByteWriter().apply { label("plain.keyfp.v1"); b32(accountKey) }.data).raw.copyOf(16))
}
