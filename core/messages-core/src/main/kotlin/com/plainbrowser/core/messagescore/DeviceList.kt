package com.plainbrowser.core.messagescore

/** `DL` of protocol 5: the devices of one account, signed by its account key. [devices] are sorted by id, 1 to 5, none of them twice. */
class DeviceList private constructor(
    val accountID: ID16, val accountKey: Bytes32, val version: ULong, val prevHash: Bytes32, val issuedAt: ULong, devices: List<Entry>,
) {
    val devices: List<Entry> = java.util.List.copyOf(devices)

    /** [addedIn] is the version of the list in which this device came. */
    data class Entry(val deviceID: ID16, val deviceKey: Bytes32, val addedIn: ULong)

    init {
        // The first list has none before it, and "32 zero bytes for version 1" says so.
        if (version < 1uL || version == 1uL && !prevHash.isZero) throw CanonicalException(CanonicalError.BadValue)
        if (devices.size !in COUNT) throw CanonicalException(CanonicalError.BadCount)
        if (devices.zipWithNext().any { (a, b) -> a.deviceID >= b.deviceID }) throw CanonicalException(CanonicalError.Unsorted)
        if (devices.any { it.addedIn !in 1uL..version }) throw CanonicalException(CanonicalError.BadValue)
    }

    fun device(id: ID16): Entry? = devices.firstOrNull { it.deviceID == id }
    val deviceIDs: Set<ID16> get() = devices.mapTo(LinkedHashSet()) { it.deviceID }

    fun encoded(): ByteArray = ByteWriter().apply {
        label(LABEL)
        id(accountID)
        b32(accountKey)
        u64(version)
        b32(prevHash)
        u64(issuedAt)
        u8(devices.size)
        for (d in devices) {
            id(d.deviceID)
            b32(d.deviceKey)
            u64(d.addedIn)
        }
    }.data

    private fun parts() = listOf(accountID, accountKey, version, prevHash, issuedAt, devices)
    override fun equals(other: Any?) = other is DeviceList && parts() == other.parts()
    override fun hashCode() = parts().hashCode()
    override fun toString() = "DeviceList"

    companion object {
        private const val LABEL = "plain.devicelist.v1"
        private val COUNT = 1..MessagesRules.maxDevicesPerAccount

        /** Sorts the devices. Refuses what no list may say: no device or more than 5, one twice, version 0. */
        fun of(accountID: ID16, accountKey: Bytes32, version: ULong, prevHash: Bytes32, issuedAt: ULong, devices: List<Entry>) =
            DeviceList(accountID, accountKey, version, prevHash, issuedAt, devices.sortedBy { it.deviceID })

        fun parse(bytes: ByteArray): DeviceList = ByteReader(bytes).run {
            label(LABEL)
            val account = id()
            val key = b32()
            val version = u64()
            val prevHash = b32()
            val issuedAt = u64()
            val count = u8()
            if (count !in COUNT) throw CanonicalException(CanonicalError.BadCount)
            val devices = List(count) { Entry(id(), b32(), u64()) }
            finish()
            DeviceList(account, key, version, prevHash, issuedAt, devices)
        }
    }
}

/**
 * Bytes with a signature, as the wire carries them. They stay the exact bytes they came as: the signature and the hash are over those. Two
 * are equal when both are the same, byte for byte. Making one from outside checks the bytes and not the signature.
 */
sealed class Signed(bytes: ByteArray, signature: ByteArray) {
    private val message = bytes.clone()
    private val signatureBytes = signature.clone()

    init { if (signatureBytes.size != Crypto.SIGNATURE_SIZE) throw CanonicalException(CanonicalError.BadLength) }

    protected val bytes: ByteArray get() = message.clone()
    val sig: ByteArray get() = signatureBytes.clone()

    protected fun verifies(key: Bytes32): Boolean = Crypto.verify(signatureBytes, message, key)
    protected fun hashOfAll(): Bytes32 = Crypto.sha256(message + signatureBytes)

    override fun equals(other: Any?) = other is Signed && javaClass == other.javaClass &&
        message.contentEquals(other.message) && signatureBytes.contentEquals(other.signatureBytes)
    override fun hashCode() = 31 * message.contentHashCode() + signatureBytes.contentHashCode()
    override fun toString(): String = javaClass.simpleName
}

class SignedDeviceList(dl: ByteArray, sig: ByteArray) : Signed(dl, sig) {
    val dl: ByteArray get() = bytes

    /** Read from the bytes that are kept, not from the caller's array, which may change meanwhile. */
    val list = DeviceList.parse(bytes)

    /** `SHA-256(DL || sig)`. */
    val listHash: Bytes32 = hashOfAll()

    /** Whether the key that the list itself names signed it. Whose key that is, only a pin says. */
    val isSignedByOwnKey: Boolean get() = verifies(list.accountKey)

    companion object {
        fun signing(list: DeviceList, key: AccountKey): SignedDeviceList {
            if (key.publicKey != list.accountKey) throw CanonicalException(CanonicalError.BadValue)
            val dl = list.encoded()
            return SignedDeviceList(dl, key.sign(dl))
        }
    }
}
