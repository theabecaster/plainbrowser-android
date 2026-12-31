// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import Foundation
@testable import Messages
import PlainSQLite
import Testing

/// contract/vectors/messages/store/secure-delete.json: words that leave a message leave the file too (docs/messages-storage.md of iOS, S4.3 and S10.4).
@Suite struct PlainContractExportSecureDelete {
    /// Marks no other text holds. SQLite keeps an index word as the letters after a shared beginning, so each begins with another letter.
    private static let words = ["quillonmark", "zephyrimark", "vortexamark", "jasperomark", "kelvinimark", "oblongamark"]

    @Test func write() async throws {
        let folder = FileManager.default.temporaryDirectory.appending(path: "plain-contract-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: folder) }
        let store = try MessagesStore.open(directory: folder), w = Self.words
        let setup = ["INSERT INTO contact(id, account_id, updated_at) VALUES (1, 'a', 0)", "INSERT INTO conversation(id, server_id, kind, state, last_activity_at, created_at) VALUES (1, 'c', 1, 0, 0, 0)"]
        func insert(_ id: Int, _ body: String?, _ title: String? = nil) -> String {
            func text(_ s: String?) -> String { s.map { "'\($0)'" } ?? "NULL" }
            return "INSERT INTO message(id, conversation_id, author_id, client_id, sort_key, membership_version, sent_at, kind, state, body, card_title) VALUES (\(id), 1, 1, x'0\(id)', \(id), 1, 0, 0, 0, \(text(body)), \(text(title)))"
        }
        let steps: [(String, [String])] = [
            ("written", setup + [insert(1, "\(w[0]) one"), insert(2, "\(w[1]) two"), insert(3, "\(w[2]) three"), insert(4, nil, "\(w[3]) four"), insert(5, "\(w[4]) five"), insert(6, "\(w[5]) \u{E9}t\u{E9}")]),
            ("edited", ["UPDATE message SET body = 'other words' WHERE id = 1"]), ("unsent", ["UPDATE message SET body = NULL, state = 4 WHERE id = 2"]), ("deleted", ["DELETE FROM message WHERE id IN (3, 4)"]), ("the conversation deleted", ["DELETE FROM conversation WHERE id = 1"]),
        ]
        var out: [ContractValue] = []
        for (name, sql) in steps {
            try await store.write { db in for line in sql { try db.execute(sql: line) } }
            // The WAL still holds what was there before; it is emptied, as the system does when the app closes the file.
            try await store.writer.writeWithoutTransaction { db in try db.checkpoint(.truncate) }
            let finds = try await store.read { db in try w.filter { try !Int64.fetchAll(db, sql: "SELECT rowid FROM message_search WHERE message_search MATCH ?", arguments: [$0]).isEmpty } }
            var file = Data()
            for suffix in ["", "-wal"] { file += (try? Data(contentsOf: folder.appending(path: "messages.sqlite" + suffix))) ?? Data() }
            // The first letters are enough: an index cuts a word where the next one begins.
            let holds = w.filter { file.range(of: Data($0.utf8)) != nil }
            out.append(["name": .string(name), "sql": ContractValue(sql), "search_finds": ContractValue(finds), "file_holds": ContractValue(holds)])
        }
        let settings = try await store.read { db in
            (try Int.fetchOne(db, sql: "PRAGMA secure_delete"), try Int.fetchOne(db, sql: "SELECT v FROM message_search_config WHERE k = 'secure-delete'"))
        }
        let accents = try await store.read { db in try String.fetchAll(db, sql: "SELECT k FROM message_search_config ORDER BY k") }
        try Contract.write("messages/store/secure-delete.json", [
            "_note": """
                Words that leave a message also leave its database file. Written with the pinned MessagesStore on a real file. After each step its write-ahead log is emptied; search_finds are the words the index still finds, \
                file_holds those whose letters are still in the file. pragma is PRAGMA secure_delete on the connection, index the setting of the full-text index, whose settings are index_settings.
                """,
            "words": ContractValue(w), "pragma": ContractValue(settings.0 ?? 0), "index": ContractValue(settings.1 ?? 0), "index_settings": ContractValue(accents), "steps": .array(out),
        ])
        try Contract.require(settings.0 == 1 && settings.1 == 1, "secure delete is off")
    }
}
