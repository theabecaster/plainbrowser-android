// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import Foundation
@testable import Messages
import MessagesCore
import Testing

/// contract/vectors/messages/text-vectors.json (docs/plan/05, group M2): what the engine makes of texts.
@Suite struct PlainContractExportTextVectors {
    private func points(_ s: String) -> ContractValue { .string(s.unicodeScalars.map { String(format: "%04X", $0.value) }.joined(separator: " ")) }
    /// Long texts go in as parts: a piece and how often it comes.
    private struct Text {
        var parts: [(String, Int)]
        init(_ s: String) { parts = [(s, 1)] }
        init(_ parts: (String, Int)...) { self.parts = parts }
        var text: String { parts.map { String(repeating: $0.0, count: $0.1) }.joined() }
    }
    private func value(_ t: Text) -> ContractValue { .array(t.parts.map { ["text": points($0.0), "times": ContractValue($0.1)] }) }
    private func size(_ s: String) -> [(String, ContractValue)] {
        [("scalars", ContractValue(s.unicodeScalars.count)), ("sha256", ContractValue(Crypto.sha256(Data(s.utf8)).raw)), ("ends_in", points(String(String.UnicodeScalarView(s.unicodeScalars.suffix(6)))))]
    }

    /// The bodies the pinned engine sends, one for each call of its encoder. Kotlin reads them; it need not write the same bytes.
    private func encoded() throws -> [ContractValue] {
        let a = ID16(Contract.testID("encoded a"))!, b = ID16(Contract.testID("encoded b"))!, commit = Bytes32(Contract.testKey("encoded commit"))!, hash = Bytes32(Contract.testKey("encoded photo"))!
        let key = Base64URL.encode(Contract.testKey("encoded key")), sha = Base64URL.encode(Contract.testKey("encoded sha"))
        let ref: [String: Any] = ["id": a.uuidString, "key": key, "sha256": sha, "size": 1040, "type": "image/jpeg", "w": 640, "h": 480, "expires_at": 1_800_000_000_000 as Int64]
        let file: [String: Any] = ["id": a.uuidString, "key": key, "sha256": sha, "size": 1040, "type": "application/pdf", "name": "Plan.pdf", "expires_at": 1_800_000_000_000 as Int64], refData = try JSONSerialization.data(withJSONObject: ref, options: .sortedKeys)
        let mention = [MentionRange(account: b, start: 3, length: 3)]
        let all: [(String, Data)] = [
            ("text", BodyEncoder.text("hi e\u{301}\u{202E}/")), ("text with a mention", BodyEncoder.text("hi Ben", mentions: [b], ranges: mention)), ("text with a countdown", BodyEncoder.text("Dinner\n\u{23F1} 10 min", countdown: .init(durationS: 600, line: 9))),
            ("countdown, more time", BodyEncoder.text("+5 min", change: .extend(target: a))), ("countdown, cancelled", BodyEncoder.text("Cancelled", change: .cancel(target: a))), ("card", BodyEncoder.card(.init(url: "https://example.com/a"), text: nil)),
            ("card, all", BodyEncoder.card(.init(url: "https://example.com/a", title: String(repeating: "t", count: 301), caption: "c", author: "Ana", handle: "@ana", video: true, durationMs: 900, imageRef: refData), text: "look")), ("mention card", BodyEncoder.card(.init(url: "https://example.com/a", mention: CardMention(page: "https://example.com/p")), text: "")),
            ("media", BodyEncoder.media([ref, ref], text: "two")), ("file", BodyEncoder.file(file, text: nil)), ("other text under a file", BodyEncoder.replacingText(in: BodyEncoder.file(file, text: "old"), with: "new", mentions: [])), ("reaction", BodyEncoder.reaction(target: a, targetAuthor: b, emoji: "\u{1F44D}", remove: false)),
            ("reaction taken back", BodyEncoder.reaction(target: a, targetAuthor: b, emoji: "\u{1F44D}", remove: true)), ("edit", BodyEncoder.editText(target: a, text: "new")), ("unsend", BodyEncoder.unsend(target: a, targetSeq: 9)), ("delivered", BodyEncoder.receipt(.delivered, targets: [a])), ("read", BodyEncoder.receipt(.read, targets: [a, b], seq: 9)),
            ("profile", BodyEncoder.profile(name: "Ana")), ("profile with a photo", BodyEncoder.profile(name: "Ana", photo: .photo(refData))), ("profile without a photo", BodyEncoder.profile(name: String(repeating: "n", count: 65), photo: .none)), ("group name", BodyEncoder.groupMeta(commit: commit, name: "Trip", of: 4)),
            ("group photo", BodyEncoder.groupPhoto(commit: commit, ref: refData, hash: hash)), ("group photo taken away", BodyEncoder.groupPhoto(commit: commit, ref: nil, hash: nil, of: 4)), ("group photo wanted", BodyEncoder.groupPhotoWanted(commit: commit)), ("read receipts off", BodyEncoder.syncPrefs(readReceipts: false)),
            ("conversation deleted", BodyEncoder.syncDeleteConversation(a, throughSeq: 12, deleteID: b)), ("typing", BodyEncoder.typing(on: true)), ("met", BodyEncoder.met(n: Base64URL.encode(a.bytes))),
        ]
        return try all.map { name, body in
            _ = try Body.parse(body)
            return ["name": .string(name), "body": .string(String(decoding: body, as: UTF8.self)), "sha256": ContractValue(Crypto.sha256(body).raw)]
        }
    }

    @Test func write() throws {
        let link = "https://example.com/a", family = "\u{1F468}\u{200D}\u{1F469}\u{200D}\u{1F467}"
        let joins: [(String, Text, Text)] = [
            ("both", Text("see this"), Text(link)), ("no note", Text(""), Text(link)), ("a note of spaces", Text(" \n "), Text(link)), ("no link", Text("see this"), Text("")), ("neither", Text(""), Text("")), ("spaces around the note", Text(" see \n"), Text(link)),
            ("fits exactly", Text(("a", 3978)), Text(link)), ("one too long", Text(("a", 3979)), Text(link)), ("cut inside a family", Text(("a", 3975), (family, 1)), Text(link)), ("cut before a space", Text(("a", 3977), (" ", 1), ("b", 5)), Text(link)),
            ("the link fills it", Text("note"), Text((link, 1), ("a", 3979))), ("the link is too long alone", Text("note"), Text((link, 1), ("a", 3985))), ("room for the new line only", Text("note"), Text((link, 1), ("a", 3978))), ("only a note, too long", Text(("a", 4001)), Text("")),
            ("only a note, four bytes each", Text(("\u{1F600}", 4001)), Text("")), ("decomposed", Text(("e\u{301}", 4000)), Text("")),
        ]
        let files = ["Plan.pdf", ".hidden", "..a", "a/b\\c:d", "a\nb", "", "...", " a.txt ", "e\u{301}.txt", "\u{202E}fdp.exe", "a\tb", ". a", "\u{A0}a", "File"]
        let long: [Text] = [Text(("a", 255)), Text(("a", 256)), Text(("a", 252), (".pdf", 1)), Text(("a", 251), (".pdf", 1)), Text((".", 1), ("a", 255)), Text(("\u{1F600}", 256), (".pdf", 1)), Text(("a", 10), (".", 1), ("b", 250))]
        let mimes: [(String, String?)] = [("a.pdf", nil), ("a.PDF", nil), ("a.txt", nil), ("a.zip", nil), ("a.jpg", nil), ("a", nil), ("a.zzzz", nil), ("a.pdf", "Application/PDF"), ("a.pdf", "x"), ("a.pdf", ""), ("a.pdf", "text/plain; charset=utf-8"), ("a.zzzz", "a/b"), ("a.pdf", "text/x-é")]
        try Contract.write("messages/text-vectors.json", [
            "_note": """
                What the pinned Messages engine makes of texts (docs/plan/05, MS-190, 236, 245, 252). Texts that go in, and those that come out of names and notes, are code points in hex; \
                a long one is parts, each so many times, and what comes out is its length, its last scalars and the SHA-256 of its UTF-8. encoded: each body as the pinned BodyEncoder writes it. unreadable: what it writes (hex) of a text and a name with a character that Unicode keeps for no use, and whether the pin reads its own body. The words of titles are the keys of the string \
                catalog with their numbers, in English before the plural rules: "1 Photos, 1 Videos" is what the catalog then words. mime_types without a type given come from the system's own list by extension.
                """,
            "joined": .array(joins.map { name, note, tail in
                let is_ = MessagesNote.join(note.text, tail.text)
                return ContractValue.object([("name", .string(name)), ("note", value(note)), ("tail", value(tail)), ("cut", .bool(is_.noteCut)), ("room", ContractValue(MessagesNote.room(beside: tail.text)))] + size(is_.text))
            }),
            "file_names": .array(files.map { ["name": points($0), "is": points(MediaPreparer.fileName($0))] }),
            "long_file_names": .array(long.map { t in .object([("name", value(t))] + size(MediaPreparer.fileName(t.text))) }),
            "mime_types": .array(mimes.map { ["name": .string($0.0), "given": ContractValue($0.1), "is": .string(MediaPreparer.mimeType(forName: $0.0, given: $0.1))] }),
            "encoded": .array(try encoded()),
            "unreadable": .array([0xFDD0, 0xFDEF, 0xFFFE, 0xFFFF, 0x1FFFE, 0x10FFFF, 0xFFFD].map { (number: UInt32) -> ContractValue in
                let c = String(UnicodeScalar(number)!)
                let text = BodyEncoder.text("Hi" + c), name = BodyEncoder.profile(name: "Ana" + c)
                return ["character": points(c), "text": ContractValue(text), "text_is_read": .bool((try? Body.parse(text)) != nil), "name": ContractValue(name), "name_is_read": .bool((try? Body.parse(name)) != nil)]
            }),
            "media_titles": .array([(0, 1), (1, 1), (0, 2), (2, 2), (1, 2), (1, 3), (2, 3), (0, 10), (10, 10)].map { videos, total in
                ["videos": ContractValue(videos), "total": ContractValue(total), "is": .string(MessagesEngine.mediaTitle(videos: videos, total: total))]
            }),
        ])
    }
}
