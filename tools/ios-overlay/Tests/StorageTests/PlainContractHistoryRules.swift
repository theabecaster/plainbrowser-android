// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import Foundation
import PlainSQLite
@testable import Storage
import Testing

/// `storage/frecency.json` and `storage/search-normalization.json`, by the pinned Swift.
@Suite struct PlainContractExportHistoryRules {
    private func text(_ d: Double) -> String { "\(d)" }

    @Test func frecency() async throws {
        let base = Date(timeIntervalSinceReferenceDate: 800_000_000), day = 86_400.0
        let runs: [(String, [(Double, VisitKind)])] = [
            ("one link", [(0, .link)]), ("one typed", [(0, .typed)]), ("two at once", [(0, .link), (0, .link)]), ("a half-life apart", [(0, .link), (30 * day, .link)]),
            ("typed, then links", [(0, .typed), (60, .link), (day, .link)]), ("out of order", [(day, .link), (0, .typed)]), ("a year apart", [(0, .link), (365 * day, .link)]), ("before 2001", [(-900_000_000, .link)]),
        ]
        let cases: [ContractValue] = runs.map { name, visits in
            var key: Double?, rows: [ContractValue] = []
            for (after, kind) in visits {
                let at = base.addingTimeInterval(after)
                key = Frecency.adding(visitAt: at, weight: kind.weight, to: key)
                rows.append(["at": .string(text(at.timeIntervalSinceReferenceDate)), "kind": .string("\(kind)"), "key": .string(text(key!)), "score_30_days_after_base": .string(text(Frecency.score(key: key!, now: base.addingTimeInterval(30 * day))))])
            }
            return ["name": .string(name), "visits": .array(rows)]
        }
        let keys = [0, 1, -1, 230.5, 230.5 + 1 / 67_108_864.0, 230.5 + 0.4 / 67_108_864.0, -230.123_456_789, 4_096, 5_000, -5_000, 1e-9, -1e-9]
        let database = try AppDatabase.inMemory()
        let orders: [ContractValue] = try await database.writer.read { db in
            try keys.map { key in
                let order = try Int64.fetchOne(db, sql: "SELECT \(HistorySearchIndex.base("?"))", arguments: [key]) ?? 0
                return ["key": .string("\(key)"), "order": .string("\(order)"), "quantum_end": .string("\(HistorySearchIndex.quantumEnd(order))")]
            }
        }
        // Pages in one store: two of the same moment, one that comes back, typed ones, and an old one last.
        let store = try AppDatabase.inMemory()
        let steps: [(String, Double, VisitKind)] = [("a", 0, .link), ("b", 0, .link), ("c", 0, .typed), ("a", 1, .link), ("d", 1, .link), ("e", 1, .link), ("b", 40, .typed), ("f", -400, .link), ("a", 40, .link), ("a", 40, .link), ("g", 40.5, .link)]
        var places: [ContractValue] = []
        for (page, days, kind) in steps {
            let at = base.timeIntervalSinceReferenceDate + days * day
            try await store.apply([.visit(HistoryVisit(url: URL(string: "https://\(page).example/")!, title: page, visitedAt: Date(timeIntervalSinceReferenceDate: at), kind: kind))])
            let rows = try await store.writer.read { db in try Row.fetchAll(db, sql: "SELECT title, frecency, searchOrder FROM historyPlace ORDER BY searchOrder").map { row in (row["title"] as String, row["frecency"] as Double, row["searchOrder"] as Int) } }
            try Contract.require(!rows.isEmpty, "no page is stored")
            places.append(["visit": .string(page), "at": .string("\(Int(at))"), "kind": ContractValue(kind.rawValue), "pages": .array(rows.map { ["page": .string($0.0), "key": ContractValue($0.1), "search_order": .string("\($0.2)")] })])
        }
        try Contract.write("storage/frecency.json", [
            "_note": "Frecency keys and the search order made of them. Times are seconds since 2001-01-01 UTC. Doubles are texts that read back to the same Double; exp and log may differ in the last places between platforms, so compare keys and scores to a relative 1e-12. order is exact: the first place of the key's quantum, as SQLite works it out. 'stores' is one history, visit by visit: its pages in the order of their search_order, which is exact too.",
            "half_life_seconds": .string(text(FixedChoices.frecencyHalfLife)), "weights": ["link": .string(text(VisitKind.link.weight)), "typed": .string(text(VisitKind.typed.weight))],
            "key_limit": .string(text(HistorySearchIndex.keyLimit)), "quantum_scale": .string(text(HistorySearchIndex.quantumScale)), "slots": .string("\(HistorySearchIndex.slots)"), "cases": .array(cases), "orders": .array(orders), "stores": .array(places),
        ])
    }

    @Test func normalization() async throws {
        let addresses = [
            "https://example.com/", "http://www.example.com", "HTTPS://WWW.Example.com/A/", "https://www.www.example/", "https://example.com/a#part", "https://example.com/#", "https://example.com///", "https://example.com/?q=a%20b&c=%26",
            "https://example.com/%zz", "https://example.com/%FF", "https://example.com/caf%C3%A9", "https://xn--bcher-kva.example/", "https://example.com:8080/", "https://user@example.com/", "about:blank", "file:///a/b", "https://www.", "https://example.com/https://other.example/", "https://github.com/apple/swift", "https://my-site.example/",
        ]
        let leads = ["github.com/apple", "my-site.example", "-_x.y", "...", "\u{E9}t\u{E9}.example", "\u{E9}.\u{E8}", "", "abc", "a b.c", "\u{4ECA}\u{65E5}", "9.x", "\"q\".z", "e\u{301}a.b"]
        let database = try AppDatabase.inMemory()
        let rows: [ContractValue] = try await database.writer.read { db in
            try leads.map { typed in
                let own = HistorySearchIndex.lead(ofText: typed)
                return ["text": .string(typed), "sql_lead": ContractValue(try String.fetchOne(db, sql: "SELECT \(HistorySearchIndex.lead("?1"))", arguments: [typed])), "typed_lead": .string(own.lead), "typed_is_whole": .bool(own.isWhole)]
            }
        }
        try Contract.write("storage/search-normalization.json", [
            "_note": "The address of a page as history search stores it, and the first word (lead) of an address: sql_lead as the index cuts it, typed_lead as typed text is cut.",
            "addresses": .array(try addresses.map { a in
                guard let url = URL(string: a) else { throw Contract.Failure("no URL: \(a)") }
                return ["url": .string(url.absoluteString), "searchable": .string(HistoryPlace.searchableAddress(url))]
            }), "leads": .array(rows),
        ])
    }
}
