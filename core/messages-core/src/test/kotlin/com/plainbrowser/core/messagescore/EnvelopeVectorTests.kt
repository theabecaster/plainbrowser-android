package com.plainbrowser.core.messagescore

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows

/** What the pinned iPhone code sealed, padded, opened and refused, case by case. */
class EnvelopeVectorTests {
    private fun Row.id(name: String) = need(ID16.of(hex(name)))
    private fun Row.b32(name: String) = need(Bytes32.of(hex(name)))
    private fun Row.sealed() = SealedEnvelope(b32("enc"), hex("ct"))
    private fun sha256(bytes: ByteArray) = Crypto.sha256(bytes).hex

    private fun body(e: Row): ByteArray {
        val given = e.raw("body")
        if (given is String) return unhex(given)
        val repeated = e.row("body")
        val byte = repeated.int("byte").toByte()
        return ByteArray(repeated.int("count")) { byte }.also { repeated.done() }
    }

    @Test fun `what the iPhone sealed opens here, and what it refused is refused`() = vectors("hpke-seal.json") { file ->
        val suite = file.row("suite")
        assertEquals(listOf("base", "32", "1", "3", ""), listOf("mode", "kem_id", "kdf_id", "aead_id", "aad").map { suite.raw(it).toString() })
        suite.done()
        val prekey = PrekeyPrivate(Secret.owning(file.hex("recipient_prekey_private")))
        val sender = DeviceKey(Secret.owning(file.hex("sender_device_key_seed")))
        val account = file.id("recipient_account")
        val device = file.id("recipient_device")
        val info = file.hex("info")
        assertEquals(file.b32("sender_device_key"), sender.publicKey)
        assertEquals(file.b32("recipient_prekey"), prekey.publicKey)
        assertEquals(file.id("prekey_id"), prekey.prekeyID)
        assertEquals(hexOf(info), hexOf(Envelope.info(account, device, prekey.prekeyID)))
        var byHand = 0
        file.each("envelopes") { e ->
            val name = e.text("name")
            val body = body(e)
            val resend = e.on("resend")
            val p = assertDoesNotThrow<ByteArray>(name) { Envelope.decrypted(e.sealed(), prekey, account, device) { it.clone() } }
            assertEquals(e.text("p_sha256"), sha256(p), name)
            val opened = Envelope.open(e.sealed(), prekey, account, device)
            val h = opened.header
            assertEquals(e.text("h"), hexOf(opened.headerBytes), name)
            assertEquals(EnvelopeHeader.parse(e.hex("h")), h, name)
            assertEquals(e.text("class"), h.envelopeClass.wireName, name)
            assertEquals(e.text("notify"), h.notify.wireName, name)
            assertEquals(uuid(e.text("client_id")), h.clientID, name)
            assertEquals(e.number("sender_ts"), h.senderTs, name)
            assertEquals(e.b32("body_hash"), h.bodyHash, name)
            assertEquals(hexOf(body), hexOf(opened.body), name)
            assertEquals(e.text("sig"), hexOf(opened.sig), name)
            assertEquals(e.int("bucket"), opened.bucket, name)
            expect(opened.isSigned(sender.publicKey), name)
            // Our own seal of the same message: other bytes, the same content.
            val ours = Envelope.seal(h, body, sender, prekey.publicKey, resend)
            assertEquals(e.int("bucket") + 16, ours.ct.size, name)
            val back = assertDoesNotThrow<EnvelopePlaintext>(name) { Envelope.open(ours, prekey, account, device) }
            assertEquals(h, back.header, name)
            assertEquals(hexOf(body), hexOf(back.body), name)
            expect(back.isSigned(sender.publicKey) && ours.enc != e.sealed().enc, name)
            // With the key the iPhone used, our plaintext and info give its bytes.
            assertEquals(if (e.has("ephemeral_private")) "fixed ephemeral key" else "the pinned Envelope.seal, random", e.text("made_by"), name)
            if (e.has("ephemeral_private")) {
                byHand++
                val mine = Envelope.padded(h.encoded(), body, e.hex("sig"), resend, h.envelopeClass == EnvelopeClass.Ephemeral) {
                    sealedByHand(it, prekey.publicKey, Envelope.info(account, device, prekey.prekeyID), e.hex("ephemeral_private"))
                }
                assertEquals(e.sealed(), mine, name)
                // The steps inside HPKE are Bouncy Castle's, which shows none of them. They end in the bytes compared above; SP-2 compared each.
                e.unused("steps")
            }
        }
        assertEquals(6, byHand)
        file.each("refused") { e ->
            val key = PrekeyPrivate(Secret.owning(e.hex("recipient_prekey_private")))
            val refused = assertThrows<DecryptException>(e.text("name")) { Envelope.open(e.sealed(), key, e.id("recipient_account"), e.id("recipient_device")) }
            assertEquals(e.text("expect"), refused.failure.name.lowercase(), e.text("name"))
        }
        // A test of its own reads them, below.
        file.unused("other_writings")
        val body = "{}".toByteArray()
        val pair = TwoPeople()
        file.each("refused_keys") { e ->
            val key = e.b32("recipient_prekey")
            val h = pair.header(body).copy(prekeyID = Identifiers.prekeyID(key))
            val refused = assertThrows<SealException>(e.text("name")) { Envelope.seal(h, body, pair.anaKey, key) }
            assertEquals(e.text("expect"), refused.error.name.lowercase(), e.text("name"))
        }
    }

    /**
     * A public key can be written in more than one way: with its unused bit, or as a number past the prime. CryptoKit takes the writing as it
     * is, and the shared secret has that writing in it. So does Bouncy Castle: whether the owner of the key opens it is the same on both sides.
     */
    @Test fun `a prekey in another writing is sealed to as on the iPhone`() = fixtureOfVectors("hpke-seal.json").run {
        val body = "{}".toByteArray()
        val pair = TwoPeople()
        val cases = rows("other_writings")
        assertEquals(4, cases.size)
        for (e in cases) {
            val name = e.text("name")
            val given = e.b32("recipient_prekey")
            val prekey = PrekeyPrivate(Secret.owning(e.hex("recipient_prekey_private")))
            val h = pair.header(body).copy(prekeyID = Identifiers.prekeyID(given))
            assertEquals(e.id("prekey_id"), h.prekeyID, name)
            expect(given != prekey.publicKey, name)
            val info = Envelope.info(e.id("recipient_account"), e.id("recipient_device"), h.prekeyID)
            val theirs = Crypto.open(e.sealed(), prekey, info)
            assertEquals(e.on("opens"), theirs != null, name)
            val ours = Envelope.seal(h, body, pair.anaKey, given)
            assertEquals(e.on("opens"), Crypto.open(ours, prekey, Envelope.info(h.recipientAccount, h.recipientDevice, h.prekeyID)) != null, name)
            // With the ephemeral key of the file, the two make the same bytes for the writing that is in `context`.
            val p = e.hex("p")
            val context = e.b32("context")
            assertEquals(e.on("opens"), context == prekey.publicKey, name)
            assertEquals(SealedEnvelope(e.b32("fixed_enc"), e.hex("fixed_ct")), sealedByHand(p, context, info, e.hex("ephemeral_private")), name)
            e.done()
        }
    }

    /** The file that the pinned iPhone has opened (`contract-android/`). */
    @Test fun `what Kotlin sealed for the iPhone opens here`() {
        val folder = System.getenv("CONTRACT_FILES")?.let { "$it-android" } ?: "../../contract-android"
        val written = Row.of(File(folder, "messages/hpke-seal.json").readText(), "hpke-seal.json of Kotlin")
        val swift = fixtureOfVectors("hpke-seal.json")
        val prekey = PrekeyPrivate(Secret.owning(swift.hex("recipient_prekey_private")))
        val cases = written.rows("envelopes")
        assertEquals(swift.rows("envelopes").map { it.text("name") }, cases.map { it.text("name") })
        val suite = written.row("suite")
        val swiftSuite = swift.row("suite")
        for (name in listOf("mode", "kem_id", "kdf_id", "aead_id", "aad")) assertEquals(swiftSuite.raw(name).toString(), suite.raw(name).toString(), name)
        suite.done()
        written.unused("_note")
        written.done()
        for (e in cases) {
            val p = Envelope.decrypted(e.sealed(), prekey, swift.id("recipient_account"), swift.id("recipient_device")) { it.clone() }
            assertEquals(e.text("p_sha256"), sha256(p))
            assertEquals(e.int("bucket"), p.size)
            val opened = Envelope.open(e.sealed(), prekey, swift.id("recipient_account"), swift.id("recipient_device"))
            assertEquals(e.text("h"), hexOf(opened.headerBytes))
            assertEquals(hexOf(body(e)), hexOf(opened.body))
            assertEquals(e.text("sig"), hexOf(opened.sig))
            expect(opened.isSigned(swift.b32("sender_device_key")))
            // The size of the plaintext says whether it was made as a resend.
            assertEquals(e.on("resend"), p.size == MessagesRules.resendBucket)
            if (e.has("ephemeral_private")) {
                val again = sealedByHand(p, swift.b32("recipient_prekey"), swift.hex("info"), e.hex("ephemeral_private"))
                assertEquals(e.sealed(), again)
            }
            e.done()
        }
    }

    /** The part of `pushRefAndSnapshotMACVectors` that Android has. */
    @Test fun pushRefVector() {
        val row = fixture("protocol-vectors.json").row("push_ref")
        val ref = assertDoesNotThrow<String> { PushRef.of(Secret.owning(row.hex("push_secret")), row.id("conversation_id")) }
        assertEquals(row.text("ref_base64url"), ref)
    }

    @Test fun `every size is padded and read as on the iPhone`() = vectors("padding.json") { file ->
        val sig = file.hex("signature")
        assertEquals(file.numbers("buckets"), MessagesRules.paddingBuckets.map { it.toULong() })
        assertEquals(file.int("resend_bucket"), MessagesRules.resendBucket)
        assertEquals(file.int("ephemeral_bucket"), MessagesRules.ephemeralBucket)
        val pair = TwoPeople()
        val refused = ArrayList<Int>()
        file.each("sizes") { e ->
            val body = ByteArray(e.int("body_length")) { 0x20 }
            val what = "$e".take(120)
            val resend = e.on("resend")
            val ephemeral = e.on("ephemeral")
            val reply = if (e.on("reply")) ReplyTarget(id(1), id(2)) else null
            val c = if (ephemeral) EnvelopeClass.Ephemeral else EnvelopeClass.Message
            fun seal() = pair.seal(pair.header(body, c, Notify.None, reply = reply), body, resend)
            if (e.has("h")) {
                val h = e.hex("h")
                // Over the limit even of a resend: a header that nobody may read.
                if (body.size > MessagesRules.maxResendBodyBytes) {
                    assertThrows<CanonicalException>(what) { EnvelopeHeader.parse(h) }
                    refused += body.size
                    assertEquals("bodyLength", e.text("refused"), what)
                    assertEquals(SealError.BodyLength, assertThrows<SealException>(what) { seal() }.error, what)
                    return@each
                }
                val header = EnvelopeHeader.parse(h)
                assertEquals(hexOf(h), hexOf(header.encoded()), what)
                assertEquals(body.size.toUInt() to Crypto.sha256(body), header.bodyLen to header.bodyHash, what)
                assertEquals(reply != null, header.reply != null, what)
                assertEquals(ephemeral, header.envelopeClass == EnvelopeClass.Ephemeral, what)
            }
            if (e.has("refused")) {
                refused += body.size
                assertEquals(e.text("refused"), assertThrows<SealException>(what) { seal() }.error.name.replaceFirstChar { it.lowercase() }, what)
            } else {
                val p = Envelope.padded(e.hex("h"), body, sig, resend, ephemeral) { it.clone() }
                assertEquals(e.text("p_sha256"), sha256(p), what)
                assertEquals(e.int("bucket"), p.size, what)
                assertEquals(e.int("ct_length"), assertDoesNotThrow<SealedEnvelope>(what) { seal() }.ct.size, what)
                val read = Envelope.parse(p)
                assertEquals(listOf(e.text("h"), hexOf(body), hexOf(sig), "${p.size}"), listOf(hexOf(read.headerBytes), hexOf(read.body), hexOf(read.sig), "${read.bucket}"), what)
            }
        }
        expect(refused.size >= 8, "$refused")
        file.each("ciphertext_lengths") { assertEquals(it.on("legal"), Envelope.isCiphertextLength(it.int("length")), "$it") }
        file.each("plaintexts") { e ->
            when (val expected = e.text("expect")) {
                "parsed" -> assertDoesNotThrow<EnvelopePlaintext>(e.text("name")) { Envelope.parse(e.hex("p")) }
                "malformed" -> assertEquals(DecryptFailure.Malformed, assertThrows<DecryptException>(e.text("name")) { Envelope.parse(e.hex("p")) }.failure)
                else -> error("an unknown verdict: $expected")
            }
        }
    }

    @Test fun `every envelope has the outcome it has on the iPhone`() = vectors("opening.json") { file ->
        val prekey = PrekeyPrivate(Secret.owning(file.hex("prekey_private")))
        val own = OwnIdentity(file.id("own_account"), file.id("own_device"), file.text("own_handle"), file.text("own_name"))
        val conversation = file.id("conversation")
        val sender = file.id("sender_account")
        val device = file.id("sender_device")
        val key = file.b32("sender_device_key")
        val now = file.number("now")
        assertEquals(file.id("prekey_id"), prekey.prekeyID)
        val outcomes = HashSet<String>()
        file.each("cases") { e ->
            val name = e.text("name")
            val known = object : OpeningContext {
                var asked = 0
                val lookup = when (val given = e.text("sender_device_is")) {
                    "trusted" -> SenderDevice.Trusted(key)
                    "candidate" -> SenderDevice.Candidate(key)
                    "unknown" -> SenderDevice.Unknown
                    else -> error("an unknown device: $given")
                }
                val seen = e.on("seen_before")
                val verdict = when (val given = e.text("membership")) {
                    "member(isAdmin: false)" -> MembershipVerdict.Member
                    "needCommits" -> MembershipVerdict.NeedCommits
                    "notMember" -> MembershipVerdict.NotMember
                    "fork" -> MembershipVerdict.Fork
                    else -> error("an unknown membership: $given")
                }
                val isGroup = e.on("is_group")
                var place: Pair<ULong?, ULong?> = null to null

                override fun senderDevice(account: ID16, device: ID16, queue: ULong?) = lookup.also { asked++; place = queue to place.second }
                override fun hasReplay(key: ReplayKey) = seen
                override fun membership(conversation: ID16, version: ULong, hash: Bytes32, sender: ID16, seq: ULong?) = verdict.also { place = place.first to seq }
                override fun isGroup(conversation: ID16) = isGroup
            }
            val row = e.rowOrNull("row")?.let {
                QueueRowFields(
                    it.number("q"), it.number("seq"), conversation, it.id("sender_account"), device, it.id("client_id"), need(EnvelopeClass.named(it.text("class"))),
                    need(Notify.named(it.text("notify"))), if (it.isNull("retract_seq")) null else it.number("retract_seq"),
                ).also { _ -> it.done() }
            }
            val heldAt = e.rowOrNull("held_at")?.let { QueuePlace(it.number("q"), it.number("seq")).also { _ -> it.done() } }
            var notify: Notify? = null
            val outcome = try {
                val p = Envelope.open(e.sealed(), prekey, own.account, own.device)
                when (val checked = Opening.check(p, row, own, prekey.prekeyID, now, phoneBodies, known, heldAt)) {
                    is OpenOutcome.Accepted -> "accepted".also {
                        notify = checked.envelope.notify
                        assertEquals(sender, checked.envelope.header.senderAccount, name)
                        // Asked as of the envelope's own place.
                        assertEquals((row?.q ?: heldAt?.q) to (row?.seq ?: heldAt?.seq), known.place, name)
                    }
                    is OpenOutcome.Failed -> "failed, ${checked.why.wireName}"
                    OpenOutcome.Unverified -> "unverified"
                    OpenOutcome.Held -> "held"
                    OpenOutcome.NeedCommits -> "needCommits"
                }
            } catch (refused: DecryptException) {
                "failed, ${refused.failure.name.lowercase()}"
            }
            assertEquals(e.text("is"), outcome, name)
            assertEquals(e.textOrNull("notify"), notify?.wireName, name)
            outcomes += outcome
        }
        val all = OpenFailure.entries.map { "failed, ${it.wireName}" } + listOf("accepted", "unverified", "held", "needCommits", "failed, undecryptable")
        assertEquals(all.toSet(), outcomes)
        // The exporter's own: signatures it keeps, so that the file stays the same. Each is inside a ct above.
        file.unused("signatures")
    }

    @Test fun `every kind, class and notify is allowed as on the iPhone`() {
        val file = fixtureOfVectors("bodies.json")
        val matrix = file.row("matrix")
        for (kind in BodyKind.entries + null) for (c in EnvelopeClass.entries) {
            val line = "${kind?.wireName ?: "unknown"} ${c.wireName}"
            assertEquals(matrix.texts(line).toSet(), Notify.entries.filter { EnvelopeMatrix.allows(kind, c, it) }.map { it.wireName }.toSet(), line)
        }
        matrix.done()
        val server = file.row("server")
        for (c in EnvelopeClass.entries) {
            assertEquals(server.texts(c.wireName).toSet(), Notify.entries.filter { EnvelopeMatrix.serverAllows(c, it) }.map { it.wireName }.toSet(), c.wireName)
        }
        server.done()
    }
}
