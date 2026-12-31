// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import Foundation
@testable import Messages
@testable import MessagesCore
import PlainSQLite
import Synchronization
import Testing

/// `messages/settings-record.json`: how changes go on the account's settings record, by the pinned engine (MessagesEngine+Settings.swift).
@Suite(.serialized) struct PlainContractExportSettingsRecord {
    private typealias E = MessagesEngine
    private typealias Op = MessagesEngine.SettingsOp

    /// The server's copy as plain JSON, for phones that hold different keys.
    private final class Shared: Sendable {
        struct Copy { var revision: UInt64 = 0, json: Data?, writes = 0 }
        let copy = Mutex(Copy())
    }

    /// A phone's way to that copy; everything else goes to the iOS tests' own server.
    private final class Line: MessagesTransport {
        enum Mode { case held, open, answerLost }
        struct State { var mode = Mode.held, keys: AccountData.Keys?, raw: Data?, before: (@Sendable () async -> Void)? }
        let inner: any MessagesTransport, shared: Shared, state = Mutex(State())
        init(_ inner: any MessagesTransport, _ shared: Shared) { self.inner = inner; self.shared = shared }

        func data(for request: URLRequest) async throws -> (Data, HTTPURLResponse) {
            guard let url = request.url, url.path == "/v1/account/settings" else { return try await inner.data(for: request) }
            let (mode, keys, raw) = state.withLock { ($0.mode, $0.keys, $0.raw) }
            guard mode != .held, let keys else { throw URLError(.notConnectedToInternet) }
            func answer(_ status: Int, _ body: [String: Any]) throws -> (Data, HTTPURLResponse) {
                (try JSONSerialization.data(withJSONObject: body), HTTPURLResponse(url: url, statusCode: status, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!)
            }
            guard request.httpMethod == "PUT" else {
                let now = shared.copy.withLock { $0 }
                if let raw { return try answer(200, ["revision": now.revision, "blob": Base64URL.encode(raw)]) }
                return try answer(200, ["revision": now.revision, "blob": try now.json.map { Base64URL.encode(try keys.sealSettings($0)) } ?? NSNull()])
            }
            if let before = state.withLock({ s in defer { s.before = nil }; return s.before }) { await before() }
            guard let body = try JSONSerialization.jsonObject(with: request.httpBody ?? Data()) as? [String: Any], let base = (body["base"] as? NSNumber)?.uint64Value,
                  let blob = (body["blob"] as? String).flatMap(Base64URL.decode), case .plaintext(let json) = keys.openSettings(blob)
            else { return try answer(400, ["error": "malformed", "message": ""]) }
            let revision: UInt64? = shared.copy.withLock { c in
                guard c.revision == base else { return nil }
                c = .init(revision: base + 1, json: json, writes: c.writes + 1)
                return c.revision
            }
            if mode == .answerLost { throw URLError(.networkConnectionLost) }
            guard let revision else { return try answer(409, ["error": "revision_conflict", "message": "", "revision": shared.copy.withLock { $0.revision }]) }
            return try answer(200, ["revision": revision])
        }
        func data(for request: URLRequest, limit: Int) async throws -> (Data, HTTPURLResponse) { try await inner.data(for: request, limit: limit) }
        func stream(for request: URLRequest) async throws -> (HTTPURLResponse, AsyncThrowingStream<Data, any Error>) { try await inner.stream(for: request) }
        func upload(_ request: URLRequest, fromFile file: URL, progress: @escaping @Sendable (Double) -> Void) async throws -> HTTPURLResponse { try await inner.upload(request, fromFile: file, progress: progress) }
        func download(_ request: URLRequest, limit: Int, to destination: URL, progress: @escaping @Sendable (Double) -> Void) async throws -> HTTPURLResponse { try await inner.download(request, limit: limit, to: destination, progress: progress) }
    }

    // MARK: Words for the file

    private static func json(_ data: Data) -> ContractValue { .string(String(decoding: data, as: UTF8.self)) }
    private static func json(_ record: [String: Any]) -> ContractValue { json(E.settingsData(record)) }
    private static func entry(_ e: TrustEntry?) -> ContractValue { e.map { ["key": .string($0.key), "mark": .string("\($0.mark)")] } ?? .null }

    private static func words(_ op: Op) -> ContractValue {
        switch op {
        case .readReceipts(let on): ["op": "read_receipts", "on": .bool(on)]
        case .pin(let c, let on): ["op": "pin", "chat": .string(c), "on": .bool(on)]
        case .pinOrder(let order): ["op": "pin_order", "chats": ContractValue(order)]
        case .mark(let c, let on): ["op": "mark", "chat": .string(c), "on": .bool(on)]
        case .clear(let c, let through): ["op": "clear", "chat": .string(c), "through": .int(through)]
        case .clearedBy(let c, let id): ["op": "cleared_by", "chat": .string(c), "id": .string(id)]
        case .trust(let a, let key, let verified, let basis):
            ["op": "trust", "account": .string(a), "key": .string(key), "verified": .bool(verified), "basis": basis.map { ["entry": entry($0.entry), "repair": .bool($0.isRepair ?? false)] } ?? .null]
        case .trustAuto(let a, let key): ["op": "trust_auto", "account": .string(a), "key": .string(key)]
        case .hideMedia(let c, let on): ["op": "hide_media", "chat": .string(c), "on": .bool(on)]
        case .hideMessage(let c, let m, let on): ["op": "hide_message", "chat": .string(c), "message": .string(m), "on": .bool(on)]
        case .galleryPin(let c, let i, let on, let at): ["op": "gallery_pin", "chat": .string(c), "item": .string(i), "on": .bool(on), "at": at.map { .int($0) } ?? .null]
        case .taught(let topic): ["op": "taught", "topic": .string(topic)]
        }
    }

    // MARK: One operation after another

    private func applied() throws -> ContractValue {
        let newer = #""x_new":{"a":[1,2.5,null,true,"\u00e9"],"big":9007199254740993},"y_new":"kept""#
        let ten = (0..<10).map { "\"p\($0)\"" }.joined(separator: ",")
        var full: [String: Any] = ["hidden": ["c": (0..<(FixedChoices.messagesHiddenSyncedMarks - 1)).map { "m\($0)" }]], items: [String: Any] = ["gallery_pins": ["c": (0..<(FixedChoices.messagesGalleryPinsSynced - 1)).map { "i\($0)" }]]
        full["gen"] = 3
        items["gen"] = 3
        let cases: [(String, String, [Op])] = [
            ("every member of a newer Plain stays", "{\(newer)}", [.readReceipts(false), .pin("a", true), .mark("a", true), .clear("a", 5), .taught("t"), .hideMedia("a", true), .trustAuto("u", key: "k")]),
            ("a pin goes last", #"{"pins":["a","b"]}"#, [.pin("c", true)]), ("a pin again keeps its place", #"{"pins":["a","b"]}"#, [.pin("a", true), .pin("a", true)]), ("an unpin", #"{"pins":["a","b","a"]}"#, [.pin("a", false)]), ("an unpin of one not there", "{}", [.pin("a", false)]),
            ("a tenth and an eleventh pin", "{\"pins\":[\(ten.dropLast(5))]}", [.pin("p9", true), .pin("q", true)]), ("pins that are no list", #"{"pins":"a"}"#, [.pin("b", true)]), ("pins with a number among them", #"{"pins":["a",1]}"#, [.pin("b", true)]),
            ("an order", #"{"pins":["a","b","c"]}"#, [.pinOrder(["c", "a", "b"])]), ("an order that leaves one out", #"{"pins":["a","x","b","c"]}"#, [.pinOrder(["c", "b", "a"])]), ("an order with one not pinned", #"{"pins":["a","b"]}"#, [.pinOrder(["z", "b", "a"])]), ("an order with one twice", #"{"pins":["a","b","c"]}"#, [.pinOrder(["c", "c", "a"])]),
            ("an order twice", #"{"pins":["a","x","b"]}"#, [.pinOrder(["b", "a"]), .pinOrder(["b", "a"])]), ("an order of nothing", "{}", [.pinOrder(["a", "b"])]), ("unpin, pin, and the order that goes with it, twice", #"{"pins":["a","b"]}"#, [.pin("a", false), .pin("a", true), .pinOrder(["b", "a"]), .pin("a", false), .pin("a", true), .pinOrder(["b", "a"])]),
            ("marked unread, twice, and not", #"{"unread_marks":["a"]}"#, [.mark("b", true), .mark("a", true), .mark("b", false)]), ("a mark of nothing taken away", "{}", [.mark("a", false)]),
            ("the later delete stays", #"{"cleared":{"a":9}}"#, [.clear("a", 5), .clear("b", 5), .clear("b", 7)]), ("the id of a delete is the last", #"{"cleared_by":{"a":"1"}}"#, [.clearedBy("a", "2"), .clearedBy("b", "3")]), ("a delete at the largest number", "{}", [.clear("a", UInt64(Int64.max))]),
            ("read receipts", #"{"read_receipts":true}"#, [.readReceipts(false)]), ("read receipts, never chosen", "{}", [.readReceipts(true)]), ("a topic once", #"{"taught":["a"]}"#, [.taught("a"), .taught("b"), .taught("b")]),
            ("media hidden, again, shown", #"{"hide_media":["a","b"]}"#, [.hideMedia("a", true), .hideMedia("b", false)]), ("a message hidden twice, then shown", #"{"hidden":{"a":["m"]}}"#, [.hideMessage("a", "n", true), .hideMessage("a", "n", true), .hideMessage("a", "m", false)]),
            ("the last hidden message of a chat shown", #"{"hidden":{"a":["m"],"b":["n"]}}"#, [.hideMessage("a", "m", false)]), ("hidden messages up to the limit", String(decoding: E.settingsData(full), as: UTF8.self), [.hideMessage("d", "last", true), .hideMessage("d", "one too many", true), .hideMessage("c", "m0", false), .hideMessage("d", "after one went", true)]),
            ("an item pinned", "{}", [.galleryPin("a", "i", true, at: 10), .galleryPin("a", "j", true, at: 20)]), ("an item pinned again goes last", #"{"gallery_pin_at":{"i":1,"j":2},"gallery_pins":{"a":["i","j"]}}"#, [.galleryPin("a", "i", true, at: 30)]), ("an item pinned with no time", #"{"gallery_pin_at":{"i":1},"gallery_pins":{"a":["i"]}}"#, [.galleryPin("a", "i", true), .galleryPin("a", "j", true)]),
            ("an item unpinned", #"{"gallery_pin_at":{"i":1,"j":2},"gallery_pins":{"a":["i","j"]}}"#, [.galleryPin("a", "i", false)]), ("the last item unpinned", #"{"gallery_pin_at":{"i":1},"gallery_pins":{"a":["i"]}}"#, [.galleryPin("a", "i", false)]), ("an item in two chats, unpinned in one", #"{"gallery_pin_at":{"i":1},"gallery_pins":{"a":["i"],"b":["i"]}}"#, [.galleryPin("a", "i", false)]),
            ("items up to the limit", String(decoding: E.settingsData(items), as: UTF8.self), [.galleryPin("d", "last", true, at: 1), .galleryPin("d", "one too many", true, at: 2), .galleryPin("c", "i0", true, at: 3)]),
        ]
        return .array(try cases.map { name, start, ops in
            guard try JSONSerialization.jsonObject(with: Data(start.utf8)) is [String: Any] else { throw Contract.Failure("no record: \(name)") }
            var record = E.settingsJSON(Data(start.utf8))
            for op in ops { E.apply(op, to: &record) }
            return ["name": .string(name), "record": .string(start), "ops": .array(ops.map(Self.words)), "after": Self.json(record)]
        })
    }

    /// Every choice about a friend's key, on every entry.
    private func trust() -> ContractValue {
        let entries: [TrustEntry?] = [nil, .init(key: "k", mark: .auto), .init(key: "k", mark: .accepted), .init(key: "k", mark: .checked), .init(key: "other", mark: .auto), .init(key: "other", mark: .accepted), .init(key: "other", mark: .checked)]
        func record(_ e: TrustEntry?) -> [String: Any] {
            guard let e else { return [:] }
            var entry: [String: Any] = ["key": e.key, "verified": e.mark == .checked]
            if e.mark == .auto { entry["auto"] = true }
            return ["trust": ["u": entry]]
        }
        var out: [ContractValue] = []
        for now in entries {
            var ops: [Op] = [.trustAuto("u", key: "k")]
            for verified in [false, true] {
                ops.append(.trust("u", key: "k", verified: verified))
                for basis in entries { for repair in [false, true] { ops.append(.trust("u", key: "k", verified: verified, basis: .init(entry: basis, isRepair: repair))) } }
            }
            for op in ops {
                var after = record(now)
                E.apply(op, to: &after)
                out.append(["entry": Self.entry(now), "op": Self.words(op), "after": Self.json(after)])
            }
        }
        return .array(out)
    }

    // MARK: One read and one write

    private func rounds() async throws -> ContractValue {
        let shared = Shared(), line = Line(FakeServer(), shared), phone = await TestDevice.make(transport: line, baseURL: URL(string: "https://fake.invalid")!, secret: "x")
        let account = ID16(Contract.testID("settings account"))!
        let keys = AccountData.Keys(try AccountKey(seed: Contract.testKey("settings key")), account: account), other = AccountData.Keys(try AccountKey(seed: Contract.testKey("settings other key")), account: account)
        line.state.withLock { $0.mode = .open; $0.keys = keys }
        // A record so full that one more pin is too much, and one gallery pin just fits.
        var brim: [String: Any] = ["gen": 5, "x": ""]
        E.apply(.galleryPin("a", "i", true, at: 1), to: &brim)
        let fill = 64_507 - E.settingsData(brim).count
        struct Case { var name: String, server: String? = nil, blob = "good", known: String? = nil, pending: [Op] = [], receiptsOff = false, uses: [String: [UInt64]] = [:], fill = 0 }
        let cases: [Case] = [
            Case(name: "nothing there, nothing to write"), Case(name: "nothing there, one change", pending: [.pin("a", true)]), Case(name: "a record, nothing to write", server: #"{"gen":4,"pins":["a"]}"#), Case(name: "a record, one change", server: #"{"gen":4,"pins":["a"],"z":1}"#, pending: [.pin("b", true)]),
            Case(name: "a record without a count", server: #"{"pins":["a"]}"#, pending: [.pin("b", true)]), Case(name: "the server is as new as the phone", server: #"{"gen":4,"pins":["a"]}"#, known: #"{"gen":4,"pins":["b"]}"#, pending: [.pin("c", true)]),
            Case(name: "the server is older", server: #"{"gen":3,"pins":["a"]}"#, known: #"{"gen":4,"pins":["b"]}"#, pending: [.pin("c", true)]), Case(name: "the server is older, nothing to write", server: #"{"gen":3,"pins":["a"]}"#, known: #"{"gen":4,"pins":["b"]}"#),
            Case(name: "the server lost it", known: #"{"gen":4,"pins":["b"]}"#, pending: [.pin("c", true)]), Case(name: "the server lost it, nothing to write", known: #"{"gen":4,"pins":["b"]}"#),
            Case(name: "under another key", server: #"{"gen":9,"pins":["a"]}"#, blob: "other key", pending: [.pin("c", true)]), Case(name: "under another key, and the phone knows one", server: #"{"gen":9}"#, blob: "other key", known: #"{"gen":4,"pins":["b"]}"#, pending: [.pin("c", true)]), Case(name: "under another key, nothing to write", server: #"{"gen":9}"#, blob: "other key"),
            Case(name: "of a newer version", server: #"{"gen":9}"#, blob: "newer version", known: #"{"gen":4}"#, pending: [.pin("c", true)]), Case(name: "cannot be read, and the phone knows one", server: #"{"gen":9}"#, blob: "changed", known: #"{"gen":4,"pins":["b"]}"#, pending: [.pin("c", true)]),
            Case(name: "cannot be read, and the phone knows none", server: #"{"gen":9}"#, blob: "changed", pending: [.pin("c", true)]), Case(name: "cannot be read, nothing to write", server: #"{"gen":9}"#, blob: "changed", known: #"{"gen":4}"#),
            Case(name: "receipts were off here, the account never chose", server: #"{"gen":1}"#, receiptsOff: true), Case(name: "receipts were off here, the account chose on", server: #"{"gen":1,"read_receipts":true}"#, receiptsOff: true), Case(name: "receipts were off here, and a choice waits", server: #"{"gen":1}"#, pending: [.readReceipts(true)], receiptsOff: true),
            Case(name: "reactions used", server: #"{"gen":1,"reaction_uses":{"❤️":[1700000005,1700000001],"ok":[1]}}"#, uses: ["❤️": [1_700_000_003], "🦖": [1_700_000_004]]), Case(name: "reactions used that are there already", server: #"{"gen":1,"reaction_uses":{"❤️":[1700000005]}}"#, uses: ["❤️": [1_700_000_005]]),
            Case(name: "a gallery pin that just fits", server: #"{"gen":4,"x":"%"}"#, pending: [.galleryPin("a", "i", true, at: 1)], fill: fill), Case(name: "too full for all: at Sign Out the gallery pin gives way", server: #"{"gen":4,"x":"%"}"#, pending: [.galleryPin("a", "i", true, at: 1), .pin("p", true)], fill: fill),
            Case(name: "too full, reactions give way", server: #"{"gen":4,"x":"%"}"#, pending: [.galleryPin("a", "i", true, at: 1)], uses: ["🦖": [1_700_000_004]], fill: fill), Case(name: "too full, and nothing can give way", server: #"{"gen":4,"x":"%"}"#, pending: [.pin(String(repeating: "p", count: 100), true)], fill: fill),
        ]
        var out: [ContractValue] = []
        for c in cases {
            let text = c.server?.replacingOccurrences(of: "%", with: String(repeating: "x", count: c.fill))
            shared.copy.withLock { $0 = .init(revision: text == nil ? 0 : 7, json: text.map { Data($0.utf8) }) }
            var raw: Data?
            if let text {
                switch c.blob {
                case "other key": raw = try other.sealSettings(Data(text.utf8))
                case "newer version": raw = try keys.sealSettings(Data(text.utf8)); raw![0] = 2
                case "changed": raw = try keys.sealSettings(Data(text.utf8)); raw![raw!.count - 1] ^= 1
                default: break
                }
            }
            line.state.withLock { [raw] in $0.raw = raw }
            let known = c.known.map { Data($0.utf8) }, pending = c.pending, off = c.receiptsOff, uses = c.uses
            let (what, record) = await Self.round(phone.engine, pending: pending, known: known, keys: keys, receiptsOff: off, uses: uses)
            // The filling is said by its length, not written.
            var shown = record.map { E.settingsJSON($0) }
            if c.fill > 0, (shown?["x"] as? String)?.count == c.fill { shown?["x"] = "%" }
            let written: Int = shared.copy.withLock { $0.writes }
            let blob: ContractValue = c.server == nil ? .null : .string(c.blob)
            var used: [ContractValue] = []
            for emoji in c.uses.keys.sorted() {
                let at: [ContractValue] = (c.uses[emoji] ?? []).map { ContractValue.int($0) }
                used.append(["emoji": .string(emoji), "at": .array(at)])
            }
            var row: [(String, ContractValue)] = [("name", .string(c.name)), ("server", ContractValue(c.server)), ("server_blob", blob), ("fill", ContractValue(c.fill)), ("known", ContractValue(c.known))]
            row.append(("pending", .array(c.pending.map { Self.words($0) })))
            row.append(("receipts_off_here", .bool(c.receiptsOff)))
            row.append(("uses", .array(used)))
            row.append(("outcome", .string(what)))
            if let shown { row.append(("record", Self.json(shown))) } else { row.append(("record", .null)) }
            row.append(("writes", ContractValue(written)))
            out.append(.object(row))
        }
        await phone.probe.stop()
        return .array(out)
    }

    private static func round(_ engine: MessagesEngine, pending: [Op], known: Data?, keys: AccountData.Keys, receiptsOff: Bool, uses: [String: [UInt64]]) async -> (String, Data?) {
        await engine.plainContractRound(pending: pending, known: known, keys: keys, receiptsOff: receiptsOff, uses: uses)
    }

    /// Which gallery pin leaves a record that is too full, one after another.
    private func evictions() -> ContractValue {
        .array([
            ("times", #"{"gallery_pin_at":{"i":5,"j":9,"k":7},"gallery_pins":{"a":["i","j"],"b":["k"]}}"#), ("one without a time is older", #"{"gallery_pin_at":{"i":5},"gallery_pins":{"a":["i","j"],"b":["k"]}}"#), ("equal times", #"{"gallery_pin_at":{"i":5,"j":5,"k":5},"gallery_pins":{"a":["i"],"b":["k","j"]}}"#),
            ("no times", #"{"gallery_pins":{"a":["i"],"b":["k"]}}"#), ("a time that is none", #"{"gallery_pin_at":{"i":true,"j":-1,"k":1.5,"l":0},"gallery_pins":{"a":["i","j","k","l"]}}"#), ("one item in two chats", #"{"gallery_pin_at":{"i":5},"gallery_pins":{"a":["i"],"b":["i"]}}"#), ("none", #"{"pins":["a"]}"#),
        ].map { (name: String, start: String) in
            var record = E.settingsJSON(Data(start.utf8)), steps: [ContractValue] = []
            while let gone = E.evictNewestGalleryPin(from: &record) { steps.append(["chat": .string(gone.conversation), "item": .string(gone.item), "at": gone.at.map { .int($0) } ?? .null, "after": Self.json(record)]) }
            return ["name": .string(name), "record": .string(start), "goes": .array(steps)]
        })
    }

    // MARK: Two phones

    private func phones() async throws -> ContractValue {
        let base = URL(string: "https://fake.invalid")!, chats = (0..<12).map { ID16(Contract.testID("settings chat \($0)"))!.uuidString }
        let start = "{\"gen\":1,\"pins\":[\(chats[0..<8].map { "\"\($0)\"" }.joined(separator: ","))],\"z_new\":{\"a\":[1,null]}}"
        let scripts: [(String, [String])] = [
            ("a ninth and a tenth pin at once", ["a sync", "b sync", "a pin 8", "b pin 9", "a sync while b syncs", "b sync", "a sync"]),
            ("the answer to a write is lost", ["a sync", "a pin 8", "a sync, answer lost", "a sync", "a sync"]),
            ("lost, and the other phone wrote after it", ["a sync", "b sync", "a pin 8", "a sync, answer lost", "b sync", "b pin 9", "b sync", "a sync", "b sync"]),
            ("lost, with an unpin and a pin again", ["a sync", "a unpin 0", "a pin 0", "a pin 8", "a sync, answer lost", "a sync"]),
            ("an order here, a pin and an unpin there", ["a sync", "b sync", "a order 7 6 5 4 3 2 1 0", "b pin 8", "b unpin 3", "b sync", "a sync", "b sync"]),
            ("an order and an unpin at once", ["a sync", "b sync", "a order 1 0 2 3 4 5 6 7", "b unpin 0", "a sync while b syncs", "b sync", "a sync"]),
            ("two orders at once", ["a sync", "b sync", "a order 1 0", "b order 7 6", "a sync while b syncs", "b sync"]),
            ("unpinned here while the order changes there", ["a sync", "b sync", "a unpin 2", "b order 7 6 5 4 3 2 1 0", "b sync", "a sync", "b sync"]),
            ("both pin the same chat", ["a sync", "b sync", "a pin 8", "b pin 8", "a sync", "b sync", "a sync"]), ("pinned here, unpinned there", ["a sync", "b sync", "a unpin 0", "b unpin 0", "b pin 0", "b sync", "a sync", "b sync"]),
            ("unread and receipts", ["a sync", "b sync", "a unread 1", "b receipts off", "a sync while b syncs", "b sync", "b read 1", "b sync", "a sync"]),
        ]
        var out: [ContractValue] = []
        for (name, words) in scripts {
            let shared = Shared()
            shared.copy.withLock { $0 = .init(revision: 1, json: Data(start.utf8)) }
            var phones: [String: (TestDevice, Line)] = [:]
            for who in ["a", "b"] {
                let line = Line(FakeServer(), shared), d = await TestDevice.make(transport: line, baseURL: base, secret: "x")
                try await d.signUp(name: who, handle: "ana")
                let store = try #require(await d.engine.store), keys = try #require(await d.engine.accountDataKeys())
                try await store.write { db in
                    for (i, c) in chats.enumerated() { try db.execute(sql: "INSERT INTO conversation(id, server_id, kind, state, last_activity_at, created_at) VALUES (\(900 + i), ?, 1, 0, 0, 0)", arguments: [c]) }
                    // What sign-up itself leaves to be sent is not this script's.
                    try db.setEngineValue("settings.pending", nil)
                }
                line.state.withLock { $0.keys = keys }
                phones[who] = (d, line)
            }
            func short(_ ids: [String]) -> ContractValue {
                .array(ids.map { (id: String) -> ContractValue in if let i = chats.firstIndex(of: id) { return .int(UInt64(i)) } else { return .string(id) } })
            }
            func sync(_ who: String, _ mode: Line.Mode) async {
                guard let (d, line) = phones[who] else { return }
                line.state.withLock { $0.mode = mode }
                await d.engine.syncSettings()
                line.state.withLock { $0.mode = .held }
            }
            var steps: [ContractValue] = []
            for word in words {
                let parts = word.replacing(",", with: "").split(separator: " ").map(String.init)
                guard let who = parts.first, let (d, line) = phones[who], let verb = parts.dropFirst().first else { throw Contract.Failure("no such step: \(word)") }
                let named = parts.dropFirst(2).compactMap { Int($0) }.map { chats[$0] }
                switch verb {
                case "sync":
                    if word.hasSuffix("while b syncs") {
                        let (other, otherLine) = try #require(phones["b"])
                        line.state.withLock {
                            $0.before = {
                                otherLine.state.withLock { $0.mode = .open }
                                await other.engine.syncSettings()
                                otherLine.state.withLock { $0.mode = .held }
                            }
                        }
                    }
                    await sync(who, word.hasSuffix("lost") ? .answerLost : .open)
                case "pin": await d.engine.setPinned(true, conversationID: named[0])
                case "unpin": await d.engine.setPinned(false, conversationID: named[0])
                case "order": await d.engine.setPinOrder(named)
                case "unread": await d.engine.setMarkedUnread(true, conversationID: named[0])
                case "read": await d.engine.setMarkedUnread(false, conversationID: named[0])
                case "receipts": try? await d.engine.setReadReceipts(parts.last == "on")
                default: throw Contract.Failure("no such step: \(word)")
                }
                // The sync a change starts by itself finds the line held; it has ended when this one has.
                if verb != "sync" { await d.engine.syncSettings() }
                var step: [(String, ContractValue)] = [("do", .string(word))]
                for who in ["a", "b"] {
                    let store = try #require(await phones[who]!.0.engine.store)
                    let (pins, unread, receipts) = try await store.read { db in
                        (try String.fetchAll(db, sql: "SELECT server_id FROM conversation WHERE pin_order IS NOT NULL ORDER BY pin_order"), try String.fetchAll(db, sql: "SELECT server_id FROM conversation WHERE marked_unread = 1 ORDER BY id"), try db.int("SELECT read_receipts FROM account WHERE id = 1"))
                    }
                    step.append((who, ["pins": short(pins), "unread": short(unread), "receipts": .bool(receipts == 1), "waiting": .array(await phones[who]!.0.engine.pendingSettings().map(Self.words))]))
                }
                let now = shared.copy.withLock { $0 }, record = E.settingsJSON(now.json)
                step.append(("server", ["revision": .int(now.revision), "gen": .int(E.generation(record)), "pins": short(record["pins"] as? [String] ?? []), "record": Self.json(record)]))
                steps.append(.object(step))
            }
            for (d, _) in phones.values { await d.probe.stop() }
            out.append(["name": .string(name), "steps": .array(steps)])
        }
        return ["start": .string(start), "chats": ContractValue(chats), "scripts": .array(out)]
    }

    @Test func write() async throws {
        let applied = try applied(), rounds = try await rounds(), phones = try await phones()
        try Contract.write("messages/settings-record.json", [
            "_note": """
                The account's settings record, by the pinned engine. A record is the JSON inside the sealed blob (account-data.json has the sealing), its members sorted by name. applied: operations put on a record in turn. trust: one choice about a friend's key on each entry; basis null is a choice of an older build. \
                rounds: one read and one write; known is the record this phone applied last; outcome is read, wrote, conflict, skipped or older, and record what was read or written; '%' stands for 'fill' letters x. These rounds are those of a Sign Out, where no gallery pin that was there may leave. \
                evictions: which gallery pin leaves a record that is too full, until none is left. phones: two phones of one account, with the chats as numbers. Between its syncs a phone does not reach the server; 'a sync while b syncs' is b's whole sync between a's read and a's write.
                """,
            "gallery_pins_synced": ContractValue(FixedChoices.messagesGalleryPinsSynced), "hidden_marks_synced": ContractValue(FixedChoices.messagesHiddenSyncedMarks), "pins_by_hand": ContractValue(FixedChoices.messagesMaxPinned),
            "applied": applied, "trust": trust(), "rounds": rounds, "evictions": evictions(), "phones": phones,
        ])
    }
}

/// `settingsRound` takes and gives dictionaries, which stay on the engine's actor here.
extension MessagesEngine {
    fileprivate func plainContractRound(pending: [SettingsOp], known: Data?, keys: AccountData.Keys, receiptsOff: Bool, uses: [String: [UInt64]]) async -> (String, Data?) {
        switch await settingsRound(pending: pending, known: known.map { Self.settingsJSON($0) }, keys: keys, token: "t", receiptsOff: receiptsOff, mayEvictPins: false, uses: ReactionUses(uses)) {
        case .read(let r, _): ("read", Self.settingsData(r))
        case .wrote(let r, _, _): ("wrote", Self.settingsData(r))
        case .conflict: ("conflict", nil)
        case .skipped: ("skipped", nil)
        case .older: ("older", nil)
        case .failed(let error): ("failed \(error)", nil)
        }
    }
}
