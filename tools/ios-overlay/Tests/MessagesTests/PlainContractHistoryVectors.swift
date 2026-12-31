// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import Foundation
@testable import Messages
@testable import MessagesCore
import PlainSQLite
import Testing

/// `messages/history-vectors.json` and `messages/history-deleted.json`: what a stored message says in the history log, and what a
/// phone does with each record that it reads there, by the pinned engine (MessagesEngine+History.swift).
@Suite(.serialized) struct PlainContractExportHistoryVectors {
    /// The iOS tests' own server; what this phone sends up to the log and asks it to forget does not go out, so it can be read here.
    private final class Kept: MessagesTransport {
        let inner: any MessagesTransport
        init(_ inner: any MessagesTransport) { self.inner = inner }
        func data(for request: URLRequest) async throws -> (Data, HTTPURLResponse) {
            if request.httpMethod == "POST", request.url?.path.hasPrefix("/v1/history/") == true { throw URLError(.notConnectedToInternet) }
            return try await inner.data(for: request)
        }
        func data(for request: URLRequest, limit: Int) async throws -> (Data, HTTPURLResponse) { try await inner.data(for: request, limit: limit) }
        func stream(for request: URLRequest) async throws -> (HTTPURLResponse, AsyncThrowingStream<Data, any Error>) { try await inner.stream(for: request) }
        func upload(_ request: URLRequest, fromFile file: URL, progress: @escaping @Sendable (Double) -> Void) async throws -> HTTPURLResponse { try await inner.upload(request, fromFile: file, progress: progress) }
        func download(_ request: URLRequest, limit: Int, to destination: URL, progress: @escaping @Sendable (Double) -> Void) async throws -> HTTPURLResponse { try await inner.download(request, limit: limit, to: destination, progress: progress) }
    }

    private static let ms: UInt64 = 1_798_365_471_000
    private static let chat = ID16(Contract.testID("history chat"))!, other = ID16(Contract.testID("history other chat"))!, ben = ID16(Contract.testID("history ben"))!, cat = ID16(Contract.testID("history cat"))!
    private static func client(_ n: UInt64) -> ID16 { Identifiers.clientID(timestampMs: ms + n, randomA: 1, randomB: n) }
    private static func quote(_ s: String?) -> String { s.map { "'" + $0.replacingOccurrences(of: "'", with: "''") + "'" } ?? "NULL" }
    /// The members sorted: iOS writes them in any order.
    private static func sorted(_ json: Data) throws -> String {
        String(decoding: try JSONSerialization.data(withJSONObject: try JSONSerialization.jsonObject(with: json), options: [.sortedKeys, .withoutEscapingSlashes]), as: UTF8.self)
    }

    // MARK: What a stored message sends up

    @Test func snapshots() async throws {
        typealias S = PlainContractExportHistoryVectors
        let text = StoredMessageKind.text.rawValue, card = StoredMessageKind.card.rawValue, url = "https://example.com/a?b=c", mention = MentionRange(account: S.cat, start: 3, length: 4)
        let cardData = try S.sorted(JSONEncoder().encode(StoredCardData(handle: "ana", video: true, durationMs: 4000, imageAspect: 1.5, thumb: Data([0xFF, 0xFE, 0xFD]), attachmentRowID: nil, mention: true, page: "https://example.com/")))
        struct Row { var name: String, columns: [(String, String)], reactions: [(ID16, String?, UInt64)] = [] }
        func row(_ name: String, _ columns: [(String, String)], _ reactions: [(ID16, String?, UInt64)] = []) -> Row { Row(name: name, columns: columns, reactions: reactions) }
        let received = "\(StoredMessageState.received.rawValue)", mentions = try S.sorted(Data(try #require(StoredMentions.bind([mention], to: "hi @cat")).utf8))
        let rows: [Row] = [
            row("a text", [("kind", "\(text)"), ("body", "'hi'")]), row("a text with every sort of character", [("kind", "\(text)"), ("body", S.quote("\"a/b\"\\\n\u{E9}\u{1F600}\u{2028}'"))]), row("an edited text", [("kind", "\(text)"), ("body", "'new'"), ("edit_count", "2"), ("edited_at", "\(S.ms + 50)"), ("last_effect_seq", "12")]),
            row("a text with a name in it", [("kind", "\(text)"), ("body", "'hi @cat'"), ("mentions", S.quote(mentions))]), row("a reply", [("kind", "\(text)"), ("body", "'yes'"), ("reply_to_author_id", "902"), ("reply_to_client_id", "x'\(S.client(77).bytes.map { String(format: "%02x", $0) }.joined())'")]),
            row("a card", [("kind", "\(card)"), ("card_url", S.quote(url))]), row("a card with all", [("kind", "\(card)"), ("body", "'look'"), ("card_url", S.quote(url)), ("card_title", "'T'"), ("card_caption", "'C'"), ("card_author", "'A'"), ("card_data", "CAST(\(S.quote(cardData)) AS BLOB)")]),
            row("photos", [("kind", "\(StoredMessageKind.media.rawValue)"), ("body", "'us'"), ("card_title", "'2 Photos'")]), row("a file", [("kind", "\(StoredMessageKind.file.rawValue)"), ("card_title", "'Plan.pdf'")]), row("a kind of a later version", [("kind", "\(StoredMessageKind.unsupported.rawValue)")]),
            row("reactions", [("kind", "\(text)"), ("body", "'hi'"), ("last_effect_seq", "9")], [(S.ben, "\u{2764}\u{FE0F}", 8), (S.cat, nil, 9)]), row("read", [("kind", "\(text)"), ("body", "'hi'"), ("delivered", "1"), ("read", "1")]), row("without the server's time", [("kind", "\(text)"), ("body", "'hi'"), ("server_at", "NULL")]),
            row("without a place yet", [("kind", "\(text)"), ("body", "'hi'"), ("seq", "NULL")]), row("unsent", [("kind", "\(text)"), ("state", "\(StoredMessageState.unsent.rawValue)")]),
        ]
        var out: [ContractValue] = []
        for r in rows {
            let store = try MessagesStore.inMemory()
            var columns: [(String, String)] = [("id", "1"), ("conversation_id", "900"), ("author_id", "901"), ("client_id", "x'\(S.client(1).bytes.map { String(format: "%02x", $0) }.joined())'"), ("seq", "7"), ("sort_key", "7"), ("membership_version", "1"), ("sent_at", "\(S.ms + 1)"), ("server_at", "\(S.ms + 5)"), ("state", received)]
            for c in r.columns { if let i = columns.firstIndex(where: { $0.0 == c.0 }) { columns[i] = c } else { columns.append(c) } }
            let insert = "INSERT INTO message(\(columns.map(\.0).joined(separator: ", "))) VALUES (\(columns.map(\.1).joined(separator: ", ")))", reactions = r.reactions
            let record = try await store.write { db -> HistoryRecord? in
                for (id, who) in [(901, S.ben), (902, S.cat)] { try db.execute(sql: "INSERT INTO contact(id, account_id, updated_at) VALUES (\(id), ?, 0)", arguments: [who.uuidString]) }
                try db.execute(sql: "INSERT INTO conversation(id, server_id, kind, state, last_activity_at, created_at) VALUES (900, ?, 1, 0, 0, 0)", arguments: [S.chat.uuidString])
                try db.execute(sql: insert)
                for (who, emoji, seq) in reactions {
                    try db.execute(sql: "INSERT INTO reaction(message_id, reactor_id, emoji, client_id, seq, sent_at) VALUES (1, ?, ?, ?, ?, ?)", arguments: [who == S.ben ? 901 : 902, emoji, S.client(100 + seq).bytes, Int64(seq), Int64(S.ms + 100 + seq)])
                }
                return try MessagesEngine.seedRecord(of: 1, in: db)
            }
            let said: ContractValue = switch record {
            case .snapshot(let s): ["kind": 2, "seq": .int(s.seq), "at": .int(s.at), "author": .string(s.author.uuidString), "client": .string(s.client.uuidString), "json": .string(try S.sorted(s.json))]
            case .unsent(let u): ["kind": 3, "seq": .int(u.seq), "at": .int(u.at), "author": .string(u.author.uuidString), "client": .string(u.client.uuidString)]
            case nil: .null
            default: throw Contract.Failure("another kind of record")
            }
            out.append(["name": .string(r.name), "row": .array(columns.dropFirst().map { [.string($0.0), .string($0.1)] }), "record": said])
        }
        try Contract.write("messages/history-vectors.json", [
            "_note": "What a stored message sends up to the account's history log, by the pinned engine. row: its columns as SQL (contract/schema has the table); contact 901 is Ben, 902 Cat. record: null when nothing goes up. json is what the record carries, with its members sorted; iOS writes them in any order, leaves out what is null, and writes bytes in base64. The record's layout, ids and seal are in account-data.json; what a phone does with a snapshot is in history-deleted.json.",
            "conversation": .string(S.chat.uuidString), "ben": .string(S.ben.uuidString), "cat": .string(S.cat.uuidString), "card_data": .string(cardData), "messages": .array(out),
        ])
    }

    // MARK: What a phone does with a record

    /// A step puts one record in the log, or does something on this phone.
    private enum Step {
        case snapshot(UInt64, seq: UInt64, String), unsent(UInt64, seq: UInt64), deleted(UInt64, seq: UInt64), chat, deleteHere(UInt64), clear(UInt64)
        var words: ContractValue {
            switch self {
            case .snapshot(let n, let seq, let json): ["do": "snapshot", "message": .int(n), "seq": .int(seq), "json": .string(json)]
            case .unsent(let n, let seq): ["do": "unsent", "message": .int(n), "seq": .int(seq)]
            case .deleted(let n, let seq): ["do": "deleted", "message": .int(n), "seq": .int(seq)]
            case .chat: ["do": "the chat comes"]
            case .deleteHere(let n): ["do": "delete for me", "message": .int(n)]
            case .clear(let seq): ["do": "the chat was deleted through", "seq": .int(seq)]
            }
        }
    }

    private static func json(_ body: String?, effect: Int64 = 0, edits: Int64 = 0, delivered: Bool = false, read: Bool = false, card: String? = nil, title: String? = nil, kind: StoredMessageKind = .text, reactions: [(ID16, String?, Int64)] = []) throws -> String {
        let s = HistorySnapshot(kind: Int64(kind.rawValue), sentAt: Int64(ms), body: body, cardURL: card, cardTitle: title, cardCaption: nil, cardAuthor: nil, cardData: nil, replyClient: nil, replyAuthor: nil, editCount: edits, editedAt: edits > 0 ? Int64(ms + 60) : nil, lastEffectSeq: effect, delivered: delivered, read: read,
                                reactions: reactions.map { .init(account: $0.0.uuidString, emoji: $0.1, client: client(100 + UInt64($0.2)).uuidString, seq: $0.2, sentAt: Int64(ms) + $0.2) }, mentionRanges: nil)
        return try sorted(JSONEncoder().encode(s))
    }

    private static func scripts() throws -> [(String, Bool, [Step])] {
        let hi = try json("hi"), newer = try json("newer", effect: 12, edits: 1), card = try json(nil, card: "https://example.com/", kind: .card), titled = try json(nil, card: "https://example.com/", title: "T", kind: .card), elsewhere = try json(nil, card: "https://example.org/", title: "O", kind: .card)
        let heart = try json("hi", reactions: [(ben, "\u{2764}\u{FE0F}", 8), (cat, "\u{1F44D}", 9)]), later = try json("hi", reactions: [(ben, nil, 10), (cat, "\u{1F44E}", 7)])
        return [
            ("a snapshot, twice", true, [.snapshot(1, seq: 7, hi), .snapshot(1, seq: 7, hi)]), ("a newer edit, then an older one", true, [.snapshot(1, seq: 7, hi), .snapshot(1, seq: 7, newer), .snapshot(1, seq: 7, hi)]), ("delivered and read only go up", true, [.snapshot(1, seq: 7, try json("hi", delivered: true)), .snapshot(1, seq: 7, try json("hi", read: true))]),
            ("reactions, a newer and an older one", true, [.snapshot(1, seq: 7, heart), .snapshot(1, seq: 7, later)]), ("a card gets its details once", true, [.snapshot(1, seq: 7, card), .snapshot(1, seq: 7, titled), .snapshot(1, seq: 7, try json(nil, card: "https://example.com/", title: "U", kind: .card))]), ("details of another link", true, [.snapshot(1, seq: 7, card), .snapshot(1, seq: 7, elsewhere)]),
            ("no JSON of ours", true, [.snapshot(1, seq: 7, "{}"), .snapshot(1, seq: 7, "[]"), .snapshot(1, seq: 7, hi)]), ("members a later version adds", true, [.snapshot(1, seq: 7, String(hi.dropLast()) + ",\"zNew\":[1]}")]),
            ("unsent, never seen", true, [.unsent(1, seq: 7)]), ("a snapshot, then unsent", true, [.snapshot(1, seq: 7, heart), .unsent(1, seq: 7)]), ("unsent, then a late snapshot", true, [.unsent(1, seq: 7), .snapshot(1, seq: 7, hi)]),
            ("deleted, then a late snapshot", true, [.deleted(1, seq: 7), .snapshot(1, seq: 7, hi)]), ("a snapshot, then deleted, then again", true, [.snapshot(1, seq: 7, hi), .deleted(1, seq: 7), .snapshot(1, seq: 7, newer)]), ("deleted, then its unsent place", true, [.deleted(1, seq: 7), .unsent(1, seq: 7)]), ("an unsent place, then deleted", true, [.unsent(1, seq: 7), .deleted(1, seq: 7)]),
            ("deleted before its chat is here", false, [.deleted(1, seq: 7), .chat, .snapshot(1, seq: 7, hi), .snapshot(2, seq: 8, hi)]), ("a snapshot waits for its chat", false, [.snapshot(1, seq: 7, hi), .chat]), ("deleted twice, first without a place", true, [.deleted(1, seq: 0), .deleted(1, seq: 7), .deleted(1, seq: 3)]),
            ("deleted here", true, [.snapshot(1, seq: 7, hi), .deleteHere(1), .snapshot(1, seq: 7, hi)]), ("a deleted chat covers it", true, [.clear(7), .deleted(1, seq: 7), .deleted(2, seq: 8), .snapshot(1, seq: 7, hi), .unsent(3, seq: 6), .snapshot(4, seq: 9, hi)]),
            ("a deleted chat takes the names in its range", true, [.deleted(1, seq: 7), .deleted(2, seq: 9), .deleted(3, seq: 0), .clear(8)]), ("one of three is deleted", true, [.snapshot(1, seq: 7, hi), .snapshot(2, seq: 8, hi), .snapshot(3, seq: 9, hi), .deleted(2, seq: 8)]),
        ]
    }

    private func run(_ hasChat: Bool, _ steps: [Step]) async throws -> [ContractValue] {
        typealias S = PlainContractExportHistoryVectors
        let server = FakeServer(), phone = await TestDevice.make(transport: Kept(server), baseURL: URL(string: "https://fake.invalid")!, secret: "x")
        try await phone.signUp(name: "ana", handle: "ana")
        let store = try #require(await phone.engine.store), keys = try #require(await phone.engine.accountDataKeys())
        func open() async throws {
            try await store.write { db in try db.execute(sql: "INSERT INTO conversation(id, server_id, kind, state, last_activity_at, created_at) VALUES (900, ?, 1, 0, 0, 0)", arguments: [S.chat.uuidString]) }
        }
        if hasChat { try await open() }
        // The names of the records the phone may want forgotten.
        var names: [Data: String] = [:]
        for n in UInt64(1)...4 {
            names[keys.snapshotRecordID(conversation: S.chat, author: S.ben, client: S.client(n))] = "snapshot of \(n)"
            names[keys.unsentRecordID(conversation: S.chat, author: S.ben, client: S.client(n))] = "unsent place of \(n)"
            names[keys.deletedRecordID(conversation: S.chat, author: S.ben, client: S.client(n))] = "deletion of \(n)"
        }
        var out: [ContractValue] = []
        for step in steps {
            var record: HistoryRecord?
            switch step {
            case .snapshot(let n, let seq, let json): record = .snapshot(.init(conversation: S.chat, seq: seq, at: S.ms + seq, author: S.ben, client: S.client(n), json: Data(json.utf8)))
            case .unsent(let n, let seq): record = .unsent(.init(conversation: S.chat, seq: seq, at: S.ms + seq, author: S.ben, client: S.client(n)))
            case .deleted(let n, let seq): record = .deleted(.init(conversation: S.chat, seq: seq, at: S.ms + 500, author: S.ben, client: S.client(n)))
            case .chat:
                try await open()
                // Any reading of the log takes in what waited.
                try Contract.require(await phone.engine.readHistory(), "the log was not read")
            case .deleteHere(let n):
                let entry = MessagesEngine.DeletedEntry(conversation: S.chat, author: S.ben, client: S.client(n), seq: 7, at: S.ms + 500)
                try await store.write { db in if let t = try MessagesEngine.deleteForMe(entry, in: db) { try MessagesEngine.noteForget([t], keys: keys, in: db) } }
            case .clear(let seq):
                try await store.write { db in
                    try db.execute(sql: "UPDATE conversation SET cleared_seq = ? WHERE id = 900", arguments: [Int64(seq)])
                    try MessagesEngine.retireDeletions(S.chat, through: seq, in: db)
                }
            }
            if let record {
                // The same record again has the same id, and a phone reads an id once: the log's copy is a new one, so it is not seen yet.
                let sealed = try keys.sealRecord(record)
                try await store.write { db in try db.execute(sql: "DELETE FROM history_seen WHERE record_id = ?", arguments: [sealed.id]) }
                await server.dropHistory("ana")
                await server.restoreHistory("ana", [sealed])
                try Contract.require(await phone.engine.readHistory(), "the log was not read")
            }
            let named = names
            let messages: [ContractValue] = try await store.read { db in
                try Row.fetchAll(db, sql: "SELECT * FROM message WHERE conversation_id = 900 ORDER BY sort_key").map { r -> ContractValue in
                    let id: Int64 = r["id"], state: Int64 = r["state"], client = ID16(blob: r["client_id"] as Data)
                    let reactions = try Row.fetchAll(db, sql: "SELECT c.account_id AS who, r.emoji, r.seq FROM reaction r JOIN contact c ON c.id = r.reactor_id WHERE r.message_id = ? ORDER BY r.seq", arguments: [id]).map { x -> ContractValue in
                        ["who": .string((x["who"] as String) == S.ben.uuidString ? "ben" : "cat"), "emoji": ContractValue(x["emoji"] as String?), "seq": ContractValue(Int(x["seq"] as Int64))]
                    }
                    func number(_ name: String) -> ContractValue { (r[name] as Int64?).map { ContractValue(Int($0)) } ?? .null }
                    let which: Int = (1...4).first(where: { (n: Int) -> Bool in S.client(UInt64(n)) == client }) ?? 0, isUnsent = state == Int64(StoredMessageState.unsent.rawValue)
                    return [
                        "message": ContractValue(which), "unsent": .bool(isUnsent), "seq": number("seq"), "sent_at": number("sent_at"), "server_at": number("server_at"), "body": ContractValue(r["body"] as String?), "card_url": ContractValue(r["card_url"] as String?), "card_title": ContractValue(r["card_title"] as String?),
                        "edit_count": number("edit_count"), "edited_at": number("edited_at"), "last_effect_seq": number("last_effect_seq"), "delivered": number("delivered"), "read": number("read"), "counted": number("counted"), "reactions": .array(reactions),
                    ]
                }
            }
            let deleted: [ContractValue] = try await store.read { db in
                try Row.fetchAll(db, sql: "SELECT target, seq, at FROM message_deleted").map { r -> (Int, ContractValue) in
                    let target: Data = r["target"], n: Int = (1...4).first(where: { (n: Int) -> Bool in MessagesEngine.historyTarget(S.chat, S.ben, S.client(UInt64(n))) == target }) ?? 0
                    return (n, ["message": ContractValue(n), "seq": ContractValue(Int(r["seq"] as Int64)), "at": ContractValue(Int(r["at"] as Int64))])
                }.sorted { $0.0 < $1.0 }.map(\.1)
            }
            let forget: [String] = try await store.read { db in
                try Data.fetchAll(db, sql: "SELECT record_id FROM history_forget").map { (id: Data) -> String in named[id] ?? "another" }.sorted()
            }
            let waits: Int64 = try await store.read { db in try db.int("SELECT count(*) FROM history_inbox") ?? 0 }
            out.append(["step": step.words, "messages": .array(messages), "deleted": .array(deleted), "to_forget": ContractValue(forget), "waiting_for_the_chat": ContractValue(Int(waits))])
        }
        await phone.engine.setActive(false)
        await phone.probe.stop()
        return out
    }

    @Test func records() async throws {
        typealias S = PlainContractExportHistoryVectors
        var out: [ContractValue] = []
        for (name, hasChat, steps) in try S.scripts() { out.append(["name": .string(name), "chat_is_here": .bool(hasChat), "steps": .array(try await run(hasChat, steps))]) }
        try Contract.write("messages/history-deleted.json", [
            "_note": "What a phone does with each record it reads in the account's history log, by the pinned engine: every step's record is new to it. All messages are Ben's, numbered; their record's time is ms + seq, a deletion's ms + 500. After each step: the chat's rows, the kept names of deleted messages, the records it asks the server to forget, and how many wait for a chat that is not here. A deletion that this phone makes itself is kept in the log too (kind 4), which these steps do not show; the queue's envelopes are in ledger.json.",
            "ms": .int(S.ms), "conversation": .string(S.chat.uuidString), "ben": .string(S.ben.uuidString), "cat": .string(S.cat.uuidString), "clients": .array((1...4).map { .string(S.client($0).uuidString) }), "scripts": .array(out),
        ])
    }
}
