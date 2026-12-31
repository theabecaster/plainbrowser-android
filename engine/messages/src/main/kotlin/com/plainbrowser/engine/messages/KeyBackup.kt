package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.Bytes32
import com.plainbrowser.core.messagescore.Crypto
import com.plainbrowser.core.messagescore.Hex
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.Secret
import java.io.IOException

/** Play services did not answer. It has no text and no cause. */
class BackupUnavailable : IOException()

/**
 * What outlives a reinstall and can go to the person's next phone: Google's Block Store, in `:google:credentials` (docs/plan/04, D3). Without Play services
 * it is empty and takes nothing. Every call that cannot be answered throws [BackupUnavailable],
 * and none returns before what it asked for has ended.
 */
interface KeyBackup {
    suspend fun entries(): Map<String, ByteArray>

    /** Whether a copy in the cloud would be encrypted from end to end. */
    suspend fun isCloudEncrypted(): Boolean

    /** In the place of an entry of that name. Without [toCloud] an earlier copy in the cloud goes too. */
    suspend fun store(name: String, content: ByteArray, toCloud: Boolean)

    /** Also when there is none. */
    suspend fun delete(name: String)
}

/** A build or a phone without Play services. */
object NoKeyBackup : KeyBackup {
    override suspend fun entries(): Map<String, ByteArray> = emptyMap()
    override suspend fun isCloudEncrypted() = false
    override suspend fun store(name: String, content: ByteArray, toCloud: Boolean) = throw BackupUnavailable()
    override suspend fun delete(name: String) {}
}

/** One account key as it stands there: form, origin, whether it was given to the cloud, account, public key, seed. */
internal class BackupEntry(val origin: SecretItem.Origin, val isInCloud: Boolean, val account: ID16, val key: Bytes32, val seed: ByteArray) {
    val name get() = name(account, key)
    val item get() = SecretItem.Account(origin, account, key)

    fun encoded(): ByteArray = byteArrayOf(FORM, origin.number.toByte(), if (isInCloud) 1 else 0) + account.bytes + key.raw + seed

    companion object {
        private const val FORM: Byte = 1
        private const val HEAD = 3
        private const val SIZE = HEAD + ID16.SIZE + Bytes32.SIZE + Secret.SIZE

        /** Says neither the account nor the key to who reads the names. */
        fun name(account: ID16, key: Bytes32) = "plain.account-key." + Hex.encode(Crypto.sha256(account.bytes + key.raw).raw.copyOf(16))

        /** Null for what is not ours, is damaged, or is of a later Plain. */
        fun read(name: String, content: ByteArray): BackupEntry? {
            if (content.size != SIZE || content[0] != FORM || content[2] !in 0..1) return null
            val origin = SecretItem.Origin.entries.firstOrNull { it.number == content[1].toInt() && it != SecretItem.Origin.Pending } ?: return null
            val account = ID16.of(content.copyOfRange(HEAD, HEAD + ID16.SIZE)) ?: return null
            val key = Bytes32.of(content.copyOfRange(HEAD + ID16.SIZE, SIZE - Secret.SIZE)) ?: return null
            if (name != name(account, key)) return null
            return BackupEntry(origin, content[2] == 1.toByte(), account, key, content.copyOfRange(SIZE - Secret.SIZE, SIZE))
        }
    }
}
