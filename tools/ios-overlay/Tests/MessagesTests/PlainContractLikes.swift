// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import Foundation
@testable import Messages
@testable import MessagesCore
import Testing

/// `messages/likes.json`: the hearts that a phone keeps for its account, by the pinned CommentLikes.
@Suite struct PlainContractExportLikes {
    private typealias S = PlainContractExportLikes
    private static let ana = ID16(Contract.testID("likes ana"))!.uuidString, ben = ID16(Contract.testID("likes ben"))!.uuidString
    private static func id(_ n: Int) -> UUID { UUID(uuidString: String(format: "00000000-0000-4000-8000-%012x", n))! }
    private static func number(_ id: UUID) -> Int { Int(id.uuidString.suffix(12), radix: 16)! }

    /// One of the server's pages, or no answer.
    private enum Page { case ids([Int]), fails }
    private enum Step {
        case ask(String?), tap(Int, Bool, String), refresh(String, [Page], during: [Inside]), erase, reopen, broken
    }
    /// What happens on the phone while the second request of a refresh is on its way.
    private enum Inside { case tap(Int, Bool, String), erase }

    private actor Pages {
        let pages: [Page], inside: [Inside], store: CommentLikes
        private(set) var asked: [String?] = []
        init(_ pages: [Page], _ inside: [Inside], _ store: CommentLikes) { self.pages = pages; self.inside = inside; self.store = store }
        func next(_ cursor: String?) async throws -> (ids: [UUID], next: String?) {
            let n = asked.count
            asked.append(cursor)
            if n == min(1, pages.count - 1) {
                for i in inside {
                    switch i {
                    case .tap(let c, let on, let who): await store.set(on, comment: S.id(c), account: who)
                    case .erase: await store.erase()
                    }
                }
            }
            guard n < pages.count, case .ids(let list) = pages[n] else { throw URLError(.notConnectedToInternet) }
            return (list.map(S.id), n + 1 < pages.count ? "page\(n + 2)" : nil)
        }
    }

    /// A long list as its count and both ends.
    private static func short(_ ids: [Int]) -> ContractValue {
        ids.count <= 12 ? .array(ids.map { ContractValue($0) }) : ["count": ContractValue(ids.count), "first": .array(ids.prefix(3).map { ContractValue($0) }), "last": .array(ids.suffix(3).map { ContractValue($0) })]
    }

    private static func run(_ steps: [Step]) async throws -> [ContractValue] {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("plain-contract-likes-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let file = folder.appendingPathComponent("SiteComments/likes.json")
        var store = CommentLikes(directory: folder), out: [ContractValue] = []
        for step in steps {
            var said: ContractValue
            switch step {
            case .ask(let who):
                let liked = await store.liked(for: who).map(S.number).sorted()
                said = ["do": "ask", "account": ContractValue(who), "liked": S.short(liked)]
            case .tap(let c, let on, let who):
                await store.set(on, comment: S.id(c), account: who)
                said = ["do": "answered", "comment": ContractValue(c), "liked": .bool(on), "account": .string(who)]
            case .refresh(let who, let pages, let inside):
                let from = Pages(pages, inside, store), taken = await store.refresh(account: who) { try await from.next($0) }, asked = await from.asked
                let shown: [ContractValue] = pages.map { if case .ids(let l) = $0 { S.short(l) } else { "no answer" } }
                let during: [ContractValue] = inside.map { if case .tap(let c, let on, let who) = $0 { ["do": "answered", "comment": ContractValue(c), "liked": .bool(on), "account": .string(who)] } else { ["do": "erase"] } }
                said = ["do": "refresh", "account": .string(who), "pages": .array(shown), "meanwhile": .array(during), "requests": ContractValue(asked.count), "taken": .bool(taken), "stale_after": .bool(await store.isStale(for: who, interval: 3600))]
            case .erase:
                await store.erase()
                said = ["do": "erase"]
            case .reopen:
                store = CommentLikes(directory: folder)
                said = ["do": "start again"]
            case .broken:
                try Data("not json".utf8).write(to: file)
                store = CommentLikes(directory: folder)
                said = ["do": "start again with a broken file"]
            }
            struct Kept: Decodable { var account: String, ids: [UUID] }
            let data = try? Data(contentsOf: file), kept = data.flatMap { try? JSONDecoder().decode(Kept.self, from: $0) }
            out.append(["step": said, "file": kept.map { ["account": .string($0.account), "ids": S.short($0.ids.map(S.number))] } ?? (data == nil ? "none" : "broken")])
        }
        return out
    }

    @Test func write() async throws {
        let full = Array(1...CommentLikes.limit)
        let pages: [Page] = stride(from: 0, to: 6_000, by: 1_000).map { from in .ids(Array((from + 1)...(from + 1_000))) }
        let scripts: [(String, [Step])] = [
            ("hearts, one taken back, one liked again", [.ask(S.ana), .tap(1, true, S.ana), .tap(2, true, S.ana), .tap(3, true, S.ana), .tap(2, false, S.ana), .tap(1, true, S.ana), .ask(S.ana), .reopen, .ask(S.ana)]),
            ("another account", [.tap(1, true, S.ana), .ask(S.ben), .ask(S.ana)]), ("a tap of another account", [.tap(1, true, S.ana), .tap(2, true, S.ben), .ask(S.ben)]), ("signed out", [.tap(1, true, S.ana), .ask(nil), .ask(S.ana)]), ("cleared", [.tap(1, true, S.ana), .erase, .ask(S.ana), .tap(2, true, S.ana)]),
            ("the server's list, newest first", [.tap(9, true, S.ana), .refresh(S.ana, [.ids([5, 4]), .ids([4, 3])], during: []), .ask(S.ana)]), ("an empty list", [.tap(9, true, S.ana), .refresh(S.ana, [.ids([])], during: [])]), ("no answer to the first page", [.tap(9, true, S.ana), .refresh(S.ana, [.fails], during: [])]), ("no answer to the second page", [.tap(9, true, S.ana), .refresh(S.ana, [.ids([5]), .fails], during: [])]),
            ("a heart meanwhile", [.refresh(S.ana, [.ids([5, 4]), .ids([3])], during: [.tap(8, true, S.ana)])]), ("a heart meanwhile that the list has", [.refresh(S.ana, [.ids([5, 4]), .ids([3])], during: [.tap(4, true, S.ana)])]), ("a heart taken back meanwhile", [.refresh(S.ana, [.ids([5, 4]), .ids([3])], during: [.tap(5, false, S.ana)])]), ("a tap before the refresh is the server's to say", [.tap(5, false, S.ana), .tap(8, true, S.ana), .refresh(S.ana, [.ids([5, 4])], during: [])]),
            ("cleared meanwhile", [.tap(9, true, S.ana), .refresh(S.ana, [.ids([5]), .ids([3])], during: [.erase]), .ask(S.ana)]), ("another account meanwhile", [.refresh(S.ana, [.ids([5]), .ids([3])], during: [.tap(1, true, S.ben)]), .ask(S.ben)]),
            ("more than are kept", [.refresh(S.ana, pages, during: []), .tap(7_000, true, S.ana), .tap(4_999, true, S.ana), .tap(1, false, S.ana)]), ("a page over the bound", [.refresh(S.ana, [.ids(full + [6_000])], during: [])]), ("a broken file", [.tap(1, true, S.ana), .broken, .ask(S.ana), .tap(2, true, S.ana)]),
        ]
        var out: [ContractValue] = []
        for (name, steps) in scripts { out.append(["name": .string(name), "steps": .array(try await S.run(steps))]) }
        try Contract.write("messages/likes.json", [
            "_note": "The comments an account likes, as a phone keeps them, by the pinned CommentLikes. Each step, then the file: {\"account\": the account, \"ids\": [comment ids, the newest like last]}. Comments are numbers here; number n is the id 00000000-0000-4000-8000- and n in 12 hex digits. A list of more than 12 is its count and both ends. refresh: the pages of GET /v1/comments/liked, newest like first; meanwhile happens while the last but at most the second page is on its way. stale_after: whether the list counts as an hour old right after.",
            "most": ContractValue(CommentLikes.limit), "ana": .string(S.ana), "ben": .string(S.ben), "scripts": .array(out),
        ])
    }
}
