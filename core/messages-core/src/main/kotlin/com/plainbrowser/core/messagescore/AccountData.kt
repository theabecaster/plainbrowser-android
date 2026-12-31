package com.plainbrowser.core.messagescore

import java.nio.ByteBuffer

/**
 * One record of the account's history on the server (protocol 9C): what a new device reads to have the chats of the others. [seq] and [at] are its
 * place and its time.
 */
sealed interface HistoryRecord {
    val conversation: ID16
    val seq: ULong
    val at: ULong

    /** An envelope that the account accepted, as it was opened, with its place in the queue. */
    data class Envelope(
        override val conversation: ID16, override val seq: ULong, override val at: ULong, val header: EnvelopeHeader, val body: Blob, val sig: Blob,
    ) : HistoryRecord {
        override fun toString() = "Envelope"
    }

    /** A message as a device had it in its store, from before there was a log. [json] is the app's own format. */
    data class Snapshot(
        override val conversation: ID16, override val seq: ULong, override val at: ULong, val author: ID16, val client: ID16, val json: Blob,
    ) : HistoryRecord {
        override fun toString() = "Snapshot"
    }

    /**
     * Where an unsent message stood, without its words. A phone that never saw it nor its unsend says "Message unsent" there. It has an id of its own,
     * not that of the snapshot, which the unsend took away.
     */
    data class Unsent(
        override val conversation: ID16, override val seq: ULong, override val at: ULong, val author: ID16, val client: ID16,
    ) : HistoryRecord {
        override fun toString() = "Unsent"
    }

    /**
     * A message that a device of this account deleted for itself: no words, only which one, so that every device deletes it. [at] is when that was,
     * and [seq] is 0 for a message that had none.
     */
    data class Deleted(
        override val conversation: ID16, override val seq: ULong, override val at: ULong, val author: ID16, val client: ID16,
    ) : HistoryRecord {
        override fun toString() = "Deleted"
    }

    /** Zeros fill it up to a bucket, so that the server learns only a rough size. Refuses what no bucket holds. */
    fun plaintext(): ByteArray {
        val (kind, parts) = when (this) {
            is Envelope -> {
                if (sig.size != Crypto.SIGNATURE_SIZE) throw CanonicalException(CanonicalError.BadLength)
                1 to listOf(counted(header.encoded()), counted(body.bytes), sig.bytes)
            }
            is Snapshot -> 2 to listOf(author.bytes, client.bytes, counted(json.bytes))
            is Unsent -> 3 to listOf(author.bytes, client.bytes)
            is Deleted -> 4 to listOf(author.bytes, client.bytes)
        }
        try {
            return filled(kind, parts)
        } finally {
            parts.forEach { it.fill(0) }
        }
    }

    private fun filled(kind: Int, parts: List<ByteArray>): ByteArray {
        val size = FIXED_BYTES + parts.sumOf { it.size.toLong() }
        val bucket = AccountData.historyBuckets.firstOrNull { it >= size } ?: throw CanonicalException(CanonicalError.BadLength)
        val out = ByteBuffer.allocate(bucket).put(FORMAT.toByte()).put(kind.toByte()).put(conversation.bytes).putLong(seq.toLong()).putLong(at.toLong())
        parts.forEach(out::put)
        return out.array()
    }

    companion object {
        private const val FORMAT = 1

        /** The format, the kind, the chat, the place and the time. */
        private const val FIXED_BYTES = 1 + 1 + ID16.SIZE + 8 + 8

        /** Takes a copy that nobody else needs, and clears it. */
        private fun counted(bytes: ByteArray): ByteArray =
            ByteBuffer.allocate(4 + bytes.size).putInt(bytes.size).put(bytes).array().also { bytes.fill(0) }

        /** Null for a format or a kind that nobody writes; other faults are a [CanonicalException]. */
        internal fun parse(plain: ByteArray): HistoryRecord? {
            if (plain.size !in AccountData.historyBuckets) return null
            val r = ByteReader(plain)
            if (r.u8() != FORMAT) return null
            val kind = r.u8()
            val (conversation, seq, at) = Triple(r.id(), r.u64(), r.u64())
            fun counted() = r.bytes(r.u32().toInt())
            val record = when (kind) {
                1 -> Envelope(conversation, seq, at, EnvelopeHeader.parse(counted()), Blob(counted()), Blob(r.bytes(Crypto.SIGNATURE_SIZE)))
                2 -> Snapshot(conversation, seq, at, r.id(), r.id(), Blob(counted()))
                3 -> Unsent(conversation, seq, at, r.id(), r.id())
                4 -> Deleted(conversation, seq, at, r.id(), r.id())
                else -> return null
            }
            r.padding()
            return record
        }
    }
}

/**
 * Seals and opens the settings record (protocol 9B) and the history (9C) of one account. Its keys are derived once; [close] clears them, and the
 * account key stays the caller's. The server keeps the blobs and can give any of them back in any place: each is bound to its account, its key and
 * its purpose, and a record to its id.
 */
class AccountData(accountKey: AccountKey, val account: ID16) : AutoCloseable {
    val keyID: ID16 = AccountSeal.keyID("plain.accountdatakeyid.v1", accountKey.publicKey)
    internal val settings: Secret = AccountSeal.key("plain.settingskey.v1", accountKey, account)
    internal val history: Secret = AccountSeal.key("plain.historykey.v1", accountKey, account)
    internal val historyID: Secret = AccountSeal.key("plain.historyidkey.v1", accountKey, account)

    override fun close() {
        settings.close()
        history.close()
        historyID.close()
    }

    override fun toString() = "AccountData"

    internal fun settingsAAD(): ByteArray = AccountSeal.aad("plain.settings.v1", account, null, keyID)
    internal fun historyAAD(record: ID16): ByteArray = AccountSeal.aad("plain.history.v1", account, record, keyID)

    /** Refuses a [json] for which [settingsCanSeal] is false. */
    fun sealSettings(json: ByteArray): ByteArray {
        // Closed keys come before a JSON that is too large.
        settings.read { }
        return AccountSeal.seal(settingsPlaintext(json), settings, keyID, settingsAAD())
    }

    fun openSettings(blob: ByteArray): AccountOpened<Blob> = AccountSeal.open(blob, settings, keyID, settingsAAD(), SETTINGS_MAX_BLOB_BYTES) { plain ->
        val r = ByteReader(plain)
        val format = r.u8()
        val json = r.bytes(r.u32().toInt())
        r.padding()
        if (format == SETTINGS_FORMAT && plain.size % SETTINGS_PADDING == 0) Blob(json) else null
    }

    /** The id that every device of the account finds for this envelope, so that the log has it once. */
    fun envelopeRecordID(conversation: ID16, seq: ULong, sender: ID16, senderDevice: ID16, client: ID16): ID16 =
        recordID("plain.historyid.v1") { id(conversation); u64(seq); id(sender); id(senderDevice); id(client) }

    fun snapshotRecordID(conversation: ID16, author: ID16, client: ID16): ID16 = messageRecordID("plain.historysnap.v1", conversation, author, client)
    fun unsentRecordID(conversation: ID16, author: ID16, client: ID16): ID16 = messageRecordID("plain.historyunsent.v1", conversation, author, client)

    /** One for each message, whichever device deletes it. */
    fun deletedRecordID(conversation: ID16, author: ID16, client: ID16): ID16 = messageRecordID("plain.historydeleted.v1", conversation, author, client)

    fun recordID(record: HistoryRecord): ID16 = when (record) {
        is HistoryRecord.Envelope -> record.header.let { envelopeRecordID(record.conversation, record.seq, it.senderAccount, it.senderDevice, it.clientID) }
        is HistoryRecord.Snapshot -> snapshotRecordID(record.conversation, record.author, record.client)
        is HistoryRecord.Unsent -> unsentRecordID(record.conversation, record.author, record.client)
        is HistoryRecord.Deleted -> deletedRecordID(record.conversation, record.author, record.client)
    }

    /** The blob for the place [recordID]. */
    fun sealRecord(record: HistoryRecord): ByteArray {
        // The id needs a key, so it comes before the plaintext, which only the seal clears.
        val aad = historyAAD(recordID(record))
        return AccountSeal.seal(record.plaintext(), history, keyID, aad)
    }

    /** The same for a record that a store kept as [plain], under the [id] that the store has for it. Null: it is none, belongs to another place, or no blob holds it. That never heals. */
    fun sealRecord(id: ID16, plain: ByteArray): ByteArray? = try {
        HistoryRecord.parse(plain)?.takeIf { recordID(it) == id }?.let(::sealRecord)
    } catch (_: MessagesRefusal) {
        null
    }

    /** Opens the record that the server has under [id], and checks that it is the one that belongs there. */
    fun openRecord(id: ID16, blob: ByteArray): AccountOpened<HistoryRecord> =
        AccountSeal.open(blob, history, keyID, historyAAD(id), HISTORY_MAX_BLOB_BYTES) { plain ->
            HistoryRecord.parse(plain)?.takeIf { recordID(it) == id && (it !is HistoryRecord.Envelope || isWhole(it)) }
        }

    /**
     * An envelope to this account in this chat, with the body that its header names. [EnvelopeHeader.parse] has checked the time in it, and the signature
     * is for the caller to check.
     */
    private fun isWhole(e: HistoryRecord.Envelope): Boolean {
        val h = e.header
        val body = e.body.bytes
        return h.recipientAccount == account && h.conversationID == e.conversation && h.bodyLen == body.size.toUInt() && h.bodyHash == Crypto.sha256(body)
    }

    private fun messageRecordID(label: String, conversation: ID16, author: ID16, client: ID16) =
        recordID(label) { id(conversation); id(author); id(client) }

    private fun recordID(label: String, parts: ByteWriter.() -> Unit): ID16 =
        ByteReader(Crypto.hmacSHA256(historyID, ByteWriter(112).apply { label(label); parts() }.data).raw).id()

    companion object {
        private const val SETTINGS_FORMAT = 1
        private const val SETTINGS_PADDING = 1024
        const val SETTINGS_MAX_BLOB_BYTES = 65_536

        /** Those of an envelope, and 32,768 for the largest snapshot. */
        val historyBuckets: List<Int> = java.util.List.copyOf(MessagesRules.paddingBuckets + 32_768)
        val HISTORY_MAX_BLOB_BYTES: Int = AccountSeal.MIN_BYTES + historyBuckets.last()

        /** How large the blob is for a settings JSON of so many bytes. Null for a length that is below 0 or too large to write down. */
        fun settingsSealedBytes(jsonBytes: Long): Long? =
            if (jsonBytes !in 0..UInt.MAX_VALUE.toLong()) null else AccountSeal.padded(jsonBytes + 5, SETTINGS_PADDING) + AccountSeal.MIN_BYTES

        fun settingsCanSeal(jsonBytes: Long): Boolean = settingsSealedBytes(jsonBytes).let { it != null && it <= SETTINGS_MAX_BLOB_BYTES }

        internal fun settingsPlaintext(json: ByteArray): ByteArray {
            if (!settingsCanSeal(json.size.toLong())) throw CanonicalException(CanonicalError.BadLength)
            val size = AccountSeal.padded(json.size + 5L, SETTINGS_PADDING).toInt()
            return ByteBuffer.allocate(size).put(SETTINGS_FORMAT.toByte()).putInt(json.size).put(json).array()
        }
    }
}
