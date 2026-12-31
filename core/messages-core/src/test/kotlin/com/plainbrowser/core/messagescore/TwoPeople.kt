package com.plainbrowser.core.messagescore

import org.bouncycastle.crypto.AsymmetricCipherKeyPair
import org.bouncycastle.crypto.hpke.HPKE
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters

/** What a phone knows, given by the test. */
data class Known(
    val devices: Map<ID16, SenderDevice> = emptyMap(), val replay: Set<ReplayKey> = emptySet(), val verdict: MembershipVerdict = MembershipVerdict.Member,
    val group: Boolean = true,
) : OpeningContext {
    override fun senderDevice(account: ID16, device: ID16, queue: ULong?) = devices[device] ?: SenderDevice.Unknown
    override fun hasReplay(key: ReplayKey) = key in replay
    override fun membership(conversation: ID16, version: ULong, hash: Bytes32, sender: ID16, seq: ULong?) = verdict
    override fun isGroup(conversation: ID16) = group
}

/** Ana and Ben with a device each (`Pair` of the Swift tests), for envelopes that the tests make. Ben is the one who opens. */
class TwoPeople {
    val ana = id(0xA1)
    val anaDevice = id(0xA2)
    val ben = id(0xB1)
    val benDevice = id(0xB2)
    val anaKey = DeviceKey()
    val benPrekey = PrekeyPrivate()
    val conversation = id(0xC0)
    val now: ULong = 1_796_342_400_000u
    val benIdentity = OwnIdentity(ben, benDevice, "ben")
    val known = Known(mapOf(anaDevice to SenderDevice.Trusted(anaKey.publicKey)))

    fun header(
        body: ByteArray, c: EnvelopeClass = EnvelopeClass.Message, notify: Notify = Notify.Normal, client: ID16 = Identifiers.makeClientID(now),
        reply: ReplyTarget? = null, sender: ID16 = ana,
    ) = EnvelopeHeader(
        c, notify, conversation, 1u, Crypto.sha256("m".toByteArray()), sender, anaDevice, ben, benDevice, benPrekey.prekeyID, client,
        need(Identifiers.clientIDTimestamp(client)), reply, body.size.toUInt(), Crypto.sha256(body),
    )

    fun row(h: EnvelopeHeader, notify: Notify = h.notify, retract: ULong? = null) =
        QueueRowFields(5u, 9u, h.conversationID, h.senderAccount, h.senderDevice, h.clientID, h.envelopeClass, notify, retract)

    fun seal(h: EnvelopeHeader, body: ByteArray, resend: Boolean = false) = Envelope.seal(h, body, anaKey, benPrekey.publicKey, resend)
    fun open(sealed: SealedEnvelope) = Envelope.open(sealed, benPrekey, ben, benDevice)

    /** Seals, opens and checks, as Ben's device does. */
    fun roundTrip(
        json: String, c: EnvelopeClass = EnvelopeClass.Message, notify: Notify = Notify.Normal, rowNotify: Notify = notify, retract: ULong? = null,
        reply: ReplyTarget? = null, context: Known = known, resend: Boolean = false, client: ID16 = Identifiers.makeClientID(now),
    ): OpenOutcome {
        val body = json.toByteArray()
        val h = header(body, c, notify, client, reply)
        val row = if (c == EnvelopeClass.Ephemeral) null else row(h, rowNotify, retract)
        return Opening.check(open(seal(h, body, resend)), row, benIdentity, benPrekey.prekeyID, now, phoneBodies, context)
    }
}

fun failed(why: OpenFailure): OpenOutcome = OpenOutcome.Failed(why)
fun accepted(outcome: OpenOutcome, message: String = ""): OpenedEnvelope {
    expect(outcome is OpenOutcome.Accepted, "$message $outcome")
    return (outcome as OpenOutcome.Accepted).envelope
}

/** The reader of the app, with the iPhone's emoji and the JVM's characters. */
val phoneBodies = Bodies(IPhoneEmoji, JvmCharacters)

/** Seals with Bouncy Castle itself, for what the code under test does not make: with a given ephemeral key, or a plaintext that is wrong. */
fun sealedByHand(p: ByteArray, prekey: Bytes32, info: ByteArray, ephemeral: ByteArray? = null): SealedEnvelope {
    val hpke = HPKE(HPKE.mode_base, HPKE.kem_X25519_SHA256, HPKE.kdf_HKDF_SHA256, HPKE.aead_CHACHA20_POLY1305)
    val to = X25519PublicKeyParameters(prekey.raw)
    val pair = ephemeral?.let { X25519PrivateKeyParameters(it) }?.let { AsymmetricCipherKeyPair(it.generatePublicKey(), it) }
    val context = if (pair == null) hpke.setupBaseS(to, info) else hpke.setupBaseS(to, info, pair)
    return SealedEnvelope(need(Bytes32.of(context.encapsulation)), context.seal(ByteArray(0), p))
}

fun flipped(bytes: ByteArray, at: Int, bits: Int = 1) = bytes.clone().also { it[at] = (it[at].toInt() xor bits).toByte() }
