// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
#if os(macOS)
@testable import BrowserCore
import Foundation
@testable import Intelligence
import Testing

/// `browser/summary-fixtures/`: Browse for Me and Summarize Page without their model: what is read, what is asked, and how the answer is read.
@MainActor @Suite struct PlainContractExportSummaries {
    private typealias S = PlainContractExportSummaries

    // MARK: Which pages are read, and how much of each

    @Test func browse() throws {
        let queries = ["best e bikes", "caf\u{E9} & bar", "a+b=c?", "\u{65E5}\u{672C}", "100%"], engines = SearchEngine.catalog
        let pages: [ContractValue] = engines.flatMap { engine in
            queries.map { q in
                ["engine": .string(engine.id), "search": .string(q), "pages": .array(BrowseForMe.resultsPages(for: q, engine: engine).map { ["name": .string($0.engineName), "url": .string($0.url.absoluteString), "links": .string($0.recipe.links), "ads": .string($0.recipe.ads), "javascript": .bool($0.needsJavaScript), "own_hosts": ContractValue($0.engineHosts)] })]
            }
        }
        let bing = "https://www.bing.com/ck/a?!&&p=1&u=a1" + Data("https://example.com/a?b=c".utf8).base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "") + "&ntb=1"
        let addresses = [
            "https://example.com/a", "https://duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fa%3Fb%3Dc&rut=1", "https://duckduckgo.com/l/?rut=1", "https://duckduckgo.com/y.js?ad_domain=example.com", "https://www.google.com/url?q=https://example.com/a&sa=U", "https://www.google.co.uk/url?url=https://example.com/b", "https://www.google.com/url?sa=U", "https://www.google.com/aclk?x=1", bing, "https://www.bing.com/ck/a?u=a2aaaa", "https://www.bing.com/ck/a?u=a1***", "https://www.bing.com/aclick?ld=1",
            "https://ad.doubleclick.net/x", "https://www.googleadservices.com/pagead/aclk", "https://notduckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com", "ftp://example.com/a", "mailto:a@example.com",
        ]
        let unwrapped: [ContractValue] = addresses.map { a in
            let url = URL(string: a)!, to = BrowseForMe.unwrap(url)
            return ["url": .string(a), "goes_to": ContractValue(to?.absoluteString), "ad": .bool(BrowseForMe.isAdRedirect(url))]
        }
        func link(_ href: String, _ title: String = "T", ad: Bool = false) -> BrowseForMe.Link { BrowseForMe.Link(href: href, title: title, isAd: ad) }
        let many = (1...20).map { link("https://site\($0).example/a", "Site \($0)") }
        let skipped = FixedChoices.browseSkippedSites.sorted()
        let lists: [(String, [BrowseForMe.Link], [String])] = [
            ("nothing", [], ["duckduckgo.com"]), ("one page of each site", [link("https://www.example.com/a", "A"), link("https://example.com/b", "B"), link("https://blog.example.com/c", "C"), link("https://EXAMPLE.com/d", "D")], []), ("ads", [link("https://shop.example/a", "Ad", ad: true), link("https://duckduckgo.com/y.js?x=1", "Ad"), link("https://www.bing.com/aclick?x=1", "Ad"), link("https://example.com/a", "A")], ["duckduckgo.com"]),
            ("the engine's own", [link("https://duckduckgo.com/about", "About"), link("https://help.duckduckgo.com/", "Help"), link("https://example.com/", "A")], ["duckduckgo.com"]), ("redirects", [link("https://duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fa", "A"), link(bing, "B")], ["duckduckgo.com", "bing.com"]), ("titles", [link("https://a.example/", "  Two\n  words "), link("https://www.b.example/", " ")], []),
            ("no addresses", [link("", "A"), link("javascript:void(0)", "B"), link("/a", "C"), link("https://", "D"), link("http://plain.example/", "E")], []), ("sites without text", skipped.map { link("https://www.\($0)/x", $0) } + [link("https://example.com/", "A")], []), ("more than are kept", many, []),
        ]
        let results: [ContractValue] = lists.map { name, links, hosts in
            let found = BrowseForMe.organicResults(links, engineHosts: hosts)
            return ["name": .string(name), "own_hosts": ContractValue(hosts), "links": .array(links.map { ["href": .string($0.href), "title": .string($0.title), "ad": .bool($0.isAd)] }), "results": .array(found.map { ["url": .string($0.url.absoluteString), "title": .string($0.title), "site": .string(BrowseForMe.siteName($0.url))] })]
        }
        // Texts and their room.
        func text(_ paragraphs: Int, _ sentences: Int) -> String { (1...paragraphs).map { p in (1...sentences).map { "Paragraph \(p) says \($0)." }.joined(separator: " ") }.joined(separator: "\n\n") }
        let short = "Short.", middle = text(3, 4), long = text(12, 5), word = String(repeating: "a", count: 300), family = String(repeating: "\u{1F468}\u{200D}\u{1F469}\u{200D}\u{1F467}", count: 60)
        let fits: [([String], Int)] = [([], 100), ([short], 100), ([short, middle], 200), ([middle, long], 400), ([short, middle, long], 600), ([long, long, long], 301), ([middle, middle], 0), ([word, middle], 250), ([family], 40), ([middle], middle.count), ([middle], middle.count - 1), ([middle, short], 1)]
        let condensed: [(String, Int)] = [(short, 100), (long, long.count), (long, 900), (long, 400), (long, 150), (word, 100), ("One.\n\n\n\nTwo.\n\n  \n\nThree is a longer one. It goes on.\n\nFour.", 40), (family + "\n\n" + long, 500)]
        try Contract.write("browser/summary-fixtures/browse.json", [
            "_note": "Browse for Me's rules without a web view or a model, by the pinned BrowseForMe: the results pages to read and what to look for on them, which links are results, and how the texts are cut to the room there is. Lengths count characters as people see them (grapheme clusters). fit: a room shared by several texts; condense: one long page.",
            "sources": ContractValue(FixedChoices.browseSources), "most_results": ContractValue(FixedChoices.browseCandidates), "least_text": ContractValue(FixedChoices.browseMinimumText), "skipped_sites": ContractValue(skipped),
            "results_pages": .array(pages), "links": .array(unwrapped), "results": .array(results),
            "room": .array([0, 1_024, 4_096, 8_192, 32_768].map { ["context_tokens": ContractValue($0), "characters": ContractValue(BrowseForMe.sourceCharacters(contextTokens: $0))] }),
            "fit": .array(fits.map { ["texts": ContractValue($0.0), "room": ContractValue($0.1), "cut": ContractValue(BrowseForMe.fit($0.0, budget: $0.1))] }),
            "condense": .array(condensed.map { ["text": .string($0.0), "room": ContractValue($0.1), "cut": .string(BrowseForMe.condense($0.0, limit: $0.1))] }),
        ])
    }

    // MARK: How the answer is read

    private static func json(_ d: SummaryDraft) -> ContractValue {
        .array(d.sections.map { ["heading": .string($0.heading), "points": .array($0.points.map { ["text": .string($0.text), "sources": .array($0.sources.map { ContractValue($0) })] })] })
    }

    @Test func answers() throws {
        let mark = FixedChoices.summaryDeclineMark, good = "## Range\n- Goes 60 km [1]\n- Less in winter [2, 3].\n\n## Price\n- From 900 euros [1][3]"
        let given: [(String, Int)] = [
            (good, 3), (good, 2), (good, 0), ("", 3), ("\n\n", 3), ("## Range", 3), ("## **Range**\n- - Goes 60 km", 3), ("**Range**\n* Goes 60 km\n**Price:**\n\u{2022} 900", 3), ("__Range__\n1. One\n2) Two\n12. Twelve\n123. Not a bullet", 3), ("**Range:** goes 60 km\n**Price:** 900", 3), ("Here is a summary.\n\n## Range\n- Goes 60 km", 3), ("Plain words in one paragraph\nover two lines.\n\nAnd another [1].", 3),
            ("- A point\n  that wraps\n- The next", 3), ("- A point\n\nLoose words", 3), ("## Range\nLoose words\n- A point", 3), ("- In [2026] it rose [1]", 3), ("- Zero [0, 1] and four [4]", 3), ("- Both [1; 2] , then .", 3), ("- Still being written [1", 3), ("- Still being written [1, ", 3), ("- A list [a] stays", 3), ("- **Bold** and __under__ words", 3), ("- ", 3), ("-", 3), ("- **", 3), ("-no space", 3), ("\u{2013} A dash\n\u{2014} A long dash", 3),
            (mark, 3), ("- " + mark, 3), ("## " + mark, 3), ("**" + mark.lowercased() + "**.", 3), ("## Range\n- Goes 60 km\n" + mark, 3), ("- It says " + mark + " in words", 3), (String(mark.prefix(5)), 3), ("## Range\n- Goes 60 km\n" + String(mark.prefix(3)), 3), ("## A\n\n## B\n", 3), ("- [1]", 3), ("- [1][1][2]", 3), ("- [3] first, then [1]", 3), ("\t- Tabs\t", 3), ("- A\r\n- B", 3),
            ((1...12).map { "## Section \($0)\n" + (1...12).map { "- Point \($0)" }.joined(separator: "\n") }.joined(separator: "\n"), 0), ((1...12).map { "Paragraph \($0)." }.joined(separator: "\n\n"), 0),
        ]
        let out: [ContractValue] = given.map { text, sources in
            let draft = SummaryText.draft(from: text, citing: sources), ending = SummaryText.ending(of: text, citing: sources)
            let end: ContractValue = switch ending {
            case .summary(let d): ["is": "a summary", "sections": S.json(d), "shown": S.json(d.cleaned(sourceCount: sources, cites: sources > 0))]
            case .declined: ["is": "declined"]
            case .empty: ["is": "empty"]
            }
            return ["text": .string(text), "sources": ContractValue(sources), "while_written": S.json(draft), "in_the_end": end]
        }
        try Contract.write("browser/summary-fixtures/answers.json", [
            "_note": "How a model's text becomes a summary, by the pinned SummaryText. sources: how many a search's answer may cite; 0 for one page's summary, which cites none. while_written: the text taken as unfinished; in_the_end: as finished. shown: what reaches the screen (citations in order, each once).",
            "decline_mark": .string(mark), "most_sections": ContractValue(FixedChoices.summaryMaxSections), "most_points": ContractValue(FixedChoices.summaryMaxPoints), "answers": .array(out),
        ])
    }

    // MARK: What the model is asked

    @Test func prompts() throws {
        let page = SummaryRequest(subject: .page(title: "A page", url: URL(string: "https://www.example.com/a")!), sources: [SourceText(number: 1, title: "A page", site: "example.com", text: "Words.\n\nMore words.")])
        let search = SummaryRequest(subject: .search("best e bikes"), sources: [SourceText(number: 1, title: "One", site: "one.example", text: "First."), SourceText(number: 2, title: "Two", site: "two.example", text: "Second. >>> <<<")])
        var single = search
        single.sources.removeLast()
        let errors: [(String, SummaryModelError)] = [("declined", .declined), ("unsupportedLanguage", .unsupportedLanguage), ("contextExceeded", .contextExceeded), ("unavailable", .unavailable), ("busy", .busy), ("timedOut", .timedOut), ("interrupted", .interrupted), ("failed", .failed)]
        try Contract.write("browser/summary-fixtures/prompts.json", [
            "_note": "The words that iOS gives to Apple's model, from the pinned prompts. Android's model may need words of its own; the layout asked for is the one that answers.json reads. A page's text is only in the prompt, never in the instructions. failures: what the screen says for each way a model fails (the first try's second chance is not shown here).",
            "instructions": ["search": .string(SummaryPrompt.instructions(.browse)), "page": .string(SummaryPrompt.instructions(.page))],
            "prompts": .array([page, search, single].map { ["prompt": .string(SummaryPrompt.prompt($0)), "opening": .string(SummaryPrompt.prefix($0.subject))] }),
            "short_title": ["instructions": .string(ShortTitlePrompt.instructions), "prompt": .string(ShortTitlePrompt.prompt(title: "A page", host: "www.example.com")), "prompt_without_a_site": .string(ShortTitlePrompt.prompt(title: "A page", host: nil))],
            "countdown": ["instructions": .string(CountdownShortenPrompt.instructions(maxCharacters: 40)), "prompt": .string(CountdownShortenPrompt.prompt("I'm on"))],
            "failures": .array(errors.map { name, e in
                let failure = SummaryRun.failure(for: e)
                return ["model": .string(name), "screen": .string("\(failure)"), "keeps_written_points": .bool(failure.keepsWrittenPoints)]
            }),
        ])
    }
}
#endif
