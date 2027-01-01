// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
@testable import FeatureUI
import Foundation
import Testing

/// `browser/default-browser-asks.json`: when the reminder to make Plain the default browser may show, by the pinned Swift.
@Suite struct PlainContractExportDefaultAsks {
    private enum Step { case seen(Double), end(Double), settle(Double) }

    private static let zone = "America/New_York"
    /// Seconds since 1970, in whole numbers: no day of these cases begins between two.
    private static func s(_ date: Date?) -> ContractValue { date.map { ContractValue(Int($0.timeIntervalSince1970)) } ?? .null }

    /// Days and parts of a day after the start.
    private static let cases: [(String, [Step])] = [
        ("never seen", [.settle(0), .settle(40)]),
        ("closed, and then each month", [.seen(0.1), .end(0.1), .settle(13.9), .settle(14.5), .seen(14.5), .end(14.6), .settle(44), .settle(45), .end(45), .settle(76)]),
        ("closed in two windows", [.seen(0.1), .end(0.1), .end(0.1001), .end(3)]),
        ("seen on three days and passed over", [.seen(0.1), .seen(0.2), .seen(1.1), .settle(1.5), .seen(4.1), .settle(4.3), .settle(5.1), .seen(5.2), .settle(19)]),
        ("the last day is long ago", [.seen(0.1), .seen(1.1), .seen(2.1), .settle(90)]),
        ("a look while it waits counts nothing", [.seen(0.1), .end(0.1), .seen(2), .settle(2)]),
        ("the clock was set back after an end", [.seen(300), .end(300), .settle(10), .settle(24.5)]),
        ("the clock was set back after a look", [.seen(300), .settle(10), .seen(10.1), .seen(11.1), .settle(12.2)]),
        ("just before midnight and just after", [.seen(0.62), .seen(0.63), .settle(0.64)]),
    ]

    private static func run(_ steps: [Step], from start: Date, _ calendar: Calendar) -> [ContractValue] {
        var asks = DefaultBrowserAsks()
        return steps.map { step in
            let name: String, now: Date
            func at(_ days: Double) -> Date { Date(timeIntervalSince1970: (start.timeIntervalSince1970 + days * 86_400).rounded()) }
            switch step {
            case .seen(let days): (name, now) = ("seen", at(days)); asks.noteSeen(now: now, calendar: calendar)
            case .end(let days): (name, now) = ("end", at(days)); asks.end(at: now, calendar: calendar)
            case .settle(let days): (name, now) = ("settle", at(days)); asks.settle(now: now, calendar: calendar)
            }
            return [
                "does": .string(name), "now": s(now), "ended": ContractValue(asks.ended), "not_before": s(asks.notBefore), "days_seen": ContractValue(asks.daysSeen),
                "seen_at": s(asks.seenAt), "may_show": .bool(asks.mayShow(now: now)),
            ]
        }
    }

    @Test func write() throws {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = try #require(TimeZone(identifier: Self.zone))
        // 9:00 in the morning, before a change to summer time and before one back.
        let starts = [Date(timeIntervalSince1970: 1_772_287_200), Date(timeIntervalSince1970: 1_792_846_800)]
        try Contract.write("browser/default-browser-asks.json", [
            "_note": "The reminder to make Plain the default browser, by the pinned Swift (DefaultBrowserAsks.swift). Each case begins with nothing kept; after each step stands what is kept then. Times are seconds since 1970, days are those of the zone.",
            "zone": .string(Self.zone),
            "cases": .array(starts.flatMap { start in
                Self.cases.map { name, steps in ["name": .string(name), "start": Self.s(start), "steps": .array(Self.run(steps, from: start, calendar))] }
            }),
        ])
    }
}
