// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
@testable import BrowserCore
import Foundation
import Testing

/// contract/vectors/messages/social-links.json and link-fetch-rules.json: which address is a post, and which one a card may be read from.
@Suite struct PlainContractExportLinks {
    static let y = "dQw4w9WgXcQ", s = "4cOdK2wGLETKBW3PvgPWqT", n64 = String(repeating: "a", count: 64)

    static let posts: [String] = {
        let paths: [(String, [String])] = [
            ("www.instagram.com", ["/p/C1a_b-2/", "/p/C1a_b-2/?igsh=x#y", "/reel/C1/", "/reels/C1", "/tv/C1", "/ada/p/C1/", "/ada/reel/C1", "/share/reel/C1", "/share/p/C1", "/stories/ada/1", "/ada/", "/p/", "/p/C1.2", "/p/C%201", "/P/C1", "/p/\(n64)", "/p/\(n64)a", "/p/C1/embed", "/ada/x/p/C1"]),
            ("instagr.am", ["/p/C1"]), ("tiktok.com", ["/@ada.l/video/7301", "/@ada/video/7301?is=1", "/@ada/photo/7301", "/ada/video/7301", "/@/video/7301", "/@ada!/video/7301", "/@ada/video/73x", "/@ada/video/1234567890123456789012345", "/@ada/video/12345678901234567890123456", "/@ada"]), ("vm.tiktok.com", ["/ZM1/"]),
            ("youtube.com", ["/watch?v=\(y)", "/watch?t=3&v=\(y)&list=x", "/watch?v=short", "/watch", "/shorts/\(y)", "/embed/\(y)", "/live/\(y)", "/shorts/\(y)x", "/@ada", "/playlist?list=x", "/WATCH?v=\(y)", "/watch/\(y)", "/watch?V=\(y)"]), ("music.youtube.com", ["/watch?v=\(y)"]), ("gaming.youtube.com", ["/watch?v=\(y)"]), ("youtu.be", ["/\(y)", "/\(y)?t=3", "/x", "/", "/\(y)/more"]),
            ("x.com", ["/ada/status/1234", "/ada/status/1234/photo/1", "/ada/status/12a", "/i/status/1234", "/ada", "/a.b/status/1234", "/ada/statuses/1234"]), ("twitter.com", ["/ada/status/1234?s=20"]),
            ("reddit.com", ["/r/swift/comments/1abc/", "/r/swift/comments/1abc/a_title/k2/", "/r/swift/s/AbC", "/comments/1abc", "/r/s/comments/1abc", "/r/a-b/comments/1abc", "/r/\(String(repeating: "a", count: 21))/comments/1abc", "/r/\(String(repeating: "a", count: 22))/comments/1abc", "/r/swift/comments/1ABC", "/r/swift/comments/1234567890abc", "/user/ada/comments/1abc"]),
            ("old.reddit.com", ["/r/swift/comments/1abc"]), ("new.reddit.com", ["/r/swift/comments/1abc"]), ("redd.it", ["/1abc"]), ("facebook.com", ["/reel/123", "/reel/123x", "/watch/?v=123", "/watch?v=x", "/video.php?v=123", "/ada/videos/123/", "/ada/videos/title/123/", "/ada/videos/", "/ada/posts/123", "/share/v/1"]), ("web.facebook.com", ["/reel/123"]), ("fb.watch", ["/abc/"]),
            ("threads.net", ["/@ada.l/post/C1", "/@ada/post/C1?x=1", "/@ada", "/ada/post/C1", "/@ada/post/C.1"]), ("threads.com", ["/@ada/post/C1"]),
            ("open.spotify.com", ["/track/\(s)", "/album/\(s)?si=x", "/playlist/\(s)", "/episode/\(s)", "/intl-de/track/\(s)", "/artist/\(s)", "/show/\(s)", "/track/\(s)a", "/track/\(s.dropLast())_", "/de/track/\(s)"]), ("example.com", ["/p/C1", "/"]), ("instagram.com.example.com", ["/p/C1"]), ("notinstagram.com", ["/p/C1"]),
        ]
        var all = paths.flatMap { host, each in each.map { "https://" + host + $0 } }
        all += ["http://instagram.com/p/C1", "HTTPS://WWW.Instagram.com/p/C1", "https://m.youtube.com/watch?v=\(y)", "https://mobile.x.com/ada/status/1", "https://www.m.facebook.com/reel/1", "https://m.www.facebook.com/reel/1", "https://instagram.com./p/C1", "https://instagram.com:8443/p/C1", "https://ada@instagram.com/p/C1", "ftp://instagram.com/p/C1", "instagram.com/p/C1", "https://instagram.com//p//C1", "plainbrowser://instagram.com/p/C1"]
        return all
    }()

    static let fetches = [
        "https://example.com", "https://example.com/a?b", "HTTPS://EXAMPLE.COM", "http://example.com", "ftp://example.com", "https://", "https:///x", "example.com", "https://localhost", "https://printer", "https://printer.local", "https://a.b.LOCAL", "https://x.localhost", "https://x.internal", "https://x.lan", "https://x.home", "https://x.intranet", "https://x.corp",
        "https://x.localdomain", "https://x.home.arpa", "https://home.arpa", "https://x.arpa", "https://local.example.com", "https://x.local.", "https://example.com.", "https://.com", "https://10.0.0.1", "https://1.2", "https://127.1", "https://2130706433", "https://0x7f.0.0.1", "https://1.2.3.4.example.com", "https://[::1]", "https://[2001:db8::1]:443",
        "https://example.com:443", "https://example.com:8443", "https://example.com:80", "https://example.com:0", "https://ada:x@example.com", "https://m\u{FC}nchen.example", "https://xn--mnchen-3ya.example", "https://\u{661}.\u{662}.\u{663}.\u{664}",
    ]

    @Test func write() throws {
        var platforms = Set<String>()
        let links: [ContractValue] = Self.posts.map { text in
            guard let link = URL(string: text).flatMap({ SocialLink($0) }) else { return ["address": .string(text), "link": .null] }
            platforms.insert(link.platform.rawValue)
            return ["address": .string(text), "link": ["platform": .string(link.platform.rawValue), "shape": .string(link.shape.rawValue), "id": .string(link.id), "handle": ContractValue(link.handle), "scope": ContractValue(link.scope), "canonical": .string(link.canonicalURL.absoluteString), "video_by_address": .bool(link.isVideoByAddress)]]
        }
        try Contract.require(platforms.count == SocialLink.Platform.allCases.count, "only the platforms \(platforms.sorted())")
        try Contract.write("messages/social-links.json", [
            "_note": "SocialLink of iOS: link is null when the address is no post Plain knows. canonical is what is kept and compared.",
            "names": .array(SocialLink.Platform.allCases.map { ["platform": .string($0.rawValue), "name": .string($0.displayName)] }), "links": .array(links),
        ])
        let allowed = Self.fetches.map { t in (t, URL(string: t).map { LinkFetchRules.isAllowed($0) }) }
        try Contract.require(allowed.contains { $0.1 == true } && allowed.contains { $0.1 == false }, "all the same")
        try Contract.write("messages/link-fetch-rules.json", [
            "_note": "LinkFetchRules of iOS: may a card be read from this address. null: iOS's URL does not take the text at all, so nothing is asked. The same question is put to each redirect.",
            "limits": ["redirects": ContractValue(LinkFetchRules.maxRedirects), "seconds": ContractValue(LinkFetchRules.totalSeconds), "page_bytes": ContractValue(LinkFetchRules.pageBytes), "image_bytes": ContractValue(LinkFetchRules.imageBytes), "image_pixels": ContractValue(LinkFetchRules.imagePixels), "card_pixels": ContractValue(LinkFetchRules.cardPixels),
                       "declared_pixels": ContractValue(LinkFetchRules.maxDeclaredPixels), "whole_decode_pixels": ContractValue(LinkFetchRules.maxWholeDecodePixels), "share_extension_whole_decode_pixels": ContractValue(LinkFetchRules.shareExtensionWholeDecodePixels), "streamed_thumbnail_types": ContractValue(LinkFetchRules.streamedThumbnailTypes.sorted())],
            "addresses": .array(allowed.map { ["address": .string($0.0), "allowed": $0.1.map { .bool($0) } ?? .null] }),
        ])
    }
}
