// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import CryptoKit
import Foundation
@testable import MessagesCore
import Testing

/// `messages/account-data.json` and `messages/push-request-seal.json`: what an account keeps on the server, and what a push of a request holds.
@Suite struct PlainContractExportAccountData {
    private static let nonce = Contract.testKey("account data nonce").prefix(12)

    @Test func accountData() throws {
        let file = "messages/account-data.json", signer = try ContractSigner(file), account = ID16(Contract.testID("data account"))!, key = try AccountKey(seed: Contract.testKey("data account key"))
        let keys = AccountData.Keys(key, account: account), strange = AccountData.Keys(try AccountKey(seed: Contract.testKey("another account key")), account: account), elsewhere = AccountData.Keys(key, account: ID16(Contract.testID("another account"))!)
        func bytes(_ k: SymmetricKey) -> Data { k.withUnsafeBytes { Data($0) } }
        func aad(_ label: String, _ id: Data?) -> Data {
            var w = ByteWriter(capacity: 64)
            w.label(label); w.id(account); if let id { w.bytes(id) }; w.bytes(keys.keyID); w.u8(AccountData.version)
            return w.data
        }
        // As the app seals, with a fixed nonce. The app's own open is the check of it.
        func seal(_ plain: Data, _ k: SymmetricKey, _ aad: Data) throws -> Data {
            Data([AccountData.version]) + keys.keyID + (try ChaChaPoly.seal(plain, using: k, nonce: .init(data: Self.nonce), authenticating: aad).combined)
        }
        func settingsPlain(_ json: Data, first: UInt8 = 1, count: Int? = nil, pad: UInt8 = 0, total: Int? = nil) -> Data {
            var w = ByteWriter(capacity: 1100)
            w.u8(first); w.u32(UInt32(count ?? json.count)); w.bytes(json)
            let p = w.data, size = total ?? (p.count + AccountData.settingsPadding - 1) / AccountData.settingsPadding * AccountData.settingsPadding
            return p + Data(repeating: pad, count: max(0, size - p.count))
        }
        func word(_ o: AccountData.Opened) -> [(String, ContractValue)] {
            switch o {
            case .plaintext(let d): [("opens", "plaintext"), ("json", ContractValue(d))]
            case .otherKey: [("opens", "other_key")]
            case .newerVersion: [("opens", "newer_version")]
            case .unreadable: [("opens", "unreadable")]
            }
        }
        func word(_ o: HistoryOpened) -> String { switch o { case .record: "record"; case .otherKey: "other_key"; case .newerVersion: "newer_version"; case .unreadable: "unreadable" } }

        let label = "plain.settings.v1", json = Data("{\"v\":1,\"a\":\"\u{E9}\"}".utf8), whole = settingsPlain(json), good = try seal(whole, keys.settings, aad(label, nil))
        try Contract.require(keys.openSettings(good) == .plaintext(json), "the app does not open its own settings")
        func change(_ d: Data, at i: Int) -> Data { var d = d; d[d.index(d.startIndex, offsetBy: i)] ^= 1; return d }
        var settings: [ContractValue] = []
        func add(_ name: String, _ blob: Data, _ who: AccountData.Keys? = nil) { settings.append(.object([("name", .string(name)), ("blob", ContractValue(blob)), ("opened_by", .string(who == nil ? "the account" : who!.account == account ? "another account key" : "another account"))] + word((who ?? keys).openSettings(blob)))) }
        add("good", good); add("another account key", good, strange); add("another account", good, elsewhere); add("version 2", Data([2]) + good.dropFirst()); add("version 0", Data([0]) + good.dropFirst()); add("empty", Data()); add("version 2 alone", Data([2])); add("one byte short of the least", good.prefix(AccountData.minBlobBytes - 1))
        add("changed key id", change(good, at: 3)); add("changed nonce", change(good, at: 20)); add("changed text", change(good, at: 40)); add("changed tag", change(good, at: good.count - 1)); add("cut", good.dropLast())
        for (name, plain) in [("empty json", settingsPlain(Data())), ("first byte 2", settingsPlain(json, first: 2)), ("a length past the end", settingsPlain(json, count: 5000)), ("padding that is not zero", settingsPlain(json, pad: 1)), ("not a multiple of 1024", settingsPlain(json, total: 1000)), ("two blocks where one is enough", settingsPlain(json, total: 2048))] { add(name, try seal(plain, keys.settings, aad(label, nil))) }
        add("sealed under the history label", try seal(whole, keys.settings, aad("plain.history.v1", nil))); add("sealed with the history key", try seal(whole, keys.history, aad(label, nil)))

        // The records.
        let chat = ID16(Contract.testID("data chat"))!, ben = ID16(Contract.testID("data ben"))!, phone = ID16(Contract.testID("data phone"))!, benPhone = ID16(Contract.testID("data ben phone"))!, ms: UInt64 = 1_798_365_471_000
        let client = Identifiers.clientID(timestampMs: ms, randomA: 0x123, randomB: 0x4567_89AB_CDEF), body = Data("{\"kind\":\"text\",\"text\":\"hi\"}".utf8), benKey = try SigningSeed(seed: Contract.testKey("data ben key"))
        func envelope(to: ID16 = account, ts: UInt64 = ms, body sent: Data? = nil, in other: ID16? = nil) throws -> HistoryRecord {
            let h = EnvelopeHeader(
                envelopeClass: .message, notify: .none, conversationID: chat, membershipVersion: 1, membershipHash: Bytes32(Contract.testKey("data membership"))!, senderAccount: ben, senderDevice: benPhone, recipientAccount: to, recipientDevice: phone,
                prekeyID: ID16(Contract.testID("data prekey"))!, clientID: client, senderTs: ts, reply: nil, bodyLen: UInt32(body.count), bodyHash: Crypto.sha256(body)
            )
            let bytes = h.encoded()
            return .envelope(.init(conversation: other ?? chat, seq: 7, at: ms + 5, header: h, headerBytes: bytes, body: sent ?? body, sig: try signer.sign(bytes, benKey)))
        }
        let place = HistoryRecord.Unsent(conversation: chat, seq: 9, at: ms + 6, author: ben, client: client)
        func snapshot(_ n: Int) -> HistoryRecord { .snapshot(.init(conversation: chat, seq: 8, at: ms + 7, author: ben, client: client, json: Data(repeating: 0x20, count: n))) }
        let records: [(String, HistoryRecord)] = [("envelope, kind 1", try envelope()), ("snapshot, kind 2", .snapshot(.init(conversation: chat, seq: 8, at: ms + 7, author: ben, client: client, json: Data("{\"body\":\"hi\"}".utf8)))), ("unsent, kind 3", .unsent(place)), ("deleted, kind 4", .deleted(place))]
        let history: [ContractValue] = try records.map { name, r in
            let id = keys.recordID(of: r), plain = try r.plaintext(), blob = try seal(plain, keys.history, aad("plain.history.v1", id))
            try Contract.require(keys.openRecord(id: id, blob: blob) == .record(r), "the app does not open \(name)")
            return ["name": .string(name), "id": ContractValue(id), "plaintext": ContractValue(plain), "aad": ContractValue(aad("plain.history.v1", id)), "blob": ContractValue(blob)]
        }
        let first = records[0].1, id = keys.recordID(of: first), plain = try first.plaintext(), blob = try seal(plain, keys.history, aad("plain.history.v1", id)), other = keys.recordID(of: records[2].1)
        var refused: [ContractValue] = []
        func refuse(_ name: String, _ id: Data, _ blob: Data, _ who: AccountData.Keys? = nil) { refused.append(["name": .string(name), "id": ContractValue(id), "blob": ContractValue(blob), "opened_by": .string(who == nil ? "the account" : "another account key"), "opens": .string(word((who ?? keys).openRecord(id: id, blob: blob)))]) }
        func forged(_ name: String, _ r: HistoryRecord) throws { let id = keys.recordID(of: r); refuse(name, id, try seal(try r.plaintext(), keys.history, aad("plain.history.v1", id))) }
        refuse("under another id", other, blob); refuse("sealed for an id that is not its own", other, try seal(plain, keys.history, aad("plain.history.v1", other))); refuse("another account key", id, blob, strange); refuse("version 2", id, Data([2]) + blob.dropFirst()); refuse("changed text", id, change(blob, at: 40))
        try forged("a header to another account", try envelope(to: ben)); try forged("a header of another chat", try envelope(in: ben)); try forged("a body that is not the header's", try envelope(body: Data("x".utf8))); try forged("a time that is not the id's", try envelope(ts: ms + 1))
        let next: Int = AccountData.historyBuckets.first { $0 > plain.count } ?? 0, plains: [(String, Data)] = [
            ("format 2", Data([2]) + Data(plain.dropFirst())), ("kind 5", Data([1, 5]) + Data(plain.dropFirst(2))), ("kind 0", Data([1, 0]) + Data(plain.dropFirst(2))), ("padding that is not zero", Data(plain.dropLast()) + Data([1])),
            ("one byte more than the bucket", plain + Data([0])), ("the next bucket", plain + Data(count: next - plain.count)),
        ]
        for (name, p) in plains { refuse(name, id, try seal(Data(p), keys.history, aad("plain.history.v1", id))) }
        // Sizes: 1 + 1 + 16 + 8 + 8 + 16 + 16 + 4 bytes come before the text of a snapshot.
        func size(_ n: Int) -> ContractValue { ["json_bytes": ContractValue(n), "plaintext_bytes": ContractValue((try? snapshot(n).plaintext())?.count ?? 0)] }
        let lengths: [Int] = [0, 100] + AccountData.historyBuckets.flatMap { b in [b - 70, b - 69] }, sizes = lengths.map(size)
        try Contract.write(file, [
            "_note": "One made-up account's data as it goes to the server. Bytes are hex. Blobs have a fixed nonce, so Kotlin with that nonce makes the same bytes; the app takes a random one each time. The pinned iOS opened every good blob here, and what it says to each bad one is in opens. A plaintext size of 0 is too large.",
            "account": ContractValue(account.bytes), "account_seed": ContractValue(Contract.testKey("data account key")), "account_public_key": ContractValue(key.publicKey.raw), "key_id": ContractValue(keys.keyID), "settings_key": ContractValue(bytes(keys.settings)), "history_key": ContractValue(bytes(keys.history)), "history_id_key": ContractValue(bytes(keys.historyID)),
            "nonce": ContractValue(Self.nonce), "settings_aad": ContractValue(aad(label, nil)), "settings_plaintext": ContractValue(whole), "settings": .array(settings),
            "settings_sizes": .array([0, 1019, 1020, 64_000, 64_463, 64_464, 64_507, 64_508, 65_531, 70_000].map { ["json_bytes": ContractValue($0), "blob_bytes": ContractValue(AccountData.settingsSealedBytes(jsonBytes: $0) ?? 0), "can_seal": .bool(AccountData.settingsCanSeal(jsonBytes: $0))] }),
            "history_buckets": .array(AccountData.historyBuckets.map { ContractValue($0) }), "history": .array(history), "history_refused": .array(refused), "snapshot_sizes": .array(sizes), "signatures": signer.signatures,
        ])
    }

    @Test func requestPush() throws {
        let secret = Contract.testKey("push secret"), a = "11111111-2222-4333-8444-555555555555", c = "66666666-7777-4888-9999-aaaaaaaaaaaa", good = "{\"a\":\"\(a)\",\"c\":\"\(c)\",\"h\":\"ben.o\"}", name = "plain.pushreq.v1"
        func key(_ s: Data) -> SymmetricKey { var w = ByteWriter(); w.label(name); return SymmetricKey(data: Crypto.hmacSHA256(key: s, w.data).raw) }
        func seal(_ text: String, aad: Data = Data(name.utf8)) throws -> Data { try AES.GCM.seal(Data(text.utf8), using: key(secret), nonce: .init(data: Self.nonce), authenticating: aad).combined! }
        func with(_ h: String) -> String { good.replacingOccurrences(of: "ben.o", with: h) }
        let sealed = try seal(good)
        var cut = sealed; cut[cut.count - 1] ^= 1
        let cases: [(String, Data, Data)] = [
            ("good", sealed, secret), ("another secret", sealed, Contract.testKey("another push secret")), ("a changed tag", cut, secret), ("empty", Data(), secret), ("28 bytes", sealed.prefix(28), secret), ("the length byte in the added data", try seal(good, aad: Data([UInt8(name.utf8.count)] + name.utf8)), secret),
            ("four members", try seal(String(good.dropLast()) + ",\"x\":1}"), secret), ("two members", try seal("{\"a\":\"\(a)\",\"c\":\"\(c)\"}"), secret), ("a capital in the handle", try seal(with("Ben")), secret), ("an empty handle", try seal(with("")), secret), ("a handle of 64", try seal(with(String(repeating: "a", count: 64))), secret), ("a handle of 65", try seal(with(String(repeating: "a", count: 65))), secret),
            ("a handle with a hyphen", try seal(with("a-b")), secret), ("digits, a period, an underscore", try seal(with("0_9.z")), secret), ("the chat in capitals", try seal(good.replacingOccurrences(of: c, with: c.uppercased())), secret), ("an account that is no id", try seal(good.replacingOccurrences(of: a, with: "x")), secret), ("a handle that is a number", try seal("{\"a\":\"\(a)\",\"c\":\"\(c)\",\"h\":7}"), secret), ("not json", try seal("x"), secret), ("a list", try seal("[]"), secret),
        ]
        try Contract.write("messages/push-request-seal.json", [
            "_note": "The sealed part of a push about a request. The server makes it; these are made here with a fixed nonce, and opens is what the pinned iOS reads in each, null when it refuses. Bytes are hex: the nonce, the sealed text, the tag.",
            "label": .string(name), "nonce": ContractValue(Self.nonce),
            "cases": .array(cases.map { name, sealed, secret in
                let o = RequestPushSeal.open(sealed, pushSecret: secret)
                return ["name": .string(name), "push_secret": ContractValue(secret), "sealed": ContractValue(sealed), "opens": o.map { ["account": .string($0.account.uuidString), "conversation": .string($0.conversation.uuidString), "handle": .string($0.handle)] } ?? .null]
            }),
        ])
    }
}
