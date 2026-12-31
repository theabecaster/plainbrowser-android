package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.deleteForGood
import com.plainbrowser.core.browsercore.isThere
import com.plainbrowser.core.browsercore.replaceBytes
import com.plainbrowser.core.messagescore.Bytes32
import com.plainbrowser.core.messagescore.Crypto
import com.plainbrowser.core.messagescore.DeviceKey
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.Secret
import com.plainbrowser.core.sqlite.Database
import java.io.File

/** What several tests of the store do alike. */
internal fun newDevice(account: ID16, hash: ByteArray) = NewDevice(account, ID16(9u, 9u), hash, "h", 1, 1, emptyList(), false)

internal fun sessionFile(folder: File) = SessionFile(folder.resolve("session.json"))

internal val DeviceKey.hash get() = Crypto.sha256(publicKey.raw)

/** The secrets of a phone in a file beside its folder of Messages, written step by step as every durable file (`diskWatch`). [before] hears of each call and may throw. */
internal class KeyFile(folder: File, private val before: suspend (String) -> Unit = {}) : SessionSecrets {
    val file: File = folder.resolveSibling("${folder.name}.key")
    /** What an account left outside the folder, all in one file. */
    val traces: File = folder.resolveSibling("${folder.name}.traces")
    /** What nobody can read for now. */
    var isUnknown = false

    val hash: Bytes32? get() = if (file.isThere()) DeviceKey(Secret.owning(file.readBytes())).use { it.hash } else null
    fun save(key: DeviceKey) = key.readSeed { file.replaceBytes(it) }

    override suspend fun phoneKey(isExpected: Boolean): PhoneKey {
        before("ask")
        return if (isUnknown) PhoneKey.Unknown else hash?.let { PhoneKey.Here(it) } ?: PhoneKey.Gone
    }

    override suspend fun storeDeviceKey(key: DeviceKey, lease: SessionLease) {
        before("store")
        lease.check()
        save(key)
    }

    override suspend fun tracesGo() {
        before("traces")
        traces.deleteForGood()
    }

    override suspend fun signOut() {
        before("go")
        file.deleteForGood()
    }
}

internal fun phone(folder: File) = StoreFolder(folder, KeyFile(folder))

/** The folder of Messages and the key beside it, as they lie there now. */
internal fun copyPhone(folder: File, place: File): File {
    check(!folder.exists() || folder.copyRecursively(place))
    KeyFile(folder).file.let { if (it.exists()) { val _ = it.copyTo(KeyFile(place).file) } }
    return place
}

internal suspend fun StoreFolder.signIn(account: ID16) = signIn(account) { it ?: StoredSession(account, 1u, 0u, "email") }

/** The store has the device that the session names. */
internal suspend fun StoreFolder.letIn(session: SignIn, store: AccountStore, inside: (Database) -> Unit = {}) {
    val hash = stored(session).deviceKeyHash!!.raw
    store.write { enroll(it, newDevice(session.account, hash), 0) {}; inside(it) }
}

/** From the start of an enrollment to its end, with [inside] in the transaction of the store. */
internal suspend fun StoreFolder.enroll(session: SignIn, name: String = "attempt", inside: (Database) -> Unit = {}): AccountStore {
    beginEnrollment(session, ID16(9u, 9u), name)
    val store = openToEnroll(session, name)
    letIn(session, store, inside)
    endEnrollment(session, name)
    return store
}

/** What a process that has ended left of an enrolled device, with every commit in the database file. */
internal suspend fun leave(folder: File, account: ID16, inside: (Database) -> Unit = {}) {
    val hash = DeviceKey().use { KeyFile(folder).save(it); it.hash }
    sessionFile(folder).write(StoredSession(account, 1u, 0u, "email", device = ID16(9u, 9u), deviceKeyHash = hash, isEnrolled = true))
    val store = MessagesStore.open(folder)
    store.write { enroll(it, newDevice(account, hash.raw), 0) {}; inside(it) }
    store.close()
}

internal fun names(folder: File) = folder.list().orEmpty().sorted()
