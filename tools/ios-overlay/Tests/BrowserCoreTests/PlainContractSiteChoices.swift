// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import Testing

/// `browser/page-appearance.json` and `browser/suggestion-policy.json`: what the pinned Swift decides about the look of a site, and about what typed
/// text may be sent for suggestions.
@Suite struct PlainContractExportSiteChoices {
    private static func name(_ appearance: PageAppearance?) -> ContractValue { ContractValue(appearance?.rawValue) }

    private static func choices(_ c: PageAppearanceChoices) -> ContractValue {
        ["default": name(c.defaultAppearance), "sites": .object(c.sites.sorted { $0.key < $1.key }.map { ($0.key, name($0.value)) })]
    }

    /// Every default, with the site's own choice and another site's, and then each thing a person can do.
    private static func appearances() -> [ContractValue] {
        let all: [PageAppearance?] = [nil] + PageAppearance.allCases
        var out: [ContractValue] = []
        for standard in all {
            for own in all {
                var start = PageAppearanceChoices(defaultAppearance: standard, sites: ["other.example": .dark])
                start.sites["site.example"] = own
                var chosen: [ContractValue] = []
                for pick in PageAppearance.allCases {
                    var after = start
                    after.choose(pick, for: "site.example")
                    chosen.append(["pick": name(pick), "after": choices(after), "shows": name(after.appearance(for: "site.example")), "own": .bool(after.hasOwnChoice("site.example"))])
                }
                var everywhere = start
                everywhere.useForAllSites(from: "site.example")
                out.append([
                    "start": choices(start), "shows": name(start.appearance(for: "site.example")), "own": .bool(start.hasOwnChoice("site.example")),
                    "choose": .array(chosen), "for_all_sites": choices(everywhere),
                ])
            }
        }
        return out
    }

    private static let texts = [
        "", "   ", "github.com", "github.com/apple/swift", "github.", "github.c", "www.", "www.goo", "nas.local", "https://example.com/private?token=1",
        "https://x.example/a look at this", "about:config", "mailto:me@example.com", "localhost", "localhost:3000", "intranet/", "intranet?q=1", "wiki/team",
        "nas:8080", "[::1]", "[fe80::1]:80", "192.168.1.1", "192.168.", "10.0.0", "8.8.8.8", "::1", "fe80::1%en0", "localhost/private note", "localhost login",
        "nas:8080 login", "10.0.0.1 router", "::1 admin", "example.com?token=secret note", "example.com#private note", "wiki/team notes",
        "swift", "swift ui", "c++", "define:", "3.14", "v1.2", "how to use github.com", "U.S. election", "caf\u{E9}", "what is 192 168", "github.com down",
        "and/or examples", "AC/DC", "24/7 pharmacy", "1/2 cup in grams", "tcp/ip", "w/o",
        "write to ana@example.com today", "@ana ben@", "ana@example.com\n", "(ana@example.com)", "user:pass@host", "4242-4242-4242-4242", "4242 - 4242 4",
        "+1 555 123 4567", "card 4242 4242 4242 4242 visa", "555\u{2011}123\u{2011}4567", "4242\u{A0}4242\u{A0}4242", "+1 (555) 123-4567", "call (555)123-4567",
        "call 555.123.4567", "\u{664}\u{662}\u{664}\u{662}\u{664}\u{662}\u{664}\u{662}\u{664}", "1,234,567,890", "12\u{2007}345\u{2007}6789", "\u{1D7CF}23456789", "\u{B2}23456789",
        "@name", "who is @name", "@", "a @ b", "@ana @ben", "events 2026-12-30", "war 1939 - 1945", "12345678", "1984 book 1949 author", "10 20 30 40",
        "12345 a 67890", "windows 11 24h2", "2026-12-30 weather 2026-12-31", "iphone 17 (2026)", "python 3.14.2", "ios 27.2.1 (24B8117)", "born 12345. 67890",
        "from 1234...56789", "12345/67890", "12345+67890", "12345_67890",
    ]
    private static let typed = ["ana@example.com", "mail ana@example.com", "user:pass@host", "4242 4242 4242 4242", "555-123-4567", "(555) 123-4567", "call 555.123.4567", "1939-1945 war"]

    @Test func write() throws {
        try Contract.write("browser/page-appearance.json", [
            "_note": "How a website is shown, by the pinned Swift (DarkPagesRules.swift). start: the default for every site and the sites with a choice of their own; site.example is the one on screen. choose: after each pick for that site alone. for_all_sites: after its look was made the default.",
            "cases": .array(Self.appearances()),
        ])
        try Contract.write("browser/suggestion-policy.json", [
            "_note": "Whether typed text may go to the search engine for suggestions, by the pinned Swift (SuggestionPolicy.swift). typed: one character more each time; the answers are for the first 1, 2, 3 ... characters.",
            "texts": .array(Self.texts.map { ["text": .string($0), "may_be_sent": .bool(SuggestionPolicy.allowsRemote($0))] }),
            "typed": .array(Self.typed.map { text in
                ["text": .string(text), "may_be_sent": .array((1 ... text.count).map { .bool(SuggestionPolicy.allowsRemote(String(text.prefix($0)))) })]
            }),
        ])
    }
}
