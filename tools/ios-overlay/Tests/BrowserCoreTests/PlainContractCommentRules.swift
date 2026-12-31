// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
@testable import BrowserCore
import Foundation
import Testing

/// The rules of Site Comments, by the pinned Swift: comment keys, links to a comment, links in a comment, and the order of a batch. All in `messages/`.
@Suite struct PlainContractExportCommentRules {
    private static let id = "11111111-2222-4333-8444-555555555555"

    @Test func keys() throws {
        let hosts = [
            "nytimes.com", "cooking.nytimes.com", "xn--bcher-kva.de", "www.com", "a.b.c.example.org", "www.nytimes.com", "NYTimes.com", "nytimes.com.", "", ".", "com", "localhost", "example.invalid", "example.test", "example.local", "1.2.3.4", "[::1]", "::1", "example.com:80", "user@example.com", "b\u{FC}cher.de", "xn--a.com", "a..com",
            "-a.com", "a-.com", "a_b.com", "a--b.com", "example.com/", "exa mple.com", "www.www.com", "m.example.com", "example.github.io", "github.io", "co.uk", "example.co.uk", String(repeating: "a", count: 63) + ".com", String(repeating: "a", count: 64) + ".com", Array(repeating: String(repeating: "a", count: 60), count: 4).joined(separator: ".") + ".com", Array(repeating: String(repeating: "a", count: 60), count: 5).joined(separator: ".") + ".com",
        ]
        try Contract.write("messages/comment-key-fixed-point.json", ["_note": "Hosts, and the key iOS gives each. A host is a key when its key is the host itself. null: no comments there.", "cases": .array(hosts.map { ["host": .string($0), "key": ContractValue(CommentHost.key(forHost: $0)), "is_key": .bool(CommentHost.isKey($0))] })])
    }

    @Test func targets() throws {
        let id = Self.id, base = "https://plainbrowser.com/c#example.com/"
        let links = [
            base + id, base + id.uppercased().replacingOccurrences(of: "1", with: "A"), base + id.replacingOccurrences(of: "-", with: ""), base, base + "x", base + id + "/", base + id + "/x", "https://plainbrowser.com/c?x=1#example.com/" + id, "https://plainbrowser.com/c?#example.com/" + id, "https://plainbrowser.com/c/#example.com/" + id, "https://PlainBrowser.com/c#example.com/" + id,
            "HTTPS://plainbrowser.com/c#example.com/" + id, "http://plainbrowser.com/c#example.com/" + id, "https://www.plainbrowser.com/c#example.com/" + id, "https://plainbrowser.com:443/c#example.com/" + id, "https://user@plainbrowser.com/c#example.com/" + id, "https://plainbrowser.com/C#example.com/" + id, "https://plainbrowser.com/%63#example.com/" + id,
            "https://plainbrowser.com/c#www.example.com/" + id, "https://plainbrowser.com/c#Example.com/" + id, "https://plainbrowser.com/c#localhost/" + id, "https://plainbrowser.com/c#/" + id, "https://plainbrowser.com/c", "https://plainbrowser.com/c#" + id,
        ]
        try Contract.write("messages/comment-link-targets.json", [
            "_note": "Links to one comment. target is null when the link is not one. written: the link iOS makes.",
            "cases": .array(try links.map { l in
                guard let url = URL(string: l) else { throw Contract.Failure("no URL: \(l)") }
                return ["link": .string(l), "target": SiteCommentLink.target(of: url).map { ["host": .string($0.host), "comment": .string($0.comment.uuidString.lowercased())] } ?? .null]
            }),
            "written": .array(["example.com", "www.example.com", "xn--bcher-kva.de"].map { ["host": .string($0), "comment": .string(id), "link": ContractValue(SiteCommentLink.url(host: $0, comment: UUID(uuidString: id)!)?.absoluteString)] }),
        ])
    }

    @Test func shown() throws {
        let n = FixedChoices.commentLinkPathLength
        let bodies = [
            "https://example.com", "https://example.com/", "https://www.example.com/a", "http://example.com/a?b=c#d", "https://example.com/?q=1", "https://example.com/" + String(repeating: "a", count: n - 1), "https://example.com/" + String(repeating: "a", count: n), "www.example.com/a", "WWW.Example.com/A", "https://b\u{FC}cher.de/\u{FC}", "https://xn--bcher-kva.de/%C3%BC",
            "(https://example.com/a)", "https://example.com/a_(b)", "https://example.com/a.", "https://example.com/a, https://example.org/b!", "https://localhost/a", "https://1.2.3.4/a", "ftp://example.com/a", "example.com", "https://user@example.com/a", "https://example.com:8080/a", "x https://example.com/a\u{A0}y", "\"https://example.com/a\"",
        ]
        try Contract.write("messages/comment-links-shown.json", [
            "_note": "The links in a comment's text and what stands in their place. start and length count UTF-16 units.",
            "path_length": ContractValue(n),
            "cases": .array(bodies.map { b in
                ["text": .string(b), "links": .array(CommentLinks.links(in: b).map { l in
                    let r = NSRange(l.range, in: b)
                    return ["start": ContractValue(r.location), "length": ContractValue(r.length), "url": .string(l.url.absoluteString), "host": .string(l.host), "shown": .string(CommentLinks.shown(l))]
                })]
            }),
        ])
    }

    @Test func rank() throws {
        typealias Item = (id: String, hours: Double, likes: Int, friend: Bool)
        func item(_ n: Int, _ hours: Double, _ likes: Int = 0, _ friend: Bool = false) -> Item { (String(format: "%08X-0000-4000-8000-000000000000", n), hours, likes, friend) }
        let batches: [(String, [Item])] = [
            ("age only", [item(1, 5), item(2, 1), item(3, 3)]), ("likes", [item(1, 5, 1), item(2, 1), item(3, 3, 7), item(4, 9, 100)]), ("a friend", [item(1, 5, 0, true), item(2, 1), item(3, 3)]), ("ties go by id", [item(3, 1), item(1, 1), item(2, 1)]), ("likes below zero", [item(1, 2, -5), item(2, 1, -1), item(3, 1.5)]),
            ("the cap of likes", [item(1, 60, 254), item(2, 60, 255), item(3, 60, 256), item(4, 60, 1_000_000), item(5, 12)]), ("the same moment, more likes", [item(1, 1, 1), item(2, 1, 2), item(3, 1, 3)]), ("empty", []),
        ]
        let now = Date(timeIntervalSinceReferenceDate: 820_000_000)
        try Contract.write("messages/comment-rank.json", [
            "_note": "The order of a batch of comments. hours_old counts back from one moment, 820000000 s after 2001-01-01 UTC. rank is a Double as text that reads back to the same one; log2 may differ in the last places, so compare it to a relative 1e-12, and the order exactly.",
            "like_step_seconds": .string("\(FixedChoices.commentLikeRankStep)"), "like_cap_seconds": .string("\(FixedChoices.commentLikeRankCap)"), "friend_shift_seconds": .string("\(FixedChoices.commentFriendRankShift)"),
            "batches": .array(batches.map { name, items in
                func created(_ i: Item) -> Date { now.addingTimeInterval(-3600 * i.hours) }
                let order = CommentRank.ordered(items, id: { UUID(uuidString: $0.id)! }, created: created, likes: \.likes, isFriend: \.friend)
                return ["name": .string(name), "items": .array(items.map { ["id": .string($0.id), "hours_old": .string("\($0.hours)"), "likes": .string("\($0.likes)"), "friend": .bool($0.friend), "rank": .string("\(CommentRank.rank(created: created($0), likes: $0.likes, isFriend: $0.friend))")] }), "order": ContractValue(order.map(\.id))]
            }),
        ])
    }
}
