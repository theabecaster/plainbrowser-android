// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import Foundation
@testable import MessagesCore
import Testing

/// contract/vectors/messages/countdown-model.json: what a body says of a countdown, and the state that its events lead to.
@Suite struct PlainContractExportCountdown {
    typealias T = CountdownTimeline
    static let people = ["host", "ana", "leo", "me"]
    static func person(_ n: Int) -> ID16 { ID16(hi: 0xAAAA_0000_0000_4000, lo: 0x8000_0000_0000_0000 + UInt64(n)) }
    static func client(_ seq: UInt64) -> ID16 { ID16(hi: 0xCCCC_0000_0000_7000, lo: 0x8000_0000_0000_0000 + seq) }

    /// SplitMix64: the walks are the same in every run.
    struct Dice {
        var state: UInt64
        mutating func next(_ n: Int) -> Int {
            state &+= 0x9E37_79B9_7F4A_7C15
            var z = state
            z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
            z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
            return Int((z ^ (z >> 31)) % UInt64(n))
        }
    }

    @Test func write() throws {
        func name(_ id: ID16) -> String { Self.people[Self.people.indices.first { Self.person($0) == id }!] }
        func text(_ k: T.Kind) -> String { switch k { case .extend: "extend"; case .cancel: "cancel"; case .replacedBy: "replaced by"; case .reaction(let a): "answer \(a?.rawValue ?? "none")"; case .unsend: "unsend" } }
        func value(_ e: T.Event) -> ContractValue {
            ["seq": .int(e.seq), "at": .int(e.at), "account": .string(name(e.account)), "kind": .string(text(e.kind)), "client_id": ContractValue(e.clientID?.uuidString), "from_this_device": .bool(e.fromThisDevice)]
        }
        func phase(_ p: T.Phase) -> String { switch p { case .running: "running"; case .ended: "ended"; case .cancelled: "cancelled"; case .replaced: "replaced"; case .unsent: "unsent" } }
        func event(_ seq: UInt64, _ at: UInt64, _ who: Int, _ kind: T.Kind, client: Bool = true, here: Bool = false) -> T.Event { .init(seq: seq, at: at, account: Self.person(who), kind: kind, clientID: client ? Self.client(seq) : nil, fromThisDevice: here) }

        let origin = T.Origin(seq: 10, at: 1_000_000, durationS: 600, sender: Self.person(0)), end: UInt64 = 1_600_000
        var traces: [(String, T.Origin, [T.Event], Int?)] = [
            ("nothing", origin, [], nil), ("extended late", origin, [event(11, end - 1, 0, .extend)], nil), ("extended at the end", origin, [event(11, end, 0, .extend)], nil), ("cancelled late", origin, [event(12, end - 1, 0, .cancel)], nil), ("cancelled at the end", origin, [event(12, end, 0, .cancel)], nil),
            ("by seq, not by arrival", origin, [event(14, 1_200_000, 0, .cancel), event(12, 1_100_000, 0, .extend), event(13, 1_150_000, 1, .reaction(.going))], 1), ("the same seq twice, and none before the start", origin, [event(11, 1_100_000, 0, .extend), event(11, 1_100_000, 0, .cancel), event(9, 1_100_000, 0, .extend), event(10, 1_100_000, 0, .extend)], nil),
            ("unsent after its end", origin, [event(20, end + 999_999, 0, .unsend)], nil), ("cancelled, then unsent", origin, [event(11, 1_100_000, 0, .cancel), event(12, 1_200_000, 0, .unsend), event(13, 1_300_000, 1, .reaction(.going))], 1), ("unsent by another", origin, [event(11, 1_100_000, 1, .unsend)], nil),
            ("replaced", origin, [event(15, 1_300_000, 0, .replacedBy), event(16, 1_310_000, 0, .extend)], nil), ("replaced after its end", origin, [event(15, end + 1, 0, .replacedBy)], nil), ("replaced by another", origin, [event(15, 1_300_000, 1, .replacedBy)], nil), ("changes of others and an answer of the host", origin, [event(11, 1_100_000, 1, .extend), event(12, 1_100_000, 1, .cancel), event(13, 1_100_000, 0, .reaction(.going))], 0),
            ("five extensions", origin, (11...15).map { event($0, 1_100_000, 0, .extend) }, nil), ("the last answer counts", origin, [event(11, 1_100_000, 1, .reaction(.out)), event(12, 1_200_000, 1, .reaction(.late), client: false), event(13, 1_300_000, 1, .reaction(.going), here: true), event(14, 1_100_000, 2, .reaction(.going)), event(15, 1_200_000, 2, .reaction(nil))], 1),
            ("answers stop at the end", origin, [event(11, 1_100_000, 1, .reaction(.going)), event(12, end + 1, 1, .reaction(nil)), event(13, end + 2, 2, .reaction(.going))], 1), ("an answer before the extension that would have saved it", origin, [event(11, end + 1_000, 1, .reaction(.going)), event(12, end - 1_000, 0, .extend)], 1),
            ("an own answer taken back", origin, [event(11, 1_100_000, 3, .reaction(.late), here: true), event(12, 1_110_000, 3, .reaction(nil))], 3), ("times that go back", origin, [event(11, 900_000, 0, .extend), event(12, 950_000, 1, .reaction(.going))], nil), ("the shortest", .init(seq: 1, at: 1_796_860_740_000, durationS: 60, sender: Self.person(1)), [event(2, 1_796_860_799_999, 1, .extend)], nil),
            ("over midnight", .init(seq: 1, at: 1_796_860_740_000, durationS: 120, sender: Self.person(0)), [], nil), ("answers stop at a cancel", origin, [event(11, 1_100_000, 1, .reaction(.going)), event(12, 1_200_000, 0, .cancel), event(13, 1_300_000, 1, .reaction(.out))], 1),
            ("unsent at a time nobody knows", origin, [event(12, .max, 0, .unsend)], nil), ("a plain reaction takes the answer back", origin, [event(11, 1_100_000, 1, .reaction(.going)), event(12, 1_200_000, 1, .reaction(nil))], 1),
        ]
        for walk in 1...60 {
            var dice = Dice(state: UInt64(walk) &* 0xD134_2543_DE82_EF95), events: [T.Event] = [], at: UInt64 = 1_000_000
            for seq in 11...UInt64(16 + dice.next(12)) {
                at += UInt64(dice.next(200)) * 1000
                let who = dice.next(4)
                let kind: T.Kind = switch dice.next(24) { case 0...6: .extend; case 7: .cancel; case 8: .replacedBy; case 9: .unsend; case 10...12: .reaction(nil); default: .reaction(CountdownAnswer.allCases[dice.next(3)]) }
                events.append(event(seq, at, (kind == .extend || dice.next(3) == 0) ? 0 : who, kind, client: dice.next(4) > 0, here: dice.next(2) == 0))
            }
            for i in events.indices { events.swapAt(i, dice.next(events.count)) }
            traces.append(("walk \(walk)", origin, events, walk % 4))
        }
        var endings = Set<String>()
        let folds: [ContractValue] = traces.map { title, o, events, own in
            let s = T.fold(o, events: events, ownAccount: own.map(Self.person))
            endings.insert(phase(s.phase(now: s.end)))
            let nows = [o.at, s.end - 1, s.end, s.end + 1]
            return ["name": .string(title), "origin": ["seq": .int(o.seq), "at": .int(o.at), "duration_s": .int(o.durationS), "sender": .string(name(o.sender))], "events": .array(events.map(value)), "own_account": ContractValue(own.map { Self.people[$0] }),
                    "end": .int(s.end), "extensions": ContractValue(s.extensions), "terminal": ContractValue(s.terminal.map { "\($0)" }), "last_change_seq": s.lastChangeSeq.map { .int($0) } ?? .null, "accepted_changes": .array(s.acceptedChanges.sorted().map { .int($0) }),
                    "answers": .object(s.answers.map { (name($0.key), ContractValue.string($0.value.rawValue)) }.sorted { $0.0 < $1.0 }), "counted_client_ids": ContractValue(s.countedClientIDs.map(\.uuidString).sorted()),
                    "own_answer": s.ownAnswerMeta.map { ["answer": ContractValue($0.answer?.rawValue), "seq": .int($0.seq), "at": .int($0.at), "client_id": ContractValue($0.clientID?.uuidString), "from_this_device": .bool($0.fromThisDevice)] } ?? .null,
                    "at": .array(nows.map { ["now": .int($0), "phase": .string(phase(s.phase(now: $0))), "running": .bool(s.isRunning(now: $0)), "remaining_ms": .int(s.remaining(now: $0))] })]
        }
        try Contract.require(endings.count == 4, "the traces end only as \(endings.sorted())")

        // Several countdowns of one chat: which never count, and which a newer one of the same person ends.
        func entry(_ seq: UInt64, _ at: UInt64, _ who: Int, _ seconds: UInt64 = 600, _ events: [T.Event] = [], unsent: Bool = false) -> T.Entry { .init(seq: seq, at: at, durationS: seconds, sender: Self.person(who), events: events, unsentWithoutSeq: unsent) }
        var chats: [(String, [T.Entry])] = [
            ("another's while it runs", [entry(10, 1_000_000, 0), entry(11, 1_200_000, 1), entry(12, end, 2)]), ("another's just before the end", [entry(10, 1_000_000, 0), entry(11, end - 1, 1)]), ("one's own while it runs", [entry(10, 1_000_000, 0), entry(11, 1_200_000, 0)]),
            ("two people", [entry(10, 1_000_000, 0), entry(11, 1_100_000, 1), entry(12, 1_200_000, 0, 600, [event(14, 1_300_000, 0, .cancel)]), entry(13, 1_250_000, 1), entry(15, 1_350_000, 1)]), ("a replaced one does not block", [entry(10, 1_000_000, 0, 3600), entry(11, 1_100_000, 0, 600, [event(12, 1_150_000, 0, .cancel)]), entry(13, 1_200_000, 1)]),
            ("cancelled before", [entry(10, 1_000_000, 0, 600, [event(12, 1_100_000, 0, .cancel)]), entry(13, 1_200_000, 1)]), ("cancelled after", [entry(10, 1_000_000, 0, 600, [event(14, 1_100_000, 0, .cancel)]), entry(13, 1_200_000, 1)]),
            ("extended before", [entry(10, 1_000_000, 0, 600, [event(11, 1_500_000, 0, .extend)]), entry(12, 1_700_000, 1)]), ("extended after", [entry(10, 1_000_000, 0, 600, [event(13, 1_500_000, 0, .extend)]), entry(12, 1_700_000, 1)]), ("unsent, its place unknown", [entry(10, 1_000_000, 0, 600, unsent: true), entry(11, 1_200_000, 1)]),
            ("unsent", [entry(10, 1_000_000, 0, 600, [event(11, 1_100_000, 0, .unsend)]), entry(12, 1_200_000, 1)]), ("after all it could be extended", [entry(10, 1_000_000, 0, 600, (11...13).map { event($0, 1_500_000, 0, .extend) }), entry(14, end + 899_999, 1), entry(15, end + 900_000, 2)]),
            ("unsent before, at a time nobody knows", [entry(10, 1_000_000, 0, 600, [event(12, .max, 0, .unsend)]), entry(13, 1_200_000, 1)]), ("unsent after, at a time nobody knows", [entry(10, 1_000_000, 0, 600, [event(14, .max, 0, .unsend)]), entry(13, 1_200_000, 1)]),
            ("five in an hour", (1...5).map { i in entry(i * 2, i * 60_000, 0, 60, [event(i * 2 + 1, i * 60_000 + 1000, 0, .cancel)]) }),
            ("void ones never block", [entry(1, 100_000, 0, 600, [event(5, 200_000, 0, .cancel)]), entry(2, 110_000, 1), entry(3, 120_000, 1), entry(6, 210_000, 2)]),
        ]
        for walk in 1...40 {
            var dice = Dice(state: UInt64(1000 + walk) &* 0xD134_2543_DE82_EF95), all: [T.Entry] = [], at: UInt64 = 1_000_000, seq: UInt64 = 10
            for _ in 0..<(3 + dice.next(6)) {
                at += UInt64(dice.next(900)) * 1000
                let who = dice.next(3)
                var events: [T.Event] = []
                for _ in 0..<dice.next(4) { events.append(event(seq + 1 + UInt64(dice.next(30)), at + UInt64(dice.next(700)) * 1000, who, [.extend, .extend, .cancel, .unsend][dice.next(4)])) }
                all.append(entry(seq, at, who, UInt64([60, 600, 1800][dice.next(3)]), events, unsent: dice.next(12) == 0))
                seq += 1 + UInt64(dice.next(9))
            }
            chats.append(("walk \(walk)", all.reversed()))
        }
        var voids = 0
        let several: [ContractValue] = chats.map { title, entries in
            let void = T.voided(entries), kept = entries.filter { !void.contains($0.seq) }
            voids += void.count
            return ["name": .string(title), "countdowns": .array(entries.map { ["seq": .int($0.seq), "at": .int($0.at), "duration_s": .int($0.durationS), "sender": .string(name($0.sender)), "unsent_without_seq": .bool($0.unsentWithoutSeq), "events": .array($0.events.map(value))] }),
                    "void": .array(void.sorted().map { .int($0) }), "replaced_by": .array(T.replacers(kept).sorted { $0.key < $1.key }.map { ["seq": .int($0.key), "by": .int($0.value.seq), "at": .int($0.value.at)] })]
        }
        try Contract.require(voids > 20, "only \(voids) countdowns are void")

        let id = Self.client(7).uuidString
        let starts = [
            #"{"t":"text","text":"a","countdown":{"duration_s":600}}"#, #"{"t":"card","countdown":{"duration_s":600,"line":12}}"#, #"{"t":"media","countdown":{"duration_s":600}}"#, #"{"t":"text"}"#, #"{"t":"text","countdown":{"duration_s":59}}"#, #"{"t":"text","countdown":{"duration_s":60}}"#, #"{"t":"text","countdown":{"duration_s":14400}}"#, #"{"t":"text","countdown":{"duration_s":14401}}"#,
            #"{"t":"text","countdown":{"duration_s":"600"}}"#, #"{"t":"text","countdown":{"duration_s":600.0}}"#, #"{"t":"text","countdown":{"duration_s":600.5}}"#, #"{"t":"text","countdown":{"duration_s":6e2}}"#, #"{"t":"text","countdown":{"duration_s":true}}"#, #"{"t":"text","countdown":{"duration_s":-600}}"#, #"{"t":"text","countdown":{}}"#, #"{"t":"text","countdown":[600]}"#, #"{"t":"text","countdown":null}"#,
            #"{"t":"text","countdown":{"duration_s":600,"line":1}}"#, #"{"t":"text","countdown":{"duration_s":600,"line":2}}"#, #"{"t":"text","countdown":{"duration_s":600,"line":64}}"#, #"{"t":"text","countdown":{"duration_s":600,"line":65}}"#, #"{"t":"text","countdown":{"duration_s":600,"line":null}}"#, #"{"t":"text","countdown":{"duration_s":600,"line":"3"}}"#, #"{"t":"text","countdown":{"duration_s":600,"more":1}}"#,
            #"{"t":"text","countdown":{"duration_s":600},"countdown_change":{"cancel":true,"target":"ID"}}"#, #"{"t":"text","countdown":{"duration_s":600},"countdown_change":null}"#, "[]", "x",
        ]
        let changes = [
            #"{"t":"text","countdown_change":{"add_s":300,"target":"ID"}}"#, #"{"t":"text","countdown_change":{"cancel":true,"target":"ID"}}"#, #"{"t":"text","countdown_change":{"cancel":false,"target":"ID"}}"#, #"{"t":"text","countdown_change":{"cancel":1,"target":"ID"}}"#, #"{"t":"text","countdown_change":{"add_s":300,"cancel":true,"target":"ID"}}"#, #"{"t":"text","countdown_change":{"add_s":300,"cancel":null,"target":"ID"}}"#,
            #"{"t":"text","countdown_change":{"add_s":600,"target":"ID"}}"#, #"{"t":"text","countdown_change":{"add_s":-300,"target":"ID"}}"#, #"{"t":"text","countdown_change":{"add_s":300.0,"target":"ID"}}"#, #"{"t":"text","countdown_change":{"target":"ID"}}"#, #"{"t":"text","countdown_change":{"add_s":300}}"#, #"{"t":"text","countdown_change":{"add_s":300,"target":"UPPER"}}"#, #"{"t":"text","countdown_change":{"add_s":300,"target":"x"}}"#,
            #"{"t":"card","countdown_change":{"add_s":300,"target":"ID"}}"#, #"{"t":"text","mentions":[],"countdown_change":{"add_s":300,"target":"ID"}}"#, #"{"t":"text","mention_ranges":[],"countdown_change":{"add_s":300,"target":"ID"}}"#, #"{"t":"text","countdown":{"duration_s":600},"countdown_change":{"add_s":300,"target":"ID"}}"#, #"{"t":"text"}"#,
        ].map { $0.replacingOccurrences(of: "ID", with: id).replacingOccurrences(of: "UPPER", with: id.uppercased()) }
        let answers: [(String, String, Bool)] = [#"{"t":"reaction"}"#, #"{"t":"reaction","answer":"in"}"#, #"{"t":"reaction","answer":"late"}"#, #"{"t":"reaction","answer":"out"}"#, #"{"t":"reaction","answer":"maybe"}"#, #"{"t":"reaction","answer":null}"#, #"{"t":"text","answer":"in"}"#, "x"].flatMap { b in
            ["\u{1F44D}", "\u{23F3}", "\u{1F44E}", "\u{2764}\u{FE0F}", "\u{1F44D}\u{1F3FD}"].map { (b, $0, false) } + [(b, "\u{1F44D}", true)]
        }
        let line = CountdownBody.line("10 min")
        let shown: [(String, Int?)] = [("Hi" + line.suffix, line.units), ("Hi" + line.suffix, nil), ("Hi" + line.suffix, line.units - 1), ("Hi" + line.suffix, line.units + 1), (line.suffix, line.units), ("Hi", 5), ("Hi", 2), ("\u{1F600}" + line.suffix, line.units), ("Hi\n10 min", 7), ("Hi\n\u{23F1}", 2), ("Hi\n\u{23F1}\u{FE0F} 5", 5)]
        try Contract.write("messages/countdown-model.json", [
            "_note": """
                CountdownBody and CountdownTimeline of iOS. Accounts are named; their ids are in 'accounts'. 'folds' is one countdown with its events as they arrive: 'end' and all else is the state after them, 'own_account' the account that is this person's. \
                'chats' are all countdowns of one chat: 'void' never count, 'replaced_by' is among those that do. Times are the server's, in ms. The events are fixed cases and walks of SplitMix64; the seed of walk n is n (of 'chats' 1000 + n) times d1342543de82ef95.
                """,
            "accounts": .object(Self.people.indices.map { (Self.people[$0], .string(Self.person($0).uuidString)) }),
            "limits": ["min_s": .int(MessagesRules.countdownMinSeconds), "max_s": .int(MessagesRules.countdownMaxSeconds), "extend_s": .int(MessagesRules.countdownExtendSeconds), "max_extensions": ContractValue(MessagesRules.countdownMaxExtensions)],
            "answers_of_iOS": .array(CountdownAnswer.allCases.map { ["answer": .string($0.rawValue), "emoji": .string($0.emoji), "asks_for_reminder": .bool($0.asksForReminder)] }),
            "starts": .array(starts.map { b in ["body": .string(b), "countdown": CountdownBody.countdown(inBody: Data(b.utf8)).map { ["duration_s": .int($0.durationS), "line": $0.line.map { ContractValue($0) } ?? .null] } ?? .null] }),
            "changes": .array(changes.map { b in ["body": .string(b), "change": CountdownBody.change(inBody: Data(b.utf8)).map { c in if case .extend(let t) = c { ["kind": "extend", "target": .string(t.uuidString)] } else { ["kind": "cancel", "target": .string(c.target.uuidString)] } } ?? .null] }),
            "answers": .array(answers.map { ["body": .string($0.0), "emoji": .string($0.1), "remove": .bool($0.2), "answer": ContractValue(CountdownBody.answer(inBody: Data($0.0.utf8), emoji: $0.1, remove: $0.2)?.rawValue)] }),
            "line": ["words": "10 min", "suffix": .string(line.suffix), "units": ContractValue(line.units)],
            "shown": .array(shown.map { ["text": .string($0.0), "line": $0.1.map { ContractValue($0) } ?? .null, "shown": .string(CountdownBody.display($0.0, line: $0.1))] }),
            "keys": .array([(1, 0, 7), (1, 1, 7), (2, 0, 7), (1, 0, 8)].map { c, s, m in
                let conversation = ID16(hi: 0xBBBB_0000_0000_4000, lo: 0x8000_0000_0000_0000 + UInt64(c))
                return ["conversation": .string(conversation.uuidString), "sender": .string(Self.person(s).uuidString), "client_id": .string(Self.client(UInt64(m)).uuidString), "key": .string(CountdownBody.key(conversation: conversation, sender: Self.person(s), clientID: Self.client(UInt64(m))))]
            }),
            "folds": .array(folds), "chats": .array(several),
        ])
    }
}
