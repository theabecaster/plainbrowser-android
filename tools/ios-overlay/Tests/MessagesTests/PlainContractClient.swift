// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import Foundation
@testable import Messages
@testable import MessagesCore
import PlainSQLite
import Synchronization
import Testing

/// `messages/client-errors.json`, `messages/reconnect.json` and `messages/stream-life.json`: what the pinned client makes of an answer, how long it
/// waits before it connects again, and what its stream does after each end.
@Suite(.serialized) struct PlainContractExportClient {
    private static let url = URL(string: "https://fake.invalid")!

    // MARK: Errors

    private func seen(_ error: MessagesError) -> ContractValue {
        switch error {
        case .rateLimited(let wait): ["is": "rateLimited", "wait": ContractValue(wait)]
        case .server(let code): ["is": "server", "code": .string(code)]
        default: ["is": .string("\(error)")]
        }
    }

    private func read(_ error: APIError) -> [(String, ContractValue)] {
        var wait: ContractValue = .null
        if case .http(_, _, _, let seconds?) = error { wait = ContractValue(seconds) }
        return [
            ("code", ContractValue(error.code)), ("wait", wait), ("outcome_unknown", .bool(error.isUnknownOutcome)), ("must_wait", .bool(error.mustWait)),
            ("a_person_sees", seen(error.public_)), ("ends_because", ContractValue(MessagesEngine.endReason(error)?.rawValue)),
        ]
    }

    @Test func writeErrors() throws {
        func body(_ code: String, _ more: String = "") -> String { "{\"error\":\"\(code)\",\"message\":\"m\"\(more)}" }
        var cases: [(Int, String, String?)] = []
        for status in [400, 401, 403, 404, 408, 409, 410, 413, 418, 422, 426, 429, 499, 500, 502, 503, 504, 599] { cases += [(status, "", nil), (status, body("party"), nil)] }
        for (status, code) in [
            (401, "session_invalid"), (400, "session_invalid"), (404, "no_account"), (404, "not_found"), (403, "forbidden"), (403, "not_allowed"), (403, "not_member"), (429, "rate_limited"), (429, "quota"), (503, "quota"),
            (426, "upgrade_required"), (403, "account_banned"), (403, "invite_required"), (400, "invite_invalid"), (403, "reauth_required"), (502, "email_send_failed"), (503, "email_unavailable"), (503, "unavailable"),
            (500, "not_found"), (400, "ack_ahead"), (400, "clock_ahead"), (409, "idempotency_in_progress"), (409, "idempotency_conflict"), (403, "device_required"),
        ] { cases.append((status, body(code), nil)) }
        for reason in ["\"device_replaced\"", "\"device_removed\"", "\"account_deleted\"", "\"expired\"", "\"revoked\"", "null", "7"] { cases.append((401, body("session_invalid", ",\"reason\":\(reason)"), nil)) }
        for text in ["not json", "[]", "null", "{}", "{\"error\":null}", "{\"error\":7}", "{\"error\":\"\"}", "{\"message\":\"m\"}", "{\"error\":\"a\",\"error\":\"b\"}", "{\"error\":\"party\"} ", "{\"error\":\"party\"}x", "{\"error\":\"party\",\"retry_after_s\":\"5\"}"] {
            cases += [(400, text, nil), (503, text, "7")]
        }
        // The wait: the body's before the header's, and only what is a number.
        for wait in ["0", "1", "1.5", "12", "86400", "86400.5", "86401", "1e9", "1e300", "-1", "-0", "-0.5", "null", "true", "9007199254740993"] {
            cases += [(429, body("rate_limited", ",\"retry_after_s\":\(wait)"), nil), (503, body("unavailable", ",\"retry_after_s\":\(wait)"), "30")]
        }
        for header in ["0", "30", " 30", "30 ", "+30", "030", "1.5", ".5", "5.", "1e2", "0x10", "-5", "86400", "86401", "1e400", "inf", "-inf", "nan", "", "Wed, 09 Dec 2026 21:43:37 GMT", "30, 40", "\u{0663}"] {
            cases += [(429, body("rate_limited"), header), (503, "", header)]
        }
        let rows = cases.map { status, text, header -> ContractValue in
            let response = HTTPURLResponse(url: Self.url, statusCode: status, httpVersion: "HTTP/1.1", headerFields: header.map { ["Retry-After": $0] })!
            let error = MessagesAPI.error(status: status, data: Data(text.utf8), response: response)
            return .object([("status", ContractValue(status)), ("body", .string(text)), ("retry_after", ContractValue(header))] + read(error))
        }
        let without: [(String, APIError)] = [("no answer", .transport), ("no token here", .noLocalToken), ("not stored here", .notStored), ("an answer nobody can read", .http(status: 0, code: "decode", body: Data(), retryAfter: nil))]
        try Contract.write("messages/client-errors.json", [
            "_note": "MessagesAPI.error and APIError of iOS. A status, a body and a Retry-After header, null when there is none. code, wait in seconds and what follows is what the pinned client reads in them; ends_because is the reason that a session ended, where the body names one the phone knows. a_person_sees is the error that a screen gets. 'without' are the errors that no refusal made.",
            "answers": .array(rows), "without": .array(without.map { .object([("name", .string($0.0))] + read($0.1)) }),
        ])
    }

    // MARK: Waits and servers

    @Test func writeReconnect() throws {
        let randoms = [0, 0.25, 0.5, 0.75, 0.999]
        typealias Server = FixedChoices.MessagesServer
        let ids = ["dev.abrahamgonzalez.plainbrowser", "dev.abrahamgonzalez.plainbrowser.dev", "dev.abrahamgonzalez.plainbrowser.dev.share", "dev.abrahamgonzalez.plainbrowser.share"]
        try Contract.write("messages/reconnect.json", [
            "_note": "MessagesEngine.reconnectDelay of iOS: the wait in seconds before the stream connects again after so many failures in a row, for a random number from 0 up to 1. 'outbox' is the wait of a message after so many tries. 'servers' is what FixedChoices.MessagesServer.resolve gives a build, 'server' the values of each.",
            "waits": .array((0...9).flatMap { n in randoms.map { ["failures": ContractValue(n), "random": ContractValue($0), "seconds": ContractValue(MessagesEngine.reconnectDelay(failures: n, random: $0))] } }),
            "outbox": .array((0...9).map { ["attempts": ContractValue($0), "seconds": ContractValue(MessagesEngine.outboxDelay(attempts: $0))] }),
            "stable_after": ContractValue(FixedChoices.messagesStreamStableAfter), "silence": ContractValue(FixedChoices.messagesStreamSilence), "max_age": ContractValue(FixedChoices.messagesStreamMaxAge), "request": ContractValue(FixedChoices.messagesRequestTimeout),
            "server": .array(Server.allCases.map { ["name": .string($0.rawValue), "api": .string($0.apiBaseURL.absoluteString), "web_host": .string($0.webHost), "store": .string($0.storeName)] }),
            "servers": .array(ids.flatMap { id in [true, false].map { debug in ["bundle_id": .string(id), "debug": .bool(debug), "server": .string(Server.resolve(bundleID: id, isDebugBuild: debug).rawValue)] } }),
        ])
    }

    // MARK: The stream's life

    /// What the server does with one connect of the stream: it refuses it, or it sends [text], and then the stream ends after [up] ms.
    private struct Turn {
        var status = 200, text = "", up: UInt64 = 0, end = "cut"
        static func says(_ event: String, _ data: String = "{}", after up: UInt64 = 1_000) -> Turn { .init(text: "event: \(event)\ndata: \(data)\n\n", up: up, end: "close") }
        static func refused(_ status: Int, _ code: String, _ more: String = "") -> Turn { .init(status: status, text: "{\"error\":\"\(code)\",\"message\":\"m\"\(more)}", end: "close") }
        static func cut(after up: UInt64) -> Turn { .init(up: up) }
        static let noAnswer = Turn(status: 0)
    }

    private final class Script: MessagesTransport {
        let inner: any MessagesTransport
        let on = Mutex(false), log = Mutex<[String]>([]), turns = Mutex<[Turn]>([]), queue = Mutex<[Turn]>([]), status = Mutex<[Turn]>([]), clock = Mutex<UInt64?>(nil)
        /// The streams that stay open.
        let open = Mutex<[AsyncThrowingStream<Data, any Error>.Continuation]>([])
        /// The phone says that it is connected. It has noted the moment before that.
        let isConnected = Mutex<@Sendable () async -> Bool>({ false })
        init(_ inner: any MessagesTransport) { self.inner = inner }
        var now: UInt64 { clock.withLock { $0 } ?? UInt64(Date().timeIntervalSince1970 * 1000) }
        func note(_ line: String) { if on.withLock({ $0 }) { log.withLock { $0.append(line) } } }
        /// The phone plans this question when it hears the answer about the account, before its stream goes on. But the wait for it is a task of its own, and the system says which
        /// of the two gets here first. So the place is that of the answer.
        func noteBehindStatus(_ line: String) { if on.withLock({ $0 }) { log.withLock { $0.insert(line, at: ($0.lastIndex(of: "status") ?? $0.count - 1) + 1) } } }
        /// Every answer that was prepared has been asked for.
        var isSpent: Bool { turns.withLock { $0.isEmpty } && queue.withLock { $0.isEmpty } && status.withLock { $0.isEmpty } }

        private func answer(_ request: URLRequest, _ turns: borrowing Mutex<[Turn]>) throws -> (Data, HTTPURLResponse)? {
            guard on.withLock({ $0 }), let turn = turns.withLock({ $0.isEmpty ? nil : $0.removeFirst() }) else { return nil }
            guard turn.status > 0 else { throw URLError(.notConnectedToInternet) }
            return (Data(turn.text.utf8), HTTPURLResponse(url: request.url!, statusCode: turn.status, httpVersion: "HTTP/1.1", headerFields: nil)!)
        }
        func data(for request: URLRequest) async throws -> (Data, HTTPURLResponse) {
            if request.httpMethod == "GET", let path = request.url?.path {
                if path == "/v1/queue", on.withLock({ $0 }) {
                    note("queue")
                    // The place that the phone has. A lower one would say that the queue began again.
                    return try answer(request, queue) ?? (Data(#"{"rows":[],"head":5,"expired_through":0,"retired_prekeys":[]}"#.utf8), HTTPURLResponse(url: request.url!, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: nil)!)
                }
                if path == "/v1/account/status" { note("status"); if let a = try answer(request, status) { return a } }
            }
            return try await inner.data(for: request)
        }
        func stream(for request: URLRequest) async throws -> (HTTPURLResponse, AsyncThrowingStream<Data, any Error>) {
            guard on.withLock({ $0 }) else { return try await inner.stream(for: request) }
            note("events " + (request.url?.query ?? "") + ", last " + (request.value(forHTTPHeaderField: "Last-Event-ID") ?? "none") + ", accepts " + (request.value(forHTTPHeaderField: "Accept") ?? "none"))
            let turn = turns.withLock { $0.isEmpty ? nil : $0.removeFirst() }
            if turn?.status == 0 { throw URLError(.notConnectedToInternet) }
            let (stream, out) = AsyncThrowingStream<Data, any Error>.makeStream()
            let response = HTTPURLResponse(url: request.url!, statusCode: turn?.status ?? 200, httpVersion: "HTTP/1.1", headerFields: nil)!
            guard let turn, turn.status == 200 else {
                if let turn { out.yield(Data(turn.text.utf8)); out.finish() } else { note("stays open"); open.withLock { $0.append(out) } }
                return (response, stream)
            }
            Task {
                // The phone notes the moment it opened first, however long that takes on a busy Mac.
                let isConnected = self.isConnected.withLock { $0 }
                for _ in 0..<6_000 where await !isConnected() { try? await Task.sleep(for: .milliseconds(10)) }
                clock.withLock { $0 = ($0 ?? 0) + turn.up }
                if !turn.text.isEmpty { out.yield(Data(turn.text.utf8)) }
                if turn.end == "cut" { out.finish(throwing: URLError(.networkConnectionLost)) } else { out.finish() }
            }
            return (response, stream)
        }
        func data(for request: URLRequest, limit: Int) async throws -> (Data, HTTPURLResponse) { try await inner.data(for: request, limit: limit) }
        func upload(_ request: URLRequest, fromFile file: URL, progress: @escaping @Sendable (Double) -> Void) async throws -> HTTPURLResponse { try await inner.upload(request, fromFile: file, progress: progress) }
        func download(_ request: URLRequest, limit: Int, to destination: URL, progress: @escaping @Sendable (Double) -> Void) async throws -> HTTPURLResponse { try await inner.download(request, limit: limit, to: destination, progress: progress) }
    }

    private struct Case { var name: String, turns: [Turn] = [], queue: [Turn] = [], status: [Turn] = [], comesBack = false }

    private func one(_ c: Case) async throws -> ContractValue {
        let script = Script(FakeServer())
        let phone = await TestDevice.make(
            transport: script, baseURL: Self.url, secret: "x",
            sleep: { seconds in
                script.note("waits \(seconds)")
                await Task.yield()
            },
            // The question about a refused session that got no answer waits without an end, so that what the stream does is seen alone.
            revocationSleep: { seconds in
                script.noteBehindStatus("asks again in \(seconds)")
                try? await Task.sleep(for: .seconds(3_600))
            },
            now: { script.now }, configure: { $0.random = { 0.5 } }
        )
        try await phone.signUp(name: "ana", handle: "ana")
        await phone.engine.setActive(true)
        try await eventually("connected") { await phone.probe.connection == .connected }
        try await phone.engine.closeForTest()
        await phone.engine.setActive(false)
        let store = try #require(await phone.engine.store)
        try await store.write { db in try db.execute(sql: "UPDATE account SET queue_committed = 5, queue_acked = 5 WHERE id = 1") }
        script.isConnected.withLock { $0 = { [engine = phone.engine] in await engine.connection == .connected } }
        script.clock.withLock { $0 = UInt64(Date().timeIntervalSince1970 * 1000) }
        script.turns.withLock { $0 = c.turns }
        script.queue.withLock { $0 = c.queue }
        script.status.withLock { $0 = c.status }
        script.on.withLock { $0 = true }

        func state() async -> ContractValue {
            let account = switch await phone.engine.accountState {
            case .ready: "ready"
            case .signInAgain: "signInAgain"
            case .updateRequired: "updateRequired"
            case .banned: "banned"
            default: "other"
            }
            return ["connection": .string("\(await phone.engine.connection)"), "account": .string(account), "has_token": .bool(await phone.engine.token != nil), "ended": ContractValue(await phone.engine.endNotice?.rawValue), "runs": .bool(await phone.engine.streamTask != nil)]
        }
        /// What the phone asked by the time it has come to an end: nothing prepared is left, its stream stays open or it runs none, and then nothing changes any more.
        func settled() async throws -> [String] {
            var last = "", same = 0
            for _ in 0..<1_200 {
                try await Task.sleep(for: .milliseconds(50))
                let log = script.log.withLock { $0 }
                let runs = await phone.engine.streamTask != nil, connected = await phone.engine.connection == .connected
                let now = "\(log) \(await state())"
                same = script.isSpent && (!runs || connected && log.last == "stays open") && now == last ? same + 1 : 0
                last = now
                if same == 8 { return log }
            }
            throw Contract.Failure("\(c.name): no end after a minute, \(last)")
        }
        await phone.engine.setActive(true)
        let log = try await settled()
        var out: [(String, ContractValue)] = [
            ("name", .string(c.name)),
            ("stream", .array(c.turns.map { ["status": ContractValue($0.status), "text": .string($0.text), "up_ms": .int($0.up), "end": .string($0.end)] })),
            ("queue", .array(c.queue.map { ["status": ContractValue($0.status), "text": .string($0.text)] })),
            ("account_status", .array(c.status.map { ["status": ContractValue($0.status), "text": .string($0.text)] })),
            ("asks", ContractValue(log)), ("then", await state()),
        ]
        if c.comesBack {
            script.log.withLock { $0 = [] }
            await phone.engine.setActive(false)
            let away = await state()
            await phone.engine.setActive(true)
            out += [("in_the_background", away), ("asks_when_back", ContractValue(try await settled())), ("then_when_back", await state())]
        }
        script.on.withLock { $0 = false }
        await phone.engine.setActive(false)
        await phone.probe.stop()
        return .object(out)
    }

    @Test func writeStreamLife() async throws {
        let bare = Turn.refused(401, "session_invalid")
        func status(_ text: String) -> Turn { .init(status: 200, text: text) }
        let cases: [Case] = [
            Case(name: "it stays open", comesBack: true),
            Case(name: "rollover", turns: [.says("rollover")]), Case(name: "rollover after 14 minutes", turns: [.says("rollover", after: 840_000)]), Case(name: "resync without its number", turns: [.says("resync")]), Case(name: "resync", turns: [.says("resync", "{\"head\":9}")]),
            Case(name: "replaced", turns: [.says("replaced", "{\"generation\":9}")], comesBack: true),
            Case(name: "revoked, and the account is active", turns: [.says("revoked")], status: [status("{\"state\":\"active\"}")], comesBack: true),
            Case(name: "revoked, and the account is banned", turns: [.says("revoked")], status: [status("{\"state\":\"banned\",\"rule\":3}")]),
            Case(name: "revoked, and the session is over", turns: [.says("revoked")], status: [.refused(401, "session_invalid", ",\"reason\":\"device_removed\"")]),
            Case(name: "revoked, and nobody answers", turns: [.says("revoked")], status: [.noAnswer]),
            Case(name: "a break after 1 s", turns: [.cut(after: 1_000)]), Case(name: "a break after 59.999 s", turns: [.cut(after: 1_000), .cut(after: 59_999)]), Case(name: "a break after 60 s", turns: [.cut(after: 1_000), .cut(after: 1_000), .cut(after: 60_000), .cut(after: 0)]),
            Case(name: "breaks without end", turns: Array(repeating: .cut(after: 0), count: 8)),
            Case(name: "it ends in order, with no word", turns: [.init(up: 1_000, end: "close")]),
            Case(name: "a rollover forgets the breaks before", turns: [.cut(after: 0), .cut(after: 0), .cut(after: 0), .says("rollover"), .cut(after: 0)]),
            Case(name: "words nobody knows, then a break", turns: [.init(text: "event: party\ndata: {}\n\nevent: read\ndata: 7\n\n: hb\n\n", up: 1_000)]),
            Case(name: "no network at the connect", turns: [.noAnswer, .noAnswer]),
            Case(name: "no network at the queue", queue: [.noAnswer, .noAnswer, .noAnswer]), Case(name: "the queue is busy", queue: [.refused(503, "unavailable")]),
            Case(name: "500", turns: [.refused(500, "internal")]), Case(name: "503", turns: [.refused(503, "unavailable"), .refused(503, "unavailable")]), Case(name: "429", turns: [.refused(429, "rate_limited")]),
            Case(name: "a status nobody knows", turns: [.init(status: 418, end: "close")]),
            Case(name: "ack_ahead", turns: [.refused(400, "ack_ahead")]),
            Case(name: "upgrade_required", turns: [.refused(426, "upgrade_required")], comesBack: true), Case(name: "account_banned", turns: [.refused(403, "account_banned")], status: [status("{\"state\":\"banned\",\"rule\":3}")]),
            Case(name: "account_banned, and the account is active by then", turns: [.refused(403, "account_banned")], status: [status("{\"state\":\"active\"}")]), Case(name: "account_banned, and nobody says why", turns: [.refused(403, "account_banned")], status: [.noAnswer]),
            Case(name: "401 with its reason", turns: [.refused(401, "session_invalid", ",\"reason\":\"device_replaced\"")]),
            Case(name: "a bare 401, and the account is active", turns: [bare], status: [status("{\"state\":\"active\"}")]),
            Case(name: "a bare 401, and the account is banned", turns: [bare], status: [status("{\"state\":\"banned\",\"rule\":3}")]),
            Case(name: "a bare 401, and the status names the reason", turns: [bare], status: [.refused(401, "session_invalid", ",\"reason\":\"device_removed\"")]),
            Case(name: "a bare 401, and the status is a bare 401", turns: [bare], status: [bare]),
            Case(name: "a bare 401, and nobody answers", turns: [bare], status: [.noAnswer]), Case(name: "a bare 401, and the status is busy", turns: [bare], status: [.refused(503, "unavailable")]),
            Case(name: "a bare 401, and the status says wait", turns: [bare], status: [.refused(429, "rate_limited", ",\"retry_after_s\":17")]),
            Case(name: "a bare 401, and the status says nothing", turns: [bare], status: [status("{}")]), Case(name: "a bare 401, and the status knows another state", turns: [bare], status: [status("{\"state\":\"unknown\"}")]),
        ]
        var out: [Int: ContractValue] = [:]
        for start in stride(from: 0, to: cases.count, by: 6) {
            try await withThrowingTaskGroup(of: (Int, ContractValue).self) { group in
                for i in start..<min(start + 6, cases.count) { group.addTask { (i, try await self.one(cases[i])) } }
                for try await (i, v) in group { out[i] = v }
            }
        }
        try Contract.write("messages/stream-life.json", [
            "_note": "MessagesEngine.runStream of iOS. A signed-in phone comes to the front with 5 as the last place it took from its queue. 'stream', 'queue' and 'account_status' are what the server does with each request, in order; a status of 0 is no answer, and after the last one the stream stays open and the others answer as ever. up_ms passes on the phone's clock before the stream ends: by a break ('cut') or in order ('close'). 'asks' is what the phone does, in order; its random number is 0.5, and a wait is over at once. 'asks again in' is the wait before the next question about a refused session: it never ends here. It runs beside the stream, so its place among the others means nothing: it stands right behind the 'status' it follows from. 'then' is how it stands at the end.",
            "cases": .array(cases.indices.map { out[$0]! }),
        ])
    }
}
