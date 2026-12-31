// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import CryptoKit
import Foundation
@testable import MessagesCore
import Testing

/// `messages/nearby-vectors.json` and `messages/key-fingerprint.json`, by the pinned Swift.
@Suite struct PlainContractExportNearby {
    /// A card's text sealed with a fixed nonce; `k` and `aad` are the token's own unless a case changes them.
    private func sealed(_ plain: Data, token: Data, key: Data? = nil, id: Data? = nil) throws -> Data {
        let nonce = try ChaChaPoly.Nonce(data: Contract.testKey("nearby nonce").prefix(12))
        return try ChaChaPoly.seal(plain, using: NearbyCard.key(key ?? token), nonce: nonce, authenticating: NearbyCard.id(id ?? token)).combined
    }

    private func contents(_ c: NearbyCard.Contents?) -> ContractValue { c.map { ["name": .string($0.name), "handle": .string($0.handle), "k": ContractValue($0.k)] } ?? .null }

    @Test func nearby() throws {
        let token = Data(Contract.testKey("nearby token").prefix(16)), other = Data(Contract.testKey("another nearby token").prefix(16))
        let tokens: [ContractValue] = [token, other, Data(repeating: 0, count: 16), Data(repeating: 0xFF, count: 16)].map { t in
            let id = NearbyCard.id(t)
            return ["token": ContractValue(t), "broadcast": .string(NearbyCard.broadcast(t)), "id": ContractValue(id), "card_key": ContractValue(NearbyCard.key(t).withUnsafeBytes { Data($0) }), "meet_code": .string(NearbyCard.meetCode(id))]
        }
        let name = NearbyCard.broadcast(token)
        let heard: [(String, String)] = [
            ("right", name), ("21 characters", String(name.dropLast())), ("23 characters", name + "A"), ("padded", name + "=="), ("padded, 22 long", String(name.dropLast(2)) + "=="), ("other last bits", String(name.dropLast()) + "B"), ("all zero", "AAAAAAAAAAAAAAAAAAAAAA"), ("all zero, other last bits", "AAAAAAAAAAAAAAAAAAAAAB"),
            ("with +", "+" + name.dropFirst()), ("with /", "/" + name.dropFirst()), ("a space", " " + name.dropFirst()), ("empty", ""), ("another app", "Ana's MacBook Pro 14 in"), ("22 bytes, not ASCII", String(name.dropLast(2)) + "\u{E9}"), ("22 characters, not ASCII", String(name.dropLast()) + "\u{E9}"),
        ]
        func json(_ name: String, _ handle: String = "ben.o", _ k: String? = "q83vEjRWeJCrze8SNFZ4kA") -> String { "{\"handle\":\"\(handle)\"" + (k.map { ",\"k\":\"\($0)\"" } ?? "") + ",\"name\":\"\(name)\"}" }
        let cards: [(String, String)] = [
            ("right", json("Ben")), ("no k", json("Ben", "ben.o", nil)), ("k null", #"{"handle":"ben.o","k":null,"name":"Ben"}"#), ("a member nobody knows", #"{"handle":"ben.o","name":"Ben","x":1}"#), ("members in another order", #"{"name":"Ben","handle":"ben.o"}"#), ("capitals in the handle", json("Ben", "Ben.O")),
            ("an empty handle", json("Ben", "")), ("a handle of a space", json("Ben", " ")), ("no handle", #"{"name":"Ben"}"#), ("no name", #"{"handle":"ben.o"}"#), ("an empty name", json("")), ("a name that is a number", #"{"handle":"ben.o","name":7}"#),
            ("control characters in the name", json("B\\u0000e\\u001fn\\u007f\\u0085")), ("direction marks in the name", json("\u{202E}Ben\u{2066}\u{200F}\u{FEFF}")), ("joiners in the name", json("\u{1F468}\u{200D}\u{1F469} a\u{200C}b")), ("a line break in the name", json("Ben\\nO")), ("white space around the name", json(" \u{A0}Ben\u{3000} ")),
            ("a name of 64", json(String(repeating: "a", count: 64))), ("a name of 65", json(String(repeating: "a", count: 65))), ("a name of 65 with a mark before", json("\u{200F}" + String(repeating: "a", count: 64) + "b")), ("a cut that leaves a space", json(String(repeating: "a", count: 63) + " b")), ("not JSON", "hello"), ("a list", "[]"), ("empty", ""),
        ]
        var opened: [ContractValue] = []
        func add(_ name: String, _ blob: Data, _ text: String?) { opened.append(["name": .string(name), "sealed": ContractValue(blob), "json": ContractValue(text), "opens": contents(NearbyCard.open(blob, token: token))]) }
        for (name, text) in cards { add(name, try sealed(Data(text.utf8), token: token), text) }
        let good = json("Ben"), right = try sealed(Data(good.utf8), token: token)
        add("sealed for another token", try sealed(Data(good.utf8), token: other), good); add("another token's key", try sealed(Data(good.utf8), token: token, key: other), good); add("another token's id", try sealed(Data(good.utf8), token: token, id: other), good)
        var changed = right; changed[changed.count - 1] ^= 1
        add("one bit of the tag", changed, nil); add("cut", Data(right.dropLast()), nil); add("27 bytes", Data(right.prefix(27)), nil); add("no bytes", Data(), nil)
        // 12 bytes of nonce and 16 of tag stand around the text; a card may be 512 bytes.
        for size in [512, 513] {
            let start = "{\"handle\":\"ben.o\",\"name\":\"Ben\",\"x\":\"", text = start + String(repeating: "x", count: size - 28 - start.utf8.count - 2) + "\"}", blob = try sealed(Data(text.utf8), token: token)
            try Contract.require(blob.count == size, "a card of \(blob.count) bytes")
            add("\(size) bytes", blob, text)
        }
        // What the app itself seals: the text only, because its nonce is random.
        let written: [ContractValue] = try [NearbyCard.Contents(name: "Ben", handle: "ben.o", k: "q83vEjRWeJCrze8SNFZ4kA"), .init(name: "Ben / \u{E9} \u{1F600} \"x\"", handle: "ben.o", k: nil), .init(name: String(repeating: "\u{1F600}", count: 65), handle: "ben.o", k: nil), .init(name: "e\u{301}", handle: "ben.o", k: "")].map { c in
            let blob = try NearbyCard.seal(c, token: token), text = try ChaChaPoly.open(.init(combined: blob), using: NearbyCard.key(token), authenticating: NearbyCard.id(token))
            return ["name": .string(c.name), "handle": .string(c.handle), "k": ContractValue(c.k), "json": .string(String(decoding: text, as: UTF8.self)), "sealed_bytes": ContractValue(blob.count)]
        }
        var tooLarge = false
        do { _ = try NearbyCard.seal(.init(name: String(repeating: "\u{1F600}", count: 64), handle: String(repeating: "a", count: 300), k: nil), token: token) } catch NearbyCard.CardError.tooLarge { tooLarge = true }
        try Contract.require(tooLarge, "a card above 512 bytes is sealed")
        try Contract.write("messages/nearby-vectors.json", [
            "_note": "People Nearby (docs/research/nearby.md of iOS). Bytes are hex. Tokens are made up. heard: a broadcast name and the token it carries, null when it is none. opened: a card sealed with a fixed nonce, its text, and what the pinned iOS reads with the first token, null when it refuses. written: the text the app seals; the nonce is random there. A name is cut to 64 scalars when it is sealed and once more when it is opened. lan: a subnet and what the server is told. The first 8 bytes of an IPv6 address stand there without colons, because iOS writes them so (BonjourStack.swift, subnet).",
            "nonce": ContractValue(Data(Contract.testKey("nearby nonce").prefix(12))), "tokens": .array(tokens), "heard": .array(heard.map { ["name": .string($0.0), "broadcast": .string($0.1), "token": NearbyCard.token(fromBroadcast: $0.1).map { ContractValue($0) } ?? .null] }), "opened": .array(opened), "written": .array(written),
            "lan": .array(["192.168.1.0/24", "10.0.0.0/8", "20010db800010002::/64", ""].map { ["subnet": .string($0), "key": .string(NearbyCard.lanKey($0))] }),
        ])
    }

    @Test func fingerprints() throws {
        let made = try (1...4).map { try SigningSeed(seed: Contract.testKey("fingerprint account key \($0)")).publicKey }
        try Contract.write("messages/key-fingerprint.json", [
            "_note": "The k of a Passport code (docs/messages-protocol.md of iOS, 13): an account's public key, 32 bytes in hex, and its fingerprint. The first ones are test keys; the last two are bytes that are no key, and have one too.",
            "cases": .array((made + [Bytes32.zero, Bytes32(Data(repeating: 0xFF, count: 32))!]).map { ["account_key": ContractValue($0.raw), "k": .string(SafetyNumber.codeFingerprint(accountKey: $0))] }),
        ])
    }
}
