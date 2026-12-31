package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** The derived ids: `idsVector` of `KeysAndBytesTests.swift`, and `ids-more.json`. */
class IdentifiersTests {
    private fun ofHex(hex: String) = need(ID16.of(unhex(hex)))

    @Test fun idsVector() {
        val v = fixture("protocol-vectors.json").row("ids")
        val a = ofHex(v.text("account_a"))
        val b = ofHex(v.text("account_b"))
        assertEquals(ofHex(v.text("dm_conversation_id")), Identifiers.dmConversationID(a, b))
        assertEquals(ofHex(v.text("dm_conversation_id")), Identifiers.dmConversationID(b, a))
        assertEquals(v.number("sender_ts"), Identifiers.clientIDTimestamp(ofHex(v.text("client_id"))))
        // Not a UUIDv7: version 4, and a wrong variant.
        assertNull(Identifiers.clientIDTimestamp(uuid("01a23e59-c47b-45d3-8778-748bb3e879c9")))
        assertNull(Identifiers.clientIDTimestamp(uuid("01a23e59-c47b-75d3-c778-748bb3e879c9")))
        val made = Identifiers.makeClientID(1_796_342_400_123uL)
        assertEquals(1_796_342_400_123uL, Identifiers.clientIDTimestamp(made))
        assertNotEquals(made, Identifiers.makeClientID(1_796_342_400_123uL))
    }

    @Test fun moreIds() = vectors("ids-more.json") { file ->
        file.each("client_ids") {
            val id = Identifiers.clientID(it.text("time_ms").toULong(), it.text("random_a").toInt(16), it.text("random_b").toULong(16))
            assertEquals(it.text("id"), id.hex)
        }
        file.each("client_id_times") {
            assertEquals(it.textOrNull("time_ms")?.toULong(), Identifiers.clientIDTimestamp(ofHex(it.text("id"))), it.text("name"))
        }
        file.each("dm_ids") {
            assertEquals(it.text("conversation"), Identifiers.dmConversationID(ofHex(it.text("a")), ofHex(it.text("b"))).hex)
        }
        file.each("prekey_ids") {
            assertEquals(it.text("prekey_id"), Identifiers.prekeyID(need(Bytes32.of(it.hex("prekey_pub")))).hex)
        }
        val sorted = file.texts("sorted")
        expect(sorted.size > 1)
        assertEquals(sorted, sorted.shuffled(java.util.Random(1)).map(::ofHex).sorted().map { it.hex })
    }

    /** Random ids use all their bits, and are never the same. */
    @Test fun randomIdsAreRandom() {
        val ids = List(200) { ID16.random() }
        assertEquals(200, ids.toSet().size)
        assertEquals(ULong.MAX_VALUE, ids.fold(0uL) { all, id -> all or id.hi })
        assertEquals(ULong.MAX_VALUE, ids.fold(0uL) { all, id -> all or id.lo })
        val clients = List(200) { Identifiers.makeClientID(5u) }
        assertEquals(0x0000_0000_0005_7FFFuL, clients.fold(0uL) { all, id -> all or id.hi })
        assertEquals(0xBFFF_FFFF_FFFF_FFFFuL, clients.fold(0uL) { all, id -> all or id.lo })
    }
}
