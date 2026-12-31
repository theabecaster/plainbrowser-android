#if canImport(UIKit)
import BrowserCore
@testable import ContentBlocking
import Foundation
@testable import Reader
@testable import ShellUI
import Testing
@_private(sourceFile: "WebViewPool.swift") @testable import WebEngine
import WebKit

/// contract/web-scripts/install-order.json: the scripts of a tab in the order in which the pinned WebViewPool puts them into WebKit, which
/// runs them in that order. The pool is made as BrowserSession makes it, with Reader's check, the cookie scripts, a translator and the blocker.
@MainActor @Suite struct PlainContractExportInstallOrder {
    private struct NoSites: SiteAllowListStore {
        func loadAllowedSites() async throws -> Set<String> { [] }
        func saveAllowedSites(_ sites: Set<String>) async throws {}
    }

    private let reader = ReaderPageScripts(extractor: ReaderExtractor()), banners = CookieBanners()

    private func makePool(passkeys: Bool) -> WebViewPool {
        WebViewPool(dataStore: .nonPersistent(), contentRules: SessionContentRules(blocker: ContentBlocker(allowListStore: NoSites())),
                    pageScripts: ShellPageScripts([reader, banners]), passkeysEnabled: passkeys, translator: TestPageTranslator(), allowsSyntheticPresses: false)
    }

    @Test func write() async throws {
        let on = makePool(passkeys: true), off = makePool(passkeys: false)
        // Made before the two reads after the launch are done, as the warm view is.
        let early = on.makeController(isPrivate: false)
        let before = try names(early, on)
        await reader.prepare()
        await banners.prepare()

        func order(_ when: String, _ pool: WebViewPool, _ controller: WKUserContentController) throws -> ContractValue {
            ["when": .string(when), "scripts": .array(try names(controller, pool))]
        }
        var orders = [
            try order("regular tab", on, on.makeController(isPrivate: false)), try order("private tab", on, on.makeController(isPrivate: true)),
            try order("regular tab, passkeys off", off, off.makeController(isPrivate: false)),
            try order("private tab, passkeys off", off, off.makeController(isPrivate: true)),
            ["when": "made before Reader's check and the cookie scripts are read", "scripts": .array(before)],
            try order("the same one, once they are read", on, early),
        ]
        on.accessWatch = [.camera]
        orders.append(try order("regular tab, the system does not allow the camera", on, on.makeController(isPrivate: false)))
        on.accessWatch = []
        // A changed choice swaps the script in the views that are open: it goes behind all others.
        let open = on.makeController(isPrivate: false)
        on.warm = (WKWebView(frame: .zero), open, nil)
        on.rebuildDarkPagesScripts()
        orders.append(try order("regular tab, open, after a page appearance choice changed", on, open))
        on.rebuildHiddenItemsScripts()
        orders.append(try order("the same one, after hidden items changed too", on, open))
        on.warm = nil

        try Contract.write("../web-scripts/install-order.json", [
            "_note": """
                The scripts of a tab, in the order in which iOS adds them; WebKit runs those of one moment in this order. 'row' and 'file' are those of \
                scripts.json and cookie-banners.json; a script with no file is not used on Android. Dark pages and hidden items are there with no \
                choices made. Reader's check and the two cookie scripts are read at the same time after the launch, so in a view made before that \
                either may come first. A view for a post, a preview and the hidden views have no script of this list but those that their rows name.
                """,
            "orders": .array(orders),
        ])
    }

    private func names(_ controller: WKUserContentController, _ pool: WebViewPool) throws -> [ContractValue] {
        let press = UserScripts.pressScripts(allowsSynthetic: false), check = WKUserContentController()
        var known: [(UInt64, String?, WKUserScript)] = [
            (1, "preconnect", UserScripts.preconnect), (36, "popup-watch", PopupWatch.script), (2, "pressed-element", press[0]), (3, "subframe-press", press[1]),
            (5, "media", UserScripts.media), (38, "autofill", AutoFillScripts.script(captures: true, allowsSynthetic: false)),
            (38, "autofill-private", AutoFillScripts.script(captures: false, allowsSynthetic: false)), (28, "cookie-probe", CookieBanners.probe),
            (29, "cookie-frame", CookieBanners.frameScript), (10, "dark-pages", DarkPages.userScript(choices: PageAppearanceChoices())),
            (11, "dark-pages-frame", DarkPages.frameScript), (13, "hidden-items", HiddenItems.userScript(choices: HiddenItemsChoices())),
            (16, "language", PageTranslation.languageScript), (16, "language-private", PageTranslation.privateLanguageScript),
            (18, nil, AccessRequestWatch.script), (6, nil, UserScripts.blockedLoads),
        ]
        if let signIn = pool.signInScripts { known += [(8, "passkey-fallback", signIn.passkeyFallback), (9, "passkey-relay", signIn.passkeyRelay)] }
        if reader.extractor.installPrepared(in: check) { known.append((19, "readerable", check.userScripts[0])) }
        return try controller.userScripts.map { script in
            let found = known.filter { $0.2.source == script.source }
            try Contract.require(found.count == 1, "\(found.count) names for the script that begins with \(script.source.prefix(80))")
            return ["row": .int(found[0].0), "file": ContractValue(found[0].1.map { $0 + ".js" }),
                    "runs": .string(script.injectionTime == .atDocumentStart ? "document start" : "document end"), "frames": script.isForMainFrameOnly ? "main" : "all"]
        }
    }
}
#endif
