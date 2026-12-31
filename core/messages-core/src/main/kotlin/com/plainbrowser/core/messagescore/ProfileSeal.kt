package com.plainbrowser.core.messagescore

import java.nio.ByteBuffer

/** The account's own name and photo. [name] is empty when there is none. */
data class AccountProfile(val name: String, val photo: Blob?, val updatedAt: ULong) {
    override fun toString() = "AccountProfile"
}

/** The account's own profile, sealed for the server (protocol 9A), so that every device of the account has it. */
object ProfileSeal {
    private const val FORMAT = 1
    private const val MAX_NAME_SCALARS = 64

    /** The largest photo of a profile: with the name and the padding it stays below the server's limit. */
    const val MAX_PHOTO_BYTES = 150_000

    internal fun keyID(accountKey: Bytes32): ID16 = AccountSeal.keyID("plain.profilekeyid.v1", accountKey)
    internal fun key(accountKey: AccountKey, account: ID16): Secret = AccountSeal.key("plain.profilekey.v1", accountKey, account)
    internal fun aad(account: ID16, keyID: ID16): ByteArray = AccountSeal.aad("plain.profile.v1", account, null, keyID)

    /**
     * The format, the JSON and the photo, each with its length, and zeros up to a multiple of 1,024. The name is cut to what [open] takes. Refuses
     * a photo that makes the blob larger than the server keeps.
     */
    internal fun plaintext(profile: AccountProfile): ByteArray {
        val name = MessageText.sanitized(profile.name).firstScalars(MAX_NAME_SCALARS)
        val json = objectOf("name" to jsonOf(name), "updated_at" to jsonOf(profile.updatedAt)).serialized()
        val photo = profile.photo?.bytes ?: ByteArray(0)
        try {
            val size = AccountSeal.padded(9L + json.size + photo.size, MessagesRules.profilePadding)
            if (size > MessagesRules.profileBlobMaxBytes - AccountSeal.MIN_BYTES) throw CanonicalException(CanonicalError.BadLength)
            return ByteArray(size.toInt()).also { ByteBuffer.wrap(it).put(FORMAT.toByte()).putInt(json.size).put(json).putInt(photo.size).put(photo) }
        } finally {
            json.fill(0)
            photo.fill(0)
        }
    }

    fun seal(profile: AccountProfile, accountKey: AccountKey, account: ID16): ByteArray {
        val keyID = keyID(accountKey.publicKey)
        // The key first: only the seal clears the plaintext.
        return key(accountKey, account).use { AccountSeal.seal(plaintext(profile), it, keyID, aad(account, keyID)) }
    }

    fun open(blob: ByteArray, accountKey: AccountKey, account: ID16): AccountOpened<AccountProfile> {
        val keyID = keyID(accountKey.publicKey)
        return key(accountKey, account).use { AccountSeal.open(blob, it, keyID, aad(account, keyID), MessagesRules.profileBlobMaxBytes, ::parse) }
    }

    private fun parse(plain: ByteArray): AccountProfile? {
        val r = ByteReader(plain)
        if (r.u8() != FORMAT) return null
        val json = r.bytes(r.u32().toInt())
        val photo = r.bytes(r.u32().toInt())
        r.padding()
        val value = StrictJSON.parse(json)
        if (plain.size % MessagesRules.profilePadding != 0 || value.hasOtherNumber) return null
        val o = JSONObjectReader(value)
        val name = MessageText.sanitized(o.string("name"))
        if (name.codePointCount(0, name.length) > MAX_NAME_SCALARS) return null
        return AccountProfile(name, if (photo.isEmpty()) null else Blob(photo), o.int("updated_at"))
    }
}
