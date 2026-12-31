package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** What a push says beside its envelope (wire 13): `push-more.json`, `push-request-seal.json`, the fixtures, and `RequestPushSealTests.swift`. */
class PushInfoTests {
    private fun info(json: String) = PushInfo.read(JSONObjectReader(StrictJSON.parseWire(json.toByteArray())))

    /** The member `p` of a whole push, whose `relevance-score` is the one fraction of the wire. */
    private fun pushed(name: String): PushInfo = PushInfo.read(JSONObjectReader(StrictJSON.parseWire(fixtureText(name).toByteArray(), allowRelevanceScore = true)).obj("p"))

    @Test fun `each recorded push reads as on the iPhone`() = vectors("push-more.json") { file ->
        assertEquals(30, file.rows("cases").size)
        file.each("cases") {
            val name = it.text("name")
            if (!it.on("read")) {
                assertThrows<MessagesRefusal>(name) { info(it.text("p")) }
                return@each
            }
            val info = info(it.text("p"))
            assertEquals(it.text("kind"), info.kind.name.lowercase(), name)
            assertEquals("x" to 42uL, info.ref to info.seq, name)
            if (it.raw("envelope") == "refused") refuses(CanonicalError.BadLength, name) { info.envelope() }
            else {
                val row = it.rowOrNull("envelope")
                val envelope = info.envelope()
                assertEquals(row?.let { e -> listOf("prekey_id", "enc", "ct").map(e::text) }, envelope?.run { listOf(prekeyID.hex, sealed.enc.hex, hexOf(sealed.ct)) }, name)
                row?.done()
            }
        }
    }

    @Test fun pushPayloadsSplitAndReference() {
        val m = pushed("push-message.json")
        val e = need(m.envelope())
        val bundle = fixture("bundle-request.json")
        val phone = bundle.row("_keys").text("ben_phone_device_id")
        val sent = bundle.rows("envelopes").first { it.text("device_id") == phone }
        assertEquals(listOf("prekey_id", "enc", "ct").map(sent::text), listOf(e.prekeyID.bytes, e.sealed.enc.raw, e.sealed.ct).map(Base64URL::encode))
        val secret = Secret.owning(fixture("push-message.json").hex("_push_secret_hex"))
        assertEquals(m.ref, PushRef.of(secret, uuid(bundle.text("conversation_id"))))
        assertEquals(listOf(42uL, 41uL, 1uL, 0uL), listOf(m.seq, m.readSeq, m.rows, m.otherSenders))
        assertEquals(listOf("PushInfo", "SealedPush"), listOf(m, e).map { it.toString() })

        val hint = pushed("push-fetch-hint.json")
        assertEquals(null, hint.envelope())
        assertEquals(fixture("queue-row.json").number("q"), hint.queueRow)
        val names = listOf("push-clear.json", "push-mention.json", "push-unsend.json")
        assertEquals(listOf(PushInfo.Kind.Clear, PushInfo.Kind.Mentions, PushInfo.Kind.Unsend), names.map { pushed(it).kind })
    }

    @Test fun aRequestCarriesOnlyItsSeal() {
        val r = info("""{"k":"r","r":"x","s":0,"rs":0,"h":"AAAA"}""")
        assertEquals(PushInfo.Kind.Request to Blob(ByteArray(3)), r.kind to r.request)
        for (bad in listOf(
            """{"k":"r","r":"x","s":0,"rs":0}""", """{"k":"r","r":"x","s":0,"rs":0,"h":"AAAA","e":"AAAA"}""",
            """{"k":"r","r":"x","s":0,"rs":0,"h":"AAAA","n":1,"w":0}""", """{"k":"r","r":"x","s":0,"rs":0,"h":"AAAA","w":0}""",
            """{"k":"c","r":"x","s":0,"rs":0,"h":"AAAA"}""", """{"k":"x","r":"x","s":0,"rs":0,"f":1,"h":"AAAA"}""",
        )) assertThrows<MemberException>(bad) { info(bad) }
    }

    /** Every number of the wire is whole, also in a member that nobody knows. */
    @Test fun aFractionAnywhereIsRefused() {
        assertEquals(PushInfo.Kind.Clear, info("""{"k":"c","r":"x","s":42,"rs":0,"extra":5}""").kind)
        for (bad in listOf("""{"k":"c","r":"x","s":42,"rs":0,"extra":0.5}""", """{"k":"c","r":"x","s":42,"rs":0,"extra":[{"a":-1}]}"""))
            assertEquals(JSONError.BadNumber, assertThrows<JSONException>(bad) { info(bad) }.error)
    }

    // The seal of a request

    private val secret get() = Secret.owning(ByteArray(32) { 0x11 })

    /** Made by the server's own code for the secret 0x11 and the ids 0x05 and 0xC5 (`RequestPushSealTests.swift`). */
    private val fromServer = need(Base64URL.decode(
        "IFe0uQn55s9kP4abjUECrse4OxFQ_OoIfZ52n0dX63_yknYPbYHSLD1G_4rw2JFnyGhNvgi4ggO_d24UwvJqGQUS8Gk5HrevcoNVNuFXF_7Letylm9NLDHu-POAZn2C9VL2uNW3TnaNO2Q4QbkVLi3No-XR7aGiHNsWFimJnn14yfko8JA",
    ))

    @Test fun `each recorded seal of a request`() = vectors("push-request-seal.json") { file ->
        assertEquals("plain.pushreq.v1", file.text("label"))
        assertEquals(12, file.hex("nonce").size)
        val cases = file.rows("cases")
        assertEquals(19, cases.size)
        assertEquals(3, cases.count { !it.isNull("opens") })
        file.each("cases") {
            val opened = RequestPushSeal.open(it.hex("sealed"), Secret.owning(it.hex("push_secret")))
            val row = it.rowOrNull("opens")
            assertEquals(row?.let { o -> listOf("account", "conversation", "handle").map(o::text) }, opened?.run { listOf("$account", "$conversation", handle) }, it.text("name"))
            row?.done()
        }
    }

    @Test fun opensTheServersSeal() {
        val opened = need(RequestPushSeal.open(fromServer, secret))
        assertEquals(RequestPushSeal.Opened(id(0x05), id(0xC5), "plain.ana_1"), opened)
        assertEquals("Opened", "$opened")
    }

    /** Neither the key made for this one push nor what was in it stays, however the reading ends. */
    @Test fun `the key and the plaintext are cleared on every way out`() {
        class Stop : RuntimeException()
        fun key() = Secret.owning(secret.read { Crypto.hmacSHA256(secret, ByteWriter().apply { label("plain.pushreq.v1") }.data).raw })
        fun isCleared(key: Secret) = assertThrows<IllegalStateException> { key.read { } }
        val kept = ArrayList<ByteArray>()
        fun <T : Any> open(key: Secret, sealed: ByteArray = fromServer, read: () -> T?) =
            RequestPushSeal.decrypted(sealed, key) { expect('{'.code.toByte() == it[0]); kept += it; read() }
        val keys = List(4) { key() }
        assertEquals(7, open(keys[0]) { 7 })
        assertEquals(null, open<Int>(keys[1]) { null })
        assertThrows<Stop> { open<Int>(keys[2]) { throw Stop() } }
        assertEquals(null, open(keys[3], flipped(fromServer, 20)) { 7 })
        assertEquals(3, kept.size)
        for (plain in kept) expect(plain.all { it == 0.toByte() })
        keys.forEach(::isCleared)
        val closed = secret.also { it.close() }
        for (given in listOf(fromServer, ByteArray(0))) assertThrows<IllegalStateException> { RequestPushSeal.open(given, closed) }
    }

    @Test fun anythingElseDoesNotOpen() {
        assertEquals(null, RequestPushSeal.open(fromServer, Secret.owning(ByteArray(32) { 0x12 })))
        for (at in fromServer.indices) assertEquals(null, RequestPushSeal.open(flipped(fromServer, at), secret), "$at")
        for (size in listOf(0, 11, 12, 20, 27, 28, fromServer.size - 1)) assertEquals(null, taken("$size") { RequestPushSeal.open(fromServer.copyOf(size), secret) })
    }
}
