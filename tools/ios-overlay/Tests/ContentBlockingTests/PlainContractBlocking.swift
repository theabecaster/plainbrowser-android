// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
@testable import ContentBlocking
import Foundation
import Testing
import WebKit

/// `browser/blocking-cases.json` and `browser/page-protection.json`: what the pinned lists do to a page, decided by WebKit with the lists
/// that the app ships, through the app's own ContentBlocker. Pages come from a scheme of their own, offline; the lists' rules take any scheme.
@MainActor @Suite(.serialized) struct PlainContractExportBlocking {
    private typealias S = PlainContractExportBlocking

    /// One page: what it loads (kind, address without the scheme) and the names it tries to show.
    private struct Page {
        var url: String, loads: [(String, String)] = [], shows: [String] = [], blocking = true, cookieBanners = true
    }

    private static let common: [(String, String)] = [
        ("image", "00px.net/a.gif"), ("script", "stats.sirdata.com/a.js"), ("script", "123date.me/a.js"), ("script", "www.googletagmanager.com/gtm.js?id=GTM-X"), ("script", "www.google-analytics.com/analytics.js"), ("script", "pagead2.googlesyndication.com/pagead/js/adsbygoogle.js"), ("image", "securepubads.g.doubleclick.net/x.gif"), ("document", "ad.doubleclick.net/frame"),
        ("script", "awfonts.com/a.js"), ("image", "awfonts.com/a.gif"), ("image", "urldefense.com/a.gif"), ("script", "urldefense.com/a.js"), ("image", "msg-intl.qy.net/a.gif"), ("script", "msg-intl.qy.net/a.js"), ("script", "blip.bizrate.com/a.js"), ("image", "blip.bizrate.com/a.gif"), ("script", "adobedtm.com/a.js"), ("script", "piwik.pro/a.js"),
        ("fetch", "firecrux.com/track/a"), ("image", "firecrux.com/track/a.gif"), ("fetch", "shopee.com/__t__"), ("script", "swiftypecdn.com/cc.js"), ("document", "s1.wp.com/a"), ("image", "s1.wp.com/a.gif"), ("script", "onetrust.com/a.js"), ("style-sheet", "00px.net/a.css"), ("fetch", "00px.net/a"),
        ("script", "cookiehub.eu/a.js"), ("script", "cookiehub.net/a.js"), ("script", "7gra.us/lgpd-consent.js"), ("image", "7gra.us/lgpd-consent.png"), ("script", "cookies.leadplace.fr/a.js"),
        ("image", "cdn.example.net/photo.png"), ("script", "cdn.jsdelivr.net/npm/x.js"), ("image", "www.google.com/logo.png"), ("image", "shop.example.net/adv/banner.png"), ("image", "shop.example.com/adv/banner.png"), ("script", "static.example.net/js/ads.js"), ("image", "static.example.net/ads/banner-300x250.gif"), ("image", "not00px.net/a.gif"), ("image", "cdn.00px.net/a.gif"),
    ]
    private static let names = ["#AC_ad", "#dfp-ad-container", ".ad-137", ".adrotate_top_banner", ".con_ads", ".rightAd2", ".ad-popup", "#header_ad", ".vertical-ads", "#Ads", ".avert", ".zone", "#nav-swmslot", "#app_gdpr", "#cookiealert", ".js-gdpr-cookie-box", ".cookie_banner", ".CookiePopup", "#cookieLayer", "#content", ".article", ".AC_ad", "#ad-137"]

    private static let pages: [Page] = [
        Page(url: "www.example.com/story", loads: common, shows: names), Page(url: "www.example.com/story", loads: common, shows: names, blocking: false), Page(url: "www.example.com/story", loads: common, shows: names, cookieBanners: false), Page(url: "www.example.com/story", loads: common, shows: names, blocking: false, cookieBanners: false),
        // The site's own loads, and rules that name the page's site.
        Page(url: "www.123date.me/", loads: [("script", "123date.me/a.js"), ("image", "img.123date.me/a.gif"), ("script", "aqtracker.com/a.js")]), Page(url: "www.00px.net/", loads: [("image", "00px.net/a.gif"), ("script", "www.00px.net/a.js")]), Page(url: "www.adobe.com/", loads: [("script", "adobedtm.com/a.js"), ("script", "piwik.pro/a.js")]),
        Page(url: "music.youtube.com/", loads: [("fetch", "www.youtube.com/get_video_info?a=1"), ("script", "www.youtube.com/get_video_info?a=1")]), Page(url: "www.abcnews.com/", loads: [("script", "abcnews.com/assets/js/prebid.min.js"), ("script", "abcnews.com/assets/player/a.js")]), Page(url: "news.example.org/", loads: [("script", "abcnews.com/assets/js/prebid.min.js"), ("script", "static.accuweather.com/bundles/prebid.js"), ("image", "static.accuweather.com/bundles/prebid.gif")]),
        Page(url: "www.earthtv.com/", loads: [("script", "s0.2mdn.net/instream/html5/ima3.js"), ("image", "s0.2mdn.net/instream/html5/ima3.gif")]), Page(url: "www.extrarebates.com/", loads: [("image", "ad.linksynergy.com/a.gif"), ("script", "ad.linksynergy.com/a.js")]), Page(url: "www.newsweek.com/", loads: [("script", "api-location-prd.pelcro.com/a.js"), ("script", "www.googletagmanager.com/gtm.js?id=1")]),
        Page(url: "www.alibaba.com/", loads: [("script", "aeis.alicdn.com/awsc/fireyejs/a.js")]), Page(url: "chatgpt.com/", loads: [("fetch", "api.oaistatsig.com/v1/sdk_exception"), ("fetch", "chatgpt.com/ces/v1/telemetry/intake")]), Page(url: "www.authy.com/", loads: [("script", "consent.trustarc.com/a.js")]), Page(url: "www.urbandictionary.com/", loads: [("script", "cookiepro.com/a.js"), ("script", "consent.trustarc.com/a.js")]), Page(url: "www.mail.ru/", loads: [("script", "ad.mail.ru/a.js"), ("image", "ad.mail.ru/x.gif?rnd=1")]),
        // Names hidden on some sites only, on all but some, and by the site's address.
        Page(url: "code.tutsplus.com/", shows: names), Page(url: "www.airplaydirect.com/", shows: names), Page(url: "www.aruba.com/", shows: names), Page(url: "www.crazy-factory.com/", shows: names), Page(url: "www.amazon.com/", shows: names), Page(url: "www.amazon.co.uk/", shows: names), Page(url: "www.flashscore.com/", shows: names), Page(url: "amazon.example.com/", shows: names), Page(url: "www.jetzt.de/", loads: [("script", "stats.sirdata.com/a.js")], shows: names), Page(url: "www.androidpolice.com/", loads: [("script", "stats.sirdata.com/a.js")], shows: names),
    ]

    /// Addresses that a person opens.
    private static let opened = [
        "www.example.com/", "www.olive-verse.com/adv/christmas2?utm_source=ig", "www.example.com/adv/x", "0i0i0i0.com/", "www.zetaframes.com/a/b?c=d", "yhbcii.com/", "notyhbcii.com/", "entainpartners.com/", "adnium.com/", "actiondesk.com/", "www.amazon-adsystem.com/", "ad.doubleclick.net/ddm/clk/1", "00px.net/", "stats.sirdata.com/", "www.googletagmanager.com/", "b.link/", "www.example.com/?usid=1&utid=2", "www.example.com/AdServer/x", "10.0.0.1/",
    ]

    // MARK: The page and its answers

    private final class Site: NSObject, WKURLSchemeHandler, WKNavigationDelegate {
        static let scheme = "plaintest"
        private static let png = Data(base64Encoded: "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg==")!
        let controller = WKUserContentController()
        private(set) var requested: [String] = []
        private var webView: WKWebView!, page = "", top = "", finished: CheckedContinuation<(any Error)?, Never>?

        override init() {
            super.init()
            let configuration = WKWebViewConfiguration()
            configuration.userContentController = controller
            configuration.setURLSchemeHandler(self, forURLScheme: Self.scheme)
            configuration.websiteDataStore = .nonPersistent()
            webView = WKWebView(frame: CGRect(x: 0, y: 0, width: 390, height: 844), configuration: configuration)
            webView.navigationDelegate = self
        }

        static func url(_ address: String) -> URL { URL(string: "\(scheme)://\(address)")! }

        /// Loads the page; the error's code when it did not open.
        func open(_ address: String, html: String) async -> Int? {
            requested = []
            // A picture that WebKit still has from the page before is not asked for, and would look blocked.
            await webView.configuration.websiteDataStore.removeData(ofTypes: [WKWebsiteDataTypeMemoryCache], modifiedSince: .distantPast)
            page = html
            top = Self.url(address).absoluteString
            let error = await withCheckedContinuation { (c: CheckedContinuation<(any Error)?, Never>) in
                finished = c
                webView.load(URLRequest(url: Self.url(address)))
            }
            return (error as NSError?)?.code
        }

        func run(_ script: String) async throws -> Any? { try await webView.callAsyncJavaScript(script, contentWorld: .page) }

        func webView(_ webView: WKWebView, start task: any WKURLSchemeTask) {
            guard let url = task.request.url else { return }
            requested.append(url.absoluteString)
            let isPage = url.absoluteString == top
            let kind = isPage ? "text/html" : ["gif": "image/png", "png": "image/png", "js": "text/javascript", "css": "text/css"][url.pathExtension] ?? "text/html"
            let data = isPage ? Data(page.utf8) : kind == "image/png" ? Self.png : kind == "text/html" ? Data("<p>frame</p>".utf8) : Data()
            task.didReceive(URLResponse(url: url, mimeType: kind, expectedContentLength: data.count, textEncodingName: kind == "image/png" ? nil : "utf-8"))
            task.didReceive(data)
            task.didFinish()
        }
        func webView(_ webView: WKWebView, stop task: any WKURLSchemeTask) {}

        private func end(_ error: (any Error)?) { finished?.resume(returning: error); finished = nil }
        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) { end(nil) }
        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: any Error) { end(error) }
        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: any Error) { end(error) }
    }

    private static func escaped(_ s: String) -> String { s.replacingOccurrences(of: "&", with: "&amp;").replacingOccurrences(of: "\"", with: "&quot;") }

    /// Whether each load reached the site, and whether each name is hidden.
    private static func look(_ page: Page, on site: Site) async throws -> (passed: [Bool], hidden: [Bool]) {
        let head = page.loads.filter { $0.0 == "style-sheet" }.map { "<link rel=\"stylesheet\" href=\"\(escaped(Site.url($0.1).absoluteString))\">" }.joined()
        let body = page.loads.map { kind, address -> String in
            let to = escaped(Site.url(address).absoluteString)
            return switch kind {
            case "image": "<img src=\"\(to)\">"
            case "script": "<script src=\"\(to)\"></script>"
            case "document": "<iframe src=\"\(to)\"></iframe>"
            default: ""
            }
        }.joined()
        let shown = page.shows.enumerated().map { n, name in "<div data-n=\"\(n)\" \(name.hasPrefix("#") ? "id" : "class")=\"\(name.dropFirst())\">x</div>" }.joined()
        let error = await site.open(page.url, html: "<!doctype html><html><head><meta charset=\"utf-8\">\(head)</head><body>\(shown)\(body)</body></html>")
        try Contract.require(error == nil, "\(page.url) did not open: \(error ?? 0)")
        for (_, address) in page.loads.filter({ $0.0 == "fetch" }) {
            _ = try await site.run("try { await fetch('\(Site.url(address).absoluteString)', { mode: 'no-cors' }) } catch (e) {} return true")
        }
        let hidden = try await site.run("return Array.from(document.querySelectorAll('[data-n]')).map(e => getComputedStyle(e).display === 'none')") as? [Bool] ?? []
        try Contract.require(hidden.count == page.shows.count, "\(page.url): the names are not all there")
        return (page.loads.map { site.requested.contains(Site.url($0.1).absoluteString) }, hidden)
    }

    private func blocker() async throws -> (ContentBlocker, URL) {
        let (store, url) = try makeTemporaryStore()
        let blocker = ContentBlocker(allowListStore: MemoryAllowListStore(), store: store, resourceDirectory: try #require(RuleListManifest.bundledDirectory))
        let report = await blocker.prepare()
        try Contract.require(report.failures.isEmpty, "\(report.failures)")
        return (blocker, url)
    }

    @Test func write() async throws {
        let (blocker, storeURL) = try await blocker()
        defer { removeStore(at: storeURL) }
        // The page without lists is another web view's: lists taken from the blocker's own controller behind its back would not come again.
        let site = Site(), bare = Site(), trackers = try TrackerIndex.bundled()

        // MARK: What a page loads and shows
        var cases: [ContractValue] = [], stopped: [Int] = [], gone: [Int] = []
        for page in S.pages {
            let url = Site.url(page.url)
            // Without lists everything is asked for and shown: what is missing later, a list took.
            let plain = try await S.look(page, on: bare)
            for (n, load) in page.loads.enumerated() where !plain.passed[n] { throw Contract.Failure("\(page.url): \(load) never loads, lists or not") }
            try Contract.require(!plain.hidden.contains(true), "\(page.url): a name is hidden without a list")
            blocker.setBlockingEnabled(page.blocking, forHost: url.host()!)
            blocker.apply(to: site.controller, forMainFrameURL: url, isPrivate: false, cookieBannersOff: !page.cookieBanners)
            let seen = try await S.look(page, on: site)
            blocker.setBlockingEnabled(true, forHost: url.host()!)
            stopped.append(seen.passed.filter { !$0 }.count)
            gone.append(seen.hidden.filter { $0 }.count)
            let loads: [ContractValue] = page.loads.enumerated().map { n, load in
                let counted = trackers.tracker(for: BlockedLoad(url: "https://" + load.1, resourceType: load.0), pageHost: url.host()!, pageIsSecure: true)
                return ["kind": .string(load.0), "url": .string("https://" + load.1), "blocked": .bool(!seen.passed[n]), "report": ContractValue(counted?.tracker)]
            }
            let shown: [ContractValue] = page.shows.enumerated().map { n, name in ["name": .string(name), "hidden": .bool(seen.hidden[n])] }
            cases.append(["page": .string("https://" + page.url), "content_blocking": .bool(page.blocking), "cookie_banners_blocked": .bool(page.cookieBanners), "loads": .array(loads), "shows": .array(shown)])
        }
        // The first four are one page under the two switches: each one takes its own part, and both off take nothing.
        let said = "blocked \(stopped), hidden \(gone)"
        try Contract.require(stopped[1] > 0 && stopped[2] > stopped[1] && stopped[0] > stopped[2] && stopped[3] == 0, said)
        try Contract.require(gone[1] > 0 && gone[2] > 0 && gone[0] > max(gone[1], gone[2]) && gone[3] == 0, said)
        try Contract.require(stopped[4...].filter { $0 > 0 }.count > 5 && gone[4...].filter { $0 > 0 }.count > 5, said)
        let lists: [ContractValue] = try await RuleListManifest.load(from: RuleListManifest.bundledDirectory!).lists.map { ["name": .string($0.name), "kind": .string($0.kind.rawValue), "sha256": .string($0.sha256)] }
        try Contract.write("browser/blocking-cases.json", [
            "_note": "What the pinned lists do to a page, decided by WebKit on a Mac with the lists that the app ships (contract/blocklists), through the app's own ContentBlocker. kind: document is an iframe. hidden: the element with that id or class is display: none. report: the tracker that the Privacy Report would name for the load if it was blocked, by the pinned TrackerIndex; null when it names none, which says nothing about blocked. Every load and name was first seen to work without the lists. The pages were served from a scheme of the test's own, so a rule that asks for http or https in so many words could not match; page and loads are on the same scheme.",
            "lists": .array(lists), "pages": .array(cases),
        ])

        // MARK: Pages that a person opens
        var opens: [ContractValue] = [], shut = 0
        for address in S.opened {
            let url = Site.url(address), host = url.host()!
            func open() async throws -> Bool {
                blocker.apply(to: site.controller, forMainFrameURL: url)
                let code = await site.open(address, html: "<p>page</p>")
                try Contract.require(code == nil || code == 104, "\(address): error \(code ?? 0)")
                return code == nil
            }
            let first = try await open()
            if !first { shut += 1 }
            blocker.openPageAnyway(host: host)
            let anyway = try await open()
            blocker.forgetOpenedPage(host: host)
            blocker.setBlockingEnabled(false, forHost: host)
            let off = try await open()
            blocker.setBlockingEnabled(true, forHost: host)
            // The same address as an iframe of another site's page.
            let holder = Page(url: "www.example.org/holder", loads: [("document", address)])
            blocker.apply(to: site.controller, forMainFrameURL: Site.url(holder.url))
            let framed = try await S.look(holder, on: site)
            opens.append(["url": .string("https://" + address), "opens": .bool(first), "opens_after_open_anyway": .bool(anyway), "opens_with_content_blocking_off": .bool(off), "loads_as_an_iframe": .bool(framed.passed[0])])
        }
        try Contract.require(shut > 3, "only \(shut) pages were blocked")
        var attached: [ContractValue] = []
        for blocking in [true, false] {
            for opened in [false, true] {
                for cookiesOff in [false, true] {
                    let kinds: [RuleListManifest.Kind] = [.blocking, .pages, .cookieBanners].filter { ContentBlocker.attaches($0, blocking: blocking, pageOpened: opened, cookieBannersOff: cookiesOff) }
                    attached.append(["content_blocking": .bool(blocking), "opened_anyway": .bool(opened), "cookie_banners_blocked": .bool(!cookiesOff), "lists": .array(kinds.map { .string($0.rawValue) })])
                }
            }
        }
        try Contract.write("browser/page-protection.json", [
            "_note": "Which pages the pinned lists keep from opening (\"Plain blocked this page.\"), decided as blocking-cases.json is. opens: typed or tapped, in a new tab. Open Anyway and Content Blocking off are for the page's site. loads_as_an_iframe: on a page of www.example.org with Content Blocking on. attached: which kinds of list a page gets.",
            "attached": .array(attached), "pages": .array(opens), "choices": .array(S.choices(blocker)),
        ])
    }

    // MARK: Per-site choices

    /// Open Anyway and the Content Blocking switch, in regular and private tabs, one step after the other on the same phone.
    private static func choices(_ blocker: ContentBlocker) -> [ContractValue] {
        blocker.removeAllSiteChoices()
        blocker.endPrivateSession()
        let hosts = ["www.example.com", "m.example.com", "example.com", "example.org", "www.example.org", "notexample.com"]
        let steps: [(String, String, Bool, () -> Void)] = [
            ("nothing chosen", "", false, {}), ("open anyway", "www.example.com", false, { blocker.openPageAnyway(host: "www.example.com") }), ("open anyway", "example.org", true, { blocker.openPageAnyway(host: "example.org", isPrivate: true) }), ("open anyway", "m.example.org", false, { blocker.openPageAnyway(host: "m.example.org") }), ("forget", "example.com", true, { blocker.forgetOpenedPage(host: "example.com", isPrivate: true) }), ("end the private tabs", "", true, { blocker.endPrivateSession() }), ("forget", "m.example.com", false, { blocker.forgetOpenedPage(host: "m.example.com") }),
            ("content blocking off", "m.example.com", false, { blocker.setBlockingEnabled(false, forHost: "m.example.com") }), ("content blocking off", "WWW.Example.org.", true, { blocker.setBlockingEnabled(false, forHost: "WWW.Example.org.", isPrivate: true) }), ("content blocking off", "example.com", false, { blocker.setBlockingEnabled(false, forHost: "example.com") }), ("content blocking on", "m.example.com", false, { blocker.setBlockingEnabled(true, forHost: "m.example.com") }), ("end the private tabs", "", true, { blocker.endPrivateSession() }), ("clear all", "", false, { blocker.removeAllSiteChoices() }),
        ]
        return steps.map { name, host, isPrivate, act in
            act()
            let after: [ContractValue] = hosts.map { h in
                let url = URL(string: "https://\(h)/x")
                return ["host": .string(h), "opened": .bool(blocker.isPageOpenedAnyway(url)), "opened_private": .bool(blocker.isPageOpenedAnyway(url, isPrivate: true)), "blocking": .bool(blocker.isBlockingEnabled(for: url)), "blocking_private": .bool(blocker.isBlockingEnabled(for: url, isPrivate: true))]
            }
            return ["do": .string(name), "host": .string(host), "private": .bool(isPrivate), "after": .array(after)]
        }
    }
}
