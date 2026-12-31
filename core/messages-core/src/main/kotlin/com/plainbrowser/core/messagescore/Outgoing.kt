package com.plainbrowser.core.messagescore

/** Who of a chat gets a body. This account's other devices get a copy of each. None of them prints an account. */
sealed interface Recipients {
    /** Every member. Whoever is left out is named to the server: "Not delivered to Ana". */
    data object Everyone : Recipients

    /** Every member who can be sealed to, for what happens to a message or a chat. Nobody is named. */
    data object Members : Recipients

    /** One other member. A message for one is the copy for whoever was left out of it at first. */
    data class One(val account: ID16) : Recipients {
        override fun toString() = "One"
    }

    /** Those of [accounts] who are still members, for how far this account has read: whoever came later does not hear of it. */
    class Others(accounts: Set<ID16>) : Recipients {
        val accounts: Set<ID16> = java.util.Set.copyOf(accounts)
        override fun toString() = "Others"
    }

    /** This account's devices alone. */
    data object Own : Recipients
}

/**
 * Why a body is not one to send. [ClientID]: its id has no time in it. [Size]: it is empty or too long. [Kind]: nothing of Plain sends this kind by
 * itself, or nobody here knows it. [Audience]: this kind does not go to these. [Reply]: only a message answers one or calls somebody. [Target]: a message that never had a
 * place cannot be taken back. [Countdown]: this Plain does not send countdowns yet.
 */
enum class OutgoingError { ClientID, Size, Kind, Audience, Reply, Target, Countdown }

class OutgoingException(val error: OutgoingError) : MessagesRefusal(error.name)

/**
 * A body on its way out, and the only thing that is ever sealed for a chat. The class, the `notify` of each recipient and the message that is
 * taken back all come from the body itself, so that no caller can say of a body what it is not.
 */
class Outgoing private constructor(
    val clientID: ID16, val senderTs: ULong, private val json: JSONValue, private val bytes: ByteArray, val body: Body, val envelopeClass: EnvelopeClass,
    val to: Recipients, val reply: ReplyTarget?, private val pings: Set<ID16>,
) {
    val retractSeq: ULong? get() = (body as? Body.Unsend)?.targetSeq
    val isMessage: Boolean get() = body.kind?.isMessage == true

    /** What a person tells Plain Team, and nobody else. */
    internal val isForTeam: Boolean = isForTeam(json)

    /** What the server is asked to push to a device of [account], which is another one than the sender's. */
    fun notifyFor(account: ID16): Notify = when {
        body is Body.Unsend -> Notify.Retract
        body is Body.Reaction -> if (!body.remove && body.targetAuthor == account) Notify.Quiet else Notify.None
        isMessage -> if (account in pings || reply?.senderAccount == account) Notify.Ping else Notify.Normal
        else -> Notify.None
    }

    /** The body as it is sealed at the membership [hash]. A group's name or picture names the one that it is sealed at, or nobody takes it. */
    internal fun sealedAt(hash: Bytes32): ByteArray {
        if (body !is Body.GroupMeta || body.commit == hash) return bytes.clone()
        val members = (json as JSONValue.Object).members.map { if (it.name == "commit") JSONValue.Member(it.name, jsonOf(hash)) else it }
        return JSONValue.Object(members).sorted().serialized()
    }

    override fun toString() = "Outgoing"

    companion object {
        /**
         * Refuses with a [MessagesRefusal] what no phone would take, and what this Plain does not send.
         *
         * @param pings whom a message calls by name
         */
        fun of(clientID: ID16, body: ByteArray, to: Recipients, reader: BodyReader, reply: ReplyTarget? = null, pings: Set<ID16> = emptySet()): Outgoing {
            val senderTs = Identifiers.clientIDTimestamp(clientID) ?: refuse(OutgoingError.ClientID)
            val bytes = body.clone()
            if (bytes.size !in 1..MessagesRules.maxBodyBytes) refuse(OutgoingError.Size)
            val json = StrictJSON.parse(bytes)
            val read = reader.read(json)
            if (COUNTDOWNS.any { json.member(it) != null }) refuse(OutgoingError.Countdown)
            val envelopeClass = classOf(read, json)
            if (!fits(read, envelopeClass, to)) refuse(OutgoingError.Audience)
            if (read.kind?.isMessage != true && (reply != null || pings.isNotEmpty())) refuse(OutgoingError.Reply)
            if (read is Body.Unsend && read.targetSeq == 0uL) refuse(OutgoingError.Target)
            return Outgoing(clientID, senderTs, json, bytes, read, envelopeClass, to, reply, java.util.Set.copyOf(pings))
        }

        private val COUNTDOWNS = listOf(CountdownBody.MEMBER, CountdownBody.CHANGE, CountdownBody.ANSWER)

        private fun refuse(error: OutgoingError): Nothing = throw OutgoingException(error)

        private fun classOf(body: Body, json: JSONValue): EnvelopeClass = when (body.kind) {
            BodyKind.Text, BodyKind.Card, BodyKind.Media, BodyKind.File, BodyKind.Reaction -> EnvelopeClass.Message
            BodyKind.Edit, BodyKind.Unsend, BodyKind.Receipt, BodyKind.GroupMeta, BodyKind.Profile, BodyKind.ResendRequest -> EnvelopeClass.Control
            BodyKind.Sync -> EnvelopeClass.SelfCopy
            // A typing sign is no bundle, and a message sent again has its own sizes and rules.
            BodyKind.Typing, BodyKind.Resend -> refuse(OutgoingError.Kind)
            // "Your code was scanned" is the one message in a request.
            null -> if (Met.nonce(json) != null) EnvelopeClass.Message else if (isForTeam(json)) EnvelopeClass.Control else refuse(OutgoingError.Kind)
        }

        private fun isForTeam(json: JSONValue): Boolean = (json.member("t") as? JSONValue.Text)?.text in TeamBodies.personKinds

        private fun fits(body: Body, envelopeClass: EnvelopeClass, to: Recipients): Boolean = when (envelopeClass) {
            EnvelopeClass.Message -> to == Recipients.Everyone || body.kind?.isMessage == true && to is Recipients.One
            EnvelopeClass.SelfCopy -> to == Recipients.Own
            else -> when (body.kind) {
                BodyKind.ResendRequest, null -> to is Recipients.One
                // How far this account has read is for those who were there. Which messages came, or were read, is for who wrote them.
                BodyKind.Receipt -> if ((body as Body.Receipt).seq != null) to is Recipients.Others else to is Recipients.One
                else -> to == Recipients.Members || to is Recipients.One || to is Recipients.Others
            }
        }
    }
}
