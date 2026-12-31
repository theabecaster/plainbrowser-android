// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import Foundation
@testable import MessagesCore
import Testing

/// `messages/stream.json`, `messages/wire-more.json` and `messages/report-more.json`: the live stream, the queue's rows, the server's errors and reports, as the pinned MessagesCore reads them.
@Suite struct PlainContractExportStream {
    private static let a = "11111111-2222-4333-8444-555555555555", b = "66666666-7777-4888-9999-aaaaaaaaaaaa", key = Base64URL.encode(Contract.testKey("stream key"))
    private func json<T: Encodable>(_ v: T) throws -> ContractValue { .string(String(decoding: try Wire.encode(v), as: UTF8.self)) }

    private func value(_ e: Wire.Event) throws -> ContractValue {
        func one(_ name: String, _ more: [(String, ContractValue)] = []) -> ContractValue { .object([("event", .string(name))] + more) }
        switch e {
        case .meta(let m): return one("meta", [("json", try json(m))])
        case .row(let r): return one("row", [("kind", .string(r.kind)), ("q", ContractValue(r.q)), ("json", try json(r))])
        case .typing(let t): return one("typing", [("json", try json(t))])
        case .read(let r): return one("read", [("json", try json(r))])
        case .settings(let n): return one("settings", [("revision", ContractValue(n))])
        case .history(let n): return one("history", [("head", ContractValue(n))])
        case .profile(let n): return one("profile", [("revision", ContractValue(n))])
        case .join(let j): return one("join", [("join_id", ContractValue(j.joinID)), ("kind", ContractValue(j.kind)), ("expires_in_s", ContractValue(j.expiresInS))])
        case .joinEnded(let id, let reason): return one("join_ended", [("join_id", ContractValue(id)), ("reason", .string(reason))])
        case .heartbeat: return one("heartbeat")
        case .rollover: return one("rollover")
        case .resync(let n): return one("resync", [("head", ContractValue(n))])
        case .replaced(let n): return one("replaced", [("generation", ContractValue(n))])
        case .revoked: return one("revoked")
        case .unknown(let name): return one("unknown", [("name", .string(name))])
        case .malformed(let name): return one("malformed", [("name", .string(name))])
        }
    }

    /// Text, as often as said.
    private typealias Part = (text: String, times: Int)

    @Test func stream() throws {
        let a = Self.a, k = Self.key, meta = "{\"head\":9,\"expired_through\":2,\"retired_prekeys\":[],\"generation\":3}", id16 = Base64URL.encode(Contract.testKey("join id").prefix(16)), limit = Wire.EventStreamParser.maxBufferedBytes
        func event(_ name: String, _ data: String) -> String { "event: \(name)\ndata: \(data)\n\n" }
        let every = [
            event("meta", meta), event("row", "{\"kind\":\"void\",\"q\":4,\"at\":5}"), event("typing", "{\"conversation_id\":\"\(a)\",\"sender_account\":\"\(Self.b)\",\"sender_device\":\"\(a)\",\"prekey_id\":\"\(k)\",\"enc\":\"\(k)\",\"ct\":\"\(k)\"}"),
            event("read", "{\"conversation_id\":\"\(a)\",\"seq\":7}"), event("settings", "{\"revision\":8}"), event("history", "{\"head\":9}"), event("profile", "{\"revision\":10}"), event("join", "{\"join_id\":\"\(id16)\",\"kind\":1,\"expires_in_s\":60}"),
            event("join_ended", "{\"join_id\":\"\(id16)\",\"reason\":\"taken\"}"), ": hb\n", event("rollover", "{}"), event("resync", "{\"head\":11}"), event("replaced", "{\"generation\":12}"), event("revoked", "{}"), event("meta", meta.replacingOccurrences(of: "9", with: "10")),
        ].joined()
        let cases: [(String, [[Part]])] = [
            ("every event, and meta twice", [[(every, 1)]]), ("line ends CRLF", [[(every.replacingOccurrences(of: "\n", with: "\r\n"), 1)]]), ("line ends CR", [[(every.replacingOccurrences(of: "\n", with: "\r"), 1)]]),
            ("cut inside a line", [[("event: set", 1)], [("tings\ndata: {\"revi", 1)], [("sion\":8}\n\n", 1)]]), ("cut inside CRLF", [[("event: revoked\r", 1)], [("\ndata: {}\r", 1)], [("\n\r", 1)], [("\n: hb\r\n", 1)]]), ("a name with a letter of two bytes", [[("event: \u{E9}\ndata: {}\n\n", 1)]]),
            ("id", [[("id: 41\n" + event("revoked", "{}"), 1)]]), ("id with a NUL is not taken", [[("id: 41\n\n", 1)], [("id: 4\0002\n\n", 1)]]), ("empty id", [[("id: 41\nid\n\n", 1)]]), ("comments", [[(":\n: hello\n:hb\n: hb\n:  hb\n: hb \n", 1)]]),
            ("no data", [[("event: revoked\n\nevent: rollover\ndata: {}\n\n", 1)]]), ("no name", [[("data: {}\n\n", 1)]]), ("data in two lines", [[("event: settings\ndata: {\"revision\":\ndata: 8}\n\n", 1)]]), ("no space after the colon", [[("event:settings\ndata:{\"revision\":8}\n\n", 1)]]),
            ("two spaces after the colon", [[("event:  settings\ndata: {}\n\n", 1)]]), ("a field without a colon, and a field nobody knows", [[("data\nevent\nretry: 5\nx: y\n\n", 1)]]), ("the last name counts", [[("event: revoked\nevent: rollover\ndata: {}\n\n", 1)]]), ("no empty line at the end", [[("event: revoked\ndata: {}\n", 1)]]),
            ("a kind nobody knows", [[(event("party", "not json"), 1)]]), ("wrong data", [[(event("settings", "{}") + event("settings", "{\"revision\":-1}") + event("settings", "{\"revision\":1.5}") + event("settings", "{\"revision\":1,\"revision\":1}") + event("settings", "[]") + event("revoked", "x") + event("join", "{\"join_id\":\"eA\",\"kind\":1,\"expires_in_s\":60}") + event("join_ended", "{\"join_id\":\"eA\",\"reason\":\"x\"}") + event("revoked", "{}"), 1)]]),
            ("members nobody knows", [[(event("settings", "{\"revision\":8,\"more\":[1]}"), 1)]]), ("a line at the limit", [[(":", 1), ("x", limit - 1), ("\n: hb\n", 1)]]), ("a line over the limit", [[(":", 1), ("x", limit), ("\n: hb\n", 1)], [(": hb\n", 1)]]),
            ("data over the limit in many lines", [[("data: " + String(repeating: "x", count: 1023) + "\n", 1025), (": hb\n", 1)]]), ("a byte order mark at the start", [[("\u{FEFF}event: revoked\ndata: {}\n\n", 1)]]),
        ]
        var out: [ContractValue] = []
        for (name, feeds) in cases {
            var parser = Wire.EventStreamParser(), steps: [ContractValue] = []
            for feed in feeds {
                let events = parser.feed(Data(feed.map { String(repeating: $0.text, count: $0.times) }.joined().utf8))
                steps.append(["bytes": .array(feed.map { ["text": .string($0.text), "times": ContractValue($0.times)] }), "events": .array(try events.map(value)), "last_id": ContractValue(parser.lastEventID), "failed": .bool(parser.failed)])
            }
            out.append(["name": .string(name), "feeds": .array(steps)])
        }
        try Contract.write("messages/stream.json", [
            "_note": "The live stream, as the pinned parser reads it. Each feed is a piece as it comes from the network, its text in parts, each so many times. json is what was read, written again with sorted names: compare it as JSON.",
            "max_buffered_bytes": ContractValue(limit), "cases": .array(out),
        ])
    }

    /// The rows, the counts and the errors of plan 01 4.2, group M3, under the names it gives them.
    @Test func wire() throws {
        let a = Self.a, b = Self.b, head = "\"q\":4,\"at\":5"
        func reads<T: Wire.Model>(_ type: T.Type, _ cases: [(String, String)], _ more: (T) -> [(String, ContractValue)] = { _ in [] }) throws -> ContractValue {
            .array(try cases.map { name, text in
                guard let v = try? Wire.decode(type, from: Data(text.utf8)) else { return ["name": .string(name), "text": .string(text), "reads": .bool(false)] }
                return .object([("name", .string(name)), ("text", .string(text)), ("reads", .bool(true))] + more(v) + [("json", try json(v))])
            })
        }
        let state = "{\"kind\":\"conversation_state\",\(head),\"conversation_id\":\"\(a)\",\"state\":"
        var rows: [(String, String)] = [
            ("queue-row-account-deleted", "{\"kind\":\"account_deleted\",\(head),\"account_id\":\"\(b)\"}"), ("queue-row-block", "{\"kind\":\"block\",\(head),\"account_id\":\"\(b)\",\"blocked\":true}"), ("queue-row-block, taken back", "{\"kind\":\"block\",\(head),\"account_id\":\"\(b)\",\"blocked\":false}"),
            ("queue-row-void", "{\"kind\":\"void\",\(head)}"), ("queue-row-unknown-kind", "{\"kind\":\"party\",\(head),\"hats\":3}"), ("unknown kind without a place", "{\"kind\":\"party\"}"), ("no kind", "{\(head)}"), ("a known kind with a member missing", "{\"kind\":\"block\",\(head),\"account_id\":\"\(b)\"}"), ("an account id in capitals", "{\"kind\":\"account_deleted\",\(head),\"account_id\":\"\(b.uppercased())\"}"), ("an account id that is none", "{\"kind\":\"account_deleted\",\(head),\"account_id\":\"x\"}"),
        ]
        rows += ["accepted", "pending", "request", "declined", "left", "deleted", "removed", "active", "party"].map { ("queue-row-conversation-state, \($0)", state + "\"\($0)\"}") }
        rows += [
            ("queue-row-conversation-state, all members", state + "\"accepted\",\"generation\":2,\"muted_until\":9}"), ("queue-row-conversation-state, null members", state + "\"accepted\",\"generation\":null,\"muted_until\":null}"),
        ]
        let proofs: [(String, String)] = [("", ""), (", null proof", ",\"proof\":null"), (", proof that is no object", ",\"proof\":7"), (", empty proof", ",\"proof\":{}"), (", unreadable proof", ",\"proof\":{\"ap\":\"eA\",\"sig\":\"eA\"}")]
        rows += proofs.map { ("queue-row-request-accepted\($0.0)", "{\"kind\":\"request_accepted\",\(head),\"conversation_id\":\"\(a)\",\"account_id\":\"\(b)\"\($0.1)}") }
        let codes = ["malformed", "bad_length", "bad_class_notify", "hash_mismatch", "bad_signature", "bad_version", "bad_window", "bad_retract", "bad_seq", "device_id_reused", "ack_ahead", "too_many_devices", "clock_ahead", "session_invalid", "device_required", "forbidden", "not_allowed", "not_member", "request_pending", "reauth_required", "account_banned", "send_banned", "not_found", "membership_stale", "devices_changed", "prekey_stale", "id_reused", "version_conflict", "exists", "identity_exists", "not_uploaded", "idempotency_in_progress", "invite_limit", "idempotency_conflict", "report_conflict", "expired", "gone", "too_large", "checksum_mismatch", "upgrade_required", "rate_limited", "quota", "internal", "unavailable", "invite_required", "revision_conflict", "sync_reset", "", "Malformed"]
        let errors: [(String, String)] = [
            ("error-exists", "{\"error\":\"exists\",\"message\":\"m\"}"), ("error-invite-required", "{\"error\":\"invite_required\",\"message\":\"m\"}"), ("error-prekey-stale", "{\"error\":\"prekey_stale\",\"message\":\"m\",\"devices\":[]}"), ("error-revision-conflict", "{\"error\":\"revision_conflict\",\"message\":\"m\",\"revision\":4}"),
            ("error-session-invalid, expired", "{\"error\":\"session_invalid\",\"message\":\"m\",\"reason\":\"expired\"}"), ("error-session-invalid, revoked", "{\"error\":\"session_invalid\",\"message\":\"m\",\"reason\":\"revoked\"}"), ("error-unknown-code", "{\"error\":\"party\",\"message\":\"m\"}"), ("error-version-conflict", "{\"error\":\"version_conflict\",\"message\":\"m\"}"),
            ("no error member", "{\"message\":\"m\"}"), ("no message member", "{\"error\":\"exists\"}"), ("null error", "{\"error\":null,\"message\":\"m\"}"), ("not an object", "[]"), ("nothing", ""), ("rate limited with a wait", "{\"error\":\"rate_limited\",\"message\":\"m\",\"retry_after_s\":30}"), ("a wait that is no whole number", "{\"error\":\"rate_limited\",\"message\":\"m\",\"retry_after_s\":1.5}"), ("id reused with its place", "{\"error\":\"id_reused\",\"message\":\"m\",\"seq\":12}"),
        ]
        let chat = "{\"id\":\"\(a)\",\"unread\":1,\"pings\":0,\"read_seq\":41,\"last_seq\":42"
        try Contract.write("messages/wire-more.json", [
            "_note": "Server texts and what the pinned iOS reads in them. reads false: iOS refuses the text. json is what was read, written again with sorted names: compare it as JSON. Names that begin with queue-row, error or unread are the files plan 01 4.2 lists in group M3. A code is known when iOS has a name of its own for it.",
            "rows": try reads(Wire.QueueRow.self, rows) { r in
                var more: [(String, ContractValue)] = [("kind", .string(r.kind)), ("q", ContractValue(r.q))]
                if case .requestAccepted(let x) = r { more.append(("proof", x.proof == nil ? "absent" : x.proof == .unreadable ? "unreadable" : "signed")) }
                return more
            },
            "errors": try reads(Wire.ErrorBody.self, errors),
            "codes": .array(codes.map { c in
                let code = Wire.ErrorCode(wireName: c)
                return ["code": .string(c), "known": .bool({ if case .unknown = code { false } else { true } }())]
            }),
            "unread": try reads(Wire.UnreadResponse.self, [("unread-with-reads", "{\"badge\":1,\"conversations\":[\(chat),\"reads\":[{\"account_id\":\"\(b)\",\"seq\":40}]}]}"), ("none", "{\"badge\":0,\"conversations\":[]}"), ("a member missing", "{\"badge\":1,\"conversations\":[{\"id\":\"\(a)\"}]}")]),
        ])
    }

    @Test func reports() throws {
        func id(_ s: String) -> ID16 { ID16(Contract.testID(s))! }
        func item(_ role: ReportManifest.ItemRole, _ n: Int) -> (ReportManifest.Item, ContractValue) {
            let h = Data("header \(n)".utf8), body = Data((n == 0 ? "" : "body \(n)").utf8), sig = Data(repeating: UInt8(n), count: 64), hash = ReportManifest.itemHash(header: h, body: body, sig: sig)
            return (.init(role: role, itemHash: hash), ["role": .string(role == .chosen ? "chosen" : "context"), "header": ContractValue(h), "body": ContractValue(body), "sig": ContractValue(sig), "item_hash": ContractValue(hash.raw)])
        }
        let v7 = Identifiers.clientID(timestampMs: 1_800_000_000_000, randomA: 0x123, randomB: 0x4567_89AB_CDEF), five = (0..<6).map { id("reported \($0)") }, one = [item(.chosen, 1)], ben = ReportManifest.Profile(handle: "ben.o", name: "Ben Ortiz")
        typealias Case = (name: String, report: ID16, category: UInt8, note: String, reported: [ID16], items: [(ReportManifest.Item, ContractValue)], profile: ReportManifest.Profile?)
        let cases: [Case] = [
            ("two accounts out of order, with context", v7, 1, "It is spam", [five[1], five[0]].sorted().reversed(), [item(.chosen, 1), item(.context, 2), item(.context, 0)], nil), ("empty note", v7, 5, "", [five[0]], one, nil), ("a note with signs that are taken out", v7, 2, " \u{202E}a\u{0}b\u{FEFF}\u{85} \u{A0}c \n", [five[0]], one, nil),
            ("a note of 280", v7, 2, String(repeating: "\u{1F600}", count: 280), [five[0]], one, nil), ("a note of 281", v7, 2, String(repeating: "a", count: 281), [five[0]], one, nil), ("an account twice", v7, 1, "", [five[0], five[0]], one, nil), ("five accounts", v7, 1, "", Array(five.prefix(5)), one, nil), ("six accounts", v7, 1, "", five, one, nil), ("no account", v7, 1, "", [], one, nil), ("no message", v7, 1, "", [five[0]], [], nil),
            ("50 messages", v7, 1, "", [five[0]], (1...50).map { item(.context, $0) }, nil), ("51 messages", v7, 1, "", [five[0]], (1...51).map { item(.context, $0) }, nil), ("reason 0", v7, 0, "", [five[0]], one, nil), ("reason 6", v7, 6, "", [five[0]], one, nil), ("an id that is no UUIDv7", id("report"), 1, "", [five[0]], one, nil),
            ("a person nearby", v7, 3, "", [five[0]], [], ben), ("a person nearby without a name", v7, 3, "", [five[0]], one, .init(handle: "ben", name: "")), ("a person nearby and two accounts", v7, 3, "", [five[0], five[1]], [], ben), ("a person nearby with a capital in the handle", v7, 3, "", [five[0]], [], .init(handle: "Ben", name: "")), ("a person nearby with a long name", v7, 3, "", [five[0]], [], .init(handle: "ben", name: String(repeating: "n", count: 65))),
        ]
        let who = (id("reporter account"), id("reporter device"), id("report chat"))
        try Contract.write("messages/report-more.json", [
            "_note": "Manifests of reports by the pinned ReportManifest: what goes in, and the exact bytes that are signed, or refused. Bytes are hex. Accounts are given in the order of the call; the manifest sorts them.",
            "reporter_account": ContractValue(who.0.bytes), "reporter_device": ContractValue(who.1.bytes), "conversation": ContractValue(who.2.bytes), "created_at": 1_800_000_000_000,
            "cases": .array(cases.map { c in
                let input: [(String, ContractValue)] = [
                    ("name", .string(c.name)), ("report_id", ContractValue(c.report.bytes)), ("category", ContractValue(Int(c.category))), ("note", .string(c.note)), ("reported", .array(c.reported.map { ContractValue($0.bytes) })), ("items", .array(c.items.map(\.1))),
                    ("profile", c.profile.map { ["handle": .string($0.handle), "name": .string($0.name), "hash": ContractValue($0.hash.raw)] } ?? .null),
                ]
                guard let m = try? ReportManifest(reportID: c.report, reporterAccount: who.0, reporterDevice: who.1, conversationID: who.2, category: c.category, note: c.note, reportedAccounts: c.reported, items: c.items.map(\.0), profile: c.profile, createdAt: 1_800_000_000_000) else { return .object(input + [("refused", .bool(true))]) }
                return .object(input + [("refused", .bool(false)), ("sent_note", .string(m.note)), ("signed_bytes", ContractValue(m.encoded()))])
            }),
        ])
    }
}
