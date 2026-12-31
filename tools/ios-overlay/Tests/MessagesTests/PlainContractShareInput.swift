// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
// Beside it: PlainShare/SharedInput.swift
import Foundation
@testable import Messages
@testable import MessagesCore
import Testing
import UniformTypeIdentifiers

/// What the file beside this one takes from the extension's own values; `write` checks the number against the pin.
enum ShareChoices { static let maxTextScalars = 3000 }

/// `messages/share-input.json`: what the Share extension makes of what another app gives it, by the pinned SharedInput.
@Suite struct PlainContractExportShareInput {
    /// One item of the other app: its title, its text, and its parts in order.
    private struct Item {
        var title: String?, words: String?, parts: [(String, String)]
        init(_ parts: [(String, String)], title: String? = nil, words: String? = nil) { self.parts = parts; self.title = title; self.words = words }
    }

    @MainActor @Test func write() async throws {
        _ = try ContractScripts.inline("static let maxTextScalars = 3000", in: "../../../PlainShare/ShareViewController.swift")
        _ = try ContractScripts.inline("""
            if let url = content.url {
                return url.scheme?.lowercased() == "https" ? MessagesRules.maxTextScalars : MessagesNote.room(beside: url.absoluteString)
            }
            return MessagesNote.room(beside: content.text ?? "")
            """, in: "../../../PlainShare/ShareViewController.swift")
        let link = "https://example.com/a?b=c", smile = "\u{1F600}"
        let cases: [(String, [Item])] = [
            ("nothing", []), ("an item with nothing", [Item([])]), ("a link", [Item([("url", link)])]), ("a link and its title", [Item([("url", link)], title: "The page")]), ("a title that is the link", [Item([("url", link)], title: link)]), ("an empty title", [Item([("url", link)], title: "")]), ("a title in the item's text", [Item([("url", link)], words: "The page")]),
            ("both, the title counts", [Item([("url", link)], title: "The page", words: "words")]), ("a title of 301", [Item([("url", link)], title: String(repeating: "a", count: 301))]), ("a title of 300 smiles and one more", [Item([("url", link)], title: String(repeating: smile, count: 301))]),
            ("http", [Item([("url", "http://example.com/")])]), ("a link of another kind", [Item([("url", "mailto:a@example.com")])]), ("another kind, then a link", [Item([("url", "ftp://example.com/"), ("url", link)])]), ("two links", [Item([("url", link), ("url", "https://example.org/")])]), ("two items with a link", [Item([("url", link)], title: "One"), Item([("url", "https://example.org/")], title: "Two")]),
            ("a text", [Item([("text", "hello there")])]), ("two texts", [Item([("text", "one"), ("text", "two")])]), ("an item's title with a text", [Item([("text", "hello there")], title: "T")]), ("an empty text", [Item([("text", "")])]), ("a text of spaces", [Item([("text", " \n ")])]), ("a text of 3,000", [Item([("text", String(repeating: "a", count: 3000))])]), ("a text of 3,001", [Item([("text", String(repeating: "a", count: 3001))])]),
            ("the cut goes through a character of two", [Item([("text", String(repeating: "a", count: 2999) + "e\u{301}")])]), ("a text that is a link", [Item([("text", " \(link)\n")])]), ("a text that is a link of http", [Item([("text", "http://example.com")])]), ("a text with a link in it", [Item([("text", "see \(link)")])]), ("a text that is a link with no host", [Item([("text", "https:///a")])]),
            ("a text that is a link of another kind", [Item([("text", "mailto:a@example.com")])]), ("a text that is a name of a site", [Item([("text", "example.com")])]), ("an upper-case link as text", [Item([("text", "HTTPS://EXAMPLE.COM/")])]),
            ("a link, and a text that is its title", [Item([("url", link), ("text", " The page ")])]), ("a link, and a text before it", [Item([("text", "The page"), ("url", link)])]), ("a link, its title and a text", [Item([("url", link), ("text", "words")], title: "The page")]), ("a link, and a text with the link", [Item([("url", link), ("text", link)])]), ("a link, and a text with another link", [Item([("url", link), ("text", "The page https://example.org/")])]),
            ("a link, and a text of 301", [Item([("url", link), ("text", String(repeating: "a", count: 301))])]), ("a link, and a text of spaces", [Item([("url", link), ("text", "  ")])]), ("a link in one item, a text in the next", [Item([("url", link)]), Item([("text", "The page")])]), ("a text of a link, and a text", [Item([("text", link), ("text", "The page")])]),
        ]
        var out: [ContractValue] = []
        for (name, items) in cases {
            let given = items.map { item in
                let i = NSExtensionItem()
                if let t = item.title { i.attributedTitle = NSAttributedString(string: t) }
                if let t = item.words { i.attributedContentText = NSAttributedString(string: t) }
                i.attachments = item.parts.map { kind, value in
                    let p = NSItemProvider()
                    // The two types, each with only its own words, as a sharing app gives them.
                    if kind == "url" { p.registerObject(URL(string: value)! as NSURL, visibility: .all) } else { p.registerObject(value as NSString, visibility: .all) }
                    return p
                }
                return i
            }
            let content = await SharedInput.read(given)
            let room = if let url = content.url { url.scheme?.lowercased() == "https" ? MessagesRules.maxTextScalars : MessagesNote.room(beside: url.absoluteString) } else { MessagesNote.room(beside: content.text ?? "") }
            let said: [ContractValue] = items.map { item in ["title": ContractValue(item.title), "text": ContractValue(item.words), "parts": .array(item.parts.map { [$0.0: .string($0.1)] })] }
            out.append(["name": .string(name), "items": .array(said), "is": ["url": ContractValue(content.url?.absoluteString), "title": ContractValue(content.title), "text": ContractValue(content.text), "empty": .bool(content.isEmpty), "note_room": ContractValue(room)]])
        }
        try Contract.write("messages/share-input.json", [
            "_note": "What another app shares, and what Plain's share sheet makes of it, by the pinned SharedInput.swift. An item has a title and a text of its own, and parts: a link or a plain text. On Android an Intent has EXTRA_SUBJECT or EXTRA_TITLE for the title and EXTRA_TEXT for the part. note_room: how many scalars the person's own note may have beside it. Pictures are not here.",
            "text_limit": ContractValue(ShareChoices.maxTextScalars), "title_limit": 300, "cases": .array(out),
        ])
    }
}
