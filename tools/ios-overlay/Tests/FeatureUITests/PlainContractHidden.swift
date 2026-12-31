// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import DesignSystem
@testable import FeatureUI
import Foundation
import Testing

/// `messages/cover-rule.json`: which message shows as its cover in a visit, by the pinned HiddenMessages.swift.
@Suite struct PlainContractExportHidden {
    @Test func write() throws {
        let id = UUID(uuidString: "00000000-0000-4000-8000-000000000001")!, other = UUID(uuidString: "00000000-0000-4000-8000-000000000002")!
        // The whole table of the rule: every input has two values, but the mark of this visit, which has three.
        var table: [ContractValue] = [], covered = 0
        for mark in [Bool?.none, true, false] {
            for bits in 0..<32 {
                func on(_ n: Int) -> Bool { bits & (1 << n) != 0 }
                let rule = HiddenCoverRule(marks: mark.map { [id: $0] } ?? [:], shown: on(0) ? [id] : [], sentHere: on(1) ? [id] : [], hidesMedia: on(2)), is_ = rule.isCovered(id: id, isHidden: on(3), carriesMedia: on(4))
                covered += is_ ? 1 : 0
                table.append(["mark": mark.map { .bool($0) } ?? .null, "shown": .bool(on(0)), "sent_here": .bool(on(1)), "chat_hides_media": .bool(on(2)), "is_hidden": .bool(on(3)), "carries_media": .bool(on(4)), "covered": .bool(is_)])
            }
        }
        try Contract.require(covered > 8 && covered < 60, "\(covered) of \(table.count) are covered")
        // What another message's mark, show or send does to this one: nothing.
        let others = [HiddenCoverRule(marks: [other: true], hidesMedia: false), HiddenCoverRule(marks: [other: false], hidesMedia: false), HiddenCoverRule(shown: [other], hidesMedia: false), HiddenCoverRule(sentHere: [other], hidesMedia: false)]
        let words = ["marked", "unmarked", "shown", "sent here"]

        // What carries media, and what a person can hide.
        let ana = ChatPerson(id: other, name: "Ana", handle: "ana"), date = Date(timeIntervalSince1970: 1_800_000_000)
        func message(_ change: (inout ChatMessage) -> Void) -> ChatMessage {
            var m = ChatMessage(id: id, sender: ana, isOwn: false, text: "a", date: date)
            change(&m)
            return m
        }
        let photo = ChatMedia(id: "p/0", index: 0, kind: .photo, aspect: 1, thumb: Data([1, 2, 3]), state: .ready)
        let kinds: [(String, ChatMessage)] = [
            ("text", message { _ in }), ("media", message { $0.media = [photo] }), ("file", message { $0.file = ChatFile(name: "a.pdf", mimeType: "application/pdf", byteSize: 10) }),
            ("card", message { $0.card = PostCard(url: URL(string: "https://example.com/p")!, platform: nil, authorName: "x", caption: "c", title: "t") }),
            ("notice", message { $0.kind = .notice }), ("notice that is marked", message { $0.kind = .notice; $0.isHidden = true }), ("text that is marked", message { $0.isHidden = true }), ("media that is marked", message { $0.media = [photo]; $0.isHidden = true }),
        ]
        try Contract.write("messages/cover-rule.json", [
            "_note": .string("""
                HiddenCoverRule and HiddenMessages of iOS. 'table' is the whole rule for one message: 'mark' is this visit's own Hide (true) or Unhide (false), null when there was none. 'others' is a hidden message for which only another one \
                was marked, unmarked, shown or sent in this visit. 'kinds' is what a message is by what it holds: whether a person can hide it, whether it carries media, and whether it is hidden in a chat that does not hide media and in one that does; \
                'by_the_chat' is hidden by the chat alone, so that Unhide has nothing to take away.
                """),
            "table": .array(table),
            "others": .array(zip(words, others).map { ["other_was": .string($0.0), "covered": .bool($0.1.isCovered(id: id, isHidden: true, carriesMedia: false))] }),
            "kinds": .array(kinds.map { name, m in
                ["holds": .string(name), "marked": .bool(m.isHidden), "can_hide": .bool(HiddenMessages.canHide(m)), "carries_media": .bool(HiddenMessages.carriesMedia(m)), "hidden": .bool(HiddenMessages.isHidden(m, hidesMedia: false)),
                 "hidden_where_the_chat_hides_media": .bool(HiddenMessages.isHidden(m, hidesMedia: true)), "by_the_chat": .bool(HiddenMessages.isHiddenByChat(m, hidesMedia: true))]
            }),
        ])
    }
}
