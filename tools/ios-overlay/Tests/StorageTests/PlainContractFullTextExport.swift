// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import Foundation
@testable import Storage
import Testing

/// `storage/fts-normalization.json`: what a typed text finds in history, through Plain's own schema and query.
@Suite struct PlainContractExportFullText {
    @Test func normalization() async throws {
        let pages = [
            ("https://github.com/apple/swift-testing", "Swift Testing"), ("https://www.swift.org/documentation/", "Documentation"),
            ("https://news.example/", "Caf\u{E9} culture"), ("https://decomposed.example/", "Cafe\u{301} noir"),
            ("https://spanish.example/", "El Ni\u{F1}o y la ping\u{FC}ina"), ("https://stroke.example/", "\u{141}\u{F3}d\u{17A} \u{D8}re"),
            ("https://vietnam.example/", "Ph\u{1EDF} H\u{E0} N\u{1ED9}i"), ("https://german.example/", "Stra\u{DF}e"), ("https://greek.example/", "\u{391}\u{3B8}\u{3AE}\u{3BD}\u{3B1}"),
            ("https://turkish.example/", "\u{130}stanbul"), ("https://japanese.example/", "\u{4ECA}\u{65E5}\u{306F}\u{6674}\u{308C}"), ("https://signs.example/a%20b", "50% off_now, C++"),
        ]
        let queries = [
            "swi", "swift doc", "git", "cafe", "CAF\u{C9} cul", "cafe\u{301}", "caf\u{E9} noir", "nino", "ni\u{F1}o", "pinguina", "lodz", "\u{142}\u{F3}d\u{17A}", "\u{F8}re", "ore",
            "pho ha noi", "ph\u{1EDF}", "strasse", "stra\u{DF}e", "\u{3B1}\u{3B8}\u{3B7}\u{3BD}\u{3B1}", "istanbul", "\u{130}stanbul", "\u{4ECA}\u{65E5}", "\u{6674}\u{308C}", "50% off", "off_now", "c++", "a b",
            "www", "https", "zzz", "", "  ", "\"*:(", "s", "G", "c", "/", "https://www.swift.org/doc", "HTTP://github.com/apple", "AND", "swift OR git", "swift*", "-swift",
        ]
        let database = try AppDatabase.inMemory()
        let start = Date(timeIntervalSince1970: 1_800_000_000)
        try await database.apply(pages.map { .visit(HistoryVisit(url: URL(string: $0.0)!, title: $0.1, visitedAt: start)) })
        var rows: [ContractValue] = []
        for query in queries {
            let found = try await database.searchHistory(query, limit: 50).map(\.url.absoluteString)
            rows.append(["typed": .string(query), "finds": ContractValue(found.sorted())])
        }
        try Contract.write("storage/fts-normalization.json", [
            "_note": "What a typed text finds in history: SQLite's full-text index (unicode61, remove_diacritics 2) through the pinned schema and query. Written by the pinned Swift. Every page has one visit at the same moment. finds is sorted by address and says nothing about the order on screen.",
            "visited_at": 1_800_000_000,
            "pages": .array(pages.map { ["url": .string($0.0), "title": .string($0.1), "address": .string(HistoryPlace.searchableAddress(URL(string: $0.0)!))] }),
            "searches": .array(rows),
        ])
    }
}
