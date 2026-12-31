#!/usr/bin/env python3
"""Breaks the rules of Messages' envelopes one by one, in a copy, and checks that the tests of :core:messages-core notice each.

scripts/messages-envelope-mutants.py [part of a name ...]

Runs in the job queue. It takes about seventeen seconds for each rule. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
The names begin with the part they belong to (header, seal, open, matrix, check, push), to run one alone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

CRYPTO, HEADER, ENVELOPE, MATRIX, OPENING, PUSH = ("Crypto.kt", "EnvelopeHeader.kt", "Envelope.kt", "EnvelopeMatrix.kt", "Opening.kt", "PushOpening.kt")

BINDINGS = "h.recipientAccount != own.account || h.recipientDevice != own.device || h.prekeyID != prekeyID || !p.isBodyOfHeader()"
PUSH_BINDINGS = "h.recipientAccount != own.account || h.recipientDevice != own.device || h.prekeyID != prekey.prekeyID || !p.isBodyOfHeader()"
PUSH_SIZES = "!Opening.hasPlainSize(p) || !EnvelopeMatrix.allows(body.kind, h.envelopeClass, h.notify)"
SEAL_FITS = "header.bodyLen == content.size.toUInt() && header.bodyHash == Crypto.sha256(content) &&\n                header.prekeyID == Identifiers.prekeyID(recipientPrekey) && Identifiers.clientIDTimestamp(header.clientID) == header.senderTs"


def without(text, part, instead=""):
    assert text.count(part) == 1, part
    return text.replace(part, instead)


# Name, file, the line as it is, the line broken.
BREAKS = [
    ("header: any version", HEADER, "            if (r.u8() != MessagesRules.protocolVersion) throw CanonicalException(CanonicalError.BadValue)\n", "            r.u8()\n"),
    ("header: an unknown class is a message", HEADER, "EnvelopeClass.of(r.u8()) ?: throw CanonicalException(CanonicalError.BadEnum)", "EnvelopeClass.of(r.u8()) ?: EnvelopeClass.Message"),
    ("header: an unknown notify is none", HEADER, "Notify.of(r.u8()) ?: throw CanonicalException(CanonicalError.BadEnum)", "Notify.of(r.u8()) ?: Notify.None"),
    ("header: any reply flag", HEADER, "else -> throw CanonicalException(CanonicalError.BadEnum)", "else -> null"),
    ("header: a body of 0 bytes", HEADER, "it !in 1u..", "it !in 0u.."),
    ("header: a body of any length", HEADER, "it !in 1u..MessagesRules.maxResendBodyBytes.toUInt()", "it < 1u"),
    ("header: any time", HEADER, "            if (Identifiers.clientIDTimestamp(header.clientID) != header.senderTs) throw CanonicalException(CanonicalError.BadValue)\n", ""),
    ("header: bytes after it", HEADER, "read(r).also { r.finish() }", "read(r)"),
    ("header: it prints", HEADER, '    override fun toString() = "EnvelopeHeader"\n', ""),
    ("header: a reply prints", HEADER, '    override fun toString() = "ReplyTarget"\n', ""),
    ("header: the reply's ids are changed over", HEADER, "            id(reply.clientID)\n            id(reply.senderAccount)", "            id(reply.senderAccount)\n            id(reply.clientID)"),
    ("seal: another label is signed", ENVELOPE, 'label("plain.envelope.v1")', 'label("plain.envelope.v2")'),
    ("seal: another label in info", ENVELOPE, 'label("plain.hpke.v1")', 'label("plain.hpke.v2")'),
    ("seal: info without the account", ENVELOPE, "id(recipientAccount); id(recipientDevice); id(prekeyID)", "id(recipientDevice); id(recipientDevice); id(prekeyID)"),
    ("seal: info without the device", ENVELOPE, "id(recipientAccount); id(recipientDevice); id(prekeyID)", "id(recipientAccount); id(recipientAccount); id(prekeyID)"),
    ("seal: info without the prekey", ENVELOPE, "id(recipientAccount); id(recipientDevice); id(prekeyID)", "id(recipientAccount); id(recipientDevice)"),
    ("seal: an ephemeral one of any size", ENVELOPE, "ephemeral -> MessagesRules.ephemeralBucket.takeIf { length <= it }", "ephemeral && length <= 512 -> 512"),
    ("seal: the ephemeral size is not looked at", ENVELOPE, "MessagesRules.ephemeralBucket.takeIf { length <= it }", "MessagesRules.ephemeralBucket"),
    ("seal: a size too small by one", ENVELOPE, "MessagesRules.paddingBuckets.firstOrNull { length <= it }", "MessagesRules.paddingBuckets.firstOrNull { length < it }"),
    ("seal: the largest size for all", ENVELOPE, "takeIf { resend && length <= it }", "takeIf { length <= it }"),
    ("seal: no largest size", ENVELOPE, "length in MessagesRules.paddingBuckets || length == MessagesRules.resendBucket", "length in MessagesRules.paddingBuckets"),
    ("seal: the tag is forgotten", ENVELOPE, "isBucket(length - TAG_SIZE)", "isBucket(length)"),
    ("seal: a body of 0 bytes", ENVELOPE, "content.size !in 1..", "content.size !in 0.."),
    ("seal: a resend's limit for all", ENVELOPE, "(if (resend) MessagesRules.maxResendBodyBytes else MessagesRules.maxBodyBytes)", "MessagesRules.maxResendBodyBytes"),
    ("seal: a body's limit for a resend", ENVELOPE, "(if (resend) MessagesRules.maxResendBodyBytes else MessagesRules.maxBodyBytes)", "MessagesRules.maxBodyBytes"),
    ("seal: any length in the header", ENVELOPE, SEAL_FITS, without(SEAL_FITS, "header.bodyLen == content.size.toUInt() && ")),
    ("seal: any hash in the header", ENVELOPE, SEAL_FITS, without(SEAL_FITS, " && header.bodyHash == Crypto.sha256(content)")),
    ("seal: any prekey in the header", ENVELOPE, SEAL_FITS, without(SEAL_FITS, "header.prekeyID == Identifiers.prekeyID(recipientPrekey) && ")),
    ("seal: any time in the header", ENVELOPE, SEAL_FITS, without(SEAL_FITS, " && Identifiers.clientIDTimestamp(header.clientID) == header.senderTs")),
    ("seal: the plaintext stays", ENVELOPE, "            return use(p)\n        } finally {\n            p.fill(0)\n        }\n    }\n\n    /** Steps 1 to 3", "            return use(p)\n        } finally {\n        }\n    }\n\n    /** Steps 1 to 3"),
    ("open: the plaintext stays", ENVELOPE, "            return use(p)\n        } finally {\n            p.fill(0)\n        }\n    }\n\n    /** Step 3", "            return use(p)\n        } finally {\n        }\n    }\n\n    /** Step 3"),
    ("seal: the ciphertext is the caller's array", ENVELOPE, "private val value = ct.clone()", "private val value = ct"),
    ("seal: the ciphertext is lent", ENVELOPE, "val ct: ByteArray get() = value.clone()", "val ct: ByteArray get() = value"),
    ("seal: an envelope is equal without its key", ENVELOPE, "enc == other.enc && value", "value"),
    ("seal: an envelope is equal without its text", ENVELOPE, "enc == other.enc && value.contentEquals(other.value)", "enc == other.enc"),
    ("open: a header is lent", ENVELOPE, "get() = headerValue.clone()", "get() = headerValue"),
    ("open: a body is lent", ENVELOPE, "get() = bodyValue.clone()", "get() = bodyValue"),
    ("open: a signature is lent", ENVELOPE, "get() = sigValue.clone()", "get() = sigValue"),
    ("open: signed by anybody", ENVELOPE, "Crypto.verify(sigValue, signedBytes, deviceKey)", "true"),
    ("open: a hash of anything", ENVELOPE, "Crypto.sha256(bodyValue) == header.bodyHash", "true"),
    ("open: any length", ENVELOPE, "        if (!isBucket(p.size)) throw DecryptException(DecryptFailure.Malformed)\n", ""),
    ("open: any padding", ENVELOPE, "            if (r.bytes(r.remaining).any { it != 0.toByte() }) throw CanonicalException(CanonicalError.TrailingBytes)\n", ""),
    ("open: an ephemeral one of any size", ENVELOPE, "header.envelopeClass == EnvelopeClass.Ephemeral && p.size != MessagesRules.ephemeralBucket", "p.size < 0"),
    ("open: the reason is the wrong one", ENVELOPE, "?: throw DecryptException(DecryptFailure.Undecryptable)", "?: throw DecryptException(DecryptFailure.Malformed)"),
    ("open: a plaintext is printed", ENVELOPE, 'override fun toString() = "EnvelopePlaintext"', "override fun toString() = String(bodyValue)"),
    ("seal: another key derivation", CRYPTO, "HPKE.kdf_HKDF_SHA256", "HPKE.kdf_HKDF_SHA512"),
    ("seal: another cipher", CRYPTO, "HPKE.aead_CHACHA20_POLY1305", "HPKE.aead_AES_GCM256"),
    ("seal: something in the AAD", CRYPTO, "private val NO_AAD = ByteArray(0)", "private val NO_AAD = ByteArray(1)"),
    ("seal: info is not given", CRYPTO, "setupBaseS(X25519PublicKeyParameters(recipient.raw), info)", "setupBaseS(X25519PublicKeyParameters(recipient.raw), ByteArray(0))"),
    ("open: info is not given", CRYPTO, "setupBaseR(sealed.enc.raw, pair, info)", "setupBaseR(sealed.enc.raw, pair, ByteArray(0))"),
    ("push: another hash in the name", CRYPTO, 'Mac.getInstance("HmacSHA256")', 'Mac.getInstance("HmacSHA512")'),
    ("matrix: a text with no push", MATRIX, "setOf(Notify.Normal, Notify.Ping)", "setOf(Notify.Normal, Notify.Ping, Notify.None)"),
    ("matrix: a reaction that rings", MATRIX, "BodyKind.Reaction -> setOf(Notify.Quiet, Notify.None)", "BodyKind.Reaction -> setOf(Notify.Quiet, Notify.None, Notify.Normal)"),
    ("matrix: a later kind that pings", MATRIX, "null -> setOf(Notify.Normal, Notify.None)", "null -> setOf(Notify.Normal, Notify.None, Notify.Ping)"),
    ("matrix: a later kind is refused", MATRIX, "BodyKind.Resend, null -> setOf(Notify.None)", "BodyKind.Resend -> setOf(Notify.None)"),
    ("matrix: an unsend that rings", MATRIX, "setOf(Notify.Retract, Notify.None)", "setOf(Notify.Retract, Notify.None, Notify.Normal)"),
    ("matrix: typing to oneself", MATRIX, "BodyKind.Typing, BodyKind.ResendRequest, BodyKind.Resend -> emptySet()", "BodyKind.ResendRequest, BodyKind.Resend -> emptySet()"),
    ("matrix: a resend to oneself", MATRIX, "BodyKind.Typing, BodyKind.ResendRequest, BodyKind.Resend -> emptySet()", "BodyKind.Typing, BodyKind.ResendRequest -> emptySet()"),
    ("matrix: anything ephemeral", MATRIX, "if (kind == BodyKind.Typing) setOf(Notify.None) else emptySet()", "setOf(Notify.None)"),
    ("matrix: the server lets a retract through", MATRIX, "EnvelopeClass.Message -> notify != Notify.Retract", "EnvelopeClass.Message -> true"),
    ("matrix: the server lets a control ring", MATRIX, "EnvelopeClass.Control -> notify == Notify.None || notify == Notify.Retract", "EnvelopeClass.Control -> true"),
    ("matrix: a file is no message", MATRIX, "this == Media || this == File", "this == Media"),
    ("matrix: every ping stands", MATRIX, "        else -> Notify.Normal\n    }\n", "        else -> Notify.Ping\n    }\n"),
    ("matrix: everything is raised to a ping", MATRIX, "        notify != Notify.Ping -> notify\n", ""),
    ("matrix: a reply to anybody pings", MATRIX, "header.reply?.senderAccount == own.account", "header.reply != null"),
    ("matrix: a reply does not ping", MATRIX, "        header.reply?.senderAccount == own.account -> Notify.Ping\n", ""),
    ("matrix: a mention pings in a chat of two", MATRIX, "isGroup && header.senderAccount != own.account", "header.senderAccount != own.account"),
    ("matrix: one's own mention pings", MATRIX, "isGroup && header.senderAccount != own.account && ", "isGroup && "),
    ("matrix: a mention of nobody pings", MATRIX, " && names(own, body, ranges, mentions)", ""),
    ("check: another account", OPENING, BINDINGS, without(BINDINGS, "h.recipientAccount != own.account || ")),
    ("check: another device", OPENING, BINDINGS, without(BINDINGS, "h.recipientDevice != own.device || ")),
    ("check: another prekey", OPENING, BINDINGS, without(BINDINGS, "h.prekeyID != prekeyID || ")),
    ("check: another body", OPENING, BINDINGS, without(BINDINGS, " || !p.isBodyOfHeader()")),
    ("check: another conversation in the row", OPENING, "h.conversationID == row.conversationID && ", ""),
    ("check: another sender in the row", OPENING, "h.senderAccount == row.senderAccount && ", ""),
    ("check: another sender's device in the row", OPENING, "h.senderDevice == row.senderDevice &&", ""),
    ("check: another id in the row", OPENING, "h.clientID == row.clientID && ", ""),
    ("check: another class in the row", OPENING, "h.envelopeClass == row.envelopeClass &&", ""),
    ("check: the row raises", OPENING, "h.notify == Notify.Ping && row.notify == Notify.Normal", "row.notify == Notify.Ping || h.notify == Notify.Ping && row.notify == Notify.Normal"),
    ("check: the row says anything for a ping", OPENING, "h.notify == Notify.Ping && row.notify == Notify.Normal", "h.notify == Notify.Ping"),
    ("check: the row may not lower", OPENING, "(h.notify == row.notify || h.notify == Notify.Ping && row.notify == Notify.Normal)", "h.notify == row.notify"),
    ("check: the body is read before the header holds", OPENING, "        if (!headerHolds(p, row, own, prekeyID)) return OpenOutcome.Failed(OpenFailure.Malformed)\n        val json = json(p)\n", "        val json = json(p)\n        body(json, bodies)\n        if (!headerHolds(p, row, own, prekeyID)) return OpenOutcome.Failed(OpenFailure.Malformed)\n"),
    ("check: any message is unsent", OPENING, "        if (row != null && !unsendHolds(json, row)) return OpenOutcome.Failed(OpenFailure.Malformed)\n", ""),
    ("check: the bindings without the unsend", OPENING, "headerHolds(p, row, own, prekeyID) && (row == null || unsendHolds(json(p), row))", "headerHolds(p, row, own, prekeyID)"),
    ("check: an unsend without the server's word", OPENING, "row.retractSeq != null && json.member", "row.retractSeq == null || json.member"),
    ("check: an unknown device is held", OPENING, "SenderDevice.Unknown -> return OpenOutcome.Unverified", "SenderDevice.Unknown -> return OpenOutcome.Held"),
    ("check: anything of a candidate is held", OPENING, "return if (p.isSigned(device.key)) OpenOutcome.Held else OpenOutcome.Failed(OpenFailure.Forged)", "return OpenOutcome.Held"),
    ("check: a candidate is taken", OPENING, "is SenderDevice.Candidate -> return if (p.isSigned(device.key)) OpenOutcome.Held else OpenOutcome.Failed(OpenFailure.Forged)", "is SenderDevice.Candidate -> if (!p.isSigned(device.key)) return OpenOutcome.Failed(OpenFailure.Forged)"),
    ("check: a forged one is taken", OPENING, "is SenderDevice.Trusted -> if (!p.isSigned(device.key)) return OpenOutcome.Failed(OpenFailure.Forged)", "is SenderDevice.Trusted -> Unit"),
    ("check: any time", OPENING, "if (!isInTime(h, nowMs, if (isEphemeral)", "if (nowMs == 1uL && !isInTime(h, nowMs, if (isEphemeral)"),
    ("check: typing lives for days", OPENING, "if (isEphemeral) MessagesRules.typingMaxAgeMs else MessagesRules.recipientMaxAgeMs", "MessagesRules.recipientMaxAgeMs"),
    ("check: from any future", OPENING, "(h.senderTs <= nowMs || h.senderTs - nowMs <= MessagesRules.clockSkewAheadMs) && ", ""),
    ("check: a sum past the end of time", OPENING, "(h.senderTs <= nowMs || h.senderTs - nowMs <= MessagesRules.clockSkewAheadMs)", "h.senderTs <= nowMs + MessagesRules.clockSkewAheadMs"),
    ("check: one too early", OPENING, "h.senderTs - nowMs <= MessagesRules.clockSkewAheadMs", "h.senderTs - nowMs < MessagesRules.clockSkewAheadMs"),
    ("check: one too old", OPENING, "h.senderTs >= nowMs - minOf(nowMs, maxAge)", "h.senderTs > nowMs - minOf(nowMs, maxAge)"),
    ("check: seen twice", OPENING, "        if (!isEphemeral && context.hasReplay(h.replayKey)) return OpenOutcome.Failed(OpenFailure.Duplicate)\n", ""),
    ("check: typing is seen before", OPENING, "if (!isEphemeral && context.hasReplay", "if (context.hasReplay"),
    ("check: the matrix is not asked", OPENING, "return EnvelopeMatrix.allows(body.kind, h.envelopeClass, h.notify) &&", "return true &&"),
    ("check: a copy from another", OPENING, "            (h.envelopeClass != EnvelopeClass.SelfCopy || h.senderAccount == own.account) &&\n", ""),
    ("check: anything is large", OPENING, "            (body.kind == BodyKind.Resend || hasPlainSize(p)) &&\n", ""),
    ("check: a resend is not large", OPENING, "(body.kind == BodyKind.Resend || hasPlainSize(p))", "hasPlainSize(p)"),
    ("check: a body over its limit", OPENING, "p.bodySize <= MessagesRules.maxBodyBytes && p.bucket", "p.bucket"),
    ("check: a small body in the largest size", OPENING, "p.bodySize <= MessagesRules.maxBodyBytes && p.bucket != MessagesRules.resendBucket", "p.bodySize <= MessagesRules.maxBodyBytes"),
    ("check: a name for another membership", OPENING, "            (body !is Body.GroupMeta || body.commit == h.membershipHash) &&\n", ""),
    ("check: typing in the queue", OPENING, "!(isQueued && h.envelopeClass == EnvelopeClass.Ephemeral)", "true"),
    ("check: missing commits do not matter", OPENING, "MembershipVerdict.NeedCommits -> return OpenOutcome.NeedCommits", "MembershipVerdict.NeedCommits -> Unit"),
    ("check: anybody writes", OPENING, "MembershipVerdict.NotMember -> return OpenOutcome.Failed(OpenFailure.NotMember)", "MembershipVerdict.NotMember -> Unit"),
    ("check: a fork does not matter", OPENING, "MembershipVerdict.Fork -> return OpenOutcome.Failed(OpenFailure.MembershipFork)", "MembershipVerdict.Fork -> Unit"),
    ("check: what the server lowered comes back", OPENING, "row?.notify ?: if", "if"),
    ("check: what waited pings", OPENING, "if (heldAt != null && h.notify == Notify.Ping) Notify.Normal else h.notify", "h.notify"),
    ("check: what waited is judged as of now", OPENING, "row?.let { QueuePlace(it.q, it.seq) } ?: heldAt", "row?.let { QueuePlace(it.q, it.seq) }"),
    ("check: a record goes too early", OPENING, "nowMs - sent > MessagesRules.replayRecordTTLMs", "nowMs - sent >= MessagesRules.replayRecordTTLMs"),
    ("check: a record of the future goes", OPENING, "nowMs > sent && nowMs - sent >", "nowMs - sent >"),
    ("check: a record without a time stays", OPENING, "?: return true", "?: return false"),
    ("check: the sender's device is not in the key", OPENING, "ReplayKey(senderAccount, senderDevice, clientID)", "ReplayKey(senderAccount, senderAccount, clientID)"),
    ("push: another label", PUSH, 'label("plain.pushref.v1")', 'label("plain.pushref.v2")'),
    ("push: another account", PUSH, PUSH_BINDINGS, without(PUSH_BINDINGS, "h.recipientAccount != own.account || ")),
    ("push: another device", PUSH, PUSH_BINDINGS, without(PUSH_BINDINGS, "h.recipientDevice != own.device || ")),
    ("push: another prekey", PUSH, PUSH_BINDINGS, without(PUSH_BINDINGS, "h.prekeyID != prekey.prekeyID || ")),
    ("push: another body", PUSH, PUSH_BINDINGS, without(PUSH_BINDINGS, " || !p.isBodyOfHeader()")),
    ("push: another's list is one's own", PUSH, "    init { if (ownList.list.accountID != own.account) throw CanonicalException(CanonicalError.BadValue) }\n", ""),
    ("push: another's list is a contact's", PUSH, "list.list.accountID != accountID || ", ""),
    ("push: a list of another key", PUSH, " || list.list.accountKey != pinnedKey", ""),
    ("push: signed by anybody", PUSH, "if (key == null || !p.isSigned(key)) return failure", "if (key == null) return failure"),
    ("push: from the future", PUSH, "!Opening.isInTime(h, nowMs, MessagesRules.nseMaxAgeMs)", "h.senderTs + MessagesRules.nseMaxAgeMs < nowMs"),
    ("push: a request", PUSH, "conversation.isAccepted && ", ""),
    ("push: another version", PUSH, "conversation.membershipVersion == h.membershipVersion &&", ""),
    ("push: another membership", PUSH, "conversation.membershipHash == h.membershipHash && ", ""),
    ("push: no member", PUSH, " && h.senderAccount in conversation.members", ""),
    ("push: about another conversation", PUSH, "PushRef.of(pushSecret, h.conversationID) != ref || ", ""),
    ("push: of any age", PUSH, " || !Opening.isInTime(h, nowMs, MessagesRules.nseMaxAgeMs)", ""),
    ("push: a text in the size of a resend", PUSH, PUSH_SIZES, without(PUSH_SIZES, "!Opening.hasPlainSize(p) || ")),
    ("push: the matrix is not asked", PUSH, PUSH_SIZES, without(PUSH_SIZES, " || !EnvelopeMatrix.allows(body.kind, h.envelopeClass, h.notify)")),
    ("push: an unsend that nobody had to hear", PUSH, " || h.notify != Notify.Retract", ""),
    ("push: another's words are shown again", PUSH, "it.sender == h.senderAccount && it.seq > readSeq", "it.seq > readSeq"),
    ("push: read words are shown again", PUSH, "it.sender == h.senderAccount && it.seq > readSeq", "it.sender == h.senderAccount"),
    ("push: words just read are shown again", PUSH, "it.seq > readSeq", "it.seq >= readSeq"),
    ("push: anything in class message", PUSH, "h.envelopeClass != EnvelopeClass.Message || !(body.kind?.isMessage == true || body.kind == BodyKind.Reaction)", "h.envelopeClass != EnvelopeClass.Message"),
    ("push: any class", PUSH, "h.envelopeClass != EnvelopeClass.Message || !(body.kind?.isMessage", "!(body.kind?.isMessage"),
    ("push: a reaction is not shown", PUSH, "body.kind?.isMessage == true || body.kind == BodyKind.Reaction", "body.kind?.isMessage == true"),
    ("push: a lowered ping comes back", PUSH, "if (kind == PushKind.Messages && h.notify == Notify.Ping) Notify.Normal else h.notify", "h.notify"),
    ("push: a change that waits", PUSH, "contact.state != KeyState.Changed && ", ""),
    ("push: blocked", PUSH, "!contact.isBlocked && ", ""),
    ("push: a device that was removed", PUSH, " && h.senderDevice !in contact.removed", ""),
    ("push: an unsend that fails is a message", PUSH, "if (kind == PushKind.Unsend) PushOutcome.Nothing else PushOutcome.Generic", "PushOutcome.Generic"),
    ("push: anybody's list as one's own", PUSH, "    init { if (ownList.list.accountID != own.account) throw CanonicalException(CanonicalError.BadValue) }\n", ""),
    ("push: a contact with another's list", PUSH, "list.list.accountID != accountID || ", ""),
    ("push: a contact with another key", PUSH, " || list.list.accountKey != pinnedKey", ""),
    ("push: the members can be changed", PUSH, "= java.util.Set.copyOf(members)", "= members"),
    ("push: the removed can be changed", PUSH, "= java.util.Set.copyOf(removed)", "= removed"),
]

# The tests of each file's rules: only their assertions count (scripts/lib/mutants.py).
ENVELOPES = {"SealOpenTests", "EnvelopeVectorTests", "EnvelopeSafetyTests"}
TESTS = {CRYPTO: ENVELOPES | {"PushOpeningTests"}, HEADER: ENVELOPES, ENVELOPE: ENVELOPES, MATRIX: ENVELOPES, OPENING: ENVELOPES, PUSH: {"PushOpeningTests", "SealOpenTests"}}

if __name__ == "__main__":
    sys.exit(mutants.main("messages-envelope-mutants", BREAKS, TESTS, module="core/messages-core"))
