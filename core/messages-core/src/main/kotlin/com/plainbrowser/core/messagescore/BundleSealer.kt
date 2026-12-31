package com.plainbrowser.core.messagescore

/**
 * One bundle as it goes to the server (wire 5), each time with the same bytes. [hash] covers all of [input]. A bundle that is sealed anew is
 * another one, with another hash.
 */
class SealedBundle internal constructor(val input: BundleHashInput) {
    val hash: Bytes32 = input.hash()
    private val json: ByteArray = objectOf(
        "client_id" to jsonOf(input.clientID), "conversation_id" to jsonOf(input.conversationID), "membership_version" to jsonOf(input.membershipVersion),
        "membership_hash" to jsonOf(input.membershipHash), "excluded" to JSONValue.Array(input.excluded.sorted().map { jsonOf(it) }),
        "retract_seq" to (input.retractSeq?.let { jsonOf(it) } ?: JSONValue.Null), "hash" to jsonOf(hash), "envelopes" to JSONValue.Array(input.envelopes.map(::envelope)),
    ).serialized()

    /** The body of the request. */
    val request: ByteArray get() = json.clone()

    override fun toString() = "SealedBundle"

    private fun envelope(e: BundleHashInput.Envelope): JSONValue = objectOf(
        "device_id" to jsonOf(e.deviceID), "prekey_id" to jsonOf(Base64URL.encode(e.prekeyID.bytes)), "class" to jsonOf(e.envelopeClass.wireName),
        "notify" to jsonOf(e.notify.wireName), "enc" to jsonOf(e.sealed.enc), "ct" to jsonOf(Base64URL.encode(e.sealed.ct)),
    )
}

/** Signs and seals a plan: the same body for each device, for this account's own as a `self` copy. The one way out for every body of a chat. */
object BundleSealer {
    /**
     * @param device this device of the sender, and its [key]
     * @throws MessagesRefusal when the plan makes no bundle, as with two accounts that name one device
     */
    fun seal(plan: BundlePlan.Seal, device: ID16, key: DeviceKey): SealedBundle {
        val outgoing = plan.outgoing
        val body = outgoing.sealedAt(plan.state.hash)
        try {
            val bodyHash = Crypto.sha256(body)
            val envelopes = plan.targets.map { target ->
                val isOwn = target.account == plan.own
                val prekey = target.prekey.prekey
                val header = EnvelopeHeader(
                    if (isOwn) EnvelopeClass.SelfCopy else outgoing.envelopeClass, if (isOwn) Notify.None else outgoing.notifyFor(target.account), plan.conversation,
                    plan.state.version, plan.state.hash, plan.own, device, target.account, target.device, prekey.prekeyID, outgoing.clientID, outgoing.senderTs,
                    outgoing.reply, body.size.toUInt(), bodyHash,
                )
                BundleHashInput.Envelope(target.device, header.prekeyID, header.envelopeClass, header.notify, Envelope.seal(header, body, key, prekey.prekeyPub))
            }
            return SealedBundle(BundleHashInput(outgoing.clientID, plan.conversation, plan.state.version, plan.state.hash, outgoing.retractSeq, plan.excluded, envelopes))
        } finally {
            body.fill(0)
        }
    }
}
