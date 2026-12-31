package com.plainbrowser.core.messagescore

/** This device, and what its person is called now, for the rule of `ping`. Null for a name that is not known. */
data class OwnIdentity(val account: ID16, val device: ID16, val handle: String?, val name: String? = null) {
    override fun toString() = "OwnIdentity"
}

/** What the server says about an envelope in the queue without opening it (wire 6). The sealed header has to say the same. */
data class QueueRowFields(
    val q: ULong,
    val seq: ULong,
    val conversationID: ID16,
    val senderAccount: ID16,
    val senderDevice: ID16,
    val clientID: ID16,
    val envelopeClass: EnvelopeClass,
    val notify: Notify,
    val retractSeq: ULong?,
) {
    override fun toString() = "QueueRowFields"
}

/** Where an envelope stood in the queue. One that waited is checked again as of there, not as of now (protocol 10, rule 3). */
data class QueuePlace(val q: ULong, val seq: ULong)

/** What makes an envelope the same one as before: it counts once on a device (protocol 11). */
data class ReplayKey(val senderAccount: ID16, val senderDevice: ID16, val clientID: ID16) {
    override fun toString() = "ReplayKey"

    /** Whether the record may go: an envelope of that age is stale before anybody looks for its record. */
    fun isExpired(nowMs: ULong): Boolean {
        val sent = Identifiers.clientIDTimestamp(clientID) ?: return true
        return nowMs > sent && nowMs - sent > MessagesRules.replayRecordTTLMs
    }
}

/** What the chain of memberships says about a sender at one place (protocol 10). */
enum class MembershipVerdict {
    Member,
    Admin,
    NotMember,

    /** The chain has another commit at that version. */
    Fork,

    /** The version is above what this phone has: get the commits, then check again. */
    NeedCommits,
}

/** What the checks read from the store, in the transaction that takes the envelope in. */
interface OpeningContext {
    /** [queue] is null for an envelope that is in no queue: only the list accepted now counts for it. */
    fun senderDevice(account: ID16, device: ID16, queue: ULong?): SenderDevice
    fun hasReplay(key: ReplayKey): Boolean

    /** [seq] is null for an ephemeral envelope: what the phone has received so far counts for it. */
    fun membership(conversation: ID16, version: ULong, hash: Bytes32, sender: ID16, seq: ULong?): MembershipVerdict
    fun isGroup(conversation: ID16): Boolean
}

/** Why an envelope is dropped (protocol 11). [wireName] is its name in the store. The server is told only that the envelope was taken. */
enum class OpenFailure(val wireName: String) {
    Malformed("malformed"), Forged("forged"), Stale("stale"), Duplicate("duplicate"), NotMember("not_member"), MembershipFork("membership_fork")
}

/** An envelope that passed every check. */
class OpenedEnvelope internal constructor(
    val plaintext: EnvelopePlaintext,
    val body: Body,
    mentionRanges: List<MentionRange>,
    /** The header's, after the rule of `ping`: never more than the sender asked for. */
    val notify: Notify,
) {
    /** Whom its text names, the ranges that hold ([MessageMentions.ranges]). Who was a member is for the caller ([MessageMentions.ofMembers]). */
    val mentionRanges: List<MentionRange> = java.util.List.copyOf(mentionRanges)
    val header: EnvelopeHeader get() = plaintext.header
    val replayKey: ReplayKey get() = plaintext.header.replayKey
    override fun toString() = "OpenedEnvelope"
}

internal val EnvelopeHeader.replayKey: ReplayKey get() = ReplayKey(senderAccount, senderDevice, clientID)

/** What becomes of an envelope. Only [Accepted] carries anything of it. */
sealed interface OpenOutcome {
    /** Everything held. The message and its [ReplayKey] are stored in one transaction. */
    class Accepted(val envelope: OpenedEnvelope) : OpenOutcome {
        override fun toString() = "Accepted"
    }

    /** The device is not known: kept for up to 7 days, and checked again when the list of the sender comes. */
    data object Unverified : OpenOutcome

    /** From a change that waits for a person: kept, and checked again when they accept it. */
    data object Held : OpenOutcome

    /** Get the commits up to the envelope's version, then check again. */
    data object NeedCommits : OpenOutcome
    data class Failed(val why: OpenFailure) : OpenOutcome
}

/** Steps 4 to 10 of protocol 8 "Opening", in this order: the first that fails decides, on the iPhone too. */
object Opening {
    /**
     * Step 4: the header names this device and its prekey, the body is the one it hashes, and the row of the queue says the same. Checked when
     * the row comes, before the envelope may wait for anything: later there is no row to compare it with.
     */
    fun bindingsHold(p: EnvelopePlaintext, row: QueueRowFields?, own: OwnIdentity, prekeyID: ID16): Boolean =
        headerHolds(p, row, own, prekeyID) && (row == null || unsendHolds(json(p), row))

    /**
     * [row] is the row of the queue when it comes the first time. A later check gives [heldAt], the place that was kept of it. Both are null for
     * an envelope that was in no queue.
     */
    fun check(
        p: EnvelopePlaintext, row: QueueRowFields?, own: OwnIdentity, prekeyID: ID16, nowMs: ULong, bodies: BodyReader, context: OpeningContext,
        heldAt: QueuePlace? = null,
    ): OpenOutcome {
        val h = p.header
        val place = row?.let { QueuePlace(it.q, it.seq) } ?: heldAt
        // 4. The bindings. The body is not looked at before the header fits.
        if (!headerHolds(p, row, own, prekeyID)) return OpenOutcome.Failed(OpenFailure.Malformed)
        val json = json(p)
        if (row != null && !unsendHolds(json, row)) return OpenOutcome.Failed(OpenFailure.Malformed)

        // 5. The sender's device. 6. Its signature.
        when (val device = context.senderDevice(h.senderAccount, h.senderDevice, place?.q)) {
            SenderDevice.Unknown -> return OpenOutcome.Unverified
            is SenderDevice.Candidate -> return if (p.isSigned(device.key)) OpenOutcome.Held else OpenOutcome.Failed(OpenFailure.Forged)
            is SenderDevice.Trusted -> if (!p.isSigned(device.key)) return OpenOutcome.Failed(OpenFailure.Forged)
        }

        // 7. The time.
        val isEphemeral = h.envelopeClass == EnvelopeClass.Ephemeral
        if (!isInTime(h, nowMs, if (isEphemeral) MessagesRules.typingMaxAgeMs else MessagesRules.recipientMaxAgeMs)) return OpenOutcome.Failed(OpenFailure.Stale)

        // 8. Seen before. Typing is never recorded.
        if (!isEphemeral && context.hasReplay(h.replayKey)) return OpenOutcome.Failed(OpenFailure.Duplicate)

        // 9. The body, its class and size.
        val body = body(json, bodies)
        if (json == null || body == null || !fits(p, body, own, isQueued = place != null)) return OpenOutcome.Failed(OpenFailure.Malformed)

        // 10. The membership at the envelope's place. Any member may name the group and set its photo.
        when (context.membership(h.conversationID, h.membershipVersion, h.membershipHash, h.senderAccount, place?.seq)) {
            MembershipVerdict.NeedCommits -> return OpenOutcome.NeedCommits
            MembershipVerdict.NotMember -> return OpenOutcome.Failed(OpenFailure.NotMember)
            MembershipVerdict.Fork -> return OpenOutcome.Failed(OpenFailure.MembershipFork)
            MembershipVerdict.Member, MembershipVerdict.Admin -> Unit
        }
        // One that waited has lost its row, and with it whether the server had lowered a ping: it counts as lowered.
        val asked = row?.notify ?: if (heldAt != null && h.notify == Notify.Ping) Notify.Normal else h.notify
        val ranges = bodies.mentions.ranges(json)
        val notify = EnvelopeMatrix.effectiveNotify(asked, h, body, ranges, own, context.isGroup(h.conversationID), bodies.mentions)
        return OpenOutcome.Accepted(OpenedEnvelope(p, body, ranges, notify))
    }

    private fun headerHolds(p: EnvelopePlaintext, row: QueueRowFields?, own: OwnIdentity, prekeyID: ID16): Boolean {
        val h = p.header
        if (h.recipientAccount != own.account || h.recipientDevice != own.device || h.prekeyID != prekeyID || !p.isBodyOfHeader()) return false
        if (row == null) return true
        return h.conversationID == row.conversationID && h.senderAccount == row.senderAccount && h.senderDevice == row.senderDevice &&
            h.clientID == row.clientID && h.envelopeClass == row.envelopeClass &&
            // The server may lower a ping, and nothing else.
            (h.notify == row.notify || h.notify == Notify.Ping && row.notify == Notify.Normal)
    }

    /** The message that an unsend names is the one the server took away. Read by itself, so that another fault of the body does not hide it. */
    private fun unsendHolds(json: JSONValue?, row: QueueRowFields): Boolean =
        json?.member("t") != JSONValue.Text(BodyKind.Unsend.wireName) || row.retractSeq != null && json.member("target_seq") == JSONValue.Whole(row.retractSeq)

    /** At most 10 minutes ahead and [maxAge] back, for every number that a clock could say. */
    internal fun isInTime(h: EnvelopeHeader, nowMs: ULong, maxAge: ULong): Boolean =
        (h.senderTs <= nowMs || h.senderTs - nowMs <= MessagesRules.clockSkewAheadMs) && h.senderTs >= nowMs - minOf(nowMs, maxAge)

    internal fun json(p: EnvelopePlaintext): JSONValue? = try {
        StrictJSON.parse(p.body)
    } catch (_: JSONException) {
        null
    }

    internal fun body(json: JSONValue?, bodies: BodyReader): Body? = try {
        json?.let(bodies::read)
    } catch (_: MessagesRefusal) {
        null
    }

    private fun fits(p: EnvelopePlaintext, body: Body, own: OwnIdentity, isQueued: Boolean): Boolean {
        val h = p.header
        return EnvelopeMatrix.allows(body.kind, h.envelopeClass, h.notify) &&
            (h.envelopeClass != EnvelopeClass.SelfCopy || h.senderAccount == own.account) &&
            (body.kind == BodyKind.Resend || hasPlainSize(p)) &&
            (body !is Body.GroupMeta || body.commit == h.membershipHash) &&
            // Nothing ephemeral is ever in the queue.
            !(isQueued && h.envelopeClass == EnvelopeClass.Ephemeral)
    }

    /** The sizes of everything but a resend. */
    internal fun hasPlainSize(p: EnvelopePlaintext): Boolean = p.bodySize <= MessagesRules.maxBodyBytes && p.bucket != MessagesRules.resendBucket
}
