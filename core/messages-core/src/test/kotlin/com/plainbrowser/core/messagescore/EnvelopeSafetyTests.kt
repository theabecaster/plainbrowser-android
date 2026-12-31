package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows

/** What an envelope must never do, each by name. */
class EnvelopeSafetyTests {
    private val pair = TwoPeople()
    private val content = "hunter2"
    private val body = """{"t":"text","text":"$content"}""".toByteArray()
    private val h = pair.header(body)
    private val sealed = pair.seal(h, body)
    private val info = Envelope.info(pair.ben, pair.benDevice, pair.benPrekey.prekeyID)

    /** Counts how often somebody asks for a body, also for one that is refused. */
    private class Watching : BodyReader {
        override val mentions = phoneBodies.mentions
        var reads = 0
        override fun read(json: JSONValue): Body {
            reads++
            return phoneBodies.read(json)
        }
    }

    private fun plaintext(header: EnvelopeHeader = h, signer: DeviceKey = pair.anaKey) =
        Envelope.padded(header.encoded(), body, signer.sign(Envelope.signedBytes(header.encoded())), false, false) { it.clone() }

    private fun check(p: EnvelopePlaintext, row: QueueRowFields? = pair.row(h), known: Known = pair.known, bodies: BodyReader = phoneBodies) =
        Opening.check(p, row, pair.benIdentity, pair.benPrekey.prekeyID, pair.now, bodies, known)

    @Test fun `a wrong recipient, sender device, conversation or version is refused before anything of the text is used`() {
        fun refused(what: String, expected: OpenOutcome, header: EnvelopeHeader, row: QueueRowFields? = pair.row(h), known: Known = pair.known) {
            val bodies = Watching()
            // Signed by Ana, so that only this is wrong.
            assertEquals(expected, check(Envelope.parse(plaintext(header)), row, known, bodies), what)
            assertEquals(0, bodies.reads, what)
        }
        val malformed = failed(OpenFailure.Malformed)
        val wrong = mapOf(
            "recipient" to h.copy(recipientAccount = id(9)), "recipient's device" to h.copy(recipientDevice = id(9)), "prekey" to h.copy(prekeyID = id(9)),
            "sender" to h.copy(senderAccount = id(9)), "sender's device" to h.copy(senderDevice = id(9)), "conversation" to h.copy(conversationID = id(9)),
        )
        for ((what, header) in wrong) refused(what, malformed, header)
        // Without a row, a device that nobody knows stops it.
        refused("sender's device, no row", OpenOutcome.Unverified, h.copy(senderDevice = id(9)), row = null)
        refused("a device that signs for another", failed(OpenFailure.Forged), h.copy(senderDevice = id(9)), row = null, known = Known(mapOf(id(9) to SenderDevice.Trusted(DeviceKey().publicKey))))
        // Sealed to another device, account or prekey it does not even open.
        for (other in listOf(Envelope.info(id(9), pair.benDevice, h.prekeyID), Envelope.info(pair.ben, id(9), h.prekeyID), Envelope.info(pair.ben, pair.benDevice, id(9)))) {
            assertEquals(DecryptFailure.Undecryptable, assertThrows<DecryptException> { pair.open(sealedByHand(plaintext(), pair.benPrekey.publicKey, other)) }.failure)
        }
        // Another version of the protocol is no envelope.
        for (version in listOf(0, 2, 255)) {
            val p = plaintext().also { it[0] = version.toByte() }
            assertEquals(DecryptFailure.Malformed, assertThrows<DecryptException> { pair.open(sealedByHand(p, pair.benPrekey.publicKey, info)) }.failure)
        }
        // Another version of the membership is asked for last, as on the iPhone: the body was read, and the outcome has nothing of it.
        val chain = object : OpeningContext by pair.known {
            override fun membership(conversation: ID16, version: ULong, hash: Bytes32, sender: ID16, seq: ULong?) = when {
                version > 1uL -> MembershipVerdict.NeedCommits
                version < 1uL || hash != h.membershipHash -> MembershipVerdict.Fork
                else -> MembershipVerdict.Member
            }
        }
        for ((header, outcome) in listOf(
            h.copy(membershipVersion = 2u) to OpenOutcome.NeedCommits, h.copy(membershipVersion = 0u) to failed(OpenFailure.MembershipFork),
            h.copy(membershipHash = Bytes32.zero) to failed(OpenFailure.MembershipFork),
        )) {
            assertEquals(outcome, Opening.check(Envelope.parse(plaintext(header)), pair.row(header), pair.benIdentity, h.prekeyID, pair.now, phoneBodies, chain))
        }
        accepted(Opening.check(Envelope.parse(plaintext()), pair.row(h), pair.benIdentity, h.prekeyID, pair.now, phoneBodies, chain))
    }

    /** The store is asked about exactly what the header says. */
    @Test fun `the membership is asked for the envelope's own version, hash, sender and conversation`() {
        val asked = ArrayList<Any?>()
        val known = object : OpeningContext by pair.known {
            override fun senderDevice(account: ID16, device: ID16, queue: ULong?) = pair.known.senderDevice(account, device, queue).also { asked.add(listOf(account, device, queue)) }
            override fun hasReplay(key: ReplayKey) = false.also { asked.add(key) }
            override fun membership(conversation: ID16, version: ULong, hash: Bytes32, sender: ID16, seq: ULong?) =
                MembershipVerdict.Member.also { asked.add(listOf(conversation, version, hash, sender, seq)) }
            override fun isGroup(conversation: ID16) = true.also { asked.add(conversation) }
        }
        val opened = accepted(Opening.check(pair.open(sealed), pair.row(h), pair.benIdentity, pair.benPrekey.prekeyID, pair.now, phoneBodies, known))
        val key = ReplayKey(pair.ana, pair.anaDevice, h.clientID)
        assertEquals(
            listOf<Any?>(
                listOf(pair.ana, pair.anaDevice, 5uL), key, listOf(pair.conversation, 1uL, h.membershipHash, pair.ana, 9uL), pair.conversation,
            ),
            asked,
        )
        assertEquals(key, opened.replayKey)
    }

    @Test fun `every single changed byte of an envelope is refused`() {
        pair.open(sealed)
        fun refused(changed: SealedEnvelope, what: String) =
            assertEquals(DecryptFailure.Undecryptable, assertThrows<DecryptException>(what) { pair.open(changed) }.failure, what)
        val enc = sealed.enc.raw
        val ct = sealed.ct
        for (bit in 0..7) for (at in enc.indices) refused(SealedEnvelope(need(Bytes32.of(flipped(enc, at, 1 shl bit))), ct), "enc $at, bit $bit")
        for (at in ct.indices) refused(SealedEnvelope(sealed.enc, flipped(ct, at, 1 shl (at % 8))), "ct $at")
        for (size in listOf(0, 1, 15, 16, 17, 272, ct.size - 1)) refused(SealedEnvelope(sealed.enc, ct.copyOf(size)), "cut to $size")
        refused(SealedEnvelope(sealed.enc, ct + 0), "one more")
    }

    /** A stranger chooses these bytes, and the queue gives them again at every start: they may never throw anything else. */
    @Test fun `no length and no key makes the library throw something of its own`() {
        val buckets = MessagesRules.paddingBuckets + MessagesRules.resendBucket + MessagesRules.ephemeralBucket
        val sizes = (0..64) + buckets.flatMap { listOf(it, it + 16) }.flatMap { it - 1..it + 1 } + (1 shl 20)
        val random = java.util.Random(4)
        val points = listOf(sealed.enc, Bytes32.zero, need(Bytes32.of(ByteArray(32) { -1 })))
        for (size in sizes.distinct()) for (ct in listOf(ByteArray(size), ByteArray(size).also(random::nextBytes))) for (enc in points) {
            val refused = assertThrows<DecryptException>("$size bytes") { pair.open(SealedEnvelope(enc, ct)) }
            assertEquals(DecryptFailure.Undecryptable, refused.failure, "$size bytes")
        }
    }

    /** Whoever has the prekey can seal anything; the signature covers the header, the header the body, and the padding says nothing. */
    @Test fun `every single changed byte inside an envelope is refused`() {
        val p = plaintext()
        accepted(check(Envelope.parse(p)))
        val outcomes = HashMap<String, Int>()
        for (at in p.indices) {
            val outcome = try {
                // As the server would send it: the row says what the header says.
                Envelope.parse(flipped(p, at)).let { check(it, pair.row(it.header)) }.toString()
            } catch (refused: DecryptException) {
                refused.failure.name
            }
            expect(outcome != "Accepted", "byte $at")
            outcomes.merge(outcome, 1, Int::plus)
        }
        // The padding, what is no header, and the bindings; the device; and the signature for the rest of the header and for itself.
        assertEquals(setOf("Malformed", "Failed(why=Malformed)", "Unverified", "Failed(why=Forged)"), outcomes.keys)
        expect(outcomes.getValue("Failed(why=Forged)") >= 64 + 16 + 8 + 32, "$outcomes")
    }

    @Test fun `a refusal says one word, without a cause and without a trace into the library`() {
        val low = SealedEnvelope(Bytes32.zero, sealed.ct)
        val closed = listOf(
            { pair.open(SealedEnvelope(sealed.enc, flipped(sealed.ct, 3))) }, { pair.open(low) }, { pair.open(SealedEnvelope(sealed.enc, ByteArray(0))) },
            { Envelope.open(sealed, PrekeyPrivate(), pair.ben, pair.benDevice) }, { Envelope.open(sealed, pair.benPrekey, pair.ben, id(9)) },
        )
        val short = ByteArray(256)
        val broken = listOf({ Envelope.parse(short) }, { Envelope.parse(ByteArray(3)) }, { Envelope.parse(plaintext().also { it[511] = 1 }) }, { Envelope.parse(plaintext().also { it[1] = 9 }) })
        for ((name, cases) in listOf("Undecryptable" to closed, "Malformed" to broken)) for (case in cases) {
            val refused = assertThrows<DecryptException> { case().header }
            assertEquals(listOf(name, null, 0), listOf(refused.message, refused.cause, refused.suppressed.size))
            expect(refused.stackTrace.none { "bouncycastle" in it.className }, "the trace shows where the library stopped")
        }
        // What a caller gets for anything else is one word for our own store, and nothing of the message.
        for (outcome in listOf(failed(OpenFailure.Forged), failed(OpenFailure.Malformed), OpenOutcome.Unverified, OpenOutcome.Held, OpenOutcome.NeedCommits)) {
            expect(outcome.toString().length < 24, "$outcome")
        }
    }

    /** Every class of the module, from its compiled files, so that nobody has to remember a new one here. */
    private val classes: List<Class<*>> = run {
        val root = java.io.File(Crypto::class.java.protectionDomain.codeSource.location.toURI())
        root.walk().filter { it.extension == "class" && it.name != "module-info.class" }
            .map { Class.forName(it.relativeTo(root).path.removeSuffix(".class").replace(java.io.File.separatorChar, '.'), false, javaClass.classLoader) }.toList()
    }

    /**
     * Nobody gives a seal its randomness: no function of the module takes a source for it, and every function that seals and is not private is written
     * down here with all that it takes. A new one fails until somebody has looked at it.
     */
    @Test fun `a nonce or an ephemeral key cannot be given from outside`() {
        expect(classes.size > 100 && AccountData::class.java in classes, "${classes.size}")
        val methods = classes.flatMap { it.declaredMethods.toList() }.filter { "lambda" !in it.name && !it.isSynthetic }
        // An internal function of a public class has a $ in its name; to other modules it is not there.
        val (internal, public) = methods.filter { java.lang.reflect.Modifier.isPublic(it.modifiers) && it.parameterCount > 0 }
            .filter { Regex("seal(?!ed)").matchesAt(it.name, 0) || it.returnType == SealedEnvelope::class.java }.partition { '$' in it.name }
        fun written(doors: List<java.lang.reflect.Method>) =
            doors.map { d -> "${d.declaringClass.simpleName}.${d.name.substringBefore('$')}(${d.parameterTypes.joinToString { it.simpleName }})" }.sorted()
        // The first two take a key for the tests of recorded files, and the last two a nonce, which AccountSeal and AttachmentCipher make.
        assertEquals(
            listOf(
                "AttachmentCipher.seal(byte[], Bytes32)", "AttachmentCipher.sealFile(File, File, Bytes32, Function1)",
                "Crypto.seal(byte[], Bytes32, byte[], SharedSecret)", "Crypto.sealBox(Secret, byte[], byte[], byte[])",
                "Crypto.sealChunk(Bytes32, byte[], byte[], byte[], int, byte[])",
            ),
            written(internal),
        )
        assertEquals(
            listOf(
                "AccountData.sealRecord(HistoryRecord)",
                "AccountData.sealRecord(ID16, byte[])",
                "AccountData.sealSettings(byte[])",
                "AccountSeal.seal(byte[], Secret, ID16, byte[])",
                "AttachmentCipher.seal(byte[])",
                "AttachmentCipher.sealFile(File, File, Function1)",
                "BundleSealer.seal(Seal, ID16, DeviceKey)",
                "DeviceJoin.seal(Answer, Code)",
                "Envelope.seal(EnvelopeHeader, byte[], DeviceKey, Bytes32, boolean)",
                "ProfileSeal.seal(AccountProfile, AccountKey, ID16)",
            ),
            written(public),
        )
        val all = (methods.flatMap { it.parameterTypes.toList() } + classes.flatMap { c -> c.declaredConstructors.flatMap { it.parameterTypes.toList() } }).map { it.name }
        expect(all.none { "Random" in it || "KeyPair" in it || "HPKE" in it }, "$all")
    }

    @Test fun `no ephemeral key is used twice, not by many threads either`() {
        val made = java.util.concurrent.ConcurrentLinkedQueue<SealedEnvelope>()
        val threads = List(4) { Thread { repeat(100) { made += pair.seal(h, body) } }.also(Thread::start) }
        threads.forEach(Thread::join)
        assertEquals(400, made.size)
        assertEquals(400, made.map { it.enc }.toSet().size)
        assertEquals(400, made.map { hexOf(it.ct).take(32) }.toSet().size)
    }

    @Test fun `the plaintext is cleared on every way out`() {
        class Stop : RuntimeException()
        val kept = ArrayList<ByteArray>()
        fun <T> keeping(p: ByteArray, result: () -> T): T { expect(p.any { it != 0.toByte() }); kept += p; return result() }
        val head = h.encoded()
        val sig = ByteArray(64) { 1 }
        Envelope.padded(head, body, sig, false, false) { keeping(it) { 1 } }
        assertThrows<Stop> { Envelope.padded(head, body, sig, false, false) { keeping<Int>(it) { throw Stop() } } }
        Envelope.decrypted(sealed, pair.benPrekey, pair.ben, pair.benDevice) { keeping(it) { 1 } }
        assertThrows<Stop> { Envelope.decrypted(sealed, pair.benPrekey, pair.ben, pair.benDevice) { keeping<Int>(it) { throw Stop() } } }
        assertEquals(4, kept.size)
        for (p in kept) expect(p.all { it == 0.toByte() })
        // What was read out of it stays.
        assertEquals(String(body), String(pair.open(sealed).body))
    }

    /** The keys are the caller's: they are only lent, also when it goes wrong, and one that is closed is a mistake, not a refusal. */
    @Test fun `a key is lent only for the call, and a closed one is a mistake`() {
        val device = DeviceKey()
        val prekey = PrekeyPrivate()
        val header = h.copy(prekeyID = prekey.prekeyID)
        val mine = Envelope.seal(header, body, device, prekey.publicKey)
        Envelope.open(mine, prekey, pair.ben, pair.benDevice)
        assertThrows<DecryptException> { Envelope.open(sealed, prekey, pair.ben, pair.benDevice) }
        // Nobody holds them now: closing throws while a secret is lent.
        device.close()
        prekey.close()
        assertThrows<IllegalStateException> { Envelope.seal(header, body, device, prekey.publicKey) }
        assertThrows<IllegalStateException> { Envelope.open(mine, prekey, pair.ben, pair.benDevice) }
        val secret = Secret.random()
        PushRef.of(secret, id(1))
        secret.close()
        assertThrows<IllegalStateException> { PushRef.of(secret, id(1)) }
    }

    @Test fun `nothing of an envelope is printed`() {
        val p = pair.open(sealed)
        val opened = check(p) as OpenOutcome.Accepted
        val own = pair.benIdentity.copy(handle = content, name = content)
        val previous = Body.Unsend.Previous(1u, id(1), content)
        val printed = mapOf(
            "SealedEnvelope" to sealed, "EnvelopePlaintext" to p, "EnvelopeHeader" to h, "ReplyTarget" to ReplyTarget(id(1), id(2)), "OwnIdentity" to own,
            "QueueRowFields" to pair.row(h), "ReplayKey" to opened.envelope.replayKey, "Accepted" to opened, "OpenedEnvelope" to opened.envelope,
            "Unsend" to Body.Unsend(id(1), 1u, previous), "Previous" to previous, "Show" to PushOutcome.Show(opened.envelope),
        )
        for ((name, value) in printed) assertEquals(name, value.toString())
        assertEquals("Unsend", PushOutcome.Unsend(id(1), id(2), 1u, previous).toString())
    }

    /** The sum of a time and a span must not turn over. */
    @Test fun `at the end of time an envelope of today is stale, and one of then is in time`() {
        val then = h.copy(senderTs = ULong.MAX_VALUE)
        expect(Opening.isInTime(then, ULong.MAX_VALUE, MessagesRules.nseMaxAgeMs))
        expect(Opening.isInTime(then, ULong.MAX_VALUE - 600_000u, MessagesRules.nseMaxAgeMs))
        expect(!Opening.isInTime(then, ULong.MAX_VALUE - 600_001u, MessagesRules.nseMaxAgeMs))
        expect(!Opening.isInTime(h, ULong.MAX_VALUE, MessagesRules.recipientMaxAgeMs))
        for (now in listOf(ULong.MAX_VALUE, ULong.MAX_VALUE - 600_000u, ULong.MAX_VALUE - 599_999u)) {
            assertEquals(failed(OpenFailure.Stale), Opening.check(pair.open(sealed), pair.row(h), pair.benIdentity, h.prekeyID, now, phoneBodies, pair.known))
        }
    }

    @Test fun `a header names a body that can be`() {
        for (length in listOf(1u, 21_000u)) assertEquals(length, assertDoesNotThrow<EnvelopeHeader> { EnvelopeHeader.parse(h.copy(bodyLen = length).encoded()) }.bodyLen)
        for (length in listOf(0u, 21_001u, UInt.MAX_VALUE)) {
            assertEquals(CanonicalError.BadCount, assertThrows<CanonicalException>("$length") { EnvelopeHeader.parse(h.copy(bodyLen = length).encoded()) }.error)
        }
    }

    @Test fun `what an envelope was made of can change afterwards`() {
        val ct = sealed.ct
        val before = hexOf(ct)
        val mine = SealedEnvelope(sealed.enc, ct)
        ct.fill(0)
        mine.ct.fill(0)
        assertEquals(listOf(before, before), listOf(sealed, mine).map { hexOf(it.ct) })
        assertEquals(sealed, mine)
        expect(sealed != SealedEnvelope(Bytes32.zero, sealed.ct) && sealed != SealedEnvelope(sealed.enc, flipped(sealed.ct, 0)))
        val p = pair.open(sealed)
        for (part in listOf(p.body, p.sig, p.headerBytes, p.signedBytes)) part.fill(0)
        assertEquals(pair.open(sealed), p)
        expect(p.isSigned(pair.anaKey.publicKey))
        // Equal is what has the same content, and nothing else.
        val other = pair.open(pair.seal(h, body))
        expect(p.header == other.header && other.isSigned(pair.anaKey.publicKey))
        expect(p != Envelope.parse(plaintext(h.copy(notify = Notify.Ping))) && sealed != pair.seal(h, body))
    }
}
