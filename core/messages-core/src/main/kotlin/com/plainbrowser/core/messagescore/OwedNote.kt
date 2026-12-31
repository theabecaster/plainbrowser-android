package com.plainbrowser.core.messagescore

/**
 * What a phone had not sent when its person signed out: the ids of history records to forget, records that are sealed already, and [rest], which is only right while nobody has
 * changed it since: changes of the settings, name and picture.
 *
 * It outlives Sign Out, so it is only ever stored sealed as a whole, under a key of its own.
 */
class OwedNote(val account: ID16, val forgets: List<ID16> = emptyList(), val records: List<Record> = emptyList(), val rest: ByteArray? = null) {
    /** One record of the account's history. The [blob] is sealed under the account's key. */
    class Record(val id: ID16, val blob: ByteArray) { override fun toString() = "Record" }

    val isEmpty get() = forgets.isEmpty() && records.isEmpty() && rest == null

    /** What may be sent at any later time, by any session of the account. */
    val lasting get() = OwedNote(account, forgets, records)

    /** With what [newer] has. Each forget and each record is there once, and the newer rest counts. What is to be forgotten does not go up again. */
    operator fun plus(newer: OwedNote): OwedNote {
        require(newer.account == account)
        val all = (forgets + newer.forgets).distinct()
        return OwedNote(account, all, (records + newer.records).distinctBy { it.id }.filter { it.id !in all }, newer.rest)
    }

    /** Without what [sent] had and [left] has not. */
    fun without(sent: OwedNote, left: OwedNote): OwedNote {
        // Apart: a record that went up may have become a forget meanwhile, and that has not.
        val forgotten = sent.forgets.toSet() - left.forgets.toSet()
        val stored = sent.records.map { it.id }.toSet() - left.records.map { it.id }.toSet()
        return OwedNote(account, forgets.filter { it !in forgotten }, records.filter { it.id !in stored }, rest.takeUnless { left.rest == null && it.contentEquals(sent.rest) })
    }

    /** [name]: the place it is kept in. A note that is moved to another place does not open there. */
    fun sealed(key: Secret, name: String): ByteArray {
        val plain = ByteWriter().apply {
            id(account)
            u32(forgets.size.toUInt())
            forgets.forEach(::id)
            u32(records.size.toUInt())
            for (record in records) {
                id(record.id)
                u32(record.blob.size.toUInt())
                bytes(record.blob)
            }
            u8(if (rest == null) 0 else 1)
            rest?.let(::bytes)
        }.data
        val nonce = ByteArray(NONCE).also(secureRandom::nextBytes)
        try {
            return byteArrayOf(FORM) + nonce + Crypto.sealBox(key, nonce, bound(name), plain)
        } finally {
            plain.fill(0)
        }
    }

    override fun toString() = "OwedNote"

    companion object {
        private const val FORM: Byte = 1
        private const val NONCE = 12

        /** What later forms are numbered with. Any other number is damage. */
        private val LATER_FORMS = 2..31

        /** A later version of Plain wrote it: it may be whole, and this one cannot tell. */
        fun isOfLaterVersion(sealed: ByteArray): Boolean = sealed.firstOrNull()?.toInt() in LATER_FORMS

        private fun bound(name: String) = ByteWriter().apply { label("plain/owed-note/$name"); u8(FORM.toInt()) }.data

        /** Null: it is damaged, or was sealed for another place or with another key. */
        fun open(sealed: ByteArray, key: Secret, name: String): OwedNote? {
            if (sealed.size <= 1 + NONCE || sealed[0] != FORM) return null
            val plain = Crypto.openBox(key, sealed.copyOfRange(1, 1 + NONCE), bound(name), sealed.copyOfRange(1 + NONCE, sealed.size)) ?: return null
            return try {
                ByteReader(plain).run {
                    val account = id()
                    val forgets = List(count()) { id() }
                    val records = List(count()) { Record(id(), bytes(count())) }
                    val rest = if (u8() == 1) bytes(remaining) else null
                    finish()
                    OwedNote(account, forgets, records, rest)
                }
            } catch (_: CanonicalException) {
                null
            } finally {
                plain.fill(0)
            }
        }

        /** Never more than what is left could hold. */
        private fun ByteReader.count(): Int = u32().let { if (it > remaining.toUInt()) throw CanonicalException(CanonicalError.Truncated) else it.toInt() }
    }
}
