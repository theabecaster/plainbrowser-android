// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import Foundation
@testable import MessagesCore
import Testing

/// contract/vectors/messages/trust/trust-rule.json: what the pinned TrustRule decides, over scripts that together reach every row of its
/// design. The lists are those of the pinned TrustRuleTests (`Story`), with keys that are the same in every run.
@Suite struct PlainContractExportTrustRule {
    private static let person = ID16(Contract.testID("trust rule person"))!
    private static let now: UInt64 = 9
    private static func account(_ name: String) throws -> AccountKey { try AccountKey(seed: Contract.testKey("trust rule account key \(name)")) }
    private static func device(_ name: String) throws -> DeviceListBuilder.NewDevice {
        (ID16(Contract.testID("trust rule device \(name)"))!, try DeviceKey(seed: Contract.testKey("trust rule device key \(name)")).publicKey)
    }

    /// A friend whose key changes twice (m1 to m4), and what a lying server may show: the same key with other devices (d3, d4), another key
    /// (k3), and a third list that only this phone saw (s3). m1x is m1 with a wrong signature.
    private struct Story {
        var lists: [(String, SignedDeviceList)] = [], keys: [(String, Bytes32)] = [], devices: [(String, ID16)] = []
        let signer: ContractSigner

        init(_ signer: ContractSigner) throws {
            self.signer = signer
            let one = try account("one"), two = try account("two"), three = try account("three"), fork = try account("fork")
            keys = [("one", one.publicKey), ("two", two.publicKey), ("three", three.publicKey), ("fork", fork.publicKey), ("foreign", try account("foreign").publicKey)]
            devices = try ["d11", "d12", "d13", "d15", "d21", "d22", "d23", "d31"].map { ($0, try device($0).id) }
            add("m1", try DeviceListBuilder.first(account: person, accountKey: one.publicKey, device: device("d11"), nowMs: 1), one)
            add("m2", try DeviceListBuilder.next(after: self["m1"], adding: [device("d12")], nowMs: 2), one)
            add("m3", try DeviceListBuilder.replacement(after: self["m2"], newAccountKey: two.publicKey, newDevice: device("d13"), nowMs: 3), two)
            add("m4", try DeviceListBuilder.replacement(after: self["m3"], newAccountKey: three.publicKey, newDevice: device("d15"), nowMs: 3), three)
            add("d3", try DeviceListBuilder.next(after: self["m2"], adding: [device("d21")], nowMs: 2), one)
            add("d4", try DeviceListBuilder.next(after: self["d3"], adding: [device("d22")], nowMs: 2), one)
            add("k3", try DeviceListBuilder.replacement(after: self["m2"], newAccountKey: fork.publicKey, newDevice: device("d31"), nowMs: 3), fork)
            add("s3", try DeviceListBuilder.next(after: self["m2"], adding: [device("d23")], nowMs: 2), one)
            var sig = self["m1"].sig
            sig[sig.startIndex] ^= 1
            lists.append(("m1x", try SignedDeviceList(dl: self["m1"].dl, sig: sig)))
        }
        private mutating func add(_ name: String, _ list: DeviceList, _ key: AccountKey) {
            lists.append((name, try! SignedDeviceList(dl: list.encoded(), sig: signer.sign(list.encoded(), key.signing))))
        }

        subscript(_ name: String) -> SignedDeviceList { lists.first { $0.0 == name }!.1 }
        func chain(_ names: String) -> [SignedDeviceList] { names.split(separator: " ").map { self[String($0)] } }
        func name(_ l: SignedDeviceList) -> String { lists.first { $0.1 == l }!.0 }
        func name(_ all: [SignedDeviceList]) -> String { all.map { name($0) }.joined(separator: " ") }
        func name(_ key: Bytes32) -> String { keys.first { $0.1 == key }!.0 }
        func name(_ d: ID16) -> String { devices.first { $0.1 == d }!.0 }
        func name(base64 key: String) -> String { keys.first { Base64URL.encode($0.1.raw) == key }?.0 ?? "no-key" }
        func names(_ all: some Sequence<ID16>) -> String { all.map { name($0) }.joined(separator: " ") }
    }

    private static let chains = ["m1 m2 m3 m4", "m1 m2 m3", "m1 m2", "m1 m2 d3 d4", "m1 m2 k3", "m4 m3 m2 m1"]

    private struct Teller {
        let story: Story

        func text(_ s: ListSource) -> String { switch s { case .queueRow(let q): "row \(q.number)"; case .outOfBand(let at): "asked at \(at)" } }
        func text(_ r: Removal) -> String { switch r { case .atQueue(let q): "row \(q.number)"; case .pending(let at): "asked at \(at)" } }
        func text(_ e: TrustEntry?) -> ContractValue { ContractValue(e.map { "\(story.name(base64: $0.key)) \($0.mark.rawValue)" }) }
        func text(_ l: FetchedLists) -> String { switch l { case .notAsked: "not asked"; case .refused: "refused"; case .lists(let all): story.name(all) } }
        func text(_ e: TrustEvidence) -> [(String, ContractValue)] { [("between", .string(text(e.between))), ("after", .int(e.after)), ("full", .string(text(e.full)))] }
        func text(_ hash: Bytes32?) -> ContractValue { ContractValue(hash.map { h in story.lists.first { $0.1.listHash == h }!.0 }) }

        func event(_ e: TrustEvent) -> [(String, ContractValue)] {
            switch e {
            case .list(let l, let source, let evidence): [("do", "list"), ("list", .string(story.name(l))), ("from", .string(text(source)))] + text(evidence)
            case .record(let evidence): [("do", "record")] + text(evidence)
            case .accept(let shown): [("do", "accept"), ("shown", text(shown))]
            case .code(let key, let l, let shown): [("do", "code"), ("key", .string(story.name(key))), ("list", ContractValue(l.map { story.name($0) })), ("shown", text(shown))]
            case .add(let l, let evidence): [("do", "add"), ("list", .string(story.name(l)))] + text(evidence)
            case .deleted(let l): [("do", "deleted"), ("list", ContractValue(l.map { story.name($0) }))]
            case .earlierLists(let all): [("do", "earlier lists"), ("lists", .string(story.name(all)))]
            case .look: [("do", "look")]
            case .enrolled(let l): [("do", "enrolled"), ("list", .string(story.name(l)))]
            }
        }
        func outcome(_ o: ListOutcome) -> String {
            switch o {
            case .unchanged: "unchanged"
            case .accepted(let a, let r): "accepted, added [\(story.names(a))], removed [\(story.names(r))]"
            case .changed(let p): "changed, \(p)"
            case .refused(.missingVersions(let after)): "refused, versions missing after \(after)"
            case .refused(let r): "refused, \(r)"
            }
        }
        func pin(_ pin: ContactTrust?) -> ContractValue {
            guard let t = pin else { return .null }
            return [
                "state": .string(t.state.rawValue), "key": .string(story.name(t.pinnedKey)), "chain": .string(story.name(t.chain)), "history": .string(story.name(t.history)),
                "removed": .string(t.removed.map { "\(story.name($0.key)): \(text($0.value))" }.sorted().joined(separator: ", ")), "known": .string(t.knownDevices.keys.map { story.name($0) }.sorted().joined(separator: " ")),
                "retired": .string(t.retiredKeys.map { story.name($0) }.sorted().joined(separator: " ")), "deleted": .bool(t.deleted),
                "waits": t.candidate.map { c in
                    ["chain": .string(story.name(c.chain)), "asks": .string("\(c.prompt)"), "from": .string(text(c.source)), "places": .string(c.positions.sorted { $0.key < $1.key }.map { "\($0.key): \(text($0.value))" }.joined(separator: ", ")),
                     "base_version": .int(c.baseVersion), "friend_was_checked": .bool(c.wasVerified), "pin_was_checked": .bool(c.pinWasVerified)]
                } ?? .null,
            ]
        }
        func decision(_ d: TrustDecision, from before: ContactTrust?) -> [(String, ContractValue)] {
            var flags: [String] = []
            if d.tookChange { flags.append("took change") }
            if d.isStale { flags.append("stale") }
            if d.comparesRecord { flags.append("compares record") }
            if d.isCompared { flags.append("compared") }
            let need: String? = switch d.need { case nil: nil; case .lists(let after): "lists after \(after)"; case .fullChain: "full chain" }
            return [
                ("row", .string(d.row)), ("outcome", .string(outcome(d.outcome))), ("notice", ContractValue(d.notice.map { ($0.isQuiet ? "quiet" : "settled") + ($0.isDevicesOnly ? ", devices only" : "") })),
                ("choice", d.choice.map { ["puts": .string("\(story.name(base64: $0.key)) \($0.mark.rawValue)"), "basis": text($0.basis), "repair": .bool($0.isRepair)] } ?? .null),
                ("need", ContractValue(need)), ("flags", .string(flags.joined(separator: ", "))), ("pin", d.pin == before && before != nil ? "as before" : pin(d.pin)),
            ]
        }
    }

    /// Where a script begins. All but the first are pins that an earlier build stored.
    private static let starts = ["nothing", "m1, held, the change is lost", "m2, and m3 waits", "m1 m2 d3 d4, and s3 waits"]
    private static func start(_ name: String, _ s: Story) throws -> ContactTrust? {
        switch name {
        case starts[0]: return nil
        case starts[1]:
            var pin = try ContactTrust(firstContact: s["m1"])
            pin.holdAsChanged()
            return pin
        case starts[2]:
            var pin = try ContactTrust(firstContact: s["m2"])
            _ = pin.offer([s["m3"]], source: .outOfBand(nowMs: 1))
            return pin
        default:
            var pin = try ContactTrust(storedChain: s.chain("m1 m2 d3 d4"), state: .tofu, removed: [])
            _ = pin.offerServerChain(s.chain("m1 m2 s3"), source: .outOfBand(nowMs: 1))
            return pin
        }
    }

    private static func event(_ dice: inout PlainContractExportCountdown.Dice, _ s: Story, _ pin: ContactTrust?) -> TrustEvent {
        func lists(_ dice: inout PlainContractExportCountdown.Dice) -> FetchedLists { switch dice.next(6) { case 0: .notAsked; case 1: .refused; default: .lists(s.chain(chains[dice.next(chains.count)])) } }
        let list = s.lists[dice.next(s.lists.count)].1
        let evidence = TrustEvidence(between: lists(&dice), after: UInt64(dice.next(4)), full: lists(&dice))
        switch dice.next(16) {
        case 0...5: return .list(list, source: dice.next(2) == 0 ? .queueRow(.init(count: 1, number: UInt64(40 + dice.next(20)))) : .outOfBand(nowMs: now), evidence: evidence)
        case 6...8: return .record(evidence: evidence)
        case 9, 10: return .accept(shown: dice.next(4) > 0 ? pin?.candidate?.head.listHash ?? list.listHash : list.listHash)
        case 11, 12:
            let waits = dice.next(3) > 0 ? pin?.candidate?.head : nil
            return .code(key: waits?.list.accountKey ?? (dice.next(2) == 0 ? list.list.accountKey : s.keys[dice.next(s.keys.count)].1), list: dice.next(3) > 0 ? list : nil, shown: waits?.listHash)
        case 13: return dice.next(3) == 0 ? .deleted(dice.next(2) == 0 ? nil : list) : .add(list, evidence: evidence)
        case 14: return dice.next(3) == 0 ? .enrolled(list) : .earlierLists(s.chain(["m1 m2 m3 m4", "m1", "m1 m2 k3"][dice.next(3)]))
        default: return .look
        }
    }

    @Test func write() throws {
        let file = "messages/trust/trust-rule.json"
        let signer = try ContractSigner(file), story = try Story(signer), tell = Teller(story: story), signed = CheckedSignatures(story.lists.map(\.1))
        let entries: [TrustEntry?] = [nil, nil, nil] + story.keys.flatMap { key in TrustMark.allCases.map { TrustEntry(key.1, $0) } } + TrustMark.allCases.map { TrustEntry(key: "no key", mark: $0) }
        // A walk stays, up to its last step that shows something no walk before it showed.
        var seen = Set<String>(), rows = Set<String>(), scripts: [ContractValue] = [], count = 0
        func play(_ name: String, own isOwn: Bool, from begins: String, _ length: Int, whole: Bool, _ next: (ContactTrust?) -> (TrustEvent, TrustEntry?, Bool)) throws {
            var pin = try Self.start(begins, story), steps: [ContractValue] = [], keeps = 0
            for _ in 0..<length {
                let (event, entry, shares) = next(pin)
                let d = try TrustRule.decide(pin: pin, event: event, context: TrustContext(isOwn: isOwn, nowMs: Self.now, signed: signed, entry: { entry }, sharesActiveChat: { shares }))
                let what: String = if case .string(let s) = tell.event(event)[0].1 { s } else { "" }
                let choice = d.choice.map { "\($0.mark) \($0.isRepair) \($0.basis == nil)" } ?? "-"
                let shape = [d.row, what, pin?.state.rawValue ?? "none", d.pin?.state.rawValue ?? "none", choice, "\(d.need != nil) \(d.isStale) \(d.tookChange) \(d.notice?.isQuiet == true)", "\(d.pin == pin) \(isOwn)"].joined(separator: "|")
                steps.append(.object(tell.event(event) + [("entry", tell.text(entry)), ("shares_a_chat", .bool(shares))] + tell.decision(d, from: pin)))
                if seen.insert(shape).inserted || whole { keeps = steps.count }
                rows.insert(d.row)
                pin = d.pin
            }
            if keeps > 0 {
                scripts.append(["name": .string(name), "own": .bool(isOwn), "start": .string(begins), "start_pin": tell.pin(try Self.start(begins, story)), "steps": .array(Array(steps[..<keeps]))])
                count += keeps
            }
        }
        for walk in 1...6000 {
            var dice = PlainContractExportCountdown.Dice(state: UInt64(5000 + walk) &* 0xD134_2543_DE82_EF95)
            let isOwn = dice.next(12) == 0, begins = Self.starts[dice.next(3) == 0 ? dice.next(4) : 0]
            try play("walk \(walk)", own: isOwn, from: begins, 5, whole: false) { pin in (Self.event(&dice, story, pin), entries[dice.next(entries.count)], dice.next(2) == 0) }
        }
        // What the walks do not meet: found by breaking the rules one at a time.
        let place = ListSource.outOfBand(nowMs: Self.now), one = TrustEntry(story.keys[0].1, .checked), nothing = TrustEvidence()
        let changed: [(TrustEvent, TrustEntry?, Bool)] = [(.list(story["m2"], source: place, evidence: nothing), nil, true), (.list(story["m3"], source: place, evidence: nothing), nil, true)]
        let chosen: [(String, String, [(TrustEvent, TrustEntry?, Bool)])] = [
            ("the account is gone, and the record checked the key before", Self.starts[0], changed + [(.deleted(nil), nil, true), (.record(evidence: nothing), one, true)]),
            ("a checked friend, and the record checked the key before", Self.starts[0], changed + [(.code(key: story.keys[1].1, list: nil, shown: nil), nil, true), (.record(evidence: nothing), one, true)]),
            ("a code says nothing of other devices on the same key", Self.starts[3], [(.code(key: story.keys[0].1, list: nil, shown: story["s3"].listHash), nil, true), (.record(evidence: nothing), one, true)]),
        ]
        for (name, begins, all) in chosen {
            var left = all.makeIterator()
            try play(name, own: false, from: begins, all.count, whole: true) { _ in left.next()! }
        }
        // The rows of the pinned test, and the two of the own account.
        let all = Set((1...18).map { "L\($0)" } + (1...16).map { "R\($0)" } + ["R9n"] + [1, 2, 3, 4, 5, 6, 7, 8, 9, 12, 14, 15].map { "P\($0)" } + (1...6).map { "S\($0)" } + ["fetch"])
        try Contract.require(rows == all, "rows that no step has: \(all.subtracting(rows).sorted()); new ones: \(rows.subtracting(all).sorted())")

        // TrustChoice.applied(to:), the whole table for the keys and marks of the pinned TrustChoiceTests.
        let named: [(String, TrustEntry?)] = [("nothing", nil)] + ["K", "J"].flatMap { key in TrustMark.allCases.map { ("\(key) \($0.rawValue)", TrustEntry(key: key, mark: $0)) } } + [("L accepted", TrustEntry(key: "L", mark: .accepted))]
        func name(_ e: TrustEntry?) -> String { named.first { $0.1 == e }!.0 }
        var choices: [ContractValue] = []
        for mark in TrustMark.allCases {
            for basis in named.map(\.1) {
                for repair in [false, true] {
                    let choice = TrustChoice(key: "K", mark: mark, basis: basis, isRepair: repair)
                    choices.append(["puts": .string("K \(mark.rawValue)"), "basis": .string(name(basis)), "repair": .bool(repair), "leaves": .object(named.map { ($0.0, .string(name(choice.applied(to: $0.1)))) })])
                }
            }
        }
        try Contract.write(file, [
            "_note": .string("""
                TrustRule.decide of iOS (docs/research/messages-trust-serial.md, section 3). 'lists' are those of the pinned TrustRuleTests; a list, a key and a device go by their name here, and 'no-key' is an entry that is no key. \
                Each script is a walk of SplitMix64 (the seed of walk n is 5000 + n, times d1342543de82ef95) that is kept up to the last step that shows something new; the last three are chosen. 'own': the pin is the account's own. 'entry' is what the account's record says at that step. \
                The time is \(Self.now) ms at every step. 'pin' is the whole pin after the step, or 'as before'. 'choices' is what TrustChoice.applied(to:) leaves of each entry.
                """),
            "account": ContractValue(Self.person.bytes), "now_ms": .int(Self.now),
            "keys": .object(story.keys.map { ($0.0, ContractValue($0.1.raw)) }), "devices": .object(story.devices.map { ($0.0, ContractValue($0.1.bytes)) }),
            "lists": .object(story.lists.map { ($0.0, ["dl": ContractValue($0.1.dl), "sig": ContractValue($0.1.sig), "list_hash": ContractValue($0.1.listHash.raw)]) }),
            "scripts": .array(scripts), "choices": .array(choices), "signatures": signer.signatures,
        ])
        print("trust rule: \(scripts.count) scripts, \(count) steps, \(rows.count) rows")
    }
}
