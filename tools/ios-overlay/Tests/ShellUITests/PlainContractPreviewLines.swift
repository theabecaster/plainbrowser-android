// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import Foundation
@_private(sourceFile: "MessagesEngine+Read.swift") @testable import Messages
import Testing

/// contract/vectors/messages/preview-lines.json (docs/plan/05, MS-229): a message's line in the list of chats and in a quote.
@Suite struct PlainContractExportPreviewLines {
    @Test func write() throws {
        let link = "https://example.com/a"
        typealias Line = (name: String, kind: StoredMessageKind, unsent: Bool, body: String?, title: String?, caption: String?, url: String?, kinds: [Int64])
        let lines: [Line] = [
            ("text", .text, false, "Hola", nil, nil, nil, []), ("text without words", .text, false, nil, nil, nil, nil, []), ("unsent", .text, true, "Hola", nil, nil, nil, []),
            ("card, all", .card, false, "note", "title", "caption", link, []), ("card, no note", .card, false, nil, "title", "caption", link, []), ("card, only a caption", .card, false, nil, nil, "caption", link, []), ("card, only its address", .card, false, nil, nil, nil, link, []), ("card, nothing", .card, false, nil, nil, nil, nil, []),
            ("media, a caption", .media, false, "caption", "2 Photos", nil, nil, [0, 0]), ("media, two photos", .media, false, nil, "stored", nil, nil, [0, 0]), ("media, a video", .media, false, nil, nil, nil, nil, [1]), ("media, kinds not known", .media, false, nil, "stored", nil, nil, []), ("media, nothing known", .media, false, nil, nil, nil, nil, []),
            ("file, a caption", .file, false, "caption", "Plan.pdf", nil, nil, []), ("file", .file, false, nil, "Plan.pdf", nil, nil, []), ("file, nothing", .file, false, nil, nil, nil, nil, []), ("undecryptable", .undecryptable, false, nil, nil, nil, nil, []),
        ]
        func line(_ kind: Int64, _ l: Line) -> String {
            MessagesEngine.previewText(kind: kind, state: l.unsent ? StoredMessageState.unsent.rawValue : 0, body: l.body, cardTitle: l.title, cardCaption: l.caption, cardURL: l.url, mediaKinds: l.kinds)
        }
        let unknown: Line = ("a kind of a later version", .text, false, "x", nil, nil, nil, [])
        // One step at a time: as one expression the compiler gives up on it.
        func entry(_ kind: Int64, _ l: Line) -> ContractValue {
            var all: [(String, ContractValue)] = [("name", .string(l.name)), ("kind", ContractValue(Int(kind))), ("unsent", .bool(l.unsent))]
            all.append(("body", ContractValue(l.body)))
            all.append(("title", ContractValue(l.title)))
            all.append(("caption", ContractValue(l.caption)))
            all.append(("url", ContractValue(l.url)))
            let kinds: [String] = l.kinds.map { String($0) }
            all.append(("media_kinds", ContractValue(kinds)))
            all.append(("is", .string(line(kind, l))))
            return .object(all)
        }
        var entries: [ContractValue] = []
        for l in lines { entries.append(entry(l.kind.rawValue, l)) }
        entries.append(entry(999, unknown))
        try Contract.write("messages/preview-lines.json", [
            "_note": """
                The line of a message in the list of chats and in a quote, by the pinned MessagesEngine. kind is the number the store keeps, 999 one of a later version. media_kinds: 0 a photo, \
                1 a video. Plain's own words are keys of the string catalog with their numbers, in English before the plural rules.
                """,
            "lines": .array(entries),
        ])
    }
}
