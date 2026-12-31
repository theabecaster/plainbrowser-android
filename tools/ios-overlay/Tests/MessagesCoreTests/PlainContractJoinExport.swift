// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import CryptoKit
import Foundation
@testable import MessagesCore
import Testing

/// Use Another Device (docs/messages-protocol.md 6A): `messages/device-join.json` and `messages/join/join-reject.json`.
@Suite struct PlainContractExportJoin {
    typealias Key = Curve25519.KeyAgreement.PrivateKey

    static func range(_ r: Range<Int>) -> Data { Data(r.map { UInt8($0) }) }

    /// The code of `fixtureTextAndCommit` in DeviceJoinTests.swift. Its recipient is counted bytes, so nobody has its private key.
    let fixture = DeviceJoin.Code(
        account: ID16(range(0..<16))!, join: ID16(range(16..<32))!, secret: Bytes32(range(32..<64))!,
        recipient: Bytes32(range(64..<96))!, deviceKey: Bytes32(range(96..<128))!, kind: .phone
    )
    static let fixtureText = "plainjoin1:AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8gISIjJCUmJygpKissLS4vMDEyMzQ1Njc4OTo7PD0-P0BBQkNERUZHSElKS0xNTk9QUVJTVFVWV1hZWltcXV5fYGFiY2RlZmdoaWprbG1ub3BxcnN0dXZ3eHl6e3x9fn8B"
    static let fixtureCommit = "50083d02ffbf63ab52ca50bb5eeeafd979d6f3a421c4c8813923163a27dc438a"

    /// The answer of `opensAnIndependentlySealedFixture` in DeviceJoinTests.swift: made by Go's HPKE, not by CryptoKit.
    static let goEnc = "736845d54e87de09d6bb114aa7042c50a4a015bd9901d1a0026f5956533a1519"
    static let goBlob = "a16fe657c0d00256cd23dceebfef42375b34eb857b864f9f81b25ee49f5b9891e6590172156365cc31797a9aa588777b77fa85446e911861691839b117cc76a690da414ab2548b666c3023c965998655643630b63476fb82"

    let goKey: Key, goCode: DeviceJoin.Code, padKey: Key, padCode: DeviceJoin.Code
    let goPayload = DeviceJoin.Payload(
        seed: Bytes32(range(0xA0..<0xC0))!, checkpoint: .init(version: 12, listHash: Bytes32(range(0xC0..<0xE0))!)
    )
    let padPayload = DeviceJoin.Payload(
        seed: Bytes32(Contract.testKey("account key of ana"))!,
        // Above 2^53: the version is eight bytes here and no JSON number.
        checkpoint: .init(version: 0x0102_0304_0506_0708, listHash: Bytes32(Contract.testKey("device list of ana"))!)
    )

    init() throws {
        goKey = try Key(rawRepresentation: Self.range(0x40..<0x60))
        goCode = DeviceJoin.Code(
            account: ID16(Self.range(0..<16))!, join: ID16(Self.range(16..<32))!, secret: Bytes32(Self.range(32..<64))!,
            recipient: Bytes32(goKey.publicKey.rawRepresentation)!, deviceKey: Bytes32(Self.range(96..<128))!, kind: .phone
        )
        padKey = try Key(rawRepresentation: Contract.testKey("one-time key of the new tablet"))
        padCode = DeviceJoin.Code(
            account: ID16(Contract.testID("account ana"))!, join: ID16(Contract.testID("join"))!, secret: Bytes32(Contract.testKey("join secret S"))!,
            recipient: Bytes32(padKey.publicKey.rawRepresentation)!,
            deviceKey: try DeviceKey(seed: Contract.testKey("device key of the new tablet")).publicKey, kind: .pad
        )
    }

    static func raw(_ c: DeviceJoin.Code) -> Data { Base64URL.decode(String(c.text.dropFirst(DeviceJoin.prefix.count)))! }

    static func describe(_ c: DeviceJoin.Code) -> [(String, ContractValue)] {
        [
            ("text", .string(c.text)), ("account_id", ContractValue(c.account.bytes)), ("join_id", ContractValue(c.join.bytes)),
            ("secret", ContractValue(c.secret.raw)), ("recipient", ContractValue(c.recipient.raw)), ("device_key", ContractValue(c.deviceKey.raw)),
            ("kind", ContractValue(Int(c.kind.rawValue))), ("commit", ContractValue(c.commit.raw)), ("info", ContractValue(c.info)),
        ]
    }

    @Test func deviceJoin() throws {
        let file = "messages/device-join.json"
        try Contract.require(fixture.text == Self.fixtureText && fixture.commit.hex == Self.fixtureCommit, "the fixture of DeviceJoinTests.swift is another one")
        for c in [fixture, goCode, padCode] { try Contract.require(DeviceJoin.Code(text: c.text) == c, "a code does not read back") }

        let old = (try Contract.kept(file)?["answers"] as? [[String: Any]] ?? []).first { $0["name"] as? String == "sealed by the app's own code" }
        func keptAnswer() -> DeviceJoin.Sealed? {
            guard let enc = (old?["enc"] as? String).flatMap(Hex.decode).flatMap({ Bytes32($0) }), let blob = (old?["blob"] as? String).flatMap(Hex.decode) else { return nil }
            let sealed = DeviceJoin.Sealed(enc: enc, blob: blob)
            return (try? DeviceJoin.open(sealed, code: padCode, privateKey: padKey)) == padPayload ? sealed : nil
        }
        // The app's code seals on every run and must be right on every run. Only then may the older bytes stay.
        let fresh = try DeviceJoin.seal(padPayload, to: padCode)
        try Contract.require(DeviceJoin.open(fresh, code: padCode, privateKey: padKey) == padPayload, "the app's own seal does not open")
        func answer(_ name: String, _ madeBy: String, _ c: DeviceJoin.Code, _ key: Key, _ payload: DeviceJoin.Payload, _ sealed: DeviceJoin.Sealed) throws -> ContractValue {
            try Contract.require(DeviceJoin.open(sealed, code: c, privateKey: key) == payload, "\(name): the pinned Swift does not open it")
            return .object([("name", .string(name)), ("made_by", .string(madeBy)), ("code", .string(c.text)), ("recipient_private", ContractValue(key.rawRepresentation)),
                            ("info", ContractValue(c.info)), ("enc", ContractValue(sealed.enc.raw)), ("blob", ContractValue(sealed.blob)), ("plaintext", ContractValue(payload.encoded)),
                            ("seed", ContractValue(payload.seed.raw)), ("list_version", .string(String(payload.checkpoint.version))), ("list_hash", ContractValue(payload.checkpoint.listHash.raw))])
        }
        func fixed(_ name: String, _ c: DeviceJoin.Code, _ key: Key, _ payload: DeviceJoin.Payload) throws -> ContractValue {
            let ephemeral = Contract.testKey("ephemeral key of the join, \(name)")
            let made = try FixedHPKE(sealing: payload.encoded, to: c.recipient, info: c.info, psk: (c.secret.raw, DeviceJoin.pskID), ephemeral: ephemeral)
            return try answer("fixed ephemeral key, \(name)", "fixed ephemeral key", c, key, payload, .init(enc: made.enc, blob: made.ct))
                .adding([("ephemeral_private", ContractValue(ephemeral)), ("steps", made.steps)])
        }
        try Contract.write(file, [
            "_note": "Use Another Device (docs/messages-protocol.md 6A). Written by the pinned Swift, which opened every answer. Every key is a test key: counted bytes, or SHA-256 of 'Plain test key, never a real one: ...'. Bytes are hex; list_version is text, because it can be above 2^53. The first code and the answer by Go are the two fixtures of DeviceJoinTests.swift. An answer with ephemeral_private can be made again byte for byte. One is random: open it, never compare with it.",
            "suite": ["mode": "psk", "kem_id": ContractValue(Int(FixedHPKE.kem)), "kdf_id": ContractValue(Int(FixedHPKE.kdf)), "aead_id": ContractValue(Int(FixedHPKE.aead)), "aad": ""],
            "psk_id": ContractValue(DeviceJoin.pskID),
            "codes": .array([
                .object([("name", "fixtureTextAndCommit")] + Self.describe(fixture)),
                .object([("name", "the code of the answer by Go")] + Self.describe(goCode)),
                .object([("name", "a tablet")] + Self.describe(padCode)),
            ]),
            "answers": .array([
                try answer("opensAnIndependentlySealedFixture", "Go, an RFC 9180 library of its own", goCode, goKey, goPayload,
                           .init(enc: Bytes32(Hex.decode(Self.goEnc)!)!, blob: Hex.decode(Self.goBlob)!)),
                try fixed("phone", goCode, goKey, goPayload),
                try fixed("tablet", padCode, padKey, padPayload),
                try answer("sealed by the app's own code", "the pinned DeviceJoin.seal, random", padCode, padKey, padPayload,
                           keptAnswer() ?? fresh),
            ]),
        ])
    }

    @Test func joinReject() throws {
        let good = padCode.text, body = String(good.dropFirst(DeviceJoin.prefix.count)), raw = Self.raw(padCode)
        func kind(_ k: UInt8) -> String { DeviceJoin.prefix + Base64URL.encode(raw.dropLast() + Data([k])) }
        let plus = DeviceJoin.prefix + Base64URL.encode(Data(repeating: 0xFB, count: 128) + Data([1])).replacingOccurrences(of: "-", with: "+")
        let slash = DeviceJoin.prefix + Base64URL.encode(Data(repeating: 0xFF, count: 128) + Data([1])).replacingOccurrences(of: "_", with: "/")
        let texts: [(String, String)] = [
            ("empty", ""), ("the prefix alone", DeviceJoin.prefix), ("no prefix", body), ("version 2", "plainjoin2:" + body),
            ("the prefix in capitals", "PLAINJOIN1:" + body), ("a space before", " " + good), ("a space after", good + " "), ("a line end after", good + "\n"),
            ("padded base64", good + "="), ("four characters more", good + "AAAA"), ("one character more", good + "A"), ("two characters less", String(good.dropLast(2))),
            ("four characters less", String(good.dropLast(4))), ("kind 0", kind(0)), ("kind 3", kind(3)), ("kind 255", kind(255)),
            ("+ for -", plus), ("/ for _", slash), ("a letter outside ASCII", DeviceJoin.prefix + "\u{0410}" + body.dropFirst()),
            ("a friend's link", "https://plainbrowser.com/@ana"),
        ]
        let sealed = try FixedHPKE(
            sealing: padPayload.encoded, to: padCode.recipient, info: padCode.info, psk: (padCode.secret.raw, DeviceJoin.pskID),
            ephemeral: Contract.testKey("ephemeral key of the refused joins")
        )
        func other(_ change: (inout Parts) -> Void) -> DeviceJoin.Code { var p = Parts(padCode); change(&p); return p.code }
        func make(_ plain: Data, to key: Bytes32? = nil, info: Data? = nil, secret: Data? = nil, id: Data = DeviceJoin.pskID, base: Bool = false) throws -> (Data, Data) {
            let made = try FixedHPKE(
                sealing: plain, to: key ?? padCode.recipient, info: info ?? padCode.info, psk: base ? nil : (secret ?? padCode.secret.raw, id),
                ephemeral: Contract.testKey("ephemeral key of the refused joins")
            )
            return (made.enc.raw, made.ct)
        }
        func flipped(_ d: Data, _ i: Int) -> Data { var b = [UInt8](d); b[i] ^= 1; return Data(b) }
        let plain = padPayload.encoded, stranger = Contract.testKey("a stranger"), otherKey = try Key(rawRepresentation: stranger)
        // The same bytes with `En` before `Dn`: the order in the code and in the commitment, and the wrong one here.
        let swapped = padCode.info.dropLast(64) + padCode.recipient.raw + padCode.deviceKey.raw
        // Everything fits but the key in the code, and HPKE itself opens it: only the comparison of the two keys refuses it.
        let elsewhere = try make(plain, to: Bytes32(otherKey.publicKey.rawRepresentation)!)
        var hpke = try HPKE.Recipient(
            privateKey: otherKey, ciphersuite: DeviceJoin.ciphersuite, info: padCode.info, encapsulatedKey: elsewhere.0,
            presharedKey: SymmetricKey(data: padCode.secret.raw), presharedKeyIdentifier: DeviceJoin.pskID
        )
        try Contract.require(hpke.open(elsewhere.1) == plain, "HPKE does not open the answer for another key, so another check refuses it")
        var seals: [(String, DeviceJoin.Code, Key, (Data, Data))] = [
            ("another secret in the code", other { $0.secret = Bytes32(stranger)! }, padKey, (sealed.enc.raw, sealed.ct)),
            ("another account in the code", other { $0.account = ID16(stranger.prefix(16))! }, padKey, (sealed.enc.raw, sealed.ct)),
            ("another join id in the code", other { $0.join = ID16(stranger.prefix(16))! }, padKey, (sealed.enc.raw, sealed.ct)),
            ("another device key in the code", other { $0.deviceKey = Bytes32(stranger)! }, padKey, (sealed.enc.raw, sealed.ct)),
            ("another private key than the code's", padCode, otherKey, (sealed.enc.raw, sealed.ct)),
            ("sealed to another key, with this code's info and secret: HPKE opens it, and only comparing the key with the code's refuses it", padCode, otherKey, elsewhere),
            ("the first byte of blob changed", padCode, padKey, (sealed.enc.raw, flipped(sealed.ct, 0))),
            ("the last byte of blob changed", padCode, padKey, (sealed.enc.raw, flipped(sealed.ct, sealed.ct.count - 1))),
            ("blob one byte short", padCode, padKey, (sealed.enc.raw, sealed.ct.dropLast())),
            ("blob one byte long", padCode, padKey, (sealed.enc.raw, sealed.ct + Data([0]))),
            ("blob empty", padCode, padKey, (sealed.enc.raw, Data())),
            ("enc changed", padCode, padKey, (flipped(sealed.enc.raw, 0), sealed.ct)),
            ("sealed in base mode, by one who has no secret", padCode, padKey, try make(plain, base: true)),
            ("sealed with a secret of zeros", padCode, padKey, try make(plain, secret: Data(count: 32))),
            ("sealed under another psk id", padCode, padKey, try make(plain, id: DeviceJoin.pskID.dropFirst())),
            ("sealed with En before Dn in info", padCode, padKey, try make(plain, info: Data(swapped))),
            ("a plaintext one byte short", padCode, padKey, try make(plain.dropLast())),
            ("a plaintext one byte long", padCode, padKey, try make(plain + Data([0]))),
        ]
        for (name, point) in PlainContractExportSeal.lowOrder { seals.append(("enc is a point of low order: \(name)", padCode, padKey, (point, sealed.ct))) }

        try Contract.require(DeviceJoin.open(.init(enc: sealed.enc, blob: sealed.ct), code: padCode, privateKey: padKey) == padPayload, "the good answer does not open")
        try Contract.write("messages/join/join-reject.json", [
            "_note": "What Use Another Device refuses. Written by the pinned Swift, which refused every case. Test keys only (see device-join.json). good is the answer the refused ones are made from; it opens.",
            "texts": .array(try texts.map { name, text in
                try Contract.require(DeviceJoin.Code(text: text) == nil, "\(name): the pinned Swift reads it")
                return ["name": .string(name), "text": .string(text)]
            }),
            "good": ["code": .string(good), "recipient_private": ContractValue(padKey.rawRepresentation), "enc": ContractValue(sealed.enc.raw), "blob": ContractValue(sealed.ct), "plaintext": ContractValue(plain)],
            "answers": .array(try seals.map { name, code, key, bytes in
                var failure: DeviceJoin.Failure?
                do { _ = try DeviceJoin.open(.init(enc: Bytes32(bytes.0)!, blob: Data(bytes.1)), code: code, privateKey: key) } catch { failure = error as? DeviceJoin.Failure }
                try Contract.require(failure == .open, "\(name): the pinned Swift opens it")
                return ["name": .string(name), "code": .string(code.text), "recipient_private": ContractValue(key.rawRepresentation),
                        "enc": ContractValue(bytes.0), "blob": ContractValue(Data(bytes.1)), "expect": "open"]
            }),
            "recipients": .array(try PlainContractExportSeal.lowOrder.map { name, point in
                var failure: DeviceJoin.Failure?
                let code = other { $0.recipient = Bytes32(point)! }
                do { _ = try DeviceJoin.seal(padPayload, to: code) } catch { failure = error as? DeviceJoin.Failure }
                try Contract.require(failure == .seal, "\(name): the pinned Swift seals to it")
                return ["name": .string("a code whose recipient is a point of low order: \(name)"), "code": .string(code.text), "expect": "seal"]
            }),
        ])
    }

    /// What the commitment covers, and the two join events of the stream (the pinned theCommitmentHoldsNoSecretAndNamesTheCode and joinEventsParse).
    @Test func joinCommit() throws {
        let stranger = Contract.testKey("a stranger")
        func other(_ change: (inout Parts) -> Void) -> DeviceJoin.Code { var p = Parts(padCode); change(&p); return p.code }
        let codes: [(String, DeviceJoin.Code)] = [
            ("the code", padCode), ("another secret", other { $0.secret = Bytes32(stranger)! }), ("another account", other { $0.account = ID16(stranger.prefix(16))! }), ("another join id", other { $0.join = ID16(stranger.prefix(16))! }),
            ("another recipient", other { $0.recipient = Bytes32(stranger)! }), ("another device key", other { $0.deviceKey = Bytes32(stranger)! }), ("another kind", other { $0.kind = .phone }),
        ]
        let same = codes.filter { $0.1.commit == padCode.commit }.map(\.0)
        try Contract.require(same == ["the code", "another secret", "another account"], "the same commitment for \(same)")
        let id = Base64URL.encode(Data(repeating: 7, count: 16))
        let texts = [
            "event: join\ndata: {\"join_id\":\"\(id)\",\"kind\":2,\"expires_in_s\":600}\n\n", "event: join_ended\ndata: {\"join_id\":\"\(id)\",\"reason\":\"sent\"}\n\n", "event: join_ended\ndata: {\"join_id\":\"short\",\"reason\":\"sent\"}\n\n",
            "event: join\ndata: {\"join_id\":\"short\",\"kind\":2,\"expires_in_s\":600}\n\n",
        ]
        let events: [ContractValue] = try texts.map { text in
            var parser = Wire.EventStreamParser()
            let read = parser.feed(Data(text.utf8))
            try Contract.require(read.count == 1, "\(read.count) events in \(text)")
            let said: ContractValue = switch read[0] {
            case .join(let j): ["event": "join", "join_id": ContractValue(j.joinID), "kind": ContractValue(Int(j.kind)), "expires_in_s": ContractValue(Int(j.expiresInS))]
            case .joinEnded(let join, let reason): ["event": "join_ended", "join_id": ContractValue(join), "reason": .string(reason)]
            case .malformed(let name): ["event": "malformed", "name": .string(name)]
            default: throw Contract.Failure("another event in \(text)")
            }
            return ["text": .string(text), "reads": said]
        }
        try Contract.write("messages/join/join-commit.json", [
            "_note": "The commitment of a join code that has one field changed, as DeviceJoin.swift makes it: neither the secret nor the account is in it, so the server learns neither. 'events' is what the stream says of a code that another device shows. Test keys only (see device-join.json).",
            "codes": .array(codes.map { ["name": .string($0.0), "text": .string($0.1.text), "commit": ContractValue($0.1.commit.raw)] }), "events": .array(events),
        ])
    }

    /// A code's fields, to change one.
    struct Parts {
        var account: ID16, join: ID16, secret: Bytes32, recipient: Bytes32, deviceKey: Bytes32
        var kind: DeviceJoin.Kind
        init(_ c: DeviceJoin.Code) { (account, join, secret, recipient, deviceKey, kind) = (c.account, c.join, c.secret, c.recipient, c.deviceKey, c.kind) }
        var code: DeviceJoin.Code { .init(account: account, join: join, secret: secret, recipient: recipient, deviceKey: deviceKey, kind: kind) }
    }
}
