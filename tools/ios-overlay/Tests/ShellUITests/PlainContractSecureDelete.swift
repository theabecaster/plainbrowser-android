// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import Foundation
@testable import Messages
import PlainSQLite
@testable import Storage
import Testing

/// `storage/secure-delete-pragma.json`: what SQLite says about secure delete on the two stores of the app, opened by the pinned code on a simulator.
@Suite struct PlainContractExportSecureDeletePragma {
    @Test func write() async throws {
        let folder = FileManager.default.temporaryDirectory.appending(path: "plain-contract-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: folder) }
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let browser = try await AppDatabase.open(at: folder.appending(path: "browser.sqlite")), messages = try MessagesStore.open(directory: folder.appending(path: "messages"))
        let ask: @Sendable (Database) throws -> Int? = { db in try Int.fetchOne(db, sql: "PRAGMA secure_delete") }
        let options: @Sendable (Database) throws -> [String] = { db in try String.fetchAll(db, sql: "PRAGMA compile_options") }
        let answers = [
            ("the browser's store, the connection that writes", try await browser.writer.write(ask)), ("the browser's store, a connection that reads", try await browser.writer.read(ask)),
            ("the store of Messages, the connection that writes", try await messages.writer.write(ask)), ("the store of Messages, a connection that reads", try await messages.writer.read(ask)),
        ]
        try Contract.write("storage/secure-delete-pragma.json", [
            "_note": """
                What PRAGMA secure_delete answers on a connection of each store, opened on a file by the pinned code on a simulator: 0 off, 1 on, 2 fast. Only the store of Messages \
                sets it. The browser's store has what the system's SQLite is built with, and compile_options are its options with SECURE_DELETE in the name. The simulator has a build of its own of that \
                library, so a phone may differ there.
                """,
            "connections": .array(try answers.map { name, answer in
                guard let answer else { throw Contract.Failure("\(name): no answer") }
                return ["connection": .string(name), "secure_delete": ContractValue(answer)]
            }),
            "compile_options": .string(try await browser.writer.read(options).filter { $0.contains("SECURE_DELETE") }.joined(separator: " ")),
        ])
    }
}
