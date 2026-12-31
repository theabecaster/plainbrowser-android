// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import Foundation
@testable import Messages
import PlainSQLite
import Testing

/// `messages/store/schema.json`: the database of Messages after its last migration, in the shape of iOS's own golden file for
/// the browser's database (Tests/StorageTests/Goldens/schema.json).
@Suite struct PlainContractExportMessagesSchema {
    @Test func schema() async throws {
        let store = try MessagesStore.inMemory()
        let (objects, migrations) = try await store.writer.read { db in
            let objects = try Row.fetchAll(db, sql: "SELECT type, name, tbl_name, sql FROM sqlite_master ORDER BY type, name")
                .map { row in (0 ..< 4).map { row[$0] as String? } }
            return (objects, try String.fetchAll(db, sql: "SELECT identifier FROM grdb_migrations ORDER BY rowid"))
        }
        try Contract.require(migrations == MessagesStore.migrator.identifiers, "a migration did not run")
        try Contract.require(migrations.last == "m28.reaction-evidence", "the last migration is another one: \(migrations.last ?? "none")")
        try Contract.write("messages/store/schema.json", [
            "migrations": ContractValue(migrations),
            "objects": .array(objects.map { row in .array(row.map { ContractValue($0) }) }),
        ])
    }
}
