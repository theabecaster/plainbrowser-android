package com.plainbrowser.core.messagescore

/** The name of a conversation in a push (wire 13). Only the server and this device can make it; it says nothing to anybody else. */
object PushRef {
    fun of(pushSecret: Secret, conversation: ID16): String {
        val mac = Crypto.hmacSHA256(pushSecret, ByteWriter().apply { label("plain.pushref.v1"); id(conversation) }.data)
        return Base64URL.encode(mac.raw.copyOf(16))
    }
}

/**
 * What a push may trust: the part of the store that the iPhone gives its notification extension as a file (MS-033), as it is at one moment. A
 * change that waits for a person is never in it. One that does not agree with itself is refused when it is made, as the iPhone refuses the file.
 */
class PushView(val own: OwnIdentity, val ownList: SignedDeviceList, contacts: List<Contact>, conversations: List<Conversation>) {
    val contacts: List<Contact> = java.util.List.copyOf(contacts)
    val conversations: List<Conversation> = java.util.List.copyOf(conversations)

    init { if (ownList.list.accountID != own.account) throw CanonicalException(CanonicalError.BadValue) }

    fun contact(account: ID16): Contact? = contacts.firstOrNull { it.accountID == account }
    fun conversation(id: ID16): Conversation? = conversations.firstOrNull { it.id == id }
    override fun toString() = "PushView"

    /** [list] is the accepted list of [accountID] under the key that is pinned, and [removed] is what was ever removed from it. */
    class Contact(val accountID: ID16, pinnedKey: Bytes32, val state: KeyState, val list: SignedDeviceList, removed: Set<ID16>, val isBlocked: Boolean) {
        constructor(trust: ContactTrust, isBlocked: Boolean) : this(trust.accountID, trust.pinnedKey, trust.state, trust.head, trust.removed.keys, isBlocked)

        val removed: Set<ID16> = java.util.Set.copyOf(removed)

        init { if (list.list.accountID != accountID || list.list.accountKey != pinnedKey) throw CanonicalException(CanonicalError.BadValue) }

        override fun toString() = "Contact"
    }

    class Conversation(
        val id: ID16, val isGroup: Boolean, val membershipVersion: ULong, val membershipHash: Bytes32, members: Set<ID16>,
        /** False while it is a request. */
        val isAccepted: Boolean,
    ) {
        val members: Set<ID16> = java.util.Set.copyOf(members)
        override fun toString() = "Conversation"
    }
}

enum class PushKind { Messages, Mentions, Unsend }

/** What a push becomes (protocol 8, "Opening in the NSE"). */
sealed interface PushOutcome {
    /** Everything held: show it. */
    class Show(val envelope: OpenedEnvelope) : PushOutcome {
        override fun toString() = "Show"
    }

    /** A message, and something did not hold: "New message", without a sound. */
    data object Generic : PushOutcome

    /**
     * Take away the rows of [conversation] that show the message [target], which stands at [targetSeq] by the word of its sender, not of the
     * server. [rebuild] is what the row may show again; null when it goes.
     */
    data class Unsend(val conversation: ID16, val target: ID16, val targetSeq: ULong, val rebuild: Body.Unsend.Previous?) : PushOutcome {
        override fun toString() = "Unsend"
    }

    /** An unsend, and something did not hold: change nothing. */
    data object Nothing : PushOutcome
}

/**
 * The shorter opening of an envelope that a push carries (MS-034). It asks no server, writes nothing and leaves no replay record: the queue
 * brings the envelope again. It shows content only when every step holds against the [PushView]. All failures look the same, so the steps
 * need not have the iPhone's order.
 */
object PushOpening {
    /** The conversation that a push names; null: change nothing. */
    fun conversation(ref: String, view: PushView, pushSecret: Secret): ID16? = view.conversations.firstOrNull { PushRef.of(pushSecret, it.id) == ref }?.id

    /** [readSeq] is how far this account has read, by the push. [prekey] is null when it is gone. */
    fun open(
        sealed: SealedEnvelope, kind: PushKind, ref: String, readSeq: ULong, prekey: PrekeyPrivate?, view: PushView, pushSecret: Secret, nowMs: ULong,
        bodies: BodyReader,
    ): PushOutcome {
        val failure = if (kind == PushKind.Unsend) PushOutcome.Nothing else PushOutcome.Generic
        val own = view.own
        // 1. Open it. 2. The bindings that a push has.
        val p = try {
            Envelope.open(sealed, prekey ?: return failure, own.account, own.device)
        } catch (_: DecryptException) {
            return failure
        }
        val h = p.header
        if (h.recipientAccount != own.account || h.recipientDevice != own.device || h.prekeyID != prekey.prekeyID || !p.isBodyOfHeader()) return failure
        // 3. The sender, their device and its signature.
        val key = senderList(h, view)?.list?.device(h.senderDevice)?.deviceKey
        if (key == null || !p.isSigned(key)) return failure
        // 4. An accepted conversation, in the membership this phone has now, and the sender is in it.
        val conversation = view.conversation(h.conversationID) ?: return failure
        val holds = conversation.isAccepted && conversation.membershipVersion == h.membershipVersion &&
            conversation.membershipHash == h.membershipHash && h.senderAccount in conversation.members
        if (!holds) return failure
        // 5. The push is about this conversation. 6. It is not from the future, and no older than a notification may be.
        if (PushRef.of(pushSecret, h.conversationID) != ref || !Opening.isInTime(h, nowMs, MessagesRules.nseMaxAgeMs)) return failure
        // 7. The body, its class and size.
        val json = Opening.json(p) ?: return failure
        val body = Opening.body(json, bodies) ?: return failure
        if (!Opening.hasPlainSize(p) || !EnvelopeMatrix.allows(body.kind, h.envelopeClass, h.notify)) return failure

        if (kind == PushKind.Unsend) {
            if (body !is Body.Unsend || h.envelopeClass != EnvelopeClass.Control || h.notify != Notify.Retract) return failure
            // 8. Shown again is only the sender's own message, for they can vouch for no other, and only one that is not read.
            return PushOutcome.Unsend(
                h.conversationID, body.target, body.targetSeq, body.previous?.takeIf { it.sender == h.senderAccount && it.seq > readSeq },
            )
        }
        if (h.envelopeClass != EnvelopeClass.Message || !(body.kind?.isMessage == true || body.kind == BodyKind.Reaction)) return failure
        // The server chose the kind of the push: in one for messages a ping counts as lowered.
        val asked = if (kind == PushKind.Messages && h.notify == Notify.Ping) Notify.Normal else h.notify
        val ranges = bodies.mentions.ranges(json)
        return PushOutcome.Show(OpenedEnvelope(p, body, ranges, EnvelopeMatrix.effectiveNotify(asked, h, body, ranges, own, conversation.isGroup, bodies.mentions)))
    }

    /** The list that the sender's device has to be in; null for a sender whose messages are not shown. */
    private fun senderList(h: EnvelopeHeader, view: PushView): SignedDeviceList? {
        if (h.senderAccount == view.own.account) return view.ownList
        val contact = view.contact(h.senderAccount) ?: return null
        val isTrusted = contact.state != KeyState.Changed && !contact.isBlocked && h.senderDevice !in contact.removed
        return if (isTrusted) contact.list else null
    }
}
