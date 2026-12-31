// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import Foundation
@testable import MessagesCore
import Testing

/// contract/vectors/messages/opening.json (docs/plan/05, group M2): the checks of an opened envelope, in their order.
@Suite struct PlainContractExportOpening {
    static let now: UInt64 = 1_798_365_471_000
    static func id(_ n: String) -> ID16 { ID16(Contract.testID("opening \(n)"))! }

    /// What the phone knows, set by each case.
    private struct Known: OpeningContext {
        var device: String, key: Bytes32, replay: Bool, member: MembershipVerdict, group: Bool
        func senderDevice(account: ID16, device: ID16, queue: UInt64?) -> SenderDeviceLookup {
            switch self.device { case "trusted": .trusted(key); case "candidate": .candidate(key); default: .unknown }
        }
        func hasReplay(_ key: ReplayKey) -> Bool { replay }
        func membership(conversation: ID16, version: UInt64, hash: Bytes32, sender: ID16, seq: UInt64?) -> MembershipVerdict { member }
        func isGroup(conversation: ID16) -> Bool { group }
    }

    private struct Case {
        var name: String, body: String
        var c = EnvelopeClass.message, notify = Notify.normal, ts = PlainContractExportOpening.now, reply = false, resend = false
        var changeHeader: (inout EnvelopeHeader) -> Void = { _ in }
        /// The bytes of the plaintext before they are read: the signature and the body are inside.
        var changePlaintext: (inout Data) -> Void = { _ in }
        var changeSealed: (SealedEnvelope) -> SealedEnvelope = { $0 }
        /// The row, or nil for one that came in a push.
        var row = true, held = false, rowNotify: Notify?, rowSeq: UInt64 = 20, rowSender: String?, retract: UInt64?
        var known = "trusted", wrongKey = false, replay = false, member = MembershipVerdict.member(isAdmin: false), group = true
        init(_ name: String, _ body: String = #"{"t":"text","text":"hi"}"#, _ set: (inout Case) -> Void = { _ in }) { self.name = name; self.body = body; set(&self) }
    }

    private var cases: [Case] {
        let me = PlainContractExportOpening.id("me").uuidString, now = PlainContractExportOpening.now, a = PlainContractExportOpening.id("target").uuidString
        let commit = Base64URL.encode(Contract.testKey("opening membership")), other = Base64URL.encode(Contract.testKey("opening another commit"))
        let unsend = #"{"t":"unsend","target":"\#(a)","target_seq":9}"#, ping = #"{"t":"text","text":"hi @ana","mentions":["\#(me)"]}"#, big = #"{"t":"text","text":"\#(String(repeating: "\u{1F600}", count: 3900))"}"#
        return [
            Case("right"), Case("does not open: one bit of ct") { $0.changeSealed = { var ct = $0.ct; ct[ct.startIndex + 5] ^= 1; return SealedEnvelope(enc: $0.enc, ct: ct) } }, Case("does not open: another enc") { $0.changeSealed = { SealedEnvelope(enc: Bytes32(Contract.testKey("opening enc"))!, ct: $0.ct) } },
            Case("to another account") { $0.changeHeader = { $0.recipientAccount = PlainContractExportOpening.id("another") } }, Case("to another device") { $0.changeHeader = { $0.recipientDevice = PlainContractExportOpening.id("another") } }, Case("another prekey id") { $0.changeHeader = { $0.prekeyID = PlainContractExportOpening.id("another") } },
            Case("another body hash") { $0.changeHeader = { $0.bodyHash = .zero } }, Case("a sender_ts that is not the id's") { $0.changeHeader = { $0.senderTs += 1 } }, Case("the row names another sender") { $0.rowSender = "another" },
            Case("ping lowered by the row", ping) { $0.notify = .ping; $0.rowNotify = .normal }, Case("ping as sent", ping) { $0.notify = .ping }, Case("ping without a mention") { $0.notify = .ping }, Case("normal raised by the row") { $0.rowNotify = .ping }, Case("ping, the row says quiet", ping) { $0.notify = .ping; $0.rowNotify = .quiet },
            Case("unsend", unsend) { $0.c = .control; $0.notify = .retract; $0.retract = 9 }, Case("unsend, another retract_seq", unsend) { $0.c = .control; $0.notify = .retract; $0.retract = 8 }, Case("unsend, no retract_seq", unsend) { $0.c = .control; $0.notify = .retract },
            Case("a device that is not known") { $0.known = "unknown" }, Case("a device of a candidate list") { $0.known = "candidate" }, Case("a candidate's device, a wrong signature") { $0.known = "candidate"; $0.wrongKey = true }, Case("a wrong signature") { $0.wrongKey = true },
            Case("10 minutes ahead") { $0.ts = now + MessagesRules.clockSkewAheadMs }, Case("10 minutes and 1 ms ahead") { $0.ts = now + MessagesRules.clockSkewAheadMs + 1 }, Case("61 days back") { $0.ts = now - MessagesRules.recipientMaxAgeMs }, Case("61 days and 1 ms back") { $0.ts = now - MessagesRules.recipientMaxAgeMs - 1 },
            Case("typing, 30 s back", #"{"t":"typing","on":true}"#) { $0.c = .ephemeral; $0.notify = .none; $0.row = false; $0.ts = now - MessagesRules.typingMaxAgeMs }, Case("typing, 30 s and 1 ms back", #"{"t":"typing","on":true}"#) { $0.c = .ephemeral; $0.notify = .none; $0.row = false; $0.ts = now - MessagesRules.typingMaxAgeMs - 1 },
            Case("typing seen before", #"{"t":"typing","on":true}"#) { $0.c = .ephemeral; $0.notify = .none; $0.row = false; $0.replay = true }, Case("typing in a queue row", #"{"t":"typing","on":true}"#) { $0.c = .ephemeral; $0.notify = .none },
            Case("seen before") { $0.replay = true }, Case("a body that is not JSON", "hello"), Case("a kind in a class it may not have", #"{"t":"typing","on":true}"#), Case("a kind of a later version", #"{"t":"poll","q":"?"}"#),
            Case("a self copy from another account", #"{"t":"sync","op":"prefs","read_receipts":true}"#) { $0.c = .selfCopy; $0.notify = .none }, Case("a text above the size of a text", big), Case("group name for this membership", #"{"t":"group_meta","commit":"\#(commit)","name":"Trip"}"#) { $0.c = .control; $0.notify = .none },
            Case("group name for another membership", #"{"t":"group_meta","commit":"\#(other)","name":"Trip"}"#) { $0.c = .control; $0.notify = .none }, Case("commits are missing") { $0.member = .needCommits }, Case("not a member") { $0.member = .notMember }, Case("another membership") { $0.member = .fork },
            Case("held, opened again", ping) { $0.notify = .ping; $0.row = false; $0.held = true }, Case("from a push, ping", ping) { $0.notify = .ping; $0.row = false }, Case("a reply to me, in a chat of two") { $0.notify = .ping; $0.reply = true; $0.group = false },
            Case("wrong in two ways: the earlier check wins") { $0.known = "unknown"; $0.replay = true; $0.ts = 1 }, Case("padding that is not zero") { $0.changePlaintext = { $0[$0.endIndex - 1] = 1 } }, Case("a body_len of one more") { $0.changePlaintext = { $0[$0.startIndex + 199 - 32] &+= 1 } },
        ]
    }

    @Test func write() throws {
        typealias S = PlainContractExportOpening
        let file = "messages/opening.json", signer = try ContractSigner(file), me = S.id("me"), phone = S.id("phone"), ben = S.id("ben"), benPhone = S.id("ben phone"), conversation = S.id("conversation")
        let deviceKey = try DeviceKey(seed: Contract.testKey("opening device key")), wrong = try DeviceKey(seed: Contract.testKey("opening wrong device key")), prekey = try PrekeyPrivate(raw: Contract.testKey("opening prekey")), own = OwnIdentity(account: me, device: phone, handle: "ana", name: "Ana")
        let all: [ContractValue] = try cases.map { c in
            let body = Data(c.body.utf8), client = Identifiers.clientID(timestampMs: c.ts, randomA: 7, randomB: 7)
            var h = EnvelopeHeader(envelopeClass: c.c, notify: c.notify, conversationID: conversation, membershipVersion: 3, membershipHash: Bytes32(Contract.testKey("opening membership"))!, senderAccount: ben, senderDevice: benPhone, recipientAccount: me, recipientDevice: phone, prekeyID: prekey.prekeyID, clientID: client,
                                   senderTs: c.ts, reply: c.reply ? ReplyTarget(clientID: S.id("target"), senderAccount: me) : nil, bodyLen: UInt32(body.count), bodyHash: Crypto.sha256(body))
            c.changeHeader(&h)
            let encoded = h.encoded(), sig = try signer.sign(Envelope.signedBytes(header: encoded), (c.wrongKey ? wrong : deviceKey).signing)
            var p = try Envelope.plaintext(header: encoded, body: body, sig: sig, resend: body.count > MessagesRules.maxBodyBytes, ephemeral: c.c == .ephemeral)
            c.changePlaintext(&p)
            let fixed = try FixedHPKE(sealing: p, to: prekey.publicKey, info: Envelope.info(recipientAccount: me, recipientDevice: phone, prekeyID: prekey.prekeyID), ephemeral: Contract.testKey("opening ephemeral \(c.name)")), sealed = c.changeSealed(SealedEnvelope(enc: fixed.enc, ct: fixed.ct))
            let row = c.row ? QueueRowFields(q: 40, seq: c.rowSeq, conversationID: conversation, senderAccount: c.rowSender.map(S.id) ?? ben, senderDevice: benPhone, clientID: client, envelopeClass: c.c, notify: c.rowNotify ?? c.notify, retractSeq: c.retract) : nil
            let known = Known(device: c.known, key: deviceKey.publicKey, replay: c.replay, member: c.member, group: c.group)
            var is_: String, notify: ContractValue = .null
            do {
                let plaintext = try Envelope.open(sealed, prekey: prekey, recipientAccount: me, recipientDevice: phone)
                switch Opening.check(plaintext, row: row, heldAt: c.held ? .init(q: 40, seq: c.rowSeq) : nil, own: own, prekeyID: prekey.prekeyID, nowMs: S.now, context: known) {
                case .accepted(let opened): is_ = "accepted"; notify = .string(opened.notify.wireName)
                case .failed(let f): is_ = "failed, \(f.rawValue)"
                case let other: is_ = "\(other)"
                }
            } catch { is_ = "failed, \(error)" }
            return [
                "name": .string(c.name), "enc": ContractValue(sealed.enc.raw), "ct": ContractValue(sealed.ct),
                "row": row.map { ["q": .int($0.q), "seq": .int($0.seq), "sender_account": ContractValue($0.senderAccount.bytes), "client_id": ContractValue($0.clientID.bytes), "class": .string($0.envelopeClass.wireName), "notify": .string($0.notify.wireName), "retract_seq": $0.retractSeq.map { .int($0) } ?? .null] } ?? .null,
                "held_at": c.held ? ["q": 40, "seq": .int(c.rowSeq)] : .null, "sender_device_is": .string(c.known), "seen_before": .bool(c.replay), "membership": .string("\(c.member)"), "is_group": .bool(c.group), "is": .string(is_), "notify": notify,
            ]
        }
        try Contract.write(file, [
            "_note": """
                Envelopes from Ben to me, opened and checked by the pinned Opening (docs/messages-protocol.md of iOS, 8), one for each outcome. enc and ct are hex and made with a fixed ephemeral key; the signatures inside are random. The names of the outcomes are the store's. \
                What the phone knows is given: the sender's device (its key is sender_device_key), whether the message was seen, and the answer of the membership chain. A case that would fail twice shows the order. An unknown prekey never gets here: the row has nothing to open it with.
                """,
            "now": .int(S.now), "own_account": ContractValue(me.bytes), "own_device": ContractValue(phone.bytes), "own_handle": "ana", "own_name": "Ana", "prekey_private": ContractValue(prekey.raw), "prekey_id": ContractValue(prekey.prekeyID.bytes),
            "conversation": ContractValue(conversation.bytes), "sender_account": ContractValue(ben.bytes), "sender_device": ContractValue(benPhone.bytes), "sender_device_key": ContractValue(deviceKey.publicKey.raw), "cases": .array(all), "signatures": signer.signatures,
        ])
    }
}
