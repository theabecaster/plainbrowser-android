// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
@testable import BrowserCore
import Foundation
import Testing

/// `storage/host-correction.json`: HostCorrection, a typed address whose site can't be found.
@Suite struct PlainContractExportHostCorrection {
    static func word(_ c: HostCorrection.Confidence) -> ContractValue { c == .go ? "go" : "suggest" }
    static func word(_ r: HostCorrection.Reason) -> ContractValue {
        switch r {
        case .ending: "ending"
        case .visited: "visited"
        case .wellKnown: "wellKnown"
        }
    }

    static func describe(_ found: [HostCorrection.Candidate]) -> ContractValue {
        .array(found.map { ["host": .string($0.host), "confidence": word($0.confidence), "reason": word($0.reason)] })
    }

    static func describe(_ outcome: HostCorrection.Outcome) -> ContractValue {
        switch outcome {
        case .go(let host): ["go": .string(host)]
        case .suggest(let hosts): ["suggest": ContractValue(hosts)]
        case .search: "search"
        case .showError: "showError"
        }
    }

    @Test func hostCorrection() throws {
        let typed: [(String, [String])] = [
            "developer.apple.clm", "example.con", "example.cmo", "example.ocm", "example.comm", "mozilla.ogr", "example.nte", "www.example.xom",
            "developer.apple.co", "shop.example.cm", "www.applecom", "www.intercom", "a.b.example.clm", "login.secure-bank.con", "xn--80ak6aa92e.ogr",
            "developer.aple.com", "wikipeida.org", "paypai.com", "gooogle.com", "arnazon.com", "faceb00k.com", "rnicrosoft.com", "githb.com",
            "EXAMPLE.CON", "example.com", "x.con", "a..con", "-a.con",
        ].map { ($0, []) } + [
            ("githb.com", ["github.com", "news.ycombinator.com"]), ("news.ycombniator.com", ["github.com", "news.ycombinator.com"]),
            ("www.githbu.com", ["www.github.com"]), ("custmer.com", ["www.customer.com"]), ("gthb.com", ["github.com", "news.ycombinator.com"]),
            ("bbb.com", ["bbc.com"]), ("example.cpm", ["example.cm"]), ("github.con", ["github.com"]), ("plaim.com", ["plain.com", "plaid.com"]),
        ]
        let addresses = [
            "https://developer.apple.clm/documentation", "http://example.com", "http://192.168.0.10", "http://localhost:8080", "https://example.com:8443",
            "http://printer.local", "http://router.lan", "https://box.example.ts.net", "http://intranet", "about:blank", "ftp://example.com", "http://build.team/",
            "http://build.team1/", "https://user:word@example.com/", "https://plaintest-zqxv.com", "https://example.co.uk", "https://example.com./",
            "https://a_b.com", "https://-a.com", "https://caf\u{E9}.com",
        ]
        let edits = [
            ("github", "githb"), ("github", "gihtub"), ("github", "githubb"), ("github", "gitxub"), ("a", ""), ("", ""), ("github", "github"),
            ("github", "gthb"), ("github", "hitgub"), ("abcd", "badc"),
        ]
        var outcomes: [ContractValue] = []
        func outcome(_ candidates: [HostCorrection.Candidate], _ resolving: [String], publicName: Bool = true) {
            outcomes.append([
                "candidates": Self.describe(candidates), "resolving": ContractValue(resolving), "is_public_name": .bool(publicName),
                "outcome": Self.describe(HostCorrection.outcome(for: candidates, resolving: Set(resolving), isPublicName: publicName)),
            ])
        }
        typealias C = HostCorrection.Candidate
        let sure = C(host: "developer.apple.com", confidence: .go, reason: .ending), offered = C(host: "developer.apple.com", confidence: .suggest, reason: .ending)
        let second = C(host: "developer.apple.co.uk", confidence: .suggest, reason: .wellKnown)
        let many = (1...5).map { C(host: "site\($0).com", confidence: .suggest, reason: .wellKnown) }
        outcome([sure], [sure.host])
        outcome([sure], [])
        outcome([offered], [offered.host])
        outcome([sure, second], [sure.host, second.host])
        outcome([sure, second], [sure.host])
        outcome([sure, second], [second.host])
        outcome([], [])
        outcome([sure], [sure.host], publicName: false)
        outcome(many, many.map(\.host))

        try Contract.write("storage/host-correction.json", [
            "_note": "An address whose site can't be found (HostCorrection.swift). Written by the pinned Swift. known is the person's visited and saved hosts. The lists it reads (known sites, endings) are in generated/fixed-choices.json.",
            "candidates": .array(typed.map { host, known in
                ["typed": .string(host), "known": ContractValue(known), "candidates": Self.describe(HostCorrection.candidates(for: host, known: Set(known)))]
            }),
            "outcomes": .array(outcomes),
            "public_names": .array(try addresses.map {
                guard let url = URL(string: $0) else { throw Contract.Failure("\($0) is no URL") }
                return ["url": .string($0), "public": .bool(HostCorrection.isPublicName(url))]
            }),
            "one_edit": .array(edits.map { ["a": .string($0.0), "b": .string($0.1), "one_edit": .bool(HostCorrection.isOneEdit($0.0, $0.1))] }),
        ])
    }
}
