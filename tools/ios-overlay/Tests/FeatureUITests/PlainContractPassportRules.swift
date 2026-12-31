// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
@testable import FeatureUI
import Foundation
import Messages
import Testing

/// The Passport's plain rules, by the pinned Swift: handles, invite codes, Passport codes, mail addresses, waits and the member number. All in `messages/`.
@MainActor
@Suite struct PlainContractExportPassportRules {
    private func text(_ p: HandleProblem?) -> ContractValue { p.map { .string("\($0)") } ?? .null }

    @Test func handles() throws {
        let typed = [
            "abe", "a.b_c9", "ab", "", " ", "@", "@@Ben", " B e n ", "Ben\n", "a-b", "jos\u{E9}", "JOS\u{C9}", ".abe", "_abe", "abe.", "abe_", "a..be", "..", ".a..b", "12345", "1.2", "1_2", "12a", "@12345", "\u{130}zmir", "\u{212A}elvin", "\u{FF41}be", "a\u{A0}be", "be@n", "\u{1F600}abe",
            String(repeating: "a", count: 20), String(repeating: "a", count: 21), String(repeating: "a", count: 21) + "..", String(repeating: "1", count: 21), "a.", "1", "a\u{301}be",
        ]
        let names: [(String?, String?)] = [
            ("Ana", "Lopez"), ("Jos\u{E9}", nil), ("Al", "Smith"), ("A", nil), (nil, "Lopez"), (nil, nil), ("", ""), ("Bo", ""), ("\u{4E2D}", "\u{6587}"), ("\u{4E2D}", "Wang"), ("Anne-Marie", "X"), ("Alexandria", "Montgomery-Smythe"), ("Al", "Montgomery-Smythe-Longname"), ("Maximiliano Alejandro", nil), ("12", "34"), ("123", nil),
            ("\u{D8}yvind", nil), ("Stra\u{DF}e", nil), ("\u{130}lker", nil), ("O'Neil", "B"),
        ]
        try Contract.write("messages/handles.json", [
            "_note": "Usernames. normalized is what the field makes of typed text, problem the first rule it breaks, and search what Return on Add a Friend's search does: search, nothing, or the problem it explains. reasons: the server's word for a refused one, and the problem shown. suggestions: the username offered for a name.",
            "typed": .array(typed.map { t in
                let h = HandleRules.normalize(t)
                let found: ContractValue = switch HandleRules.searchReturn(t) { case .search(let s): ["search": .string(s)]; case .explain(let p): ["explain": text(p)]; case .nothing: "nothing" }
                return ["typed": .string(t), "normalized": .string(h), "problem": text(HandleRules.problem(h)), "problem_as_typed": text(HandleRules.problem(t)), "search": found]
            }),
            "reasons": .object(["taken", "reserved", "length", "characters", "dots", "digits"].map { r in (r, HandleAvailability.Reason(rawValue: r).map { text(HandleProblem($0)) } ?? .null) }),
            "suggestions": .array(names.map { ["given": ContractValue($0.0), "family": ContractValue($0.1), "suggests": ContractValue(HandleRules.suggestion(givenName: $0.0, familyName: $0.1))] }),
        ])
    }

    @Test func inviteCodes() throws {
        let typed = ["ABCDEFGH1234", "abcd efgh-ilo0", "ABCDEFGHU123", "ABCDEFGH123", "ABCDEFGH12345", "", "ABCD\u{A0}EFGH1234", "ABCD\u{2013}EFGH1234", "abcdefghijkl", "OOOOOOOOOOOO", "\u{FF21}BCDEFGH1234", "\u{DF}BCDEFGH123", "ABCD\nEFGH1234", "- - -", "0123456789AB", "CDEFGHJKMNPQ", "RSTVWXYZ0000"]
        try Contract.write("messages/invite-codes.json", ["_note": "An invite code as typed, and as sent. null: it is no code.", "length": ContractValue(InviteCode.length), "cases": .array(typed.map { ["typed": .string($0), "code": ContractValue(InviteCode.normalize($0))] })])
    }

    @Test func passportCodes() throws {
        let k = "q83vEjRWeJCrze8SNFZ4kA", n = "AAECAwQFBgcICQoLDA0ODw"
        var environments: [ContractValue] = []
        for (name, e) in [("dev", PassportEnvironment.dev), ("prod", .prod)] {
            let web = "https://\(e.webHost)/@", app = "\(e.scheme)://add/", other = (e == .dev ? PassportEnvironment.prod : .dev)
            let raws = [
                web + "abe", web + "abe#k=\(k)", web + "abe#k=\(k)&n=\(n)", web + "abe#n=\(n)", web + "abe#n=\(n)&k=\(k)", web + "abe#k=\(k.dropLast())B", web + "abe#k=\(k.dropLast())", web + "abe#k=\(k)A", web + "abe#k=\(k)&n=\(n.dropLast())", web + "abe#k=\(k)&n=\(n)&x=1", web + "abe#k=\(k)&", web + "abe#", web + "abe##k=\(k)", web + "abe#K=\(k)", web + "abe#k=\(k)&k=\(k)",
                web + "ab%65", web + "abe def", web + "ab\u{E9}", web + "Abe", web + "ab", web + "12345", web, web + "abe/", web + "abe?x=1", web + "abe.", "https://\(e.webHost.uppercased())/@abe", "https://\(e.webHost):443/@abe", "http://\(e.webHost)/@abe", "HTTPS://\(e.webHost)/@abe", "https://\(e.webHost)/abe", " " + web + "abe", web + "abe\n",
                app + "abe", app + "abe#k=\(k)&n=\(n)", "\(e.scheme)://add/@abe", "\(e.scheme):add/abe", "https://\(other.webHost)/@abe", "\(other.scheme)://add/abe", "",
            ]
            let links = [web + "abe#k=\(k)&n=\(n)", web + "abe", app + "abe#k=\(k)", "https://\(e.webHost)/join#abcd-efgh-1234", "\(e.scheme)://join#ABCDEFGH1234", "https://\(e.webHost)/join#ABC", "https://\(e.webHost)/join", "https://\(e.webHost)/join?x#ABCDEFGH1234", "https://\(e.webHost)/", "https://\(other.webHost)/join#ABCDEFGH1234"]
            func value(_ c: PassportCode?) -> ContractValue { c.map { ["handle": .string($0.handle), "k": ContractValue($0.k), "n": ContractValue($0.n)] } ?? .null }
            environments.append([
                "name": .string(name), "web_host": .string(e.webHost), "scheme": .string(e.scheme), "codes": .array(raws.map { ["text": .string($0), "code": value(PassportCode.parse($0, environment: e))] }),
                "links": .array(links.map { l in
                    let to: ContractValue = switch URL(string: l).flatMap({ PassportLink.parse($0, environment: e) }) { case nil: .null; case .add(let c)?: ["add": value(c)]; case .invite(let c)?: ["invite": .string(c)] }
                    return ["link": .string(l), "to": to]
                }),
                "written": .array([PassportCode(handle: "abe"), .init(handle: "abe", k: k), .init(handle: "abe", k: k, n: n), .init(handle: "abe", n: n)].map { ["code": value($0), "text": .string($0.webString(e))] }),
            ])
        }
        try Contract.write("messages/passport-codes.json", ["_note": "The text of a Passport's code. codes: what the scanner reads, null when it refuses. links: what an opened link means; it never brings n. written: the text drawn for a code. k and n are made up.", "environments": .array(environments)])
    }

    @Test func emailRules() throws {
        let typed = [
            "ana@gmial.com", "ana@gmail.com", " Ana@GMAIL.co ", "ana@gmai.com", "ana@gnail.con", "ana@icloud.co", "ana@iclod.com", "ana@hotmial.com", "ana@yaho.com", "ana@aol.co", "ana@uol.com", "ana@aol.cm", "ana@me.co", "ana@me.cm", "ana@mac.co", "ana@mail.com", "ana@msn.co", "ana@gmx.co", "ana@gmx.net", "ana@live.co", "ana@lvie.com", "ana@example.com",
            "ana@outlok.com", "ana@protonmial.com", "ana@proton.mee", "ana@fastmail.co", "ana@a.b", "ana", "ana@", "@gmail.com", "a@b@gmial.com", "", "ana lopez@gmial.com", "ana@gmial.com.", "ana@.com", "ana@com", "ana@\u{E9}xample.com", "ana@gmail..com", "a@b.c", "ana@liive.con",
        ]
        try Contract.write("messages/email-rules.json", [
            "_note": "Mail addresses as typed. suggests: the address asked about (\"Did you mean\"), null for none. looks_like_email: whether Send Code is offered.",
            "common_domains": ContractValue(EmailRules.commonDomains), "other_real_domains": ContractValue(EmailRules.otherRealDomains.sorted()),
            "cases": .array(typed.map { ["typed": .string($0), "suggests": ContractValue(EmailRules.suggestion(for: $0)), "looks_like_email": .bool(PassportFlow.looksLikeEmail($0))] }),
            "distances": .array([("", ""), ("a", ""), ("", "ab"), ("ab", "ba"), ("abc", "ca"), ("gmail.com", "gmial.com"), ("kitten", "sitting")].map { ["a": .string($0.0), "b": .string($0.1), "distance": ContractValue(EmailRules.distance($0.0, $0.1))] }),
        ])
    }

    @Test func wording() throws {
        let seconds: [Double] = [-5, 0, 0.5, 1, 59, 60, 60.5, 61, 120, 121, 3_540, 3_541, 3_599, 3_600, 3_601, 5_400, 7_200, 7_201, 86_400, 90_000]
        let limits: [(String, MessagesLimit)] = [("reports", .reports), ("requests", .requests), ("groups", .groups), ("group_adds", .groupAdds), ("lookups", .lookups)]
        try Contract.write("messages/limit-wording.json", [
            "_note": "What the wait of a 429 answer reads as, in English. seconds is retry_after_s.",
            "when": .array(seconds.map { ["seconds": .string("\($0)"), "text": .string(MessagesLimit.when($0))] }), "messages": .object(limits.map { ($0.0, .string($0.1.message(retryAfter: 600))) }),
        ])
        try Contract.write("messages/card-text.json", [
            "_note": "The member number on the Passport card, in English.",
            "numbers": .array([0, 1, 42, 4_213, 99_999, 100_000, 999_999, 1_000_000, 12_345_678].map { ["number": ContractValue($0), "text": .string(PassportCardText.number($0))] }),
        ])
    }
}
