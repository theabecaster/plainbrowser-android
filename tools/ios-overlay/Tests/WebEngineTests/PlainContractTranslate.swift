// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
#if canImport(UIKit)
@testable import BrowserCore
import Foundation
import Testing
@testable import WebEngine

/// `browser/translate-fixtures/pages.json`: what Translate Page asks its translator for on a page and what the page shows then, with the
/// pages and the stand-in translator of iOS's own tests, by the pinned scripts in WebKit.
@Suite(.serialized) @MainActor struct PlainContractExportTranslate {
    private typealias S = PlainContractExportTranslate

    /// Every text and every translated attribute of the page, in order, with those of its open shadow roots and frames.
    private static let read = """
        (() => { const out = [];
          const walk = node => {
            if (node.nodeType === 3) { if (node.nodeValue.trim()) out.push(node.nodeValue); return; }
            if (node.nodeType === 1) {
              if (node.localName === 'script' || node.localName === 'style') return;
              for (const name of ['placeholder', 'title', 'alt', 'aria-label', 'value']) if (node.hasAttribute(name)) out.push(node.localName + ' ' + name + '=' + node.getAttribute(name));
              if (node.shadowRoot) walk(node.shadowRoot);
              if (node.localName === 'iframe' && node.contentDocument) walk(node.contentDocument.body);
            }
            for (const child of node.childNodes) walk(child);
          };
          walk(document.body); return out; })()
        """

    private func shown(_ harness: Harness, _ tab: Tab) async throws -> [String] { try await harness.evaluate(S.read, in: tab) as? [String] ?? [] }

    /// Waits until the page and its requests have been the same for a second.
    private func settled(_ harness: Harness, _ tab: Tab, _ translator: FakeTranslator) async throws -> [String] {
        var last: ([String], Int) = ([], -1), quiet = 0
        for _ in 0..<100 {
            let now = (try await shown(harness, tab), translator.units.count)
            quiet = now == last ? quiet + 1 : 0
            if quiet == 10 { return now.0 }
            last = now
            try await Task.sleep(for: .milliseconds(100))
        }
        throw Contract.Failure("the page never settled")
    }

    @Test func write() async throws {
        var pages: [ContractValue] = []
        for path in ["/fr", "/fr-attrs", "/fr-frames", "/fr-hidden", "/en"] {
            let translator = FakeTranslator(), harness = try await Harness(translator: translator, route: TranslationTests.route)
            defer { harness.cleanUp() }
            let tab = harness.pool.makeTab()
            harness.pool.attach(tab, to: harness.container)
            try await harness.load(path, in: tab)
            try await waitUntil("the language of \(path)") { tab.pageLanguage != nil }
            let before = try await settled(harness, tab, translator)
            var after: [String]?, back: [String]?
            if tab.translationTarget != nil {
                tab.translate()
                try await waitUntil("\(path) translated") { tab.translation == .translated }
                after = try await settled(harness, tab, translator)
                tab.showOriginal()
                back = try await settled(harness, tab, translator)
                try Contract.require(back == before, "\(path): Show Original did not bring the page back")
            }
            let html = String(decoding: TranslationTests.route(.init(method: "GET", path: path, headers: [:])).body, as: UTF8.self)
            let units = Set(translator.units).sorted { $0.joined(separator: "\u{0}") < $1.joined(separator: "\u{0}") }
            pages.append(["path": .string(path), "html": .string(html), "language": ContractValue(tab.pageLanguage?.languageCode?.identifier), "offered": .bool(after != nil), "asked": .array(units.map { ContractValue($0) }), "original": ContractValue(before), "translated": after.map { ContractValue($0) } ?? .null])
        }
        try Contract.require(pages.count == 5, "a page is missing")

        // Runs: which are words, and how each goes alone.
        let runs = ["", " ", "a", " Lisez la suite ", "...", "1984", "\u{2014}", "\u{65E5}\u{672C}", "\u{645}\u{631}\u{62D}\u{628}\u{627}", "\u{1F600}", "3 km", "\u{A0}\u{E9}t\u{E9}\n"]
        let units = [["Nous sommes heureux. ", "Lisez la suite", " pour en savoir plus."], [" ", "\u{2014}", " fin "], ["\n\tDeux  mots\n"], ["12", "/", "24"], [], ["a", "b"]]
        var asked: [String] = []
        let alone = try await PageTranslationRuns.eachRunAlone(units) { texts in
            asked = texts
            return texts.map { "EN \($0) " }
        }
        let french = "Nous sommes heureux de vous voir. Lisez la suite pour en savoir plus sur notre ville.", english = "Welcome to our site. We are happy to see you here today, read on."
        let samples = [(french, "en"), (french, ""), (english, "fr"), ("Hi", "de"), ("Hi", ""), ("", ""), ("", "pt-BR"), ("Hi", "zh-Hant-TW"), ("Hi", "x"), ("Hi", "und"), ("Hi", " FR "), ("Hi", "en_US"), ("1234567890 1234567890 1234567890 1234567890 1234567890", "es")]
        try Contract.write("browser/translate-fixtures/pages.json", [
            "_note": "Translate Page on iOS's own test pages, by the pinned scripts in WebKit, with a translator that puts \"EN \" before each run. Path /fr-frames holds the page /fr-frame, which is in frame. asked: the units that the translator got, sorted, each once; the order on the page depends on the screen. original and translated: every text, and every placeholder, title, alt, aria-label and value, in page order, shadow roots and frames included. runs: whether a run is words. alone: units whose runs go to a translator one by one. languages: the recognized language comes from Apple's recognizer for 40 characters and more, so only the outcome for a clear text is to be matched.",
            "frame": .string(String(decoding: TranslationTests.route(.init(method: "GET", path: "/fr-frame", headers: [:])).body, as: UTF8.self)),
            "pages": .array(pages), "runs": .array(runs.map { ["run": .string($0), "words": .bool(PageTranslationRuns.hasLetters($0))] }),
            "alone": ["units": .array(units.map { ContractValue($0) }), "asked": ContractValue(asked), "answered": ContractValue(asked.map { "EN \($0) " }), "units_after": .array(alone.map { ContractValue($0) })],
            "least_sample": ContractValue(PageLanguageRecognizer.minimumSample),
            "languages": .array(samples.map { sample, declared in ["sample": .string(sample), "declared": .string(declared), "language": ContractValue(PageLanguageRecognizer.recognize(sample: sample, declared: declared)?.minimalIdentifier)] }),
        ])
    }
}
#endif
