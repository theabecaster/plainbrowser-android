// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import Foundation
@testable import Messages
@testable import MessagesCore
import PlainSQLite
import Testing

/// `messages/friend-wait.json`: a text of a chat of two that waits for the other person's device, by the pinned engine.
@Suite(.serialized) struct PlainContractExportFriendWait {
    /// Ana writes, Ben's phone takes nothing. Only this file moves the clock.
    private struct Chat: Sendable {
        let server = FakeServer(), time = HandTime()
        let ana: TestDevice, ben: TestDevice, id: String, account: ID16, phone: ID16

        init() async throws {
            let server = server, time = time, base = URL(string: "https://fake.invalid")!
            await server.useClock(time.clock)
            func device() async -> TestDevice {
                await TestDevice.make(transport: server, baseURL: base, secret: "x", sleep: { await time.wait($0) }, now: { time.clock.now })
            }
            let ana = await device(), ben = await device()
            for (d, name) in [(ana, "ana"), (ben, "ben")] {
                try await d.signUp(name: name, handle: name)
                await d.engine.setActive(true)
                try await eventually("connected") { await d.probe.connection == .connected }
            }
            let account = try #require(ID16(uuidString: await ben.accountID)), chat = try await ana.engine.openConversation(withAccount: account.uuidString)
            _ = await ana.send("hi", in: chat)
            try await eventually("Ben has hi") { await ben.texts(in: chat) == ["hi"] }
            _ = await ben.send("hey", in: chat)
            try await eventually("Ana has hey") { await ana.texts(in: chat) == ["hi", "hey"] }
            (self.ana, self.ben, id, self.account) = (ana, ben, chat, account)
            phone = try #require(await ben.engine.own).device
            let store = try #require(await ana.engine.store)
            try await eventually("nothing on its way") { (try? await store.read { try $0.int("SELECT count(*) FROM outbox WHERE kind = 0") }) == 0 }
            await ben.engine.setActive(false)
            await server.setDormant(phone, true)
            await ana.engine.forgetDevicesForTest()
            time.hold()
        }

        var now: Int64 { Int64(time.clock.now) }
        func looks() async -> Int { await server.requests(forAccount: "ana").filter { $0 == "GET /v1/accounts/\(account.uuidString)/devices" }.count }

        struct Row: Equatable, Sendable { var attempts: Int64, next: Int64, waits: Bool }
        func first() async -> Row? {
            let store = await ana.engine.store
            return try? await store?.read { db in
                try PlainSQLite.Row.fetchOne(db, sql: "SELECT attempts, next_attempt_at, last_error FROM outbox WHERE kind = 0 ORDER BY id").map {
                    Row(attempts: $0["attempts"], next: $0["next_attempt_at"], waits: ($0["last_error"] as String?) == MessagesEngine.OutboxItem.prekeyWait)
                }
            }
        }

        func waiting(_ text: String) async throws -> String {
            let sent = await ana.send(text, in: id)
            try await eventually("\(text) waits") { await first()?.waits == true }
            return sent
        }

        /// The next look by itself, and its end.
        func look() async throws {
            let row = try #require(await first())
            // The phone rests for the first step of the ladder at least, also when the look is due sooner.
            let due = max(row.next, now + Int64(MessagesEngine.awayLookDelay(1)))
            try await eventually("the wait runs") { time.waits(until: due) }
            time.pass(to: due)
            try await eventually("looked") { await first().map { $0.attempts > row.attempts } == true }
        }

        func open() async {
            await ana.engine.setVisible(false, conversationID: id)
            await ana.engine.setVisible(true, conversationID: id)
        }

        func stop() async {
            time.release()
            for d in [ana, ben] {
                await d.engine.setActive(false)
                await d.probe.stop()
            }
        }
    }

    private func looks() async throws -> (ladder: ContractValue, signs: ContractValue) {
        let chat = try await Chat()
        _ = try await chat.waiting("one")
        var ladder = [ContractValue](), signs = [ContractValue]()
        func note() async throws {
            let row = try #require(await chat.first())
            ladder.append(["attempts": ContractValue(Int(row.attempts)), "wait_ms": ContractValue(Int(row.next - chat.now))])
        }
        try await note()
        for _ in 0..<12 {
            try await chat.look()
            try await note()
        }
        // The chat is opened so long after the last look, far before the next one by itself.
        for after in [1_000, 59_999, 60_000, 61_000] {
            try await chat.look()
            chat.time.pass(Double(after) / 1000)
            let before = try #require(await chat.first()), asked = await chat.looks()
            await chat.open()
            try await eventually("the sign counted") { await chat.first() != before }
            let row = try #require(await chat.first())
            signs.append([
                "after_ms": ContractValue(after), "asks_now": .bool(await chat.looks() > asked), "counts_as_a_look": .bool(row.attempts > before.attempts),
                "wait_ms": ContractValue(Int(row.next - chat.now)),
            ])
        }
        await chat.stop()
        return (.array(ladder), .array(signs))
    }

    private struct Case: Sendable {
        var name: String, age: Int64
        var isEdited = false, isAnswered = false, hasReaction = false, hadNoAnswer = false
    }

    private func sent(_ c: Case) async throws -> ContractValue {
        let chat = try await Chat()
        let written = chat.now, old = try await chat.waiting("one"), oldID = try #require(ID16(uuidString: old))
        if c.isEdited { try await chat.ana.engine.edit(messageID: old, conversationID: chat.id, text: "one, better") }
        let words = c.isEdited ? "one, better" : "one"
        var reply: String?
        if c.isAnswered { reply = await chat.ana.send("two", in: chat.id, replyTo: old) }
        if c.hasReaction { try await chat.ana.engine.react(emoji: "👍", messageID: old, conversationID: chat.id) }
        let store = try #require(await chat.ana.engine.store)
        if c.hadNoAnswer {
            let list = [MessagesEngine.UnansweredSend(client: old, conversation: chat.id, countdown: false, at: UInt64(written))]
            try await store.write { db in try db.setEngineValue(MessagesEngine.unansweredSendsKey, try JSONEncoder().encode(list)) }
        }
        // Ben's phone is back one look's gap before the chat is opened, and so the text goes at exactly its age.
        let gap = FixedChoices.messagesAwayLookGap + 1
        chat.time.pass(to: written + c.age - Int64(gap * 1000))
        try await eventually("looked") { await chat.first().map { $0.next > chat.now } == true }
        await chat.server.setDormant(chat.phone, false)
        await chat.ben.engine.setActive(true)
        try await eventually("Ben's phone has keys for today") { await chat.server.hasCurrentPrekey("ben", chat.phone) }
        chat.time.pass(gap)
        await chat.open()
        let expected = [words] + (c.isAnswered ? ["two"] : [])
        try await eventually("Ben has it") { await Array(chat.ben.texts(in: chat.id).dropFirst(2)) == expected }
        if c.hasReaction { try await eventually("and the reaction") { await chat.ben.item(words, in: chat.id)?.reactions.map(\.emoji) == ["👍"] } }
        try await eventually("nothing is left") { (try? await store.read { try $0.int("SELECT count(*) FROM outbox WHERE state IN (1, 2, 6)") }) == 0 }
        let posted = await chat.server.postedBundleClientIDs.map(\.uuidString)
        let here = try #require(await chat.ana.item(words, in: chat.id)), there = try #require(await chat.ben.item(words, in: chat.id))
        func ms(_ date: Date) -> Int64 { Int64((date.timeIntervalSince1970 * 1000).rounded()) }
        let isKept = try await store.read { try $0.int("SELECT count(*) FROM replay WHERE client_id = ?", [oldID.bytes]) } ?? 0
        var out: [(String, ContractValue)] = [
            ("name", .string(c.name)), ("age_ms", ContractValue(Int(c.age))), ("edited", .bool(c.isEdited)), ("answered", .bool(c.isAnswered)), ("reaction", .bool(c.hasReaction)),
            ("had_no_answer", .bool(c.hadNoAnswer)), ("fresh_id", .bool(!posted.contains(old) && here.id != old)), ("old_id_is_used_up", .bool(isKept > 0 && here.id != old)),
            ("words", .string(words)), ("edits_there", ContractValue(there.editCount)), ("written_here", ContractValue(Int(ms(here.sentAt) - written))),
            ("written_there", ContractValue(Int(ms(there.sentAt) - written))),
        ]
        if let reply {
            let answer = try #require(await chat.ben.item("two", in: chat.id))
            out += [("reply_has_fresh_id", .bool(!posted.contains(reply))), ("reply_finds_it", .bool(answer.reply?.messageID == there.id))]
        }
        await chat.stop()
        return .object(out)
    }

    @Test func write() async throws {
        // The server tells its time in whole seconds, so the limit itself could fall on either side.
        let day: Int64 = 86_400_000, edge = Int64(FixedChoices.messagesRenewIDAfter * 1000) + 1000
        let cases = [
            Case(name: "a day", age: day), Case(name: "a second before the limit", age: edge - 2000), Case(name: "a second past the limit", age: edge), Case(name: "75 days", age: 75 * day),
            Case(name: "edited, a day", age: day, isEdited: true), Case(name: "edited, a second past the limit", age: edge, isEdited: true),
            Case(name: "answered, a second past the limit", age: edge, isAnswered: true), Case(name: "a reaction, a second past the limit", age: edge, hasReaction: true),
            Case(name: "all of it, 75 days", age: 75 * day, isEdited: true, isAnswered: true, hasReaction: true),
            Case(name: "a try had no answer, a second past the limit", age: edge, hadNoAnswer: true),
        ]
        var out: [Int: ContractValue] = [:]
        for start in stride(from: 0, to: cases.count, by: 5) {
            try await withThrowingTaskGroup(of: (Int, ContractValue).self) { group in
                for i in start..<min(start + 5, cases.count) { group.addTask { (i, try await self.sent(cases[i])) } }
                for try await (i, v) in group { out[i] = v }
            }
        }
        let (ladder, signs) = try await looks()
        try Contract.write("messages/friend-wait.json", [
            "_note": "A text of a chat of two whose other person has no device that can take it. looks: the row after it began to wait and after each look that found nobody; wait_ms is the time to the next one by itself. signs: the chat is opened after_ms after the last look; asks_now says whether their devices are asked for at once, and wait_ms is the time to the next look after that. sent: the text goes at age_ms. fresh_id: it went under a new client id, and old_id_is_used_up when nothing under the old one is taken any more. written_here and written_there are the times both phones show, from the moment it was written.",
            "looks": ladder, "signs": signs, "sent": .array(cases.indices.map { out[$0]! }),
        ])
    }
}
