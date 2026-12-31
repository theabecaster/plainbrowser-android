#if canImport(UIKit)
@testable import BrowserCore
import Foundation
@_private(sourceFile: "HiddenBrowsing.swift") @testable import Intelligence
@_private(sourceFile: "ReaderExtractor.swift") @testable import Reader
@_private(sourceFile: "ReaderText.swift") @testable import Reader
import Testing
@_private(sourceFile: "FaviconService.swift") @testable import WebEngine
@_private(sourceFile: "WebViewPool+ReadingPlace.swift") @testable import WebEngine
import WebKit

/// contract/web-scripts/scripts.json and its files: every script of docs/plan/02, 3.7, but the cookie banners' (ContentBlockingTests).
@MainActor @Suite struct PlainContractExportWebScripts {
    @Test func write() async throws {
        let s = ContractScripts(), engine = "PlainEngine"
        let press = UserScripts.pressScripts(allowsSynthetic: false)
        try s.page(1, "preconnect", UserScripts.preconnect, world: engine)
        try s.page(2, "pressed-element", press[0], world: engine)
        try s.page(3, "subframe-press", press[1], world: engine, handler: UserScripts.subframePressHandlerName)
        try s.body(3, "field-has-keys", ContractScripts.inline("return plainFieldHasKeys()", in: "WebEngine/WebViewPool+ReadingPlace.swift"), world: engine)
        try s.body(4, "pressed-image", UserScripts.pressedImageQuery, world: engine)
        try s.page(5, "media", UserScripts.media, world: engine, handler: UserScripts.mediaHandlerName)
        try s.body(7, "read-blob", UserScripts.readBlobSource, world: engine, arguments: ["url"], frame: "asking")
        let passkeys = SignInScripts(token: "{{token}}")
        try s.page(8, "passkey-fallback", passkeys.passkeyFallback, world: "page", values: ["token": "{{token}}"])
        try s.page(9, "passkey-relay", passkeys.passkeyRelay, world: engine, handler: SignInScripts.passkeyHandlerName, values: ["token": "{{token}}"])
        try darkPages(s)
        try hiddenItems(s)
        try s.body(15, "mode-probe", ContentModeScripts.probe, world: engine, arguments: ["topInset"])
        try s.body(15, "mode-place", ContentModeScripts.place, world: engine, arguments: ["topInset", "holds"])
        try s.body(15, "mode-restore", ContentModeScripts.restore, world: engine, arguments: ["topInset", "fraction", "anchor"])
        try s.body(15, "mode-two-frames", ContentModeScripts.twoFrames, world: engine)

        let translate = "PlainTranslate"
        try s.page(16, "language", PageTranslation.languageScript, world: translate, handler: PageTranslation.handlerName)
        try s.page(16, "language-private", PageTranslation.privateLanguageScript, world: translate, handler: PageTranslation.handlerName)
        try s.evaluate(17, "translate-start", PageTranslation.translatorSource + PageTranslation.startSource + "\ntrue;", world: translate, answer: true)
        try s.evaluate(17, "translate-restore", PageTranslation.restoreSource, world: translate, answer: false)

        let view = WKWebView(frame: .zero), reader = ReaderExtractor()
        try await reader.prepare()
        let controller = WKUserContentController()
        try Contract.require(reader.installPrepared(in: controller) && controller.userScripts.count == 1, "the readerable check is not there")
        try s.page(19, "readerable", controller.userScripts[0], world: ReaderWorld.contentWorldName, handler: ReaderExtractor.messageName)
        try s.evaluate(20, "readability", await ReaderResources.readabilityScript(), world: ReaderWorld.contentWorldName, answer: false)
        try s.body(20, "reader-extract", ReaderExtractor.extractBody, world: ReaderWorld.contentWorldName)
        let token = try await ContractScripts.given { _ = try await reader.documentToken(in: view) }
        try s.body(20, "reader-token", only(token), world: ReaderWorld.contentWorldName)
        try s.body(21, "reader-text", ReaderExtractor.textBody, world: ReaderWorld.contentWorldName, arguments: ["limit"])

        let recipe = BrowseForMe.Recipe(links: "a", ads: "b"), browse = "dev.abrahamgonzalez.plainbrowser.browse"
        let challenge = try await ContractScripts.given { _ = try await HiddenBrowsing.isChallenge(in: view) }
        try s.body(23, "browse-challenge", only(challenge), world: browse)
        let links = try await ContractScripts.given { _ = try await HiddenBrowsing.links(in: view, recipe: recipe) }
        try s.body(23, "browse-links", only(links), world: browse, arguments: ["links", "ads", "max", "titleLength"])
        try s.evaluate(24, "ready-state", ContractScripts.inline("document.readyState", in: "Intelligence/HiddenBrowsing.swift"), world: "default client", answer: true)

        try s.body(25, "export-lazy-images", only(await ContractScripts.given { await PageExport.loadLazyImages(in: view) }), world: engine)
        var mark = ""
        let set = try await ContractScripts.given { mark = await PageExport.markDocument(in: view) }
        try s.evaluate(25, "export-mark", only(set).replacingOccurrences(of: mark, with: "{{token}}"), world: engine, answer: false, values: ["token": "{{token}}"])
        try s.evaluate(25, "export-marked", only(await ContractScripts.given { _ = await PageExport.isSameDocument(view, token: mark) }), world: engine, answer: true)
        try s.body(26, "find", PageFind.findSource, world: engine, arguments: ["query", "limit", "context", "chunk"])
        try s.body(26, "find-reveal", PageFind.revealSource, world: engine, arguments: ["index"])
        try s.body(26, "find-clear", PageFind.clearSource, world: engine)
        try s.body(27, "favicon-report", FaviconService.reportSource, world: engine)
        for (name, address) in [("instagram", "https://www.instagram.com/p/ABC123/"), ("youtube", "https://www.youtube.com/watch?v=dQw4w9WgXcQ")] {
            guard let link = URL(string: address).flatMap(SocialLink.init) else { throw Contract.Failure("\(address) is no post") }
            let page = EmbedHostPage(link)
            let script = WKUserScript(source: page.bridge(), injectionTime: .atDocumentEnd, forMainFrameOnly: true)
            try s.page(32, "embed-bridge-" + name, script, world: EmbedHostPage.worldName, handler: EmbedHostPage.handlerName,
                       values: ["origin": .string(page.embedOrigin), "platform": .string(link.platform.rawValue)])
        }
        #if DEBUG
        let probe = WKUserScript(source: EmbedHostPage.probe(), injectionTime: .atDocumentStart, forMainFrameOnly: false)
        try s.page(33, "embed-probe", probe, world: EmbedHostPage.probeWorldName, handler: EmbedHostPage.probeHandlerName)
        #endif
        try s.body(34, "mode-verify", ContractScripts.inline("return navigator.platform", in: "WebEngine/WebViewPool+ContentMode.swift"), world: engine)
        try s.body(35, "reading-place", WebViewPool.readingPlace, world: engine, arguments: ["topInset"])
        try s.body(35, "reading-new-width", WebViewPool.newWidth, world: engine, arguments: ["time", "wait"])
        try s.body(35, "reading-place-back", WebViewPool.readingPlaceBack, world: engine, arguments: ["topInset", "fraction", "anchor", "shift", "time", "scrolled", "left"])
        try s.page(36, "popup-watch", PopupWatch.script, world: "page", handler: PopupWatch.handlerName)
        try s.body(37, "popup-open", ContractScripts.inline(
            "if (location.origin !== origin) return false; window.open(url, '_blank', features); return true;", in: "WebEngine/WebViewPool+Popups.swift"
        ), world: "PlainPopups", arguments: ["url", "features", "origin"], frame: "asking")
        try autoFill(s)
        try s.body(39, "first-paint", WebViewPool.firstPaintSource, world: "PlainFirstPaint", arguments: ["expected", "limit", "contentfulOnly"])
        try s.finish("scripts.json", note: """
            The scripts of docs/plan/02, 3.7 ('row'), as the pinned Swift gives them to WebKit. 'runs' is document start or end for a script that \
            is in every page, body for a function body with arguments, evaluate for a script whose last value is the answer. A script made by a \
            function is there for the 'values' named with it; two of them show where the values go. {{token}} is random on iOS. Rows 28 to 31 are \
            in cookie-banners.json. The order in which iOS installs the scripts of a page is in install-order.json. 'left_out' is what iOS runs and \
            Android does not.
            """, more: [("left_out", [
                ["row": 6, "script": "UserScripts.blockedLoads", "why": "The blocker of Android tells what it blocked."],
                ["row": 18, "script": "AccessRequestWatch.source, also evaluated in open pages and their frames", "why": "Android asks Plain even when the system permission is off."],
                ["row": 22, "script": "The reader's Reduce Transparency switch", "why": "Android has no such setting."],
                ["row": .null, "script": .string(ContractScripts.inline(#"webView.evaluateJavaScript("0") { _, _ in done(()) }"#, in: "WebEngine/WebViewPool.swift")),
                 "why": "WebKit only. It starts the page's process before a held state goes back; without one WebKit would load the page later by itself."],
            ])])
    }

    private func only(_ found: [String]) throws -> String {
        try Contract.require(found.count == 1, "\(found.count) scripts, not one")
        return found[0]
    }

    private func darkPages(_ s: ContractScripts) throws {
        let world = "PlainEngine", none = PageAppearanceChoices()
        let some = PageAppearanceChoices(defaultAppearance: .dark, sites: ["example.com": .light, "m.example.org": .off])
        try s.page(10, "dark-pages", DarkPages.userScript(choices: none), world: world, handler: DarkPages.handlerName, values: ["default": .null, "sites": []])
        try s.page(10, "dark-pages-with-choices", DarkPages.userScript(choices: some), world: world, handler: DarkPages.handlerName, values: [
            "default": "dark", "sites": [["site": "example.com", "appearance": "light"], ["site": "m.example.org", "appearance": "off"]],
        ])
        // DarkPages.frameScript asks, and WebViewPool evaluates darkPagesSource, the text of the script above, in the frame that asked.
        s.again(10, "dark-pages.js", DarkPages.userScript(choices: none).source, world: world, frame: "asking", answer: false)
        s.again(10, "dark-pages-with-choices.js", DarkPages.userScript(choices: some).source, world: world, frame: "asking", answer: false)
        try s.page(11, "dark-pages-frame", DarkPages.frameScript, world: world, handler: DarkPages.handlerName)
        let values: ContractValue = ["appearance": "dark", "is_own": true], other: ContractValue = ["appearance": "off", "is_own": false]
        try s.body(12, "dark-pages-choice", DarkPages.setChoiceBody(.dark, isOwn: true), world: world, values: values)
        try s.body(12, "dark-pages-choice-off", DarkPages.setChoiceBody(.off, isOwn: false), world: world, values: other)
        try s.evaluate(12, "dark-pages-tell", DarkPages.setChoiceSource(.dark, isOwn: true), world: world, answer: false, values: values)
        try s.evaluate(12, "dark-pages-recheck", DarkPages.recheckSource, world: world, answer: false)
    }

    private func hiddenItems(_ s: ContractScripts) throws {
        let world = "PlainEngine"
        let look = HiddenItemsLook(accent: UIColor(red: 0, green: 0.5, blue: 1, alpha: 1), dissolve: 0.3, scale: 0.96, blur: 6, reduceMotion: false)
        let sites = ["example.com": ["#ad", "div > p:nth-child(2)", HiddenItemsChoices.unlockScroll]]
        try s.page(13, "hidden-items", HiddenItems.userScript(choices: HiddenItemsChoices()), world: world, values: ["sites": []])
        try s.page(13, "hidden-items-with-choices", HiddenItems.userScript(choices: HiddenItemsChoices(sites: sites)), world: world,
                   values: ["sites": [["site": "example.com", "selectors": ContractValue(sites["example.com"]!)]]])
        try s.body(14, "hidden-items-begin", HiddenItems.beginBody(look), world: world, values: [
            "accent": [0, 127, 255], "dissolve_ms": 300, "scale": "0.96", "blur": "6.0", "reduce_motion": false,
        ])
        try s.body(14, "hidden-items-next", HiddenItems.nextBody, world: world)
        try s.evaluate(14, "hidden-items-end-keep", HiddenItems.endSource(keep: true), world: world, answer: true, values: ["keep": true])
        try s.evaluate(14, "hidden-items-end-cancel", HiddenItems.endSource(keep: false), world: world, answer: true, values: ["keep": false])
        try s.evaluate(14, "hidden-items-set", HiddenItems.setSource(["#ad"], fade: nil), world: world, answer: false, values: ["selectors": ["#ad"], "fade_ms": .null])
        try s.evaluate(14, "hidden-items-set-fade", HiddenItems.setSource(["#ad"], fade: 300), world: world, answer: false, values: ["selectors": ["#ad"], "fade_ms": 300])
    }

    private func autoFill(_ s: ContractScripts) throws {
        let world = "PlainAutoFill", path = "WebEngine/WebViewPool+AutoFill.swift"
        for (name, captures) in [("autofill", true), ("autofill-private", false)] {
            try s.page(38, name, AutoFillScripts.script(captures: captures, allowsSynthetic: false), world: world, handler: AutoFillScripts.handlerName,
                       values: ["captures": .bool(captures)])
        }
        try s.body(38, "autofill-frame-shown", ContractScripts.inline(
            "return globalThis.__plainAutoFill ? __plainAutoFill.frameShown(again) : false", in: path), world: world, arguments: ["again"])
        try s.body(38, "autofill-mark", ContractScripts.inline("__plainAutoFill.mark(key, indexes)", in: path), world: world, arguments: ["key", "indexes"], frame: "asking")
        try s.body(38, "autofill-fill", ContractScripts.inline("""
            const api = globalThis.__plainAutoFill;
            if (!api || api.doc !== doc) return { filled: 0, refused: 'document' };
            return api.fill(key, origin, instructions, next, from);
            """, in: path), world: world, arguments: ["key", "origin", "instructions", "doc", "next", "from"], frame: "asking")
        try s.body(38, "autofill-reveal", ContractScripts.inline(
            "return globalThis.__plainAutoFill ? __plainAutoFill.reveal(top, bottom, keyboard) : 0", in: path), world: world, arguments: ["top", "bottom", "keyboard"])
    }
}
#endif
