// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import CryptoKit
import Foundation
@testable import MessagesCore
import Testing

/// Envelopes and their padding (protocol 8): `messages/hpke-seal.json` and `messages/padding.json`.
@Suite struct PlainContractExportSeal {
    static let now: UInt64 = 1_796_342_400_123

    /// Ana sends to Ben. All keys and ids are made up here.
    let deviceKey: DeviceKey, prekey: PrekeyPrivate
    let ana = ID16(Contract.testID("account ana"))!, anaDevice = ID16(Contract.testID("device ana"))!
    let ben = ID16(Contract.testID("account ben"))!, benDevice = ID16(Contract.testID("device ben"))!

    init() throws {
        deviceKey = try DeviceKey(seed: Contract.testKey("device key of ana"))
        prekey = try PrekeyPrivate(raw: Contract.testKey("prekey of ben"))
    }

    func header(_ body: Data, _ name: String, class c: EnvelopeClass = .message, notify: Notify = .normal, reply: Bool = false) -> EnvelopeHeader {
        let bits = Contract.testKey("random bits of \(name)")
        let client = Identifiers.clientID(
            timestampMs: Self.now, randomA: bits.prefix(2).reduce(0) { $0 << 8 | UInt16($1) },
            randomB: bits.dropFirst(2).prefix(8).reduce(0) { $0 << 8 | UInt64($1) }
        )
        return EnvelopeHeader(
            envelopeClass: c, notify: notify, conversationID: Identifiers.dmConversationID(ana, ben), membershipVersion: 1,
            membershipHash: Bytes32(Contract.testKey("membership"))!, senderAccount: ana, senderDevice: anaDevice,
            recipientAccount: ben, recipientDevice: benDevice, prekeyID: prekey.prekeyID, clientID: client, senderTs: Self.now,
            reply: reply ? ReplyTarget(clientID: ID16(Contract.testID("message replied to"))!, senderAccount: ben) : nil,
            bodyLen: UInt32(body.count), bodyHash: Crypto.sha256(body)
        )
    }

    /// Opens with the pinned Swift and compares every part; throws when anything differs.
    func opened(_ sealed: SealedEnvelope, _ h: EnvelopeHeader, _ body: Data) throws -> (EnvelopePlaintext, Data) {
        let p = try Envelope.decrypt(sealed, prekey: prekey, recipientAccount: ben, recipientDevice: benDevice)
        let parsed = try Envelope.parse(plaintext: p)
        try Contract.require(parsed.header == h && parsed.body == body, "it opens to another message")
        try Contract.require(parsed.isSigned(by: deviceKey.publicKey), "its signature is not valid")
        return (parsed, p)
    }

    struct Sample {
        let name: String, h: EnvelopeHeader, body: Data
        /// Long bodies are one byte repeated, and the file says which.
        var filler: UInt8?
        var resend = false
    }

    var samples: [Sample] {
        let text = Data(#"{"t":"text","text":"Hola, Ben"}"#.utf8), reply = Data(#"{"t":"text","text":"Sí"}"#.utf8)
        let typing = Data(#"{"t":"typing","on":true}"#.utf8)
        let one = Data([0x7B]), big = Data(repeating: 0x61, count: MessagesRules.maxBodyBytes)
        let resend = Data(repeating: 0x62, count: MessagesRules.maxResendBodyBytes)
        return [
            Sample(name: "text", h: header(text, "text"), body: text),
            Sample(name: "reply", h: header(reply, "reply", reply: true), body: reply),
            Sample(name: "typing", h: header(typing, "typing", class: .ephemeral, notify: .none), body: typing),
            Sample(name: "one byte", h: header(one, "one byte"), body: one),
            Sample(name: "largest body, reply", h: header(big, "largest body", reply: true), body: big, filler: 0x61),
            Sample(name: "largest resend", h: header(resend, "largest resend", class: .control, notify: .none), body: resend, filler: 0x62, resend: true),
        ]
    }

    @Test func hpkeSeal() throws {
        let file = "messages/hpke-seal.json"
        let old = (try Contract.kept(file)?["envelopes"] as? [[String: Any]] ?? []).reduce(into: [String: [String: Any]]()) {
            if let name = $1["name"] as? String { $0[name] = $1 }
        }
        func kept(_ name: String, _ member: String) -> Data? { (old[name]?[member] as? String).flatMap(Hex.decode) }
        let info = Envelope.info(recipientAccount: ben, recipientDevice: benDevice, prekeyID: prekey.prekeyID)
        var envelopes: [ContractValue] = [], made: [String: SealedEnvelope] = [:]

        func describe(_ s: Sample, _ sealed: SealedEnvelope, _ madeBy: String, name: String) throws -> ContractValue {
            let (parsed, p) = try opened(sealed, s.h, s.body)
            made[name] = sealed
            let body: ContractValue = s.filler.map { ["byte": ContractValue(Int($0)), "count": ContractValue(s.body.count)] } ?? ContractValue(s.body)
            return [
                "name": .string(name), "made_by": .string(madeBy), "resend": .bool(s.resend), "class": .string(s.h.envelopeClass.wireName),
                "notify": .string(s.h.notify.wireName), "client_id": .string(s.h.clientID.uuidString), "sender_ts": ContractValue(s.h.senderTs),
                "h": ContractValue(parsed.headerBytes), "body": body, "body_hash": ContractValue(s.h.bodyHash.raw), "sig": ContractValue(parsed.sig),
                "bucket": ContractValue(parsed.bucket), "p_sha256": ContractValue(Crypto.sha256(p).raw),
                "enc": ContractValue(sealed.enc.raw), "ct": ContractValue(sealed.ct),
            ]
        }

        for s in samples {
            let encoded = s.h.encoded(), signed = Envelope.signedBytes(header: encoded)
            let oldSig = kept(s.name, "sig").flatMap { Crypto.verify(signature: $0, over: signed, key: deviceKey.publicKey) ? $0 : nil }
            let freshSig = try deviceKey.signing.sign(signed)
            try Contract.require(Crypto.verify(signature: freshSig, over: signed, key: deviceKey.publicKey), "\(s.name): the app's own signature is not valid")
            let sig = oldSig ?? freshSig
            let p = try Envelope.plaintext(header: encoded, body: s.body, sig: sig, resend: s.resend, ephemeral: s.h.envelopeClass == .ephemeral)
            let ephemeral = Contract.testKey("ephemeral key of \(s.name)")
            let fixed = try FixedHPKE(sealing: p, to: prekey.publicKey, info: info, ephemeral: ephemeral)
            envelopes.append(try describe(s, SealedEnvelope(enc: fixed.enc, ct: fixed.ct), "fixed ephemeral key", name: s.name)
                .adding([("ephemeral_private", ContractValue(ephemeral)), ("steps", fixed.steps)]))
        }
        // What the iPhone app sends: `Envelope.seal` as it is, its own randomness and all.
        for s in samples.prefix(3) {
            let name = s.name + ", sealed by the app's own code"
            // The app's code seals on every run and must be right on every run. Only then may the older bytes stay.
            let fresh = try Envelope.seal(header: s.h, body: s.body, deviceKey: deviceKey, recipientPrekey: prekey.publicKey, resend: s.resend)
            _ = try opened(fresh, s.h, s.body)
            var sealed = fresh
            if let enc = kept(name, "enc").flatMap({ Bytes32($0) }), let ct = kept(name, "ct") {
                let old = SealedEnvelope(enc: enc, ct: ct)
                if (try? opened(old, s.h, s.body)) != nil { sealed = old }
            }
            envelopes.append(try describe(s, sealed, "the pinned Envelope.seal, random", name: name))
        }

        try Contract.write(file, [
            "_note": "Envelopes from Ana to Ben (docs/messages-protocol.md 8). Written by the pinned Swift. Every key is a test key: SHA-256 of 'Plain test key, never a real one: ...'. Bytes are hex. A body given as byte and count is that byte repeated. The envelopes made with a fixed ephemeral key can be made again byte for byte from ephemeral_private; the pinned Swift opened every one. The others and every sig are random: open and verify them, never compare your own with them.",
            "suite": ["mode": "base", "kem_id": ContractValue(Int(FixedHPKE.kem)), "kdf_id": ContractValue(Int(FixedHPKE.kdf)), "aead_id": ContractValue(Int(FixedHPKE.aead)), "aad": ""],
            "sender_device_key_seed": ContractValue(deviceKey.signing.seed), "sender_device_key": ContractValue(deviceKey.publicKey.raw),
            "recipient_account": ContractValue(ben.bytes), "recipient_device": ContractValue(benDevice.bytes),
            "recipient_prekey_private": ContractValue(prekey.raw), "recipient_prekey": ContractValue(prekey.publicKey.raw),
            "prekey_id": ContractValue(prekey.prekeyID.bytes), "info": ContractValue(info),
            "envelopes": .array(envelopes),
            "refused": .array(try refused(made["text"]!, info: info)),
            "refused_keys": .array(try refusedKeys()),
            "other_writings": .array(try otherWritings { kept in
                (try Contract.kept(file)?["other_writings"] as? [[String: Any]])?.first { $0["name"] as? String == kept }
            }),
        ])
    }

    /// Each differs from the envelope `text` in one thing, and the pinned Swift does not open it.
    func refused(_ good: SealedEnvelope, info: Data) throws -> [ContractValue] {
        func flipped(_ d: Data, _ i: Int, _ mask: UInt8 = 1) -> Data { var b = [UInt8](d); b[i] ^= mask; return Data(b) }
        let other = try PrekeyPrivate(raw: Contract.testKey("another prekey of ben"))
        let psk = try FixedHPKE(
            sealing: Envelope.decrypt(good, prekey: prekey, recipientAccount: ben, recipientDevice: benDevice), to: prekey.publicKey, info: info,
            psk: (Contract.testKey("a secret nobody asked for"), Data("id".utf8)), ephemeral: Contract.testKey("ephemeral key of the psk envelope")
        )
        var cases: [(String, Data, Data, PrekeyPrivate, ID16, ID16)] = [
            ("the first byte of ct changed", good.enc.raw, flipped(good.ct, 0), prekey, ben, benDevice),
            ("the last byte of ct changed", good.enc.raw, flipped(good.ct, good.ct.count - 1), prekey, ben, benDevice),
            ("ct one byte short", good.enc.raw, good.ct.dropLast(), prekey, ben, benDevice),
            ("ct one byte long", good.enc.raw, good.ct + Data([0]), prekey, ben, benDevice),
            ("ct of 16 bytes", good.enc.raw, good.ct.prefix(16), prekey, ben, benDevice),
            ("ct of 15 bytes", good.enc.raw, good.ct.prefix(15), prekey, ben, benDevice),
            ("ct empty", good.enc.raw, Data(), prekey, ben, benDevice),
            ("enc changed", flipped(good.enc.raw, 0), good.ct, prekey, ben, benDevice),
            ("the unused top bit of enc set", flipped(good.enc.raw, 31, 0x80), good.ct, prekey, ben, benDevice),
            ("another prekey", good.enc.raw, good.ct, other, ben, benDevice),
            ("another recipient account", good.enc.raw, good.ct, prekey, ana, benDevice),
            ("another recipient device", good.enc.raw, good.ct, prekey, ben, anaDevice),
            ("account and device swapped", good.enc.raw, good.ct, prekey, benDevice, ben),
            ("sealed in PSK mode", psk.enc.raw, psk.ct, prekey, ben, benDevice),
        ]
        for (name, point) in Self.lowOrder { cases.append(("enc is a point of low order: \(name)", point, good.ct, prekey, ben, benDevice)) }
        return try cases.map { name, enc, ct, key, account, device in
            let sealed = SealedEnvelope(enc: Bytes32(enc)!, ct: Data(ct))
            var failure: DecryptFailure?
            do { _ = try Envelope.decrypt(sealed, prekey: key, recipientAccount: account, recipientDevice: device) } catch { failure = error as? DecryptFailure }
            try Contract.require(failure == .undecryptable, "\(name): the pinned Swift opened it")
            return [
                "name": .string(name), "enc": ContractValue(sealed.enc.raw), "ct": ContractValue(sealed.ct), "recipient_prekey_private": ContractValue(key.raw),
                "recipient_account": ContractValue(account.bytes), "recipient_device": ContractValue(device.bytes), "expect": "undecryptable",
            ]
        }
    }

    /// Points whose shared secret is all zero for every key (RFC 7748, 6.1; RFC 9180, 7.1.4).
    static let lowOrder: [(String, Data)] = [
        ("0", Data(count: 32)),
        ("1", Data([1]) + Data(count: 31)),
        ("order 8, a", Hex.decode("e0eb7a7c3b41b8ae1656e3faf19fc46ada098deb9c32b1fd866205165f49b800")!),
        ("order 8, b", Hex.decode("5f9c95bca3508c24b1d0b1559c83ef5b04445cc4581c8e86d8224eddd09f1157")!),
        ("p - 1", Data([0xEC]) + Data(repeating: 0xFF, count: 30) + Data([0x7F])),
        ("p", Data([0xED]) + Data(repeating: 0xFF, count: 30) + Data([0x7F])),
        ("p + 1", Data([0xEE]) + Data(repeating: 0xFF, count: 30) + Data([0x7F])),
    ]

    /// A server could hand these out as a friend's prekey: the pinned Swift seals nothing to them.
    func refusedKeys() throws -> [ContractValue] {
        try Self.lowOrder.map { name, point in
            let key = Bytes32(point)!, body = Data("{}".utf8)
            var h = header(body, "low order"), sealed: SealedEnvelope?
            h.prekeyID = Identifiers.prekeyID(key)
            do { sealed = try Envelope.seal(header: h, body: body, deviceKey: deviceKey, recipientPrekey: key) } catch SealError.crypto {}
            try Contract.require(sealed == nil, "\(name): the pinned Swift sealed to it")
            return ["name": .string(name), "recipient_prekey": ContractValue(point), "expect": "crypto"]
        }
    }

    /// Public keys that are valid and not in the writing CryptoKit gives them. It seals to each. `context` is the writing that went into
    /// the shared secret, and `opens` says whether the owner of the key opens it, who knows only the usual one.
    func otherWritings(_ kept: (String) throws -> [String: Any]?) throws -> [ContractValue] {
        // A private key whose public key is the point 9, so that p + 9 is another writing of it: 5 times the order of the point, less 1.
        let nine = try PrekeyPrivate(raw: Hex.decode("a023cdd083ef5bb82f10d62e59e15a6800000000000000000000000000000050")!)
        try Contract.require(nine.publicKey.raw == Data([9]) + Data(count: 31), "the public key of that private key is not 9")
        func top(_ d: Data) -> Data { var b = [UInt8](d); b[31] |= 0x80; return Data(b) }
        let past = Data([0xF6]) + Data(repeating: 0xFF, count: 30) + Data([0x7F])
        let cases: [(String, Data, PrekeyPrivate)] = [
            ("a prekey with its unused top bit", top(prekey.publicKey.raw), prekey), ("9 with its unused top bit", top(nine.publicKey.raw), nine),
            ("p + 9", past, nine), ("p + 9 with its unused top bit", top(past), nine),
        ]
        return try cases.map { name, writing, owner in
            let key = Bytes32(writing)!, body = Data("{}".utf8), id = Identifiers.prekeyID(key)
            var h = header(body, "another writing")
            h.prekeyID = id
            let info = Envelope.info(recipientAccount: ben, recipientDevice: benDevice, prekeyID: id)
            func opens(_ sealed: SealedEnvelope) -> Data? {
                guard let own = try? Curve25519.KeyAgreement.PrivateKey(rawRepresentation: owner.raw),
                      var r = try? HPKE.Recipient(privateKey: own, ciphersuite: .Curve25519_SHA256_ChachaPoly, info: info, encapsulatedKey: sealed.enc.raw)
                else { return nil }
                return try? r.open(sealed.ct)
            }
            func context(_ sealed: SealedEnvelope) throws -> Bytes32 {
                for w in [key, owner.publicKey] where (try? FixedHPKE.opened(sealed, owner.raw, writing: w, info: info)) != nil { return w }
                throw Contract.Failure("\(name): neither writing opens it")
            }
            let fresh = try Envelope.seal(header: h, body: body, deviceKey: deviceKey, recipientPrekey: key)
            let used = try context(fresh), opened = opens(fresh) != nil
            var sealed = fresh
            if let old = try kept(name), let enc = (old["enc"] as? String).flatMap(Hex.decode).flatMap({ Bytes32($0) }),
               let ct = (old["ct"] as? String).flatMap(Hex.decode), let was = try? context(SealedEnvelope(enc: enc, ct: ct)), was == used {
                sealed = SealedEnvelope(enc: enc, ct: ct)
            }
            try Contract.require((opens(sealed) != nil) == opened, "\(name): the older bytes do another thing")
            let ephemeral = Contract.testKey("ephemeral key of \(name)")
            let fixed = try FixedHPKE(sealing: body, to: used, info: info, ephemeral: ephemeral)
            try Contract.require((opens(SealedEnvelope(enc: fixed.enc, ct: fixed.ct)) != nil) == opened, "\(name): the fixed one does another thing")
            return [
                "name": .string(name), "recipient_prekey": ContractValue(writing), "recipient_prekey_private": ContractValue(owner.raw),
                "prekey_id": ContractValue(id.bytes), "recipient_account": ContractValue(ben.bytes), "recipient_device": ContractValue(benDevice.bytes),
                "enc": ContractValue(sealed.enc.raw), "ct": ContractValue(sealed.ct), "context": ContractValue(used.raw), "opens": .bool(opened),
                "p": ContractValue(body), "ephemeral_private": ContractValue(ephemeral), "fixed_enc": ContractValue(fixed.enc.raw), "fixed_ct": ContractValue(fixed.ct),
            ]
        }
    }

    /// Every edge of every bucket, the limits, and the plaintexts that open but are not well formed.
    @Test func padding() throws {
        let sig = Contract.testKey("not a signature") + Contract.testKey("not a signature either")
        var sizes: [ContractValue] = [], bodies: Set<[Int]> = []
        func size(_ count: Int, reply: Bool = false, resend: Bool = false, ephemeral: Bool = false) throws {
            guard count >= 0, bodies.insert([count, reply ? 1 : 0, resend ? 1 : 0, ephemeral ? 1 : 0]).inserted else { return }
            let body = Data(repeating: 0x20, count: count)
            let h = header(body, "padding", class: ephemeral ? .ephemeral : .message, notify: ephemeral ? .none : .normal, reply: reply)
            var out: [(String, ContractValue)] = [
                ("body_length", ContractValue(count)), ("reply", .bool(reply)), ("resend", .bool(resend)), ("ephemeral", .bool(ephemeral)),
            ]
            if count > 0 { out.append(("h", ContractValue(h.encoded()))) }
            do {
                let sealed = try Envelope.seal(header: h, body: body, deviceKey: deviceKey, recipientPrekey: prekey.publicKey, resend: resend)
                let p = try Envelope.plaintext(header: h.encoded(), body: body, sig: sig, resend: resend, ephemeral: ephemeral)
                try Contract.require(sealed.ct.count == p.count + 16 && Envelope.isCiphertextLength(sealed.ct.count), "\(count): two lengths")
                out += [("bucket", ContractValue(p.count)), ("ct_length", ContractValue(sealed.ct.count)), ("p_sha256", ContractValue(Crypto.sha256(p).raw))]
            } catch SealError.bodyLength {
                out.append(("refused", "bodyLength"))
            }
            sizes.append(.object(out))
        }
        for reply in [false, true] {
            let around = (reply ? EnvelopeHeader.lengthWithReply : EnvelopeHeader.length) + 64
            for count in [0, 1] { try size(count, reply: reply) }
            for bucket in MessagesRules.paddingBuckets { for more in [-1, 0, 1] { try size(bucket - around + more, reply: reply) } }
            for more in [-1, 0, 1] { try size(MessagesRules.maxBodyBytes + more, reply: reply) }
            for count in [16384 - around, 16384 - around + 1, 20999, 21000, 21001] { try size(count, reply: reply, resend: true) }
            for count in [1, 512 - around, 512 - around + 1] { try size(count, reply: reply, ephemeral: true) }
        }

        let body = Data(#"{"t":"text","text":"Hola"}"#.utf8), h = header(body, "plaintext")
        let good = try Envelope.plaintext(header: h.encoded(), body: body, sig: sig, resend: false, ephemeral: false)
        func edit(_ change: (inout [UInt8]) -> Void) -> Data { var b = [UInt8](good); change(&b); return Data(b) }
        let end = 200 + body.count + 64
        let plaintexts: [(String, Data, Bool)] = [
            ("well formed", good, true),
            ("a larger bucket than it needs", good + Data(count: 512), true),
            ("not a bucket: one byte more", good + Data([0]), false),
            ("not a bucket: one byte less", good.dropLast(), false),
            ("empty", Data(), false),
            ("cut to a smaller bucket", good.prefix(256), false),
            ("the first byte of the padding is not zero", edit { $0[end] = 1 }, false),
            ("the last byte of the padding is not zero", edit { $0[$0.count - 1] = 1 }, false),
            ("version 2", edit { $0[0] = 2 }, false),
            ("class 0", edit { $0[1] = 0 }, false),
            ("class 5", edit { $0[1] = 5 }, false),
            ("notify 5", edit { $0[2] = 5 }, false),
            ("reply flag 2", edit { $0[163] = 2 }, false),
            ("body_len 0", edit { $0.replaceSubrange(164..<168, with: [0, 0, 0, 0]) }, false),
            // The first signature byte becomes the body's last and a zero of the padding the signature's last. The hash and the signature refuse it later.
            ("body_len one more than the body", edit { $0[167] += 1 }, true),
            ("body_len past the end", edit { $0.replaceSubrange(164..<168, with: [0, 0, 0x30, 0]) }, false),
            ("body_len above every limit", edit { $0.replaceSubrange(164..<168, with: [0xFF, 0xFF, 0xFF, 0xFF]) }, false),
            ("sender_ts is not the time of client_id", edit { $0[162] ^= 1 }, false),
            ("client_id is no UUIDv7", edit { $0[145] = 0x40 | $0[145] & 0x0F }, false),
            ("ephemeral in 1024 bytes", edit { $0[1] = 4 } + Data(count: 512), false),
        ]
        let rows: [ContractValue] = try plaintexts.map { name, p, opens in
            let parsed = try? Envelope.parse(plaintext: p)
            try Contract.require((parsed != nil) == opens, "\(name): the pinned Swift says otherwise")
            return ["name": .string(name), "p": ContractValue(p), "expect": opens ? "parsed" : "malformed"]
        }
        try Contract.write("messages/padding.json", [
            "_note": "Sizes and padding (docs/messages-protocol.md 8). Written by the pinned Swift. A body is body_length spaces (0x20). h is the header; p is h || body || signature || zeros to the bucket; ct is p and 16 bytes more. The signature here is 64 made-up bytes, not a real one, so that p_sha256 is the same on every run: parse only, never verify. A refused size names the pinned SealError.",
            "signature": ContractValue(sig),
            "buckets": .array(MessagesRules.paddingBuckets.map { ContractValue($0) }), "resend_bucket": ContractValue(MessagesRules.resendBucket),
            "ephemeral_bucket": ContractValue(MessagesRules.ephemeralBucket),
            "sizes": .array(sizes),
            "ciphertext_lengths": .array([0, 15, 16, 17, 256, 271, 272, 273, 528, 1040, 2064, 4112, 8208, 16384, 16400, 32768, 32784, 32785, 65552].map {
                ["length": ContractValue($0), "legal": .bool(Envelope.isCiphertextLength($0))]
            }),
            "plaintexts": .array(rows),
        ])
    }
}
