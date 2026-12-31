package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** The settings and the history of an account as the server keeps them (protocol 9B and 9C): `account-data.json`. */
class AccountDataTests {
    private val account = id(1)
    private val chat = id(2)
    private val ben = id(3)
    private val accountKey = AccountKey()
    private val data = AccountData(accountKey, account)
    private val at: ULong = 1_796_342_400_000u

    @Test fun `each recorded blob, record and size`() = vectors("account-data.json") { file ->
        val account = need(ID16.of(file.hex("account")))
        val key = AccountKey(Secret.owning(file.hex("account_seed")))
        assertEquals(file.text("account_public_key"), key.publicKey.hex)
        val data = AccountData(key, account)
        assertEquals(file.text("key_id"), data.keyID.hex)
        for ((name, secret) in listOf("settings_key" to data.settings, "history_key" to data.history, "history_id_key" to data.historyID))
            assertEquals(file.text(name), secret.read(::hexOf), name)
        val nonce = file.hex("nonce")

        // The strangers' keys come from names, as every test key of these files.
        val strange = AccountData(AccountKey(Secret.owning(testKey("another account key"))), account)
        val elsewhere = AccountData(key, need(ID16.of(testKey("another account").copyOf(16))))
        fun of(who: String) = when (who) {
            "the account" -> data
            "another account key" -> strange
            "another account" -> elsewhere
            else -> error("nobody is $who")
        }

        assertEquals(file.text("settings_aad"), hexOf(data.settingsAAD()))
        val settings = file.rows("settings")
        val good = settings.first { it.text("name") == "good" }
        assertEquals(file.text("settings_plaintext"), hexOf(AccountData.settingsPlaintext(good.hex("json"))))
        assertEquals(good.text("blob"), hexOf(sealedByHand(file.hex("settings_plaintext"), data.settings, data.keyID, data.settingsAAD(), nonce)))
        assertEquals(21, settings.size)
        for (row in settings) {
            val opened = of(row.text("opened_by")).openSettings(row.hex("blob"))
            assertEquals(row.text("opens"), wordOf(opened, "plaintext"), row.text("name"))
            if (opened is AccountOpened.Read) assertEquals(row.text("json"), hexOf(opened.value.bytes), row.text("name"))
            row.done()
        }
        file.each("settings_sizes") {
            val size = it.number("json_bytes").toLong()
            assertEquals(it.number("blob_bytes").toLong(), AccountData.settingsSealedBytes(size), "$size")
            assertEquals(it.on("can_seal"), AccountData.settingsCanSeal(size), "$size")
            if (it.on("can_seal")) assertEquals(it.int("blob_bytes"), data.sealSettings(ByteArray(size.toInt())).size)
            else refuses(CanonicalError.BadLength, "$size") { data.sealSettings(ByteArray(size.toInt())) }
        }

        assertEquals(file.numbers("history_buckets").map { it.toInt() }, AccountData.historyBuckets)
        assertEquals(4, file.rows("history").size)
        file.each("history") {
            val name = it.text("name")
            val id = need(ID16.of(it.hex("id")))
            val record = read(data.openRecord(id, it.hex("blob")))
            assertEquals(name.substringBefore(',').replaceFirstChar(Char::uppercase), record.toString())
            assertEquals(id, data.recordID(record), name)
            assertEquals(it.text("plaintext"), hexOf(record.plaintext()), name)
            assertEquals(it.text("aad"), hexOf(data.historyAAD(id)), name)
            assertEquals(it.text("blob"), hexOf(sealedByHand(record.plaintext(), data.history, data.keyID, data.historyAAD(id), nonce)), name)
        }
        file.each("history_refused") {
            assertEquals(it.text("opens"), wordOf(of(it.text("opened_by")).openRecord(need(ID16.of(it.hex("id"))), it.hex("blob")), "record"), it.text("name"))
        }
        file.each("snapshot_sizes") {
            val record = snapshot(it.int("json_bytes"))
            if (it.int("plaintext_bytes") == 0) refuses(CanonicalError.BadLength, "$it") { record.plaintext() }
            else assertEquals(it.int("plaintext_bytes"), record.plaintext().size, "$it")
        }
        file.unused("signatures")
    }

    /** As the exporter makes the keys of its files (`PlainContractWriter.swift`). */
    private fun testKey(name: String) = Crypto.sha256("Plain test key, never a real one: $name".toByteArray()).raw

    private fun snapshot(size: Int) = HistoryRecord.Snapshot(chat, 8u, at, ben, id(9), Blob(ByteArray(size) { 0x20 }))

    private val body = "{}".toByteArray()

    private fun envelope(
        chat: ID16 = this.chat, named: ID16 = chat, to: ID16 = account, ts: ULong = at, client: ID16 = Identifiers.clientID(at, 1, 1u), length: Int = body.size,
        sent: ByteArray = body,
    ) = HistoryRecord.Envelope(
        chat, 7u, at,
        EnvelopeHeader(
            EnvelopeClass.Message, Notify.None, named, 1u, Bytes32.zero, ben, id(4), to, id(5), id(6), client, ts, null, length.toUInt(), Crypto.sha256(body),
        ),
        Blob(sent), Blob(ByteArray(64)),
    )

    /** As a store keeps it: only a whole record under its own id is sealed. */
    @Test fun `a kept record is sealed for its own place alone`() {
        val record = snapshot(3)
        val id = data.recordID(record)
        assertEquals(record, read(data.openRecord(id, need(data.sealRecord(id, record.plaintext())))))
        assertEquals(null, data.sealRecord(id(0x77), record.plaintext()))
        assertEquals(null, data.sealRecord(id, byteArrayOf(1, 2, 3)))
        assertEquals(null, data.sealRecord(id, record.plaintext().also { it[0] = 2 }))
        // Cut in its author.
        assertEquals(null, data.sealRecord(id, record.plaintext().also { it[1] = 1; it.fill(0xFF.toByte(), 34, 60) }))
    }

    @Test fun `every kind comes back, and only from its own place`() {
        val records = listOf(
            envelope(), snapshot(3), HistoryRecord.Unsent(chat, 9u, at, ben, id(9)), HistoryRecord.Deleted(chat, 0u, at, ben, id(9)),
            HistoryRecord.Deleted(chat, ULong.MAX_VALUE, ULong.MAX_VALUE, ben, id(9)),
        )
        // Two about one message have two places, but for one that was deleted twice.
        assertEquals(4, records.map(data::recordID).toSet().size)
        for (record in records) {
            val id = data.recordID(record)
            val blob = data.sealRecord(record)
            assertEquals(record, read(data.openRecord(id, blob)))
            assertEquals(AccountOpened.Unreadable, data.openRecord(id(0x77), blob))
            // Bound to the place by the seal and by its content: one who has the keys and forgets the second is caught too.
            val forged = AccountSeal.seal(record.plaintext(), data.history, data.keyID, data.historyAAD(id(0x77)))
            assertEquals(AccountOpened.Unreadable, data.openRecord(id(0x77), forged))
            assertEquals(AccountOpened.Unreadable, data.openSettings(blob))
        }
    }

    /** What each part of a record's id is for: another value is another place. */
    @Test fun `every part of an id counts`() {
        val envelopes = listOf(
            data.envelopeRecordID(id(1), 1u, id(2), id(3), id(4)), data.envelopeRecordID(id(9), 1u, id(2), id(3), id(4)),
            data.envelopeRecordID(id(1), 2u, id(2), id(3), id(4)), data.envelopeRecordID(id(1), 1u, id(9), id(3), id(4)),
            data.envelopeRecordID(id(1), 1u, id(2), id(9), id(4)), data.envelopeRecordID(id(1), 1u, id(2), id(3), id(9)),
        )
        val messages = listOf(data::snapshotRecordID, data::unsentRecordID, data::deletedRecordID).flatMap {
            listOf(it(id(1), id(2), id(3)), it(id(9), id(2), id(3)), it(id(1), id(9), id(3)), it(id(1), id(2), id(9)))
        }
        assertEquals(18, (envelopes + messages).toSet().size)
        assertEquals(envelopes[0], AccountData(accountKey, account).envelopeRecordID(id(1), 1u, id(2), id(3), id(4)))
        expect(AccountData(accountKey, id(8)).envelopeRecordID(id(1), 1u, id(2), id(3), id(4)) != envelopes[0])
    }

    /** One who has the account key can still not put an envelope into the log that says two things. */
    @Test fun `an envelope that does not agree with itself is refused`() {
        fun opens(record: HistoryRecord) = wordOf(data.openRecord(data.recordID(record), data.sealRecord(record)), "record")
        assertEquals("record", opens(envelope()))
        assertEquals("unreadable", opens(envelope(to = ben)))
        assertEquals("unreadable", opens(envelope(named = id(8))))
        assertEquals("unreadable", opens(envelope(ts = at + 1u)))
        assertEquals("unreadable", opens(envelope(client = id(8))))
        assertEquals("unreadable", opens(envelope(length = 3)))
        assertEquals("unreadable", opens(envelope(sent = "[]".toByteArray())))
        refuses(CanonicalError.BadLength) { envelope().copy(sig = Blob(ByteArray(63))).plaintext() }
    }

    @Test fun `lengths at their ends`() {
        for (none in listOf(-1L, Long.MIN_VALUE, Long.MAX_VALUE, 1L shl 32)) {
            assertEquals(null, AccountData.settingsSealedBytes(none), "$none")
            expect(!AccountData.settingsCanSeal(none))
        }
        assertEquals(4_294_967_296L + 1024 + 45, AccountData.settingsSealedBytes((1L shl 32) - 1))
        // A record that counts more than there is.
        val plain = snapshot(3).plaintext()
        for (count in listOf(200, Int.MAX_VALUE, -1, Int.MIN_VALUE)) {
            val broken = java.nio.ByteBuffer.wrap(plain.clone()).putInt(66, count).array()
            refuses(CanonicalError.Truncated, "$count") { HistoryRecord.parse(broken) }
        }
    }

    @Test fun `it prints nothing and clears its keys`() {
        val mine = AccountData(accountKey, account)
        val blob = mine.sealSettings(body)
        assertArrayEquals(body, read(data.openSettings(blob)).bytes)
        expect(!mine.sealSettings(body).contentEquals(blob), "a nonce was used twice")
        mine.close()
        val record = data.sealRecord(snapshot(1))
        val place = data.recordID(snapshot(1))
        // What the server gives back does not hide the mistake: bytes that would open, of another key, of a newer version, broken, none.
        val given = listOf(blob, record, flipped(blob, 1), byteArrayOf(2), blob.copyOf(20), ByteArray(0))
        for ((at, use) in (listOf<() -> Any>(
            { mine.sealSettings(body) }, { mine.sealSettings(ByteArray(AccountData.SETTINGS_MAX_BLOB_BYTES)) }, { mine.sealRecord(snapshot(1)) },
            { mine.sealRecord(snapshot(40_000)) }, { mine.snapshotRecordID(id(1), id(1), id(1)) },
        ) + given.flatMap { listOf({ mine.openSettings(it) }, { mine.openRecord(place, it) }) }).withIndex()) assertThrows<IllegalStateException>("$at") { use() }
        // The account key is the caller's, and still there.
        accountKey.readSeed { }
        val records = listOf(envelope(), snapshot(1), HistoryRecord.Unsent(chat, 1u, 1u, ben, ben), HistoryRecord.Deleted(chat, 1u, 1u, ben, ben))
        assertEquals(listOf("AccountData", "Envelope", "Snapshot", "Unsent", "Deleted"), (listOf<Any>(mine) + records).map { it.toString() })
    }
}
