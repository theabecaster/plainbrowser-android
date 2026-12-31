@testable import ContentBlocking
import Foundation
import Testing

/// contract/web-scripts/cookie-banners.json and its files: rows 28 to 31.
@MainActor @Suite struct PlainContractExportCookieScripts {
    @Test func write() async throws {
        let scripts = ContractScripts(), world = "PlainCookieBanners", source = "ContentBlocking/CookieBanners.swift"
        try scripts.page(28, "cookie-probe", CookieBanners.probe, world: world, handler: CookieBanners.handlerName)
        try scripts.evaluate(28, "cookie-unhide", ContractScripts.inline("globalThis.__plainCookieUnhide && globalThis.__plainCookieUnhide(); 0", in: source),
                             world: world, answer: false)
        try scripts.page(29, "cookie-frame", CookieBanners.frameScript, world: world, handler: CookieBanners.handlerName)
        let wrapper = try ContractScripts.inline(#"(() => { try { return !!(\(code)); } catch (e) { return false; } })()"#, in: source)
        try scripts.evaluate(31, "cookie-eval", wrapper.replacingOccurrences(of: #"\(code)"#, with: "{{code}}"), world: "page", answer: true, frame: "asking")
        // The bundle as the app reads it, not the file: `resources` is what startEngine and a targeted frame evaluate.
        let banners = CookieBanners()
        await banners.prepare()
        let loaded = Mirror(reflecting: banners).children.first { $0.label == "resources" }?.value as? CookieBanners.Resources
        guard let engine = loaded?.engine else { throw Contract.Failure("no engine is loaded") }
        for frame in ["main", "asking"] { scripts.again(30, "../blocklists/autoconsent.js", engine, world: world, frame: frame, answer: false) }
        try scripts.finish("cookie-banners.json", note: """
            The cookie banner scripts, as the pinned Swift gives them to WebKit. 'row' is the row in the table of docs/plan/02, 3.7. \
            Row 30, autoconsent.js, is the app's own file, with Plain's bridge in it: contract/blocklists/autoconsent.js, byte for byte. Its licence \
            is beside it (MPL-2.0.txt, rules-NOTICE.txt). iOS runs it in the main frame when the probe has seen a reason, and in a frame that \
            asks when the rules name its address. \
            {{code}} is the text the engine asks to have evaluated.
            """)
    }
}
