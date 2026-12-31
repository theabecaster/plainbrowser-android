package com.plainbrowser.core.messagescore

/** A person as People Nearby showed them: their handle, and the name on their row, empty when there was none (moderation 5.1). */
class ReportProfile(val handle: String, name: String) {
    /** As it is sent, because the hash is over the same. */
    val name: String = MessageText.written(name)

    override fun equals(other: Any?) = other is ReportProfile && handle == other.handle && name == other.name
    override fun hashCode() = 31 * handle.hashCode() + name.hashCode()
    override fun toString() = "ReportProfile"

    internal val hash: Bytes32
        get() = Crypto.sha256(ByteWriter().apply { label("plain.reportprofile.v1"); counted(handle.utf8()); counted(name.utf8()) }.data)

    /** The shape of a handle, as the server checks it, and a name of at most 64 scalars. */
    internal val isWhole: Boolean
        get() = handle.length in 3..20 && handle.all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '_' } && handle.first() !in "._" &&
            !handle.endsWith('.') && ".." !in handle && name.codePointCount(0, name.length) <= 64
}

/** One message of a report: what the person chose, or what stood around it. */
data class ReportItem(val role: Role, val hash: Bytes32) {
    enum class Role(val raw: Int, val wireName: String) { Chosen(1, "chosen"), Context(2, "context") }

    override fun toString() = "ReportItem"

    companion object {
        /** `item_hash` of protocol 12, over the evidence as it was received. */
        fun hash(header: ByteArray, body: ByteArray, sig: ByteArray): Bytes32 =
            Crypto.sha256(ByteWriter(96 + header.size + body.size).apply { label("plain.reportitem.v1"); counted(header); counted(body); bytes(sig) }.data)
    }
}

/**
 * What the device signs of a report (protocol 12). It refuses what the server would refuse: a report id that is no UUIDv7, a category outside of 1 to
 * 5, a note over 280 scalars, no account or more than 5, no item or more than 50. With a [profile], which makes it version 2, it is about exactly one
 * account and may have no item. [note] is as it is sent, the accounts are sorted, and the items are in the order sent.
 */
class ReportManifest(
    val reportID: ID16, val reporterAccount: ID16, val reporterDevice: ID16, val conversationID: ID16, val category: Int, note: String,
    reportedAccounts: List<ID16>, items: List<ReportItem>, val profile: ReportProfile?, val createdAt: ULong,
) {
    val reportedAccounts: List<ID16> = java.util.List.copyOf(reportedAccounts.sorted())
    val items: List<ReportItem> = java.util.List.copyOf(items)
    val note: String

    init {
        val fewestItems = if (profile == null) 1 else 0
        val mostAccounts = if (profile == null) 5 else 1
        if (this.reportedAccounts.size !in 1..mostAccounts || this.items.size !in fewestItems..50) throw CanonicalException(CanonicalError.BadCount)
        if (profile?.isWhole == false) throw CanonicalException(CanonicalError.BadValue)
        if (this.reportedAccounts.toSet().size != this.reportedAccounts.size) throw CanonicalException(CanonicalError.Unsorted)
        if (Identifiers.clientIDTimestamp(reportID) == null || category !in 1..5) throw CanonicalException(CanonicalError.BadValue)
        this.note = ReportNote.checked(note)
    }

    fun encoded(): ByteArray = ByteWriter(192 + reportedAccounts.size * ID16.SIZE + items.size * (1 + Bytes32.SIZE)).apply {
        label(if (profile == null) "plain.report.v1" else "plain.report.v2")
        id(reportID)
        id(reporterAccount)
        id(reporterDevice)
        id(conversationID)
        u8(category)
        b32(Crypto.sha256(note.utf8()))
        u8(reportedAccounts.size)
        reportedAccounts.forEach(::id)
        u8(items.size)
        for (item in items) {
            u8(item.role.raw)
            b32(item.hash)
        }
        profile?.let { b32(it.hash) }
        u64(createdAt)
    }.data

    /** `manifest_sig`. */
    fun signature(key: DeviceKey): ByteArray = key.sign(encoded())

    override fun toString() = "ReportManifest"
}

private fun ByteWriter.counted(value: ByteArray) {
    u32(value.size.toUInt())
    bytes(value)
}
