// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import Foundation
@testable import MessagesCore
import Testing

/// CryptoKit signs with randomness. A signature that the file holds already stays, by the bytes it signs, as long as the pinned code accepts it.
final class ContractSigner {
    private let old: [String: String]
    private var used: [String: Data] = [:]

    init(_ file: String) throws { old = try Contract.kept(file)?["signatures"] as? [String: String] ?? [:] }

    func sign(_ bytes: Data, _ key: SigningSeed) throws -> Data {
        let name = Hex.encode(Crypto.sha256(bytes + key.publicKey.raw).raw)
        if let sig = used[name] { return sig }
        let kept = old[name].flatMap(Hex.decode).flatMap { Crypto.verify(signature: $0, over: bytes, key: key.publicKey) ? $0 : nil }
        // The app signs on every run and must be right on every run.
        let fresh = try key.sign(bytes)
        try Contract.require(Crypto.verify(signature: fresh, over: bytes, key: key.publicKey), "the app's own signature is not valid")
        used[name] = kept ?? fresh
        return used[name]!
    }
    /// For the file: SHA-256 of the bytes and the public key, and the signature.
    var signatures: ContractValue { .object(used.sorted { $0.key < $1.key }.map { ($0.key, ContractValue($0.value)) }) }
}

/// device-list-cases.json, prekey-cases.json and membership-cases.json in contract/vectors/messages/ (docs/plan/05, group M2).
@Suite struct PlainContractExportTrust {
    static let now: UInt64 = 1_798_365_471_000
    static let person = ID16(Contract.testID("trust person"))!
    static func id(_ name: String) -> ID16 { ID16(Contract.testID("trust \(name)"))! }
    static func account(_ name: String) throws -> AccountKey { try AccountKey(seed: Contract.testKey("trust account key \(name)")) }
    static func device(_ name: String) throws -> DeviceKey { try DeviceKey(seed: Contract.testKey("trust device key \(name)")) }

    // MARK: device-list-cases

    /// The lists of one person, each under a short name.
    private final class Lists {
        let signer: ContractSigner
        private(set) var all: [(String, SignedDeviceList)] = []
        init(_ signer: ContractSigner) { self.signer = signer }

        subscript(_ name: String) -> SignedDeviceList { all.first { $0.0 == name }!.1 }
        /// `devices`: "a" or "a@1" with the version it came in; "a*" has another key than the first a.
        @discardableResult func add(_ name: String, after: String? = nil, version: UInt64? = nil, key: String = "one", _ devices: [(String, UInt64)], prev: Bytes32? = nil, badSignature: Bool = false, account: ID16 = person) throws -> SignedDeviceList {
            let before = after.map { self[$0] }, version = version ?? (before?.list.version ?? 0) + 1, signingKey = try PlainContractExportTrust.account(key)
            let entries = try devices.map { d, v in
                DeviceList.Entry(deviceID: id("device " + d.filter { $0 != "*" }), deviceKey: try device(d).publicKey, addedIn: v)
            }
            let list = try DeviceList(accountID: account, accountKey: signingKey.publicKey, version: version, prevHash: prev ?? before?.listHash ?? .zero, issuedAt: now + version, devices: entries)
            var sig = try signer.sign(list.encoded(), signingKey.signing)
            if badSignature { sig[0] ^= 1 }
            let signed = try SignedDeviceList(dl: list.encoded(), sig: sig)
            all.append((name, signed))
            return signed
        }
        func name(_ l: SignedDeviceList) -> String { all.first { $0.1 == l }?.0 ?? "another" }
        var value: ContractValue { .object(all.map { ($0.0, ["dl": ContractValue($0.1.dl), "sig": ContractValue($0.1.sig), "list_hash": ContractValue($0.1.listHash.raw)]) }) }
    }

    private final class TrustScript {
        let lists: Lists
        var trust: ContactTrust?, steps: [ContractValue] = []
        init(_ lists: Lists) { self.lists = lists }

        static func text(_ s: ListSource) -> String { switch s { case .queueRow(let q): "row \(q.number)"; case .outOfBand(let now): "asked at \(now)" } }
        static func text(_ r: Removal) -> String { switch r { case .atQueue(let q): "row \(q.number)"; case .pending(let at): "pending since \(at)" } }
        private static let devices = ["a", "b", "c", "d", "e", "f"]
        static func device(_ d: ID16) -> String { devices.first { id("device \($0)") == d } ?? "another" }

        private func add(_ members: [(String, ContractValue)], _ is_: String) { steps.append(.object(members + [("is", .string(is_)), ("holds", holds)])) }
        private var holds: ContractValue {
            guard let t = trust else { return .null }
            return [
                "state": .string(t.state.rawValue), "chain": ContractValue(t.chain.map(lists.name)), "history": ContractValue(t.history.map(lists.name)), "pinned_key": ContractValue(t.pinnedKey.raw),
                "removed": ContractValue(t.removed.map { "\(Self.device($0.key)): \(Self.text($0.value))" }.sorted()), "known": ContractValue(t.knownDevices.keys.map(Self.device).sorted()),
                "retired_keys": ContractValue(t.retiredKeys.map { Hex.encode($0.raw) }.sorted()), "sends_to": t.sendDevices.map { ContractValue($0.map { Self.device($0.deviceID) }) } ?? .null,
                "candidate": t.candidate.map { c in
                    ["chain": ContractValue(c.chain.map(lists.name)), "asks": .string("\(c.prompt)"), "source": .string(Self.text(c.source)), "places": ContractValue(c.positions.sorted { $0.key < $1.key }.map { "\($0.key): \(Self.text($0.value))" }), "base_version": .int(c.baseVersion),
                     "was_verified": .bool(c.wasVerified), "pin_was_verified": .bool(c.pinWasVerified)]
                } ?? .null,
            ]
        }
        static func text(_ o: ListOutcome) -> String {
            switch o {
            case .unchanged: "unchanged"
            case .accepted(let a, let r): "accepted, added [\(a.map(device).joined(separator: " "))], removed [\(r.map(device).joined(separator: " "))]"
            case .changed(let p): "changed, \(p)"
            case .refused(.missingVersions(let after)): "refused, versions missing after \(after)"
            case .refused(let r): "refused, \(r)"
            }
        }
        func first(_ name: String, k: String? = nil) {
            let is_: String
            do { trust = try ContactTrust(firstContact: lists[name], codeFingerprint: k); is_ = "pinned" } catch { is_ = "refused, \(error)" }
            add([("do", "first contact"), ("list", .string(name)), ("k", ContractValue(k))], is_)
        }
        func offer(_ names: [String], _ source: ListSource) { let o = trust!.offer(names.map { lists[$0] }, source: source); add([("do", "offer"), ("lists", ContractValue(names)), ("from", .string(Self.text(source)))], Self.text(o)) }
        func server(_ names: [String], _ source: ListSource) { let o = trust!.offerServerChain(names.map { lists[$0] }, source: source); add([("do", "offer the server's whole chain"), ("lists", ContractValue(names)), ("from", .string(Self.text(source)))], Self.text(o)) }
        func accept(verified: Bool) { trust!.accept(verified: verified); add([("do", "accept"), ("verified", .bool(verified))], "done") }
        func verify() { trust!.markVerified(); add([("do", "mark verified")], "done") }
        func history(_ names: [String]) { let ok = trust!.addHistory(names.map { lists[$0] }); add([("do", "add history"), ("lists", ContractValue(names))], ok ? "added" : "refused") }
        func sender(_ d: String, _ q: UInt64?, _ now: UInt64) {
            let is_ = switch trust!.senderDevice(id("device \(d)"), queue: q.map { .init(count: 1, number: $0) }, nowMs: now) { case .trusted: "trusted"; case .candidate: "candidate"; case .unknown: "unknown" }
            add([("do", "look up the sender's device"), ("device", .string(d)), ("queue", q.map { .int($0) } ?? .null), ("now", .int(now))], is_)
        }
    }

    @Test func deviceLists() throws {
        typealias T = PlainContractExportTrust
        let file = "messages/device-list-cases.json", signer = try ContractSigner(file), l = Lists(signer), now = T.now, final = MessagesRules.pendingRemovalFinalMs
        try l.add("1", [("a", 1)])
        try l.add("2 adds b", after: "1", [("a", 1), ("b", 2)])
        try l.add("3 adds c, drops b", after: "2 adds b", [("a", 1), ("c", 3)])
        try l.add("4 brings b back", after: "3 adds c, drops b", [("a", 1), ("b", 4), ("c", 3)])
        try l.add("4 drops c", after: "3 adds c, drops b", [("a", 1)])
        try l.add("2 another", after: "1", [("a", 1), ("d", 2)])
        try l.add("3 after 2 another", after: "2 another", [("a", 1), ("d", 2), ("e", 3)])
        try l.add("3 brings b, after 2 another", after: "2 another", [("a", 1), ("b", 3), ("d", 2)])
        try l.add("2 with another key for a", after: "1", [("a*", 1)])
        try l.add("2 with a added in 2", after: "1", [("a", 2)])
        try l.add("2 with b added in 1", after: "1", [("a", 1), ("b", 1)])
        try l.add("2 with a wrong previous hash", after: "1", [("a", 1), ("b", 2)], prev: Bytes32(Contract.testKey("trust wrong hash"))!)
        try l.add("2 with a wrong signature", after: "1", [("a", 1), ("c", 2)], badSignature: true)
        try l.add("2 of another account", after: "1", [("a", 1), ("b", 2)], account: T.id("another person"))
        try l.add("2 replaces", after: "1", key: "two", [("d", 2)])
        try l.add("3 after 2 replaces", after: "2 replaces", key: "two", [("d", 2), ("e", 3)])
        try l.add("3 replaces again", after: "2 replaces", key: "three", [("f", 3)])
        try l.add("3 replaces with the first key", after: "2 replaces", key: "one", [("f", 3)])
        try l.add("2 replaces with two devices", after: "1", key: "two", [("d", 2), ("e", 2)])
        try l.add("2 replaces with the old device", after: "1", key: "two", [("a", 2)])
        try l.add("1 of another key", key: "two", [("d", 1)])
        try l.add("1 wrong signature", [("b", 1)], badSignature: true)
        let ask = ListSource.outOfBand(nowMs: now)
        var scripts: [ContractValue] = []
        func script(_ name: String, from first: String = "1", _ work: (TrustScript) -> Void) {
            let s = TrustScript(l)
            s.first(first)
            work(s)
            scripts.append(["name": .string(name), "steps": .array(s.steps)])
        }
        script("add, then add and remove in one") { s in s.offer(["2 adds b"], .queueRow(.init(count: 1, number: 5))); s.offer(["3 adds c, drops b"], .queueRow(.init(count: 1, number: 9))); s.sender("b", 8, now); s.sender("b", 9, now); s.sender("c", 1, now); s.sender("b", nil, now) }
        script("two versions at once") { s in s.offer(["3 adds c, drops b", "2 adds b"], ask) }
        script("a version is missing") { s in s.offer(["3 adds c, drops b"], ask) }
        script("a removed device comes back") { s in s.offer(["2 adds b", "3 adds c, drops b"], ask); s.offer(["4 brings b back"], ask) }
        script("the same list, and an older one") { s in s.offer(["2 adds b"], ask); s.offer(["2 adds b"], ask); s.offer(["1"], ask); s.offer(["1"], .queueRow(.init(count: 1, number: 3))); s.offer([], ask) }
        script("another list of a version it has") { s in s.offer(["2 adds b"], ask); s.offer(["2 another"], ask) }
        script("a version below its first", from: "2 adds b") { s in s.offer(["1"], ask); s.history(["1"]); s.offer(["1"], ask) }
        script("history that does not fit", from: "3 after 2 another") { s in s.history(["2 adds b"]); s.history(["1", "2 another"]) }
        for bad in ["2 with another key for a", "2 with a added in 2", "2 with b added in 1", "2 with a wrong previous hash", "2 with a wrong signature", "2 of another account", "2 replaces with two devices", "2 replaces with the old device"] { script(bad) { s in s.offer([bad], ask) } }
        script("a pending removal, before and after 30 days") { s in
            s.offer(["2 adds b", "3 adds c, drops b"], ask); s.sender("b", 100, now + final - 1); s.sender("b", 100, now + final); s.offer(["3 adds c, drops b"], .queueRow(.init(count: 1, number: 50))); s.sender("b", 49, now + final); s.sender("b", 50, now); s.offer(["3 adds c, drops b"], .queueRow(.init(count: 1, number: 40)))
        }
        script("a new account key, accepted as verified") { s in s.verify(); s.offer(["2 replaces"], .queueRow(.init(count: 1, number: 7))); s.sender("a", 6, now); s.sender("d", 8, now); s.offer(["3 after 2 replaces"], .queueRow(.init(count: 1, number: 9))); s.accept(verified: true); s.sender("a", 6, now); s.sender("a", 7, now); s.sender("d", 8, now) }
        script("a new account key, then another") { s in s.offer(["2 replaces"], ask); s.offer(["3 replaces again"], ask); s.accept(verified: false); s.offer(["2 replaces"], .queueRow(.init(count: 1, number: 4))) }
        script("the first key comes back") { s in s.offer(["2 replaces"], ask); s.offer(["3 replaces with the first key"], ask); s.accept(verified: false); s.offer(["3 replaces with the first key"], ask) }
        script("a new key and a list learned later from its row") { s in s.offer(["2 replaces"], ask); s.offer(["2 replaces"], .queueRow(.init(count: 1, number: 12))); s.offer(["2 replaces"], .queueRow(.init(count: 1, number: 14))); s.accept(verified: false); s.sender("a", 11, now); s.sender("a", 12, now) }
        script("the server's chain is another") { s in s.offer(["2 adds b"], .queueRow(.init(count: 1, number: 3))); s.server(["1", "2 another", "3 after 2 another"], ask); s.sender("e", 9, now); s.accept(verified: false); s.sender("b", 9, now + final); s.sender("b", 9, now) }
        script("the server's chain holds a removed device") { s in s.offer(["2 adds b", "3 adds c, drops b"], ask); s.server(["1", "2 another", "3 brings b, after 2 another"], ask) }
        script("the server's chain goes on") { s in s.server(["1", "2 adds b", "3 adds c, drops b", "4 drops c"], .queueRow(.init(count: 1, number: 30))); s.server(["1", "2 adds b"], ask) }
        script("the server's chain is broken") { s in s.server(["1", "3 adds c, drops b"], ask); s.server(["2 adds b"], ask) }
        script("the server's chain has another key from the start") { s in s.server(["1 of another key"], ask); s.accept(verified: true) }
        var pins: [ContractValue] = []
        for (list, k) in [("1", nil), ("1", SafetyNumber.codeFingerprint(accountKey: l["1"].list.accountKey)), ("1", SafetyNumber.codeFingerprint(accountKey: l["1 of another key"].list.accountKey)), ("1", ""), ("1 wrong signature", nil)] as [(String, String?)] {
            let s = TrustScript(l)
            s.first(list, k: k)
            pins += s.steps
        }
        let good = l["2 adds b"].list, entry = 56
        func refused(_ name: String, _ bytes: Data) throws -> ContractValue {
            do { _ = try DeviceList(parsing: bytes) } catch { return ["name": .string(name), "dl": ContractValue(bytes), "error": .string("\(error)")] }
            throw Contract.Failure("\(name) is read")
        }
        func changed(_ change: (inout Data) -> Void) -> Data { var d = good.encoded(); change(&d); return d }
        let size = good.encoded().count, count = size - 2 * entry - 1, versionAt = count - 48
        let first = l["1"].list.encoded()
        try Contract.write(file, [
            "_note": .string("""
                Device lists (docs/messages-protocol.md of iOS, 5 and 6). dl and sig are hex; sig is random, so verify it and never make your own to compare. The scripts start with a first contact and name lists by their short name. \
                'holds' is what the pin holds after the step. Devices are a to f. A place is 'row q' (it left at that row of the queue) or 'pending since ms'. now is \(now). 'k' is the fingerprint in a Passport link.
                """),
            "account": ContractValue(T.person.bytes), "devices": .object(["a", "b", "c", "d", "e", "f"].map { ($0, ContractValue(T.id("device \($0)").bytes)) }), "lists": l.value, "first_contact": .array(pins), "scripts": .array(scripts),
            "refused": .array([
                try refused("no device", changed { $0[count] = 0; $0.removeLast(2 * entry) }), try refused("6 devices", changed { d in d[count] = 6; for _ in 0..<4 { d.append(d.suffix(entry)) } }),
                try refused("entries in the other order", changed { d in let a = Data(d.suffix(entry)), b = Data(d.suffix(2 * entry).prefix(entry)); d.removeLast(2 * entry); d += a + b }), try refused("one device twice", changed { d in let b = Data(d.suffix(2 * entry).prefix(entry)); d.removeLast(entry); d += b }),
                try refused("a device added in a later version", changed { $0[size - 1] = 3 }), try refused("a device added in version 0", changed { $0[size - 1] = 0 }), try refused("version 0", changed { d in d.replaceSubrange(versionAt..<versionAt + 8, with: Data(count: 8)) }),
                try refused("version 1 with a previous hash", { var d = first; d[first.count - entry - 1 - 40] = 1; return d }()), try refused("a byte after the end", changed { $0.append(0) }), try refused("the last byte is missing", changed { $0.removeLast() }), try refused("another label", changed { $0[0] ^= 1 }),
            ]),
            "signatures": signer.signatures,
        ])
    }

    // MARK: prekey-cases

    @Test func prekeys() throws {
        typealias T = PlainContractExportTrust
        let file = "messages/prekey-cases.json", signer = try ContractSigner(file), week = MessagesRules.prekeyWindowMs, start = T.now, device = try T.device("a"), other = try T.device("b"), deviceID = T.id("device a")
        var made: [(String, SignedPrekey)] = []
        func make(_ name: String, from: UInt64, list: UInt64 = 2, by key: DeviceKey? = nil, account: ID16 = T.person, device d: ID16? = nil) throws {
            let p = try Prekey(accountID: account, deviceID: d ?? deviceID, listVersion: list, prekeyPub: Bytes32(Contract.testKey("trust prekey \(name)"))!, notBefore: from)
            made.append((name, try SignedPrekey(pk: p.encoded(), sig: signer.sign(p.encoded(), (key ?? device).signing))))
        }
        try make("this week", from: start); try make("next week", from: start + week); try make("the week after", from: start + 2 * week); try make("of list 3", from: start, list: 3); try make("signed by another device", from: start, by: other)
        try make("of another account", from: start, account: T.id("another person")); try make("of another device", from: start, device: T.id("device b"))
        let entry = DeviceList.Entry(deviceID: deviceID, deviceKey: device.publicKey, addedIn: 1), allowance = MessagesRules.prekeyClockAllowanceMs
        let selections: [([String], UInt64, UInt64)] = [
            (["this week"], start, 0), (["this week"], start - 1, 0), (["this week"], start + week - 1, 0), (["this week"], start + week, 0), (["this week", "next week"], start + week, 0), (["next week", "this week"], start + 5, 0), (["of list 3"], start, 0), (["of list 3", "this week"], start, 0),
            (["signed by another device"], start, 0), (["of another account"], start, 0), (["of another device"], start, 0), ([], start, 0), (["this week"], start - allowance, allowance), (["this week"], start - allowance - 1, allowance), (["next week", "this week"], start - 1, allowance), (["the week after", "next week"], start + week - 1, week * 2),
        ]
        func prekey(_ name: String) -> SignedPrekey { made.first { $0.0 == name }!.1 }
        let sample = prekey("this week").prekey.encoded()
        func refused(_ name: String, _ change: (inout Data) -> Void) throws -> ContractValue {
            var d = sample
            change(&d)
            do { _ = try Prekey(parsing: d) } catch { return ["name": .string(name), "pk": ContractValue(d), "error": .string("\(error)")] }
            throw Contract.Failure("\(name) is read")
        }
        func windows(_ name: String, _ has: [UInt64], _ now: UInt64) throws -> ContractValue {
            let existing = try has.map { try Prekey(accountID: T.person, deviceID: deviceID, listVersion: 1, prekeyPub: .zero, notBefore: $0) }
            return ["name": .string(name), "has": .array(has.map { .int($0) }), "now": .int(now), "is": .array(PrekeyRules.windowsToCreate(existing: existing, nowMs: now).map { .int($0) })]
        }
        let held = [(id: T.id("held 1"), notAfter: start), (id: T.id("held 2"), notAfter: start + 1), (id: T.id("held 3"), notAfter: start + week)], hard = MessagesRules.prekeyHardDeleteMs
        try Contract.write(file, [
            "_note": "Prekeys (docs/messages-protocol.md of iOS, 7). pk and sig are hex; sig is random. A selection is asked for the device at its accepted list, version 2: it names the prekey, or why there is none.",
            "account": ContractValue(T.person.bytes), "device": ContractValue(deviceID.bytes), "device_key": ContractValue(device.publicKey.raw),
            "prekeys": .object(made.map { ($0.0, ["pk": ContractValue($0.1.pk), "sig": ContractValue($0.1.sig), "prekey_id": ContractValue($0.1.prekey.prekeyID.bytes), "not_before": .int($0.1.prekey.notBefore), "not_after": .int($0.1.prekey.notAfter), "list_version": .int($0.1.prekey.listVersion)]) }),
            "selections": .array(selections.map { names, now, ahead in
                let is_: String = switch PrekeyRules.select(from: names.map(prekey), device: entry, account: T.person, acceptedListVersion: 2, nowMs: now, aheadAllowanceMs: ahead) { case .success(let p): made.first { $0.1 == p }!.0; case .failure(let f): "none, \(f)" }
                return ["offered": ContractValue(names), "now": .int(now), "ahead_allowance": .int(ahead), "is": .string(is_)]
            }),
            "refused": .array([try refused("not_after 1 ms more") { $0[$0.count - 1] += 1 }, try refused("not_after 1 ms less") { $0[$0.count - 1] -= 1 }, try refused("a byte after the end") { $0.append(0) }, try refused("another label") { $0[0] ^= 1 },
                               try refused("a window that ends above 2^64") { d in d.replaceSubrange(d.count - 16..<d.count - 8, with: Data(repeating: 0xFF, count: 8)) }]),
            "windows": .array([try windows("nothing yet", [], start), try windows("one", [start - 5], start), try windows("all", (0..<UInt64(MessagesRules.prekeyWindowsAhead)).map { start + $0 * week }, start), try windows("one is over", [start - week, start], start), try windows("the last ends now", [start - week], start), try windows("a gap", [start, start + 2 * week], start)]),
            "held": .array(held.map { ["id": ContractValue($0.id.bytes), "not_after": .int($0.notAfter)] }),
            "deletable": .array([(9, start + 5), (10, start + 5), (11, start + 5), (0, start + hard - 1), (0, start + hard), (0, start + hard + 1)].map { (queue: UInt64, now: UInt64) in
                let gone = PrekeyRules.deletable(held: held, retired: [(id: held[2].id, watermark: 10)], queueCommitted: queue, nowMs: now)
                return ["retired": "the third, at row 10", "queue_committed": .int(queue), "now": .int(now), "is": ContractValue(gone.map(\.hex))]
            }),
            "signatures": signer.signatures,
        ])
    }

    // MARK: membership-cases

    @Test func membership() throws {
        typealias T = PlainContractExportTrust
        let file = "messages/membership-cases.json", signer = try ContractSigner(file), names = ["ana", "ben", "eva", "leo", "mia"], conversation = T.id("group")
        // Ids go up with the names, so that the lowest is Ana.
        func who(_ n: String) -> ID16 { ID16(hi: 0x1000_0000_0000_0000 + UInt64(names.firstIndex(of: n) ?? (100 + Int(n)!)), lo: 0x8000_0000_0000_0001) }
        func name(_ id: ID16) -> String { names.first { who($0) == id } ?? "\(Int(id.hi & 0xFFFF) - 100)" }
        var made: [(String, SignedCommit)] = []
        func commit(_ n: String) -> SignedCommit { made.first { $0.0 == n }!.1 }
        /// `members`: a star marks an admin.
        func make(_ n: String, after: String? = nil, _ op: CommitOp, by actor: String, _ targets: [String] = [], _ members: [String], kind: ConversationKind = .group, id: ID16? = nil, wrongHash: Bool = false, wrongKey: Bool = false) throws {
            let before = after.map(commit)
            let c = try Commit(conversationID: id ?? conversation, kind: kind, predVersion: before?.commit.newVersion ?? 0, predHash: wrongHash ? Bytes32(Contract.testKey("trust wrong commit"))! : before?.commitHash ?? .zero, op: op, actorAccount: who(actor), actorDevice: T.id("phone of \(actor)"), issuedAt: T.now,
                               targets: targets.map(who), members: members.map { Member(account: who($0.filter { $0 != "*" }), role: $0.hasSuffix("*") ? .admin : .member) })
            made.append((n, try SignedCommit(c: c.encoded(), sig: signer.sign(c.encoded(), T.device(wrongKey ? "wrong" : "phone of \(actor)").signing))))
        }
        func key(_ account: ID16, _ device: ID16) -> Bytes32? { let n = "phone of \(name(account))"; return device == T.id(n) ? try? T.device(n).publicKey : nil }
        let many = (0..<31).map { "\($0)" }
        try make("create", .create, by: "ana", [], ["ana*", "ben", "eva"])
        var valid: [(String, String?)] = [("create", nil)]
        func next(_ n: String, after: String = "create", _ op: CommitOp, by: String, _ targets: [String], _ members: [String], wrongHash: Bool = false) throws { try make(n, after: after, op, by: by, targets, members, wrongHash: wrongHash); valid.append((n, after)) }
        try next("add", .add, by: "ana", ["leo"], ["ana*", "ben", "eva", "leo"])
        try next("add by one who is no admin", .add, by: "ben", ["leo"], ["ana*", "ben", "eva", "leo"])
        try next("add of a member", .add, by: "ana", ["ben"], ["ana*", "ben", "eva"])
        try next("add as admin", .add, by: "ana", ["leo"], ["ana*", "ben", "eva", "leo*"])
        try next("add up to 32", .add, by: "ana", Array(many.prefix(29)), ["ana*", "ben", "eva"] + many.prefix(29))
        try next("add another list than its targets", .add, by: "ana", ["leo"], ["ana*", "ben", "eva", "mia"])
        try next("add a 33rd", after: "add up to 32", .add, by: "ana", ["30"], ["ana*", "ben", "eva"] + many.prefix(29))
        try next("remove", .remove, by: "ana", ["ben"], ["ana*", "eva"])
        try next("remove by one who is no admin", .remove, by: "ben", ["eva"], ["ana*", "ben"])
        try next("remove oneself", .remove, by: "ana", ["ana"], ["ben*", "eva"])
        try next("remove one who is not there", .remove, by: "ana", ["leo"], ["ana*", "ben", "eva"])
        try next("leave", .leave, by: "ben", ["ben"], ["ana*", "eva"])
        try next("the last admin leaves, the lowest id takes over", .leave, by: "ana", ["ana"], ["ben*", "eva"])
        try next("the last admin leaves, another takes over", .leave, by: "ana", ["ana"], ["ben", "eva*"])
        try next("the last admin leaves, nobody takes over", .leave, by: "ana", ["ana"], ["ben", "eva"])
        try next("leave for another", .leave, by: "ana", ["ben"], ["ana*", "eva"])
        try next("promote", .promote, by: "ana", ["ben"], ["ana*", "ben*", "eva"])
        try next("promote an admin", .promote, by: "ana", ["ana"], ["ana*", "ben", "eva"])
        try next("demote the last admin", .demote, by: "ana", ["ana"], ["ana", "ben", "eva"])
        try next("demote", after: "promote", .demote, by: "ben", ["ana"], ["ana", "ben*", "eva"])
        try next("another previous hash", .add, by: "ana", ["leo"], ["ana*", "ben", "eva", "leo"], wrongHash: true)
        try next("everybody left", after: "remove", .remove, by: "ana", ["eva"], ["ana*"])
        try next("the last one leaves", after: "everybody left", .leave, by: "ana", ["ana"], [])
        let dm = Identifiers.dmConversationID(who("ana"), who("ben"))
        for (n, by, members, id) in [("create a chat of two", "ana", ["ana*", "ben*"], dm), ("create it again, by the other", "ben", ["ana*", "ben*"], dm), ("a chat of two with one admin", "ana", ["ana*", "ben"], dm), ("a chat of two with another id", "ana", ["ana*", "ben*"], conversation), ("a chat of two by a third", "eva", ["ana*", "ben*"], dm),
                                     ("a chat of two with three", "ana", ["ana*", "ben*", "eva*"], dm)] {
            try make(n, .create, by: by, [], members, kind: .dm, id: id)
            valid.append((n, nil))
        }
        try make("a second commit in a chat of two", after: "create a chat of two", .add, by: "ana", ["eva"], ["ana*", "ben*", "eva"], kind: .dm, id: dm)
        valid.append(("a second commit in a chat of two", "create a chat of two"))
        try make("a group whose maker is no admin", .create, by: "ana", [], ["ana", "ben*"]); valid.append(("a group whose maker is no admin", nil))
        try make("a group with targets", .create, by: "ana", ["ben"], ["ana*", "ben"]); valid.append(("a group with targets", nil))
        try make("3, after add", after: "add", .promote, by: "ana", ["ben"], ["ana*", "ben*", "eva", "leo"])
        try make("4, after that", after: "3, after add", .remove, by: "ben", ["eva"], ["ana*", "ben*", "leo"])
        try make("add with a wrong signature", after: "create", .add, by: "ana", ["leo"], ["ana*", "ben", "eva", "leo"], wrongKey: true)
        func state(_ n: String) -> MembershipState { let c = commit(n); return MembershipState(kind: c.commit.kind, version: c.commit.newVersion, hash: c.commitHash, members: c.commit.members) }

        // Chains.
        var scripts: [ContractValue] = []
        func script(_ title: String, _ chain: [(String, UInt64)], _ work: (inout MembershipChain, (String, [(String, ContractValue)], String, MembershipChain) -> Void) -> Void) throws {
            let fetched = chain.map { MembershipChain.Fetched(seq: $0.1, commit: commit($0.0)) }
            guard var c = MembershipChain(bootstrap: fetched, row: fetched.last!.commit, rowSeq: fetched.last!.seq, actorKey: key) else { throw Contract.Failure("\(title): no chain") }
            var steps: [ContractValue] = []
            func holds(_ c: MembershipChain) -> ContractValue {
                func entry(_ e: MembershipChain.Entry) -> String { "\(made.first { $0.1 == e.commit }!.0) @\(e.seq)" }
                return ["receive": ContractValue(c.receive.map(entry)), "ahead": ContractValue(c.ahead.map(entry)), "unverifiable": .bool(c.unverifiable), "last_row_seq": .int(c.lastRowSeq)]
            }
            work(&c) { what, members, is_, now in steps.append(.object([("do", .string(what))] + members + [("is", .string(is_)), ("holds", holds(now))])) }
            scripts.append(["name": .string(title), "chain": ContractValue(chain.map { "\($0.0) @\($0.1)" }), "steps": .array(steps)])
        }
        typealias Note = (String, [(String, ContractValue)], String, MembershipChain) -> Void
        func text(_ o: CommitRowOutcome) -> String { switch o { case .gap(let a, let t): "gap, after \(a) through \(t)"; case .needActorList(let a): "need the list of \(name(a))"; default: "\(o)" } }
        func row(_ c: inout MembershipChain, _ n: String, _ seq: UInt64, _ note: Note, knows: Bool = true) {
            let s = commit(n), o = c.applyCommitRow(s, seq: seq, actorKey: knows ? key(s.commit.actorAccount, s.commit.actorDevice) : nil)
            note("a commit row", [("commit", .string(n)), ("seq", .int(seq)), ("knows_the_actor", .bool(knows))], text(o), c)
        }
        func check(_ c: MembershipChain, _ n: String, _ sender: String, _ seq: UInt64?, _ note: Note) {
            note("check a message", [("sealed_for", .string(n)), ("sender", .string(sender)), ("seq", seq.map { .int($0) } ?? .null)], "\(c.check(version: commit(n).commit.newVersion, hash: commit(n).commitHash, sender: who(sender), seq: seq))", c)
        }
        func fill(_ c: inout MembershipChain, _ all: [(String, UInt64)], before: UInt64, _ note: Note) {
            let ok = c.fillGap(all.map { .init(seq: $0.1, commit: commit($0.0)) }, before: before, actorKey: key)
            note("fill the gap", [("commits", ContractValue(all.map { "\($0.0) @\($0.1)" })), ("before", .int(before))], ok ? "filled" : "refused", c)
        }
        func stale(_ c: inout MembershipChain, _ head: UInt64, _ all: [String], _ note: Note) { let d = c.handleStale(headVersion: head, commits: all.map(commit), actorKey: key); note("the server says stale", [("head_version", .int(head)), ("commits", ContractValue(all))], "\(d)", c) }
        func refusal(_ c: MembershipChain, _ n: String, _ note: Note) { note("may send", [("account", .string(n))], c.sendRefusal(for: who(n)).map { "\($0)" } ?? "yes", c) }

        try script("rows in order, and messages at each", [("create", 1)]) { c, note in
            check(c, "create", "ben", 2, note); check(c, "create", "leo", 2, note); check(c, "create", "ana", 1, note); row(&c, "add", 5, note); check(c, "create", "ben", 5, note); check(c, "add", "leo", 5, note); check(c, "add", "leo", 6, note); check(c, "create", "ben", 6, note)
            check(c, "3, after add", "ben", 7, note); check(c, "add", "ana", nil, note); check(c, "create", "ana", nil, note); check(c, "add as admin", "ana", 6, note); row(&c, "add", 8, note); row(&c, "3, after add", 9, note)
        }
        try script("a gap that is filled", [("create", 1)]) { c, note in row(&c, "4, after that", 9, note); fill(&c, [("3, after add", 7), ("add", 3)], before: 9, note); row(&c, "4, after that", 9, note); refusal(c, "eva", note); refusal(c, "leo", note) }
        try script("a gap filled with places that do not fit", [("create", 1)]) { c, note in fill(&c, [("add", 3), ("3, after add", 3)], before: 9, note); row(&c, "add", 10, note) }
        try script("a gap filled past the row", [("create", 1)]) { c, note in fill(&c, [("add", 9)], before: 9, note) }
        try script("two commits for one version", [("create", 1)]) { c, note in row(&c, "add", 3, note); row(&c, "promote", 4, note); check(c, "add", "ana", 5, note); refusal(c, "ana", note); row(&c, "3, after add", 6, note) }
        try script("another previous hash", [("create", 1)]) { c, note in row(&c, "another previous hash", 3, note) }
        try script("a seq that does not go up", [("create", 4)]) { c, note in row(&c, "add", 4, note); row(&c, "create", 3, note); row(&c, "add", 5, note) }
        try script("a wrong signature", [("create", 1)]) { c, note in row(&c, "add with a wrong signature", 3, note) }
        try script("a commit that is not allowed", [("create", 1)]) { c, note in row(&c, "add by one who is no admin", 3, note) }
        try script("an actor who is not known yet", [("create", 1)]) { c, note in row(&c, "add", 3, note, knows: false); row(&c, "add", 3, note) }
        try script("stale: seal for a later head", [("create", 1)]) { c, note in stale(&c, 3, ["add", "3, after add"], note); refusal(c, "leo", note); row(&c, "add", 4, note); row(&c, "3, after add", 5, note) }
        try script("stale: then the row is another commit", [("create", 1)]) { c, note in stale(&c, 2, ["add"], note); row(&c, "promote", 4, note) }
        try script("stale: a head below its own", [("create", 1), ("add", 3)]) { c, note in stale(&c, 1, [], note); refusal(c, "ana", note) }
        try script("stale: a head that the commits do not reach", [("create", 1)]) { c, note in stale(&c, 3, ["add"], note) }
        try script("a chat of two made again", [("create a chat of two", 1)]) { c, note in row(&c, "create it again, by the other", 6, note); check(c, "create a chat of two", "ana", 6, note); check(c, "create it again, by the other", "ana", 7, note); check(c, "create a chat of two", "ana", 7, note) }
        try script("a chat of two, stale", [("create a chat of two", 1)]) { c, note in stale(&c, 1, ["create it again, by the other"], note); row(&c, "create it again, by the other", 6, note); let d = c.handleNotFound(); note("the server does not find it", [], "\(d)", c) }
        try script("a group the server does not find", [("create", 1)]) { c, note in let d = c.handleNotFound(); note("the server does not find it", [], "\(d)", c) }
        func noChain(_ title: String, _ chain: [(String, UInt64)], row: String, _ seq: UInt64) -> ContractValue {
            let c = MembershipChain(bootstrap: chain.map { .init(seq: $0.1, commit: commit($0.0)) }, row: commit(row), rowSeq: seq, actorKey: key)
            return ["name": .string(title), "chain": ContractValue(chain.map { "\($0.0) @\($0.1)" }), "row": .string("\(row) @\(seq)"), "is": .bool(c != nil)]
        }
        try Contract.write(file, [
            "_note": """
                Commits of a group and the chain a phone keeps (docs/messages-protocol.md of iOS, 10). c and sig are hex; sig is random. 'rules' says whether a commit may follow another, its signature apart. A chain entry is 'commit @seq'. \
                'receive' is the chain from the rows, 'ahead' what the server gave to seal for. The device of a person is 'phone of' that person.
                """,
            "people": .object((names + many).map { ($0, .string(who($0).uuidString)) }), "device_keys": .object(try names.map { ($0, ContractValue(try T.device("phone of \($0)").publicKey.raw)) }),
            "commits": .object(made.map { ($0.0, ["c": ContractValue($0.1.c), "sig": ContractValue($0.1.sig), "hash": ContractValue($0.1.commitHash.raw), "version": .int($0.1.commit.newVersion), "members": ContractValue($0.1.commit.members.map { name($0.account) + ($0.role == .admin ? "*" : "") })]) }),
            "rules": .array(valid.map { n, after in ["commit": .string(n), "after": ContractValue(after), "is": .bool(CommitRules.isValid(commit(n).commit, after: after.map(state)))] }),
            "bootstraps": .array([noChain("right", [("create", 1), ("add", 3)], row: "add", 3), noChain("another seq than the row", [("create", 1), ("add", 3)], row: "add", 4), noChain("does not begin with a create", [("add", 3)], row: "add", 3), noChain("seqs that do not go up", [("create", 3), ("add", 3)], row: "add", 3),
                                  noChain("another commit than the row", [("create", 1), ("add", 3)], row: "promote", 3), noChain("a wrong signature", [("create", 1), ("add with a wrong signature", 3)], row: "add with a wrong signature", 3)]),
            "scripts": .array(scripts), "signatures": signer.signatures,
        ])
    }
}
