// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import Foundation
@testable import Messages
@testable import MessagesCore
import PlainSQLite
import Synchronization
import Testing

/// `messages/outbox-answers.json`: what a message in the outbox becomes after each answer of the server, by the pinned engine.
@Suite(.serialized) struct PlainContractExportOutboxAnswers {
    /// The iOS tests' own server, whose answer to a bundle can be another one.
    private final class Between: MessagesTransport {
        struct Answer { var status: Int, body: String, wait: String? }
        let inner: any MessagesTransport
        let next = Mutex<[Answer]>([]), posted = Mutex<[Data]>([])
        init(_ inner: any MessagesTransport) { self.inner = inner }

        func data(for request: URLRequest) async throws -> (Data, HTTPURLResponse) {
            guard request.httpMethod == "POST", let url = request.url, url.path == "/v1/bundles" else { return try await inner.data(for: request) }
            posted.withLock { $0.append(request.httpBody ?? Data()) }
            guard let answer = next.withLock({ $0.isEmpty ? nil : $0.removeFirst() }) else { return try await inner.data(for: request) }
            guard answer.status > 0 else { throw URLError(.networkConnectionLost) }
            var headers = ["Content-Type": "application/json"]
            headers["Retry-After"] = answer.wait
            return (Data(answer.body.utf8), HTTPURLResponse(url: url, statusCode: answer.status, httpVersion: "HTTP/1.1", headerFields: headers)!)
        }
        func data(for request: URLRequest, limit: Int) async throws -> (Data, HTTPURLResponse) { try await inner.data(for: request, limit: limit) }
        func stream(for request: URLRequest) async throws -> (HTTPURLResponse, AsyncThrowingStream<Data, any Error>) { try await inner.stream(for: request) }
        func upload(_ request: URLRequest, fromFile file: URL, progress: @escaping @Sendable (Double) -> Void) async throws -> HTTPURLResponse { try await inner.upload(request, fromFile: file, progress: progress) }
        func download(_ request: URLRequest, limit: Int, to destination: URL, progress: @escaping @Sendable (Double) -> Void) async throws -> HTTPURLResponse { try await inner.download(request, limit: limit, to: destination, progress: progress) }
    }

    private struct Row: Equatable { var state: Int64, attempts: Int64, next: Int64, error: String?, bundle: Bool }

    private func one(_ name: String, _ answers: [Between.Answer]) async throws -> ContractValue {
        let fake = FakeServer(), between = Between(fake), stopped = Mutex<UInt64?>(nil), base = URL(string: "https://fake.invalid")!
        let now: @Sendable () -> UInt64 = { stopped.withLock { $0 } ?? UInt64(Date().timeIntervalSince1970 * 1000) }
        let ana = await TestDevice.make(transport: between, baseURL: base, secret: "x", now: now), ben = await TestDevice.make(transport: fake, baseURL: base, secret: "x")
        for (d, handle) in [(ana, "ana"), (ben, "ben")] {
            try await d.signUp(name: handle, handle: handle)
            await d.engine.setActive(true)
            try await eventually("connected", seconds: 30) { await d.probe.connection == .connected }
        }
        let chat = try await ana.engine.add(try await ana.engine.check(handle: "ben", k: nil, scanned: false), n: nil), store = try #require(await ana.engine.store)
        // What goes out by itself after the chat was made is sent before the clock stands still.
        try await eventually("nothing waits", seconds: 30) { (try? await store.read { db in try Int64.fetchOne(db, sql: "SELECT count(*) FROM outbox") }) == 0 }
        try await Task.sleep(for: .milliseconds(150))
        stopped.withLock { $0 = UInt64(Date().timeIntervalSince1970 * 1000) }
        between.posted.withLock { $0 = [] }
        between.next.withLock { $0 = answers }
        _ = await ana.send("hello", in: chat)
        func rows() async throws -> Row? {
            try await store.read { db in
                try PlainSQLite.Row.fetchOne(db, sql: "SELECT state, attempts, next_attempt_at, last_error, bundle IS NOT NULL AS b FROM outbox WHERE kind = 0").map {
                    Row(state: $0["state"], attempts: $0["attempts"], next: $0["next_attempt_at"], error: $0["last_error"], bundle: ($0["b"] as Int64) == 1)
                }
            }
        }
        // Settled: the answers are used up and the row stays the same.
        var last: Row?, same = 0, closed = false
        do { last = try await rows() } catch is StoreRetired { closed = true }
        for _ in 0..<60 where same < 6 && !closed {
            try await Task.sleep(for: .milliseconds(50))
            let current: Row?
            do { current = try await rows() } catch is StoreRetired { closed = true; break }
            let used = between.next.withLock { $0.isEmpty }
            same = used && current == last ? same + 1 : 0
            last = current
        }
        let posts = between.posted.withLock { $0 }, left = between.next.withLock { $0.count }, frozen = Int64(now())
        let message: (Int64, Int64?)? = closed ? nil : try await store.read { db in try PlainSQLite.Row.fetchOne(db, sql: "SELECT state, seq IS NOT NULL AS s, seq FROM message WHERE body = 'hello'").map { ($0["state"] as Int64, ($0["s"] as Int64) == 1 ? $0["seq"] as Int64 : nil) } }
        let names = ["waiting", "ready", "sealed", "failed", "expired", "accepted", "uploading"], shown = ["queued", "sent", "failed", "received", "unsent"]
        for d in [ana, ben] {
            await d.engine.setActive(false)
            await d.probe.stop()
        }
        return [
            "name": .string(name), "answers": .array(answers.map { ["status": ContractValue($0.status), "body": .string($0.body), "retry_after": ContractValue($0.wait)] }), "answers_not_used": ContractValue(left), "posts": ContractValue(posts.count),
            "store_closed": .bool(closed), "every_post_is_the_same": .bool(Set(posts).count == 1), "outbox": (closed ? nil : last).map { r in
                ["state": .string(names[Int(r.state)]), "attempts": ContractValue(Int(r.attempts)), "wait_ms": r.next >= frozen ? ContractValue(Int(r.next - frozen)) : .null, "last_error": ContractValue(r.error), "keeps_bundle": .bool(r.bundle)]
            } ?? .null, "message": message.map { ["state": .string(shown[Int($0.0)]), "has_place": .bool($0.1 != nil), "place_is_999": .bool($0.1 == 999)] } ?? .null,
        ]
    }

    @Test func write() async throws {
        func a(_ status: Int, _ code: String, _ more: String = "", wait: String? = nil) -> Between.Answer { .init(status: status, body: "{\"error\":\"\(code)\",\"message\":\"m\"\(more)}", wait: wait) }
        let cases: [(String, [Between.Answer])] = [
            ("taken", []), ("membership_stale, nothing newer", [a(409, "membership_stale", ",\"membership_version\":1,\"commits\":[]")]), ("devices_changed, once", [a(409, "devices_changed", ",\"accounts\":[]")]), ("devices_changed, four times", Array(repeating: a(409, "devices_changed", ",\"accounts\":[]"), count: 4)),
            ("prekey_stale, once", [a(409, "prekey_stale", ",\"devices\":[]")]), ("prekey_stale, four times", Array(repeating: a(409, "prekey_stale", ",\"devices\":[]"), count: 4)), ("request_pending", [a(403, "request_pending")]), ("id_reused", [a(409, "id_reused", ",\"seq\":999")]),
            ("rate_limited with a wait", [a(429, "rate_limited", wait: "30")]), ("rate_limited without one", [a(429, "rate_limited")]), ("quota", [a(429, "quota")]), ("clock_ahead", [a(400, "clock_ahead")]), ("idempotency_in_progress", [a(409, "idempotency_in_progress")]),
            ("not_member", [a(403, "not_member")]), ("not_allowed", [a(403, "not_allowed")]), ("send_banned", [a(403, "send_banned")]), ("malformed", [a(400, "malformed")]), ("too_large", [a(413, "too_large")]), ("a code nobody knows", [a(400, "party")]), ("a refusal without a body", [.init(status: 400, body: "", wait: nil)]),
            ("500", [a(500, "internal")]), ("503 with a wait", [a(503, "unavailable", wait: "30")]), ("no answer", [.init(status: 0, body: "", wait: nil)]),
            ("session_invalid", [a(401, "session_invalid", ",\"reason\":\"revoked\"")]), ("account_banned", [a(403, "account_banned")]), ("upgrade_required", [a(426, "upgrade_required")]), ("device_required", [a(403, "device_required")]),
        ]
        // Each on phones of its own; six at a time.
        var out: [Int: ContractValue] = [:]
        for start in stride(from: 0, to: cases.count, by: 6) {
            try await withThrowingTaskGroup(of: (Int, ContractValue).self) { group in
                for i in start..<min(start + 6, cases.count) { group.addTask { (i, try await self.one(cases[i].0, cases[i].1)) } }
                for try await (i, v) in group { out[i] = v }
            }
        }
        try Contract.write("messages/outbox-answers.json", [
            "_note": "A text of this phone, and the server's answers to its post, one after the other; after them the server takes it. outbox is its row then, null when it is gone. store_closed: the answer signed the phone out and its store is closed, so there is no row to read. wait_ms is the time from now to the next try, null when that is past; the phone's clock stands still from the send on. A status of 0 is a connection that broke. place_is_999 is the place the id_reused answer names.",
            "backoff_seconds": .array(FixedChoices.messagesOutboxBackoff.map { .string("\($0)") }), "cases": .array(cases.indices.map { out[$0]! }),
        ])
    }
}
