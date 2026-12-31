// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import Foundation
@testable import MessagesCore
import Testing

/// contract/vectors/messages/server-time.json and reaction-uses.json: the server's time on a phone (the pinned CountdownClockTests), and the
/// quick row with the merge of two phones' uses (the pinned ReactionUsesTests).
@Suite struct PlainContractExportServerTime {
    @Test func serverTime() throws {
        func value(_ s: ServerClock.Sample?) -> ContractValue { s.map { ["server_ms": .int($0.serverMs), "continuous_ns": .int($0.continuousNs), "boot": .int($0.boot)] } ?? .null }
        typealias Ask = (continuousNs: UInt64, boot: UInt64, wallMs: UInt64, server: UInt64)
        let s: UInt64 = 1_000_000_000
        let scripts: [(String, [ServerClock.Sample], [Ask])] = [
            ("no sample", [], [(5 * s, 1, 4_242, 5_000)]),
            ("a wall clock five minutes fast", [.init(serverMs: 1_000_000, continuousNs: 50 * s, boot: 7)], [(52 * s, 7, 1_302_000, 1_600_000), (50 * s, 7, 1_300_000, 1_600_000), (50 * s, 7, 1_300_000, 900_000), (50 * s, 7, 1_300_000, 1_000_000)]),
            ("the wall clock jumps", [.init(serverMs: 1_000_000, continuousNs: 10 * s, boot: 1)], [(11 * s, 1, 9_999_999, 1_100_000), (11 * s, 1, 1, 1_100_000), (11 * s, 1, 1, 0)]),
            ("less than a millisecond is cut off", [.init(serverMs: 1_000_000, continuousNs: 10 * s, boot: 1)], [(10 * s + 999_999, 1, 7, 1_000_000), (10 * s + 1_000_000, 1, 7, 1_000_000)]),
            ("another boot: the wall clock", [.init(serverMs: 1_000_000, continuousNs: 10 * s, boot: 1)], [(1 * s, 2, 4_242, 5_000), (20 * s, 2, 4_242, 5_000)]),
            ("before the sample was taken: the wall clock", [.init(serverMs: 1_000_000, continuousNs: 10 * s, boot: 1)], [(10 * s - 1, 1, 4_242, 5_000)]),
            ("an older answer comes later", [.init(serverMs: 2_000_000, continuousNs: 20 * s, boot: 1), .init(serverMs: 1_000_000, continuousNs: 19 * s, boot: 1)], [(21 * s, 1, 1, 0)]),
            ("two at one time: the first stays", [.init(serverMs: 2_000_000, continuousNs: 20 * s, boot: 1), .init(serverMs: 3_000_000, continuousNs: 20 * s, boot: 1)], [(20 * s, 1, 1, 0)]),
            ("a newer one", [.init(serverMs: 2_000_000, continuousNs: 20 * s, boot: 1), .init(serverMs: 1_500_000, continuousNs: 21 * s, boot: 1)], [(21 * s, 1, 1, 0)]),
            ("a new boot, whatever its clock says", [.init(serverMs: 2_000_000, continuousNs: 20 * s, boot: 1), .init(serverMs: 5_000_000, continuousNs: 1 * s, boot: 2)], [(2 * s, 2, 1, 0), (30 * s, 1, 77, 0)]),
        ]
        let headers = [
            "Thu, 01 Jan 1970 00:00:01 GMT", "Tue, 29 Feb 2000 00:00:00 GMT", "Sat, 31 Dec 2016 23:59:59 GMT", "Wed, 09 Dec 2026 21:43:37 GMT", "Tue, 19 Jan 2038 03:14:07 GMT", "Sun, 28 Feb 2100 23:59:59 GMT", "Mon, 01 Mar 2100 00:00:00 GMT",
            "", "yesterday", "Wed, 09 dec 2026 21:43:37 GMT", "Wed, 09 Dec 2026 24:00:00 GMT", "Wednesday, 09-Dec-26 21:43:37 GMT", "Wed Dec  9 21:43:37 2026", "Thu, 01 Jan 1970 00:00:00 GMT", "Wed, 31 Dec 1969 23:59:59 GMT",
            "Mon, 30 Feb 2026 12:00:00 GMT", "Mon, 02 Mar 2026 12:00:00 GMT",
        ]
        try Contract.write("messages/server-time.json", [
            "_note": .string("""
                ServerClock of iOS. Each script hands its samples over in order; 'kept' is the one that stays. Then 'now_ms' is the server's time, and 'on_the_wall_ms' the instant 'server_ms' on this phone's wall clock. \
                'headers' are Date headers of the pinned tests; null is refused. Foundation reads 30 Feb as 2 Mar, which no server sends.
                """),
            "scripts": .array(scripts.map { name, samples, asks in
                var clock = ServerClock()
                for x in samples { clock.observe(x) }
                return ["name": .string(name), "samples": .array(samples.map(value)), "kept": value(clock.sample), "asks": .array(asks.map { a in
                    ["continuous_ns": .int(a.continuousNs), "boot": .int(a.boot), "wall_ms": .int(a.wallMs), "now_ms": .int(clock.now(continuousNs: a.continuousNs, boot: a.boot, wallMs: a.wallMs)),
                     "server_ms": .int(a.server), "on_the_wall_ms": .int(clock.wallTime(ofServer: a.server, continuousNs: a.continuousNs, boot: a.boot, wallMs: a.wallMs))]
                })]
            }),
            "headers": .array(headers.map { ["header": .string($0), "ms": ServerClock.parseDateHeader($0).map { .int($0) } ?? .null] }),
        ])
    }

    @Test func reactionUses() throws {
        let now: UInt64 = 1_800_000_000, day: UInt64 = 86_400
        func value(_ u: ReactionUses) -> ContractValue { .object(u.times.sorted { $0.key < $1.key }.map { ($0.key, .array($0.value.map { .int($0) })) }) }
        func days(_ emoji: String, _ all: Range<UInt64>) -> [(String, UInt64)] { all.map { (emoji, now - $0 * day) } }
        let mine = ["\u{1F525}", "\u{1F64F}", "\u{1F979}", "\u{1F4AF}", "\u{1FAE0}", "\u{1F440}", "\u{1F389}"], fire = mine[0], thanks = mine[1], question = "\u{2753}", dino = "\u{1F996}"
        let many = (0x1F600...0x1F640).map { String(Character(Unicode.Scalar($0)!)) }
        var sets: [(String, [(String, UInt64)], [UInt64])] = [
            ("nothing", [], [now]), ("one use", [(fire, now)], [now, now + 15 * day, now + 17 * day]), ("two new ones", [(fire, now), (thanks, now - 60)], [now]),
            ("a default that is used stays", days(question, 0..<5) + [(fire, now), (fire, now - day), (thanks, now)], [now]), ("seven used every day", mine.enumerated().flatMap { days($0.element, 0..<UInt64(8 - $0.offset)) }, [now]),
            ("the order they came in", [(fire, now), (thanks, now - 10), (fire, now - day), ("\u{1F44D}", now - 5)], [now]), ("the same, the other way round", [("\u{1F44D}", now - 5), (fire, now - day), (thanks, now - 10), (fire, now)], [now]),
            ("one new", [(dino, now)], [now]), ("a last default used twice, and one new", [(dino, now), (question, now), (question, now - 1)], [now]), ("text is no emoji", [("ok", now), ("", now), ("\u{1F525}\u{1F525}", now)], [now]),
            ("one from the future", [(fire, now + 100)], [now]), ("two that count the same: the later one first", [(fire, now + 50), (dino, now + 100)], [now]), ("twenty of one", (0..<20).map { (fire, $0) }, [now]), ("twenty of one, then many others", (0..<20).map { (fire, $0) } + many.enumerated().map { ($0.element, 100 + UInt64($0.offset)) }, [now, 200]),
        ]
        var dice = PlainContractExportCountdown.Dice(state: 0x5EED)
        for n in 1...12 { sets.append(("walk \(n)", (0..<(3 + dice.next(25))).map { _ in ((FixedChoices.messagesQuickReactions + mine)[dice.next(13)], now - UInt64(dice.next(60)) * day / 2) }, [now, now + 9 * day])) }
        let read: [String] = [
            #"{"\u{1F525}":[5,3],"lol":[1],"\u{1F64F}":"x","\u{1F44D}":[2,"y"]}"#, #"{"\u{1F525}":[true,-5,1.5,99999999999,7]}"#, #"{"\u{1F525}":[87400,87401]}"#, #"{"\u{1F525}":[3.0,3,4]}"#, #"{"\u{1F525}":[]}"#, "{}", "[]",
        ].map { $0.replacingOccurrences(of: #"\u{1F525}"#, with: fire).replacingOccurrences(of: #"\u{1F64F}"#, with: thanks).replacingOccurrences(of: #"\u{1F44D}"#, with: "\u{1F44D}") }
        let pairs: [(ReactionUses, ReactionUses)] = [
            (.init([fire: [1], thanks: [5]]), .init([fire: [2, 1]])), (.init([fire: [2, 1]]), .init([mine[2]: [9]])), (.init([fire: [20, 10], thanks: [5]]), .init([fire: [20, 10], thanks: [5]])), (.init([fire: [30, 20, 10], thanks: [5]]), .init([fire: [20, 10], thanks: [5]])),
            (.init(), .init([fire: [1]])), (.init([fire: Array(0..<8)]), .init([fire: Array(4..<12)])),
        ]
        let row = FixedChoices.messagesQuickReactions
        try Contract.write("messages/reaction-uses.json", [
            "_note": .string("""
                ReactionUses of iOS: seconds since 1970 for each emoji that the person reacted with. 'sets' are noted one after another; 'times' is what is kept, then the row at some times: 'row' of six, 'ranked' best first, and 'menu' the row with so many places. \
                'reads' is the value of the account's record at the time \(1000), 'merges' is two phones' uses put together and the first without the second, 'with_own' the row for a message that has one's own reaction. \
                Android's quick row leaves out an emoji that the phone cannot send (docs/decisions.md); that is not in this file.
                """),
            "rules": [
                "defaults": ContractValue(row), "uses_per_emoji": ContractValue(FixedChoices.messagesReactionUsesPerEmoji), "emoji_kept": ContractValue(FixedChoices.messagesReactionEmojiKept), "half_life_s": .int(UInt64(FixedChoices.messagesReactionHalfLife)),
                "default_weight": ContractValue(FixedChoices.messagesReactionDefaultWeight), "default_step": ContractValue(FixedChoices.messagesReactionDefaultStep), "in_the_menu": ContractValue(FixedChoices.messagesMenuQuickReactions),
            ],
            "sets": .array(sets.map { name, notes, times in
                var uses = ReactionUses()
                for (emoji, at) in notes { uses.note(emoji, at: at) }
                return ["name": .string(name), "notes": .array(notes.map { ["emoji": .string($0.0), "at": .int($0.1)] }), "times": value(uses), "at": .array(times.map { t in
                    let both = uses.quickReactions(now: t)
                    return ["now": .int(t), "row": ContractValue(both.row), "ranked": ContractValue(both.ranked), "menu": .object((1...6).map { ("\($0)", ContractValue(both.menu(fitting: $0))) }), "row_of_five": ContractValue(uses.quickRow(count: 5, now: t))]
                })]
            }),
            "reads": .array(try read.map { text in ["json": .string(text), "times": value(ReactionUses(json: try JSONSerialization.jsonObject(with: Data(text.utf8)), now: 1000))] }),
            "merges": .array(pairs.map { a, b in ["one": value(a), "other": value(b), "merged": value(a.merged(b)), "other_way_round": value(b.merged(a)), "one_without_the_other": value(a.removing(b))] }),
            "with_own": .array([dino, "\u{1F44D}", nil].map { ["mine": ContractValue($0), "row": ContractValue(ReactionUses.row(row, showing: $0))] }),
        ])
    }
}
