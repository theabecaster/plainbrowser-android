package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** `bundle-hash.json` and the bundle that the server and the iPhone share. */
class BundleVectorTests {
    @Test fun `each recorded bundle has its hash`() = vectors("bundle-hash.json") { file ->
        assertEquals(15, file.rows("cases").size)
        file.each("cases") { row ->
            val name = row.text("name")
            val bundle = BundleHashInput(
                need(ID16.of(row.hex("client_id"))), need(ID16.of(row.hex("conversation_id"))), row.number("membership_version"),
                need(Bytes32.of(row.hex("membership_hash"))), row.numberOrNull("retract_seq"), row.texts("excluded").map { need(ID16.of(unhex(it))) },
                row.texts("envelopes").map(::envelope),
            )
            if (row.has("hash")) {
                assertEquals(row.text("hash"), bundle.hash().hex, name)
            } else {
                refuses(if (row.text("refused") == "unsorted") CanonicalError.Unsorted else CanonicalError.BadCount.also { assertEquals("badCount", row.text("refused")) }, name) { bundle.hash() }
            }
        }
    }

    private fun envelope(text: String): BundleHashInput.Envelope {
        val (device, prekey, envelopeClass, notify, enc) = text.split(' ')
        return BundleHashInput.Envelope(
            need(ID16.of(unhex(device))), need(ID16.of(unhex(prekey))), need(EnvelopeClass.of(envelopeClass.toInt())), need(Notify.of(notify.toInt())),
            SealedEnvelope(need(Bytes32.of(unhex(enc))), unhex(text.substringAfterLast(' '))),
        )
    }

    @Test fun bundleHashOfTheFixture() {
        val f = fixture("bundle-request.json")
        fun bytes(row: Row, name: String) = need(Base64URL.decode(row.text(name)))
        // Given out of order: the hash sorts by device id.
        val envelopes = f.rows("envelopes").reversed().map {
            BundleHashInput.Envelope(
                uuid(it.text("device_id")), need(ID16.of(bytes(it, "prekey_id"))), need(EnvelopeClass.named(it.text("class"))),
                need(Notify.named(it.text("notify"))), SealedEnvelope(need(Bytes32.of(bytes(it, "enc"))), bytes(it, "ct")),
            )
        }
        val hash = need(Bytes32.of(bytes(f, "membership_hash")))
        fun bundle(envelopes: List<BundleHashInput.Envelope>) =
            BundleHashInput(uuid(f.text("client_id")), uuid(f.text("conversation_id")), f.number("membership_version"), hash, null, emptyList(), envelopes)
        assertEquals(need(Bytes32.of(bytes(f, "hash"))), bundle(envelopes).hash())
        refuses(CanonicalError.Unsorted) { bundle(listOf(envelopes[0], envelopes[0])).hash() }
    }

    /** Built once, sealed once, hashed and sent from the same lists: nobody changes them in between. */
    @Test fun `a bundle is a copy of what it was made of`() {
        val envelope = envelope("${"01".repeat(16)} ${"02".repeat(16)} 1 1 ${"03".repeat(32)} 0405")
        val envelopes = mutableListOf(envelope)
        val excluded = mutableListOf(id(9))
        val bundle = BundleHashInput(id(1), id(2), 1u, Bytes32.zero, null, excluded, envelopes)
        val hash = bundle.hash()
        envelopes[0] = envelope.copy(deviceID = id(7))
        excluded[0] = id(8)
        assertEquals(hash, bundle.hash())
        assertEquals(listOf("BundleHashInput", "Envelope"), listOf(bundle.toString(), envelope.toString()))
    }
}
