// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import Foundation
@testable import Messages
@testable import MessagesCore
import PlainSQLite
import Synchronization
import Testing

/// `messages/accept/accept-rules.json`: when an accept counts, by the pinned engine (MessagesEngine+AcceptProof.swift).
@Suite(.serialized) struct PlainContractExportAcceptRules {
    private static let base = URL(string: "https://fake.invalid")!
    private static let from = FixedChoices.messagesAcceptProofRequiredFromMs

    /// The phone's own clock, moved by hand.
    private final class Clock: Sendable {
        let ms: Mutex<UInt64>
        init(_ start: UInt64) { ms = Mutex(start) }
        func set(_ to: UInt64) { ms.withLock { $0 = to } }
        var now: UInt64 { ms.withLock { $0 } }
    }

    private func folder() -> URL { FileManager.default.temporaryDirectory.appending(path: "plain-contract-\(UUID().uuidString)") }
    private func has(_ d: URL) -> Bool { FileManager.default.fileExists(atPath: d.appending(path: MessagesEngine.acceptLatchFile).path) }
    private func engine(_ server: FakeServer, _ directory: URL, _ clock: Clock) async -> TestDevice { await TestDevice.make(transport: server, baseURL: Self.base, secret: "x", directory: directory, now: { clock.now }) }

    // MARK: The mark

    /// Each script is a list of words; "ask" and "ask_file" give answers.
    private func marks() async throws -> ContractValue {
        let scripts: [(String, [String])] = [
            ("the date comes with no proof ever seen", ["clock -1", "ask", "clock 0", "ask"]), ("one millisecond before is before", ["clock -1", "ask", "restart", "ask"]),
            ("the clock is turned back after the mark", ["clock 0", "ask", "clock -100000", "ask", "restart", "ask"]), ("turned back before anyone asked", ["clock 5000", "clock -5000", "ask"]),
            ("restart after the date", ["clock 5000", "ask", "restart", "ask"]), ("the file cannot be written, then can", ["clock 0", "folder gone", "ask", "ask", "folder back", "clock -5000", "ask"]),
            ("the file cannot be written, and the app starts again with its clock back", ["clock 0", "folder gone", "ask", "folder back", "clock -5000", "restart", "ask"]),
            ("the file was there already", ["clock -5000", "file put there", "ask"]), ("the file comes after the first question of a run", ["clock -5000", "ask", "file put there", "ask", "restart", "ask"]),
        ]
        var out: [ContractValue] = []
        for (name, words) in scripts {
            let directory = folder(), clock = Clock(Self.from - 100_000), server = FakeServer()
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            defer { try? FileManager.default.removeItem(at: directory) }
            var phone = await engine(server, directory, clock), steps: [ContractValue] = []
            for word in words {
                var step: [(String, ContractValue)] = [("do", .string(word))]
                switch word {
                case "ask":
                    step.append(("needs_proof", .bool(await phone.engine.acceptNeedsProof())))
                    step.append(("file_is_there", .bool(has(directory))))
                case "restart":
                    await phone.probe.stop()
                    phone = await engine(server, directory, clock)
                case "folder gone": try FileManager.default.removeItem(at: directory)
                case "folder back": try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
                case "file put there": try Data().write(to: directory.appending(path: MessagesEngine.acceptLatchFile))
                default:
                    guard word.hasPrefix("clock "), let off = Int64(word.dropFirst(6)) else { throw Contract.Failure("no such step: \(word)") }
                    clock.set(UInt64(Int64(Self.from) + off))
                }
                steps.append(.object(step))
            }
            await phone.probe.stop()
            out.append(["name": .string(name), "steps": .array(steps)])
        }
        return .array(out)
    }

    /// Sign Out leaves the mark for the next account.
    private func signOut() async throws -> ContractValue {
        let directory = folder(), server = FakeServer()
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let first = await TestDevice.make(transport: server, baseURL: Self.base, secret: "x", directory: directory)
        await first.engine.setAcceptProofFrom(.max)
        try await first.signUp(name: "ana", handle: "ana")
        let before = await first.engine.acceptNeedsProof()
        await first.engine.setAcceptProofFrom(0)
        let after = await first.engine.acceptNeedsProof()
        try await first.engine.signOut()
        await first.engine.leavingTask?.value
        await first.engine.setActive(false)
        await first.probe.stop()
        let left = has(directory), next = await TestDevice.make(transport: server, baseURL: Self.base, secret: "x", directory: directory)
        await next.engine.setAcceptProofFrom(.max)
        try await next.signUp(name: "cat", handle: "cat")
        let again = await next.engine.acceptNeedsProof()
        await next.engine.setActive(false)
        await next.probe.stop()
        return ["before_the_date": .bool(before), "after_the_date": .bool(after), "file_after_sign_out": .bool(left), "another_account_with_the_clock_back": .bool(again)]
    }

    // MARK: What the server says, and what of it counts

    private func connect(_ d: TestDevice) async throws {
        await d.engine.setActive(true)
        try await eventually("connected", seconds: 30) { await d.probe.connection == .connected }
    }

    private func signUp(_ server: FakeServer, _ handle: String, after: Bool) async throws -> TestDevice {
        let d = await TestDevice.make(transport: server, baseURL: Self.base, secret: "x")
        try await d.signUp(name: handle, handle: handle)
        await d.engine.setAcceptProofFrom(after ? 0 : .max)
        try await connect(d)
        return d
    }

    private func state(_ d: TestDevice, _ conversation: String) async throws -> (waits: Bool, proven: Bool) {
        let store = try #require(await d.engine.store), waits = await d.engine.waitsSQL()
        let row = try await store.read { db in
            try Row.fetchOne(db, sql: "SELECT \(waits) AS waits, c.accept_proven FROM conversation c WHERE c.server_id = ?", arguments: [conversation]).map { ($0["waits"] as Int64, $0["accept_proven"] as Int64) }
        }
        guard let row else { throw Contract.Failure("the chat is not there") }
        return (row.0 == 1, row.1 == 1)
    }

    /// Ana asked Ben; the server says he accepted, with this statement of his.
    private func answers() async throws -> ContractValue {
        let kinds = ["absent", "unreadable", "by the asker's own device", "for another chat", "for another request", "names another asker", "from an unknown device", "a changed signature", "from the time long before the request", "from the far future", "valid"]
        // Each on phones of its own; six at a time.
        let cases = [false, true].flatMap { after in kinds.map { (after, $0) } }
        var out: [Int: ContractValue] = [:]
        for start in stride(from: 0, to: cases.count, by: 6) {
            try await withThrowingTaskGroup(of: (Int, ContractValue).self) { group in
                for i in start..<min(start + 6, cases.count) { group.addTask { (i, try await self.answer(cases[i].1, after: cases[i].0)) } }
                for try await (i, v) in group { out[i] = v }
            }
        }
        return .array(cases.indices.map { out[$0]! })
    }

    private func answer(_ kind: String, after: Bool) async throws -> ContractValue {
        let server = FakeServer()
        await server.setDMRequestsAtCreate(true)
        let ana = try await signUp(server, "ana", after: after), ben = try await signUp(server, "ben", after: after)
        let conversation = try await ana.engine.add(try await ana.engine.check(handle: "ben", k: nil, scanned: false), n: nil)
        try await eventually("Ben's request") { await ben.probe.requests.contains { $0.id == conversation } }
        let id = try #require(ID16(uuidString: conversation)), anaID = try #require(ID16(uuidString: await ana.accountID)), benID = try #require(ID16(uuidString: await ben.accountID))
        let create = try #require(await ana.engine.chain(of: id)?.receive.first?.commit), now = await ana.engine.nowMs
        let his = try #require(await ben.engine.own), anaKey = try #require(await ana.engine.deviceKey), benKey = try #require(await ben.engine.deviceKey)
        let other = ID16(uuidString: "0f0f0f0f-0f0f-4f0f-8f0f-0f0f0f0f0f0f")!, hour: UInt64 = 3_600_000
        func statement(chat: ID16? = nil, hash: Bytes32? = nil, asker: ID16? = nil, device: ID16? = nil, at: UInt64? = nil) -> AcceptStatement {
            AcceptStatement(conversationID: chat ?? id, requestHash: hash ?? create.commitHash, requesterAccount: asker ?? anaID, acceptorAccount: benID, acceptorDevice: device ?? his.device, issuedAt: at ?? now)
        }
        func sent(_ s: AcceptStatement, change: Bool = false) throws -> FakeServer.Proof {
            let signed = try SignedAccept(signing: s, with: benKey)
            var sig = signed.sig
            if change { sig[sig.startIndex] ^= 1 }
            return FakeServer.Proof(ap: Base64URL.encode(signed.ap), sig: Base64URL.encode(sig))
        }
        let proof: FakeServer.Proof?
        switch kind {
        case "absent": proof = nil
        case "unreadable": proof = .init(ap: "eA", sig: "eA")
        case "by the asker's own device":
            let signed = try SignedAccept(signing: statement(), with: anaKey)
            proof = .init(ap: Base64URL.encode(signed.ap), sig: Base64URL.encode(signed.sig))
        case "for another chat": proof = try sent(statement(chat: other))
        case "for another request": proof = try sent(statement(hash: Bytes32(Data(repeating: 7, count: 32))!))
        case "names another asker": proof = try sent(statement(asker: other))
        case "from an unknown device": proof = try sent(statement(device: other))
        case "a changed signature": proof = try sent(statement(), change: true)
        case "from the time long before the request": proof = try sent(statement(at: create.commit.issuedAt - 24 * hour))
        case "from the far future": proof = try sent(statement(at: now + 24 * hour))
        default: proof = try sent(statement())
        }
        await server.forgeAccepted(conversation, by: benID.uuidString, proof: proof, to: "ana")
        // Time for an answer that counts; one that does not count changes nothing.
        for _ in 0..<30 {
            if try await !state(ana, conversation).waits { break }
            try await Task.sleep(for: .milliseconds(50))
        }
        let end = try await state(ana, conversation)
        let row: ContractValue = ["statement": .string(kind), "phone_is_past_the_date": .bool(after), "still_waits": .bool(end.waits), "proven": .bool(end.proven), "mark_set": .bool(await ana.engine.acceptLatched)]
        for d in [ana, ben] {
            await d.engine.setActive(false)
            await d.probe.stop()
        }
        return row
    }

    // MARK: What a stored chat needs

    private func stored() async throws -> ContractValue {
        let server = FakeServer(), early = Clock(Self.from - 1), late = Clock(Self.from), before = folder(), past = folder()
        for d in [before, past] { try FileManager.default.createDirectory(at: d, withIntermediateDirectories: true) }
        defer { for d in [before, past] { try? FileManager.default.removeItem(at: d) } }
        let a = await engine(server, before, early), b = await engine(server, past, late), sql = (await a.engine.waitsSQL(), await b.engine.waitsSQL())
        await a.probe.stop()
        await b.probe.stop()
        func message(_ author: Int, _ kind: StoredMessageKind, seq: Int? = 5) -> String {
            "INSERT INTO message(id, conversation_id, author_id, client_id, seq, sort_key, membership_version, sent_at, kind, state) VALUES (1, 1, \(author), x'01', \(seq.map { "\($0)" } ?? "NULL"), 1, 1, 0, \(kind.rawValue), 3)"
        }
        func change(_ version: Int, by actor: Int) -> String { "INSERT INTO membership_change(conversation_id, version, seq, actor_id, commit_hash, change) VALUES (1, \(version), \(version), \(actor), x'00', x'00')" }
        // Contact 1 is the person of this phone, 2 the friend.
        let extra: [(String, [String])] = [
            ("nothing else", []), ("the friend wrote a text", [message(2, .text)]), ("the friend sent a photo", [message(2, .media)]), ("the friend sent a card", [message(2, .card)]), ("the friend sent a file", [message(2, .file)]),
            ("the friend sent a kind this build does not know", [message(2, .unsupported)]), ("a line of the system", [message(2, .system)]), ("a message of the friend that cannot be opened", [message(2, .undecryptable)]), ("a text of the friend without a place", [message(2, .text, seq: nil)]),
            ("one's own text", [message(1, .text)]), ("the friend made the chat", [change(1, by: 2)]), ("one made it oneself", [change(1, by: 1)]), ("the friend changed it later", [change(1, by: 1), change(2, by: 2)]),
        ]
        var out: [ContractValue] = []
        for kind in [0, 1] {
            for asked in [0, 1] {
                for proven in [0, 1] {
                    for (name, lines) in extra {
                        let store = try MessagesStore.inMemory()
                        let row = try await store.write { db -> (Bool, Bool) in
                            for (id, account) in [(1, "A"), (2, "B")] { try db.execute(sql: "INSERT INTO contact(id, account_id, updated_at) VALUES (\(id), '\(account)', 0)") }
                            try db.execute(sql: "INSERT INTO conversation(id, server_id, kind, state, last_activity_at, created_at, peer_contact_id, outgoing_request, accept_proven) VALUES (1, 'C', \(kind), 0, 0, 0, 2, \(asked), \(proven))")
                            for line in lines { try db.execute(sql: line) }
                            func waits(_ sql: String) throws -> Bool { try Int64.fetchOne(db, sql: "SELECT \(sql) FROM conversation c WHERE c.id = 1") == 1 }
                            return (try waits(sql.0), try waits(sql.1))
                        }
                        out.append(["group": .bool(kind == 1), "server_says_waiting": .bool(asked == 1), "proven": .bool(proven == 1), "holds": .string(name), "waits_before": .bool(row.0), "waits_after": .bool(row.1)])
                    }
                }
            }
        }
        return .array(out)
    }

    // MARK: The last gate

    private func gate() async throws -> ContractValue {
        let server = FakeServer(), a = ID16(uuidString: "11111111-2222-4333-8444-555555555555")!
        let b64 = Base64URL.encode(Contract.testKey("accept gate")), ref: [String: Any] = ["id": a.uuidString, "key": b64, "sha256": b64, "size": 1040, "type": "image/jpeg", "w": 640, "h": 480, "expires_at": 1_800_000_000_000 as Int64]
        let paper: [String: Any] = ["id": a.uuidString, "key": b64, "sha256": b64, "size": 1040, "type": "application/pdf", "name": "Plan.pdf", "expires_at": 1_800_000_000_000 as Int64]
        let bodies: [(String, StoredOutboxKind, Data, Bool?)] = [
            ("text", .message, BodyEncoder.text("hi"), nil), ("photo", .message, BodyEncoder.media([ref], text: nil), nil), ("file", .message, BodyEncoder.file(paper, text: nil), nil), ("card", .message, BodyEncoder.card(.init(url: "https://example.com/a"), text: nil), nil),
            ("reaction", .reaction, BodyEncoder.reaction(target: a, targetAuthor: a, emoji: "\u{1F44D}", remove: false), nil), ("unsend", .unsend, BodyEncoder.unsend(target: a, targetSeq: 9), nil),
            ("name and photo by itself", .control, BodyEncoder.profile(name: "Ana"), nil), ("name and photo, marked as by itself", .control, BodyEncoder.profile(name: "Ana"), false), ("name and photo with a message", .control, BodyEncoder.profile(name: "Ana"), true), ("a body that cannot be read", .message, Data("x".utf8), nil),
        ]
        var out: [ContractValue] = []
        for after in [false, true] {
            let ana = try await signUp(server, after ? "ana2" : "ana1", after: after), store = try #require(await ana.engine.store)
            await ana.engine.setActive(false)
            let chat = ID16(uuidString: "0f0f0f0f-0f0f-4f0f-8f0f-0f0f0f0f0f0f")!
            try await store.write { db in
                try db.execute(sql: "INSERT INTO contact(id, account_id, updated_at) VALUES (901, 'F', 0)")
                try db.execute(sql: "INSERT INTO conversation(id, server_id, kind, state, last_activity_at, created_at, peer_contact_id) VALUES (900, ?, 0, 0, 0, 0, 901)", arguments: [chat.uuidString])
            }
            let nobody = await TestDevice.make(transport: server, baseURL: Self.base, secret: "x")
            await nobody.engine.setAcceptProofFrom(after ? 0 : .max)
            for (name, kind, body, along) in bodies {
                var content = OutboxContent(body: body, envelopeClass: EnvelopeClass.message.rawValue, audience: .members)
                content.withMessage = along
                let item = MessagesEngine.OutboxItem(id: 1, clientID: a, conversation: chat, conversationRow: 900, messageID: nil, kind: kind, content: content, state: .ready, attempts: 0, createdAt: 0, bundle: nil, messageClient: nil)
                var row: [(String, ContractValue)] = [("body", .string(name)), ("phone_is_past_the_date", .bool(after))]
                for (state, asked, proven, group) in [("server_says_waiting", 1, 0, 0), ("server_says_accepted", 0, 0, 0), ("proven", 0, 1, 0), ("group", 1, 0, 1)] {
                    try await store.write { db in try db.execute(sql: "UPDATE conversation SET outgoing_request = \(asked), accept_proven = \(proven), kind = \(group) WHERE id = 900") }
                    row.append((state, .bool(await ana.engine.mayPost(item))))
                }
                row.append(("no_store", .bool(await nobody.engine.mayPost(item))))
                out.append(.object(row))
            }
            await nobody.probe.stop()
            await ana.probe.stop()
        }
        return .array(out)
    }

    @Test func write() async throws {
        let marks = try await marks(), out = try await signOut(), answers = try await answers(), stored = try await stored(), gate = try await gate()
        try Contract.write("messages/accept/accept-rules.json", [
            "_note": """
                When a friend's accept counts, by the pinned engine. mark: scripts on one phone; 'clock n' puts its own clock n ms from the date, 'folder gone' and 'folder back' take away and return the folder the mark is in, so that it cannot be written, 'restart' starts the app again. \
                sign_out: the mark stays for the next account. answers: this phone asked, and the server says the friend accepted, with such a statement. stored: whether a chat waits, before and after the date. \
                may_post: the question asked just before each post, true to send, for a direct chat in each state, a group, and a phone whose store is not open. The bytes of statements are in contract/messages-fixtures/accept-proof.json.
                """,
            "from_ms": .string("\(Self.from)"), "file": .string(MessagesEngine.acceptLatchFile), "mark": marks, "sign_out": out, "answers": answers, "stored": stored, "may_post": gate,
        ])
    }
}
