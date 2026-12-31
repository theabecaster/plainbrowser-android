#if canImport(UIKit)
import BrowserCore
@testable import ContentBlocking
import Foundation
import Testing
@testable import WebEngine
import WebKit

/// contract/vectors/browser/site-keys.json: how each store of iOS names a page's site, and which pages an entry covers (docs/plan/02, 7.2).
@MainActor @Suite struct PlainContractExportSiteKeys {
    private struct NoSites: SiteAllowListStore {
        func loadAllowedSites() async throws -> Set<String> { [] }
        func saveAllowedSites(_ sites: Set<String>) async throws {}
    }

    @Test func write() throws {
        try Contract.write("browser/site-keys.json", [
            "_note": """
                engine: Desktop Site, page zoom, page appearance, hidden items and pop-ups (NavigationRules.siteKey), equal or not at all. icon: site icons \
                (FaviconRules.siteKey). blocking: Content Blocking, Open Anyway and Cookie Banner Blocking (SiteKey.site), whose entry covers its \
                subdomains. origin: permissions (WebViewPool.site). 'choices' asks each store itself: the choice is made on the page 'on', and 'at' is \
                the page it is asked for. A page's address has a host in ASCII (xn--), as a web engine gives it: Foundation would \
                percent-encode another one, which is no rule of Plain's.
                """,
            "pages": .array(pages()), "hosts": .array(hosts()), "covered": .array(covered()), "choices": .array(try choices()),
            "removals": .array(removals()), "private_sessions": .array(sessions()),
        ])
    }

    private func pages() throws -> [ContractValue] {
        try ["https://example.com/", "https://www.example.com./", "https://example.com./", "https://m.example.com/", "https://www.m.example.com/", "https://m.example.com./",
         "https://www.Example.com/a?b=c#d", "http://EXAMPLE.com:8080/", "https://example.com:443/", "http://example.com:80/", "https://wwwexample.com/", "https://www.www.example.com/",
         "https://user@www.example.org/", "https://www./", "https://www.com/", "https://example.com../", "http://192.168.1.1/admin", "http://192.168.1.1./", "http://[2001:DB8::1]/",
         "http://[2001:db8::1]:8080/", "http://localhost:3000/", "https://xn--bcher-kva.example/", "https://www.XN--BCHER-KVA.example/",
         "about:blank", "file:///tmp/a.html", "data:text/html,hi", "ftp://www.example.com/", "blob:https://example.com/1"].map { text in
            guard let url = URL(string: text) else { throw Contract.Failure("\(text) is no URL") }
            return ["url": .string(text), "host": ContractValue(url.host()), "engine": ContractValue(NavigationRules.siteKey(for: url)), "icon": ContractValue(FaviconRules.siteKey(for: url)),
                    "blocking": ContractValue(SiteKey.site(forHost: url.host())), "origin": ContractValue(WebViewPool.site(of: url))]
        }
    }

    private func hosts() -> [ContractValue] {
        ([nil, "", ".", "..", "www.", "www..", "WWW.Example.COM", "example.com.", "example.com..", "m.example.com", "www.m.example.com."] as [String?])
            .map { ["host": ContractValue($0), "blocking": ContractValue(SiteKey.site(forHost: $0))] }
    }

    private func covered() -> [ContractValue] {
        let cases: [(String?, [String])] = [
            ("example.com", ["example.com"]), ("www.example.com", ["example.com"]), ("m.example.com", ["example.com"]), ("a.b.example.com", ["example.com"]),
            ("example.com", ["m.example.com"]), ("m.example.com.", ["example.com"]), ("example.com.", ["m.example.com"]), ("m.example.com", ["example.com."]),
            ("notexample.com", ["example.com"]), ("example.com.evil.net", ["example.com"]), ("example.com", ["com"]), ("example.com", ["www.example.com"]),
            ("192.168.1.1", ["1.1"]), ("192.168.1.1", ["192.168.1.1"]), (nil, ["example.com"]), ("example.com", []), ("other.org", ["example.com", "org"]),
        ]
        return cases.map { host, sites in ["host": ContractValue(host), "entries": ContractValue(sites), "covered": .bool(SiteKey.host(host, isIn: Set(sites)))] }
    }

    /// Each pair of pages on the stores themselves, as the page menu writes and the engine reads them.
    private func choices() throws -> [ContractValue] {
        let groups = [
            ["example.com", "www.example.com", "m.example.com", "example.com.", "m.example.com.", "www.m.example.com", "192.168.1.1", "xn--bcher-kva.example"],
            ["http://example.com", "http://example.com:8080", "example.com", "example.com:443", "example.com:8443", "m.example.com:8443"],
            ["[2001:db8::1]", "[2001:DB8::1]", "[2001:db8::1]:8443", "http://[2001:db8::1]:8080", "[2001:db8:0:0:0:0:0:1]", "[2001:db8::2]", "[::ffff:192.168.1.1]", "192.168.1.1", "192.168.1.1:8443"],
            ["co.uk", "example.co.uk", "www.example.co.uk", "shop.example.co.uk", "other.co.uk"],
            ["github.io", "example.github.io", "www.example.github.io", "docs.example.github.io", "other.github.io"],
            ["localhost", "localhost:3000", "app.localhost:3000"],
        ]
        var found: [ContractValue] = []
        for names in groups {
          for on in names {
            for at in names {
                func page(_ name: String) throws -> URL {
                    guard let url = URL(string: name.hasPrefix("http") ? name + "/" : "https://\(name)/"), url.host() != nil else { throw Contract.Failure("\(name) is no page") }
                    return url
                }
                let from = try page(on), page = try page(at)
                let lists = ContentBlocker(allowListStore: NoSites()), banners = CookieBanners()
                lists.setBlockingEnabled(false, forHost: from.host()!)
                lists.openPageAnyway(host: from.host()!)
                banners.setOff(true, for: from, isPrivate: false)
                let popups = InMemorySitePopupStore(), pool = WebViewPool(dataStore: .nonPersistent(), popups: popups, passkeysEnabled: true), tab = pool.makeDetachedTab()
                popups.setPopupsAllowed(true, forSite: NavigationRules.siteKey(for: from)!)
                found.append(["on": .string(from.absoluteString), "at": .string(page.absoluteString), "content_blocking_off": .bool(!lists.isBlockingEnabled(for: page)),
                              "opened_anyway": .bool(lists.isPageOpenedAnyway(page)), "cookie_banners_off": .bool(banners.isOff(for: page, isPrivate: false)),
                              "popups_allowed": .bool(pool.popupsAllowed(in: tab, for: page))])
            }
          }
        }
        return found
    }

    private func removals() -> [ContractValue] {
        let before = ["example.com", "m.example.com", "a.m.example.com", "other.com", "com"]
        return ["m.example.com", "example.com", "x.other.com", "none.org", "a.m.example.com"].map { site in
            var after = Set(before)
            SiteKey.removeEntries(covering: site, from: &after)
            return ["entries": ContractValue(before), "site": .string(site), "left": ContractValue(after.sorted())]
        }
    }

    /// A private session's choices over the regular ones, with the regular ones changing in between.
    private func sessions() -> [ContractValue] {
        let runs: [([String], [(String, String?, [String]?)])] = [
            (["example.com"], [("off", "m.example.com", nil), ("on", "m.example.com", nil), ("regular", nil, ["example.com", "example.org"])]),
            ([], [("off", "example.com", nil), ("regular", nil, ["m.example.com"]), ("on", "m.example.com", nil), ("off", "example.org", nil)]),
            (["com", "example.org"], [("on", "a.example.org", nil), ("regular", nil, []), ("off", "example.org", nil), ("end", nil, nil), ("regular", nil, ["example.com"])]),
        ]
        return runs.map { regular, steps in
            var base = Set(regular), session = SiteOverlay()
            return ["regular": ContractValue(regular), "steps": .array(steps.map { what, site, sites in
                switch what {
                case "off": session.insert(site!, over: base)
                case "on": session.removeEntries(covering: site!, over: base)
                case "end": session.removeAll()
                default: base = Set(sites!); session.rebase(base)
                }
                let now = session.isActive ? session.sites : base
                return .object([("do", .string(what))] + (site.map { [("site", .string($0))] } ?? []) + (sites.map { [("sites", ContractValue($0))] } ?? [])
                    + [("sites_in_private", ContractValue(now.sorted()))])
            })]
        }
    }
}
#endif
