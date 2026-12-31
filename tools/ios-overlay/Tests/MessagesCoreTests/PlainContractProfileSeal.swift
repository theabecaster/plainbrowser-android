// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import CryptoKit
import Foundation
@testable import MessagesCore
import Testing

/// `messages/profile-seal.json`: an account's own name and photo as it keeps them on the server (ProfileSeal.swift).
@Suite struct PlainContractExportProfileSeal {
    private static let nonce = Contract.testKey("profile nonce").prefix(12)

    @Test func profiles() throws {
        let account = ID16(Contract.testID("profile account"))!, key = try AccountKey(seed: Contract.testKey("profile account key")), strange = try AccountKey(seed: Contract.testKey("another profile key")), elsewhere = ID16(Contract.testID("another profile account"))!
        let id = ProfileSeal.keyID(accountKey: key.publicKey), secret = ProfileSeal.key(key, account: account), aad = ProfileSeal.aad(account: account, keyID: id), pad = ProfileSeal.padding
        // As the app seals, with a fixed nonce. The app's own open is the check of it.
        func seal(_ plain: Data, _ k: SymmetricKey? = nil, _ added: Data? = nil) throws -> Data {
            Data([ProfileSeal.version]) + id + (try ChaChaPoly.seal(plain, using: k ?? secret, nonce: .init(data: Self.nonce), authenticating: added ?? aad).combined)
        }
        func points(_ s: String) -> ContractValue { .string(s.unicodeScalars.map { String($0.value, radix: 16) }.joined(separator: " ")) }
        func value(_ p: ProfileSeal.Profile) -> ContractValue { ["name": points(p.name), "photo": p.photo.map { ContractValue($0) } ?? .null, "updated_at": .string("\(p.updatedAt)")] }
        func said(_ o: ProfileSeal.Opened) -> [(String, ContractValue)] {
            switch o {
            case .profile(let p): [("opens", "profile"), ("profile", value(p))]
            case .otherKey: [("opens", "other_key")]
            case .newerVersion: [("opens", "newer_version")]
            case .unreadable: [("opens", "unreadable")]
            }
        }

        let photo = Data((0..<70).map { UInt8($0) }), at: UInt64 = 1_798_365_471_000
        let typed: [(String, String, Data?, UInt64)] = [
            ("a name", "Ana", nil, at), ("a name and a photo", "Ana Ortiz", photo, at), ("no name", "", nil, 0), ("signs of JSON", "a\"b\\c/d", nil, at), ("signs that JSON may write in two ways", "\u{7F}\u{2028}\u{2029}<&>'\u{1F600}", nil, at), ("two spellings of one letter", "Jose\u{301} \u{E9}", nil, at),
            ("signs that go", "\u{202E}A\u{0}n\u{200F}a\u{9}", nil, at), ("a line feed", "A\nB", nil, at), ("64 letters", String(repeating: "\u{E9}", count: 64), nil, at), ("65 letters", String(repeating: "a", count: 64) + "b", nil, at),
            ("65 letters before the signs go", "\u{202E}" + String(repeating: "a", count: 64), nil, at), ("65 before they become one", String(repeating: "a", count: 63) + "e\u{301}", nil, at), ("signs of two units", String(repeating: "\u{1F600}", count: 65), photo, at), ("a photo of nothing", "Ana", Data(), at), ("the last time", "Ana", nil, 9_007_199_254_740_991),
        ]
        let sealed: [ContractValue] = try typed.map { name, text, picture, time in
            let p = ProfileSeal.Profile(name: text, photo: picture, updatedAt: time), plain = ProfileSeal.plaintext(p), blob = try seal(plain), opened = ProfileSeal.open(blob, accountKey: key, account: account)
            guard case .profile = opened else { throw Contract.Failure("the app does not open \(name)") }
            return .object([("name", .string(name)), ("given", value(p)), ("plaintext", ContractValue(plain)), ("blob", ContractValue(blob))] + said(opened))
        }

        // What others could have put there.
        func plain(_ json: String, photo: Data = Data(), first: UInt8 = 1, count: Int? = nil, photoCount: Int? = nil, fill: UInt8 = 0, total: Int? = nil) -> Data {
            var w = ByteWriter(capacity: 1100)
            w.u8(first); w.u32(UInt32(count ?? json.utf8.count)); w.bytes(Data(json.utf8)); w.u32(UInt32(photoCount ?? photo.count)); w.bytes(photo)
            let p = w.data, size = total ?? (p.count + pad - 1) / pad * pad
            return p + Data(repeating: fill, count: max(0, size - p.count))
        }
        func change(_ d: Data, at i: Int) -> Data { var d = d; d[d.index(d.startIndex, offsetBy: i)] ^= 1; return d }
        let json = "{\"name\":\"Ana\",\"updated_at\":7}", good = try seal(plain(json))
        var opens: [ContractValue] = []
        func add(_ name: String, _ blob: Data, key k: AccountKey? = nil, account a: ID16? = nil) {
            opens.append(.object([("name", .string(name)), ("blob", ContractValue(blob)), ("opened_by", .string(k != nil ? "another account key" : a != nil ? "another account" : "the account"))] + said(ProfileSeal.open(blob, accountKey: k ?? key, account: a ?? account))))
        }
        add("good", good); add("another account key", good, key: strange); add("another account", good, account: elsewhere); add("version 2", Data([2]) + good.dropFirst()); add("version 2 alone", Data([2])); add("version 0", Data([0]) + good.dropFirst()); add("empty", Data())
        add("one byte short of the least", good.prefix(ProfileSeal.minBlobBytes - 1)); add("the least, and nothing in it", try seal(Data())); add("changed key id", change(good, at: 3)); add("changed nonce", change(good, at: 20)); add("changed text", change(good, at: 40)); add("changed tag", change(good, at: good.count - 1)); add("cut", good.dropLast())
        let settings = AccountData.Keys(key, account: account)
        add("sealed with the settings key", try seal(plain(json), settings.settings)); add("sealed under another label", try seal(plain(json), nil, { var w = ByteWriter(capacity: 64); w.label("plain.settings.v1"); w.id(account); w.bytes(id); w.u8(1); return w.data }()))
        let plains: [(String, Data)] = [
            ("format 2", plain(json, first: 2)), ("a text past the end", plain(json, count: 5000)), ("a text of the largest length", plain(json, count: Int(UInt32.max))), ("a photo past the end", plain(json, photoCount: 5000)), ("a photo of the largest length", plain(json, photoCount: Int(UInt32.max))),
            ("padding that is not zero", plain(json, fill: 1)), ("not a multiple of 1024", plain(json, total: 1000)), ("two blocks where one is enough", plain(json, total: 2048)), ("a photo", plain(json, photo: photo)), ("nothing but zeros", Data(count: 1024)),
            ("no name", plain("{\"updated_at\":7}")), ("no time", plain("{\"name\":\"Ana\"}")), ("a name that is a number", plain("{\"name\":7,\"updated_at\":7}")), ("a name of null", plain("{\"name\":null,\"updated_at\":7}")), ("a time that is a text", plain("{\"name\":\"Ana\",\"updated_at\":\"7\"}")),
            ("a time with a fraction", plain("{\"name\":\"Ana\",\"updated_at\":7.5}")), ("a time below zero", plain("{\"name\":\"Ana\",\"updated_at\":-7}")), ("a time past 2^53", plain("{\"name\":\"Ana\",\"updated_at\":9007199254740992}")), ("a member more", plain("{\"name\":\"Ana\",\"updated_at\":7,\"x\":[1]}")), ("a member more with a fraction", plain("{\"name\":\"Ana\",\"updated_at\":7,\"x\":1.5}")),
            ("a name twice", plain("{\"name\":\"Ana\",\"name\":\"Ben\",\"updated_at\":7}")), ("no JSON", plain("x")), ("a list", plain("[]")), ("a name of 64", plain("{\"name\":\"\(String(repeating: "a", count: 64))\",\"updated_at\":7}")), ("a name of 65", plain("{\"name\":\"\(String(repeating: "a", count: 65))\",\"updated_at\":7}")),
            ("a name of 65 with a sign that goes", plain("{\"name\":\"\(String(repeating: "a", count: 64))\\u202e\",\"updated_at\":7}")), ("a name in two parts", plain("{\"name\":\"e\\u0301\",\"updated_at\":7}")), ("a name of 128 that becomes 64", plain("{\"name\":\"\(String(repeating: "e\\u0301", count: 64))\",\"updated_at\":7}")), ("a name of spaces", plain("{\"name\":\"  \",\"updated_at\":7}")),
        ]
        for (name, p) in plains { add(name, try seal(p)) }

        // Where a photo becomes too large, with the shortest and the longest name.
        var sizes: [ContractValue] = []
        for name in ["", String(repeating: "\u{E9}", count: 64)] {
            let bare = 9 + "{\"name\":\"\(name)\",\"updated_at\":7}".utf8.count, most = (ProfileSeal.maxBlobBytes - ProfileSeal.minBlobBytes) / pad * pad - bare
            for n in [1, pad - bare, pad - bare + 1, ProfileSeal.maxPhotoBytes, most, most + 1, ProfileSeal.maxBlobBytes] {
                let blob = try? ProfileSeal.seal(.init(name: name, photo: Data(count: n), updatedAt: 7), accountKey: key, account: account)
                sizes.append(["name": points(name), "photo_bytes": ContractValue(n), "blob_bytes": blob.map { ContractValue($0.count) } ?? .null])
            }
        }
        try Contract.write("messages/profile-seal.json", [
            "_note": "An account's own profile as it goes to the server, by the pinned iOS (ProfileSeal.swift). Bytes are hex, names are code points in hex, times are text. Blobs have a fixed nonce, so Kotlin with that nonce makes the same bytes; the app takes a random one each time. sealed: what is given, and what every device of the account reads in it. opens: what the app says to each blob. sizes: null is too large.",
            "account": ContractValue(account.bytes), "account_seed": ContractValue(Contract.testKey("profile account key")), "another_seed": ContractValue(Contract.testKey("another profile key")), "another_account": ContractValue(elsewhere.bytes), "key_id": ContractValue(id), "key": ContractValue(secret.withUnsafeBytes { Data($0) }), "aad": ContractValue(aad),
            "nonce": ContractValue(Self.nonce), "max_photo_bytes": ContractValue(ProfileSeal.maxPhotoBytes), "sealed": .array(sealed), "opens": .array(opens), "sizes": .array(sizes),
        ])
    }
}
