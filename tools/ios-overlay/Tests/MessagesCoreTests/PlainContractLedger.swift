// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import Foundation
@testable import MessagesCore
import Testing

/// contract/vectors/messages/ledger.json (docs/plan/05, group M2): scripts for the pinned ConversationLedger.
@Suite struct PlainContractExportLedger {
    static let t0: UInt64 = 1_798_365_471_000
    static let me = ID16(Contract.testID("ledger me"))!, ben = ID16(Contract.testID("ledger ben"))!, eva = ID16(Contract.testID("ledger eva"))!
    static let phone = ID16(Contract.testID("ledger phone"))!, tablet = ID16(Contract.testID("ledger tablet"))!, benPhone = ID16(Contract.testID("ledger ben phone"))!, evaPhone = ID16(Contract.testID("ledger eva phone"))!
    static let people: [(String, ID16)] = [("me", me), ("ben", ben), ("eva", eva)]
    static let devices: [(String, ID16)] = [("phone", phone), ("tablet", tablet), ("ben phone", benPhone), ("eva phone", evaPhone)]

    /// One script. A message has a short name; its id is a UUIDv7 of its time and the name's place in the script.
    private final class Script {
        var ledger = ConversationLedger(ownAccount: me, ownDevice: phone)
        var steps: [ContractValue] = [], ids: [(String, ID16)] = []

        func id(_ name: String, at: UInt64 = 0) -> ID16 {
            if let known = ids.first(where: { $0.0 == name }) { return known.1 }
            let id = Identifiers.clientID(timestampMs: t0 + at, randomA: UInt16(ids.count), randomB: 1)
            ids.append((name, id))
            return id
        }
        func name(_ id: ID16) -> String { (ids + people + devices).first { $0.1 == id }?.0 ?? "another" }
        private func step(_ members: [(String, ContractValue)], _ is_: String? = nil) {
            steps.append(.object(members + (is_.map { [("is", .string($0))] } ?? [])))
        }

        /// `~name` in a body is that message's id, `@name` an account's.
        func body(_ text: String) -> String {
            var out = text
            for (name, id) in people { out = out.replacingOccurrences(of: "\"@\(name)\"", with: "\"\(id.uuidString)\"") }
            for match in text.matches(of: #/"~([^"]+)"/#) { out = out.replacingOccurrences(of: "\"~\(match.1)\"", with: "\"\(id(String(match.1)).uuidString)\"") }
            return out
        }
        /// An envelope that opened: from, device, name, seq, time after t0.
        func take(_ from: ID16, _ n: String, _ seq: UInt64, at: UInt64 = 0, device: ID16? = nil, _ text: String) throws {
            let device = device ?? (from == me ? tablet : from == ben ? benPhone : evaPhone), text = body(text), client = id(n, at: at)
            let outcome = ledger.ingest(.init(sender: from, senderDevice: device, clientID: client, seq: seq, sentAt: t0 + at, body: try Body.parse(Data(text.utf8))))
            step([("do", "take"), ("from", .string(name(from))), ("device", .string(name(device))), ("message", .string(n)), ("seq", .int(seq)), ("sent_at", .int(t0 + at)), ("body", .string(text))], "\(outcome)")
        }
        func fail(_ from: ID16, _ n: String, _ seq: UInt64, now: UInt64 = 0, device: ID16? = nil) {
            let device = device ?? (from == me ? tablet : from == ben ? benPhone : evaPhone)
            let asks = ledger.ingestUndecryptable(claimedSender: from, claimedDevice: device, clientID: id(n), seq: seq, nowMs: t0 + now)
            step([("do", "take one that does not open"), ("from", .string(name(from))), ("device", .string(name(device))), ("message", .string(n)), ("seq", .int(seq)), ("now", .int(t0 + now))], asks ? "a placeholder" : "nothing shown")
        }
        /// A resend of `original` whose body is `text`.
        func resend(_ from: ID16, _ n: String, _ seq: UInt64, of original: String, at: UInt64 = 0, class c: String = "message", notify: String = "normal", _ text: String) throws {
            let first = id(original), time = Identifiers.clientIDTimestamp(first)!
            try take(from, n, seq, at: at, #"{"t":"resend","original":{"client_id":"\#(first.uuidString)","sender_ts":\#(time),"membership_version":1,"class":"\#(c)","notify":"\#(notify)","body_b64":"\#(Base64URL.encode(Data(body(text).utf8)))"}}"#)
        }
        func send(_ n: String, at: UInt64 = 0, _ text: String) throws {
            let text = body(text)
            ledger.send(clientID: id(n, at: at), body: try Body.parse(Data(text.utf8)), sentAt: t0 + at)
            step([("do", "send"), ("message", .string(n)), ("sent_at", .int(t0 + at)), ("body", .string(text))])
        }
        func effect(_ n: String, _ kind: ConversationLedger.OutboxKind, on: String, by: ID16 = me) {
            ledger.sendEffect(clientID: id(n), kind: kind, target: .init(author: by, clientID: id(on)))
            step([("do", "send an effect"), ("message", .string(n)), ("kind", .string("\(kind)")), ("on", .string(on)), ("author", .string(name(by)))])
        }
        func unsend(_ n: String, _ target: String) { ledger.sendUnsend(clientID: id(n), target: id(target)); step([("do", "unsend"), ("message", .string(n)), ("on", .string(target))]) }
        func seal(_ n: String) { ledger.markSealed(id(n)); step([("do", "seal"), ("message", .string(n))]) }
        func answer(_ n: String, _ a: ConversationLedger.Answer) {
            ledger.answer(id(n), a)
            let (text, seq): (String, ContractValue) = switch a { case .accepted(let s): ("accepted", .int(s)); case .idReused(let s): ("id reused", .int(s)); default: ("\(a)", .null) }
            step([("do", "answer"), ("message", .string(n)), ("answer", .string(text)), ("seq", seq)])
        }
        func retry(_ n: String, as new: String, at: UInt64) { ledger.retry(id(n), newClientID: id(new, at: at)); step([("do", "retry"), ("message", .string(n)), ("as", .string(new))]) }
        func delete(_ n: String, by: ID16) { ledger.deleteMessage(.init(author: by, clientID: id(n))); step([("do", "delete"), ("message", .string(n)), ("author", .string(name(by)))]) }
        func deleteAll() { step([("do", "delete the conversation")], "\(ledger.deleteConversation())") }

        private func words(_ b: Body?) -> ContractValue {
            switch b {
            case .text(let t, _): .string(t)
            case .card(let c, let t): .string("\(c.url) | \(c.title ?? "-") | \(t ?? "-")")
            case .media(let items, let t): .string("\(items.count) items | \(t ?? "-")")
            case .file(let f, let t): .string("\(f.name) | \(t ?? "-")")
            case .unknown(let k): .string("unknown \(k)")
            default: .null
            }
        }
        var end: ContractValue {
            func key(_ k: ConversationLedger.MessageKey) -> String { "\(name(k.author)) \(name(k.clientID))" }
            let l = ledger
            return [
                "cleared_seq": .int(l.clearedSeq), "processed_seq": .int(l.processedSeq),
                "messages": .array(l.messages.sorted { key($0.key) < key($1.key) }.map { k, m in
                    ["message": .string(key(k)), "seq": m.seq.map { .int($0) } ?? .null, "sent_at": .int(m.sentAt), "state": .string("\(m.state)"), "is": words(m.content), "placeholder": .bool(m.isPlaceholder), "edits": ContractValue(m.editCount),
                     "last_effect_seq": .int(m.lastEffectSeq), "card_filled": .bool(m.cardFilled), "before": .array(m.history.map(words)),
                     "reactions": ContractValue(m.reactions.map { "\(name($0.key)) \($0.value.emoji ?? "-") \($0.value.seq)" }.sorted())]
                }),
                "replay": ContractValue(l.replay.map { "\(name($0.senderAccount)) \(name($0.senderDevice)) \(name($0.clientID))" }.sorted()),
                "failures": ContractValue(l.failures.map { "\(name($0.key.sender)) \(name($0.key.senderDevice)) \(name($0.key.clientID)): \($0.value ? "a placeholder" : "none")" }.sorted()),
                "parked": ContractValue(l.parked.map { k, all in "\(key(k)): " + all.map { "\(name($0.clientID)) \($0.seq)" }.joined(separator: ", ") }.sorted()),
                "outbox": ContractValue(l.outbox.map { id, i in "\(name(id)): \(i.kind) \(i.state)\(i.target.map { " on " + key($0) } ?? "")\(i.hasContent ? "" : ", emptied")" }.sorted()),
            ]
        }
    }

    @Test func write() throws {
        typealias S = PlainContractExportLedger
        let me = S.me, ben = S.ben, eva = S.eva, minutes15 = MessagesRules.editWindowMs, day = MessagesRules.unsendAcceptWindowMs
        var scripts: [ContractValue] = []
        func script(_ name: String, _ work: (Script) throws -> Void) throws {
            let s = Script()
            try work(s)
            scripts.append(["name": .string(name), "ids": .object(s.ids.map { ($0.0, .string($0.1.uuidString)) }), "steps": .array(s.steps), "end": s.end])
        }
        func text(_ s: String) -> String { #"{"t":"text","text":"\#(s)"}"# }
        func edit(_ on: String, _ s: String) -> String { #"{"t":"edit","target":"~\#(on)","mode":"text","text":"\#(s)"}"# }
        func unsend(_ on: String, _ seq: Int = 1) -> String { #"{"t":"unsend","target":"~\#(on)","target_seq":\#(seq)}"# }
        func react(_ on: String, _ by: String, _ e: String, remove: Bool = false) -> String { #"{"t":"reaction","target":"~\#(on)","target_author":"@\#(by)","emoji":"\#(e)","remove":\#(remove)}"# }
        func card(_ on: String, _ url: String, _ title: String) -> String { #"{"t":"edit","target":"~\#(on)","mode":"card_data","url":"\#(url)","title":"\#(title)"}"# }
        let link = "https://example.com/a", up = "\u{1F44D}", heart = "\u{2764}\u{FE0F}"

        try script("the same envelope twice") { s in try s.take(ben, "a", 1, text("one")); try s.take(ben, "a", 1, text("one")); try s.take(ben, "a", 2, text("other")) }
        try script("one client id from two devices of the sender") { s in try s.take(ben, "a", 1, text("one")); try s.take(ben, "a", 2, device: S.evaPhone, text("two")) }
        try script("one client id from two people") { s in try s.take(ben, "a", 1, text("one")); try s.take(eva, "a", 2, text("two")) }
        try script("edits at 15 minutes and 1 ms later") { s in try s.take(ben, "a", 1, text("one")); try s.take(ben, "e1", 2, at: minutes15, edit("a", "two")); try s.take(ben, "e2", 3, at: minutes15 + 1, edit("a", "three")) }
        try script("six edits") { s in try s.take(ben, "a", 1, text("0")); for i in 1...6 { try s.take(ben, "e\(i)", UInt64(i + 1), at: UInt64(i), edit("a", "\(i)")) } }
        try script("an edit with a lower seq counts and changes nothing") { s in try s.take(ben, "a", 1, text("one")); try s.take(ben, "e2", 5, at: 2, edit("a", "three")); try s.take(ben, "e1", 4, at: 1, edit("a", "two")) }
        try script("an edit and an unsend by another account") { s in try s.take(ben, "a", 1, text("one")); try s.take(eva, "e", 2, edit("a", "two")); try s.take(eva, "u", 3, unsend("a")) }
        try script("a card is filled once") { s in try s.take(ben, "a", 1, #"{"t":"card","url":"\#(link)","text":"look"}"#); try s.take(ben, "e1", 2, card("a", link, "Title")); try s.take(ben, "e2", 3, card("a", link, "Other")); try s.take(ben, "e3", 4, edit("a", "read it")) }
        try script("a card with another address, then at 24 hours") { s in try s.take(ben, "a", 1, #"{"t":"card","url":"\#(link)"}"#); try s.take(ben, "e1", 2, card("a", link + "b", "T")); try s.take(ben, "e2", 3, at: MessagesRules.cardDataWindowMs, card("a", link, "T")) }
        try script("a card 1 ms after 24 hours, and one that was full") { s in
            try s.take(ben, "a", 1, #"{"t":"card","url":"\#(link)"}"#); try s.take(ben, "e1", 2, at: MessagesRules.cardDataWindowMs + 1, card("a", link, "T"))
            try s.take(ben, "b", 3, #"{"t":"card","url":"\#(link)","title":"Full"}"#); try s.take(ben, "e2", 4, card("b", link, "T"))
        }
        try script("the text of a file and of an unknown kind") { s in
            try s.take(ben, "a", 1, #"{"t":"file","file":{"id":"@eva","key":"\#(Base64URL.encode(Contract.testKey("ledger file")))","sha256":"\#(Base64URL.encode(Contract.testKey("ledger file hash")))","size":20,"type":"application/pdf","name":"Plan.pdf","expires_at":1800000000000}}"#)
            try s.take(ben, "e1", 2, edit("a", "the plan")); try s.take(ben, "b", 3, #"{"t":"poll","q":"?"}"#); try s.take(ben, "e2", 4, edit("b", "x"))
        }
        try script("an unsend at 24 hours") { s in try s.take(ben, "a", 1, text("one")); try s.take(ben, "e", 2, edit("a", "two")); try s.take(eva, "r", 3, react("a", "ben", up)); try s.take(ben, "u", 4, at: day, unsend("a")) }
        try script("an unsend 1 ms after 24 hours") { s in try s.take(ben, "a", 1, text("one")); try s.take(ben, "u", 2, at: day + 1, unsend("a")) }
        try script("an edit, a reaction and an unsend after an unsend") { s in try s.take(ben, "a", 1, text("one")); try s.take(ben, "u", 2, unsend("a")); try s.take(ben, "e", 3, edit("a", "two")); try s.take(eva, "r", 4, react("a", "ben", up)); try s.take(ben, "u2", 5, unsend("a")) }
        try script("two reactions out of order") { s in try s.take(ben, "a", 1, text("one")); try s.take(eva, "r2", 5, react("a", "ben", heart)); try s.take(eva, "r1", 4, react("a", "ben", up)) }
        try script("a reaction taken back, then an older one") { s in try s.take(ben, "a", 1, text("one")); try s.take(eva, "r1", 2, react("a", "ben", up)); try s.take(eva, "r3", 5, react("a", "ben", up, remove: true)); try s.take(eva, "r2", 4, react("a", "ben", heart)); try s.take(ben, "r4", 6, react("a", "ben", heart)) }
        try script("effects before their message") { s in
            _ = s.id("a"); try s.take(ben, "e2", 5, at: 2, edit("a", "three")); try s.take(ben, "e1", 4, at: 1, edit("a", "two")); try s.take(eva, "r", 3, react("a", "ben", up)); try s.take(ben, "a", 1, text("one"))
        }
        try script("an unsend before its message") { s in _ = s.id("a"); try s.take(ben, "u", 5, unsend("a")); try s.take(ben, "a", 1, text("one")) }
        try script("a message at and above the cleared seq") { s in
            try s.take(ben, "a", 1, text("one")); try s.take(ben, "b", 5, text("two")); s.deleteAll(); try s.take(ben, "c", 4, text("late")); try s.take(ben, "d", 5, text("late")); try s.take(ben, "e", 6, text("new")); try s.take(ben, "x", 7, edit("a", "zombie"))
        }
        try script("deleted on another device") { s in
            try s.take(ben, "a", 1, text("one")); try s.take(ben, "b", 9, text("two")); try s.send("mine", text("not sent yet")); try s.take(ben, "e1", 3, edit("later", "x")); try s.take(ben, "e2", 11, edit("later", "y"))
            try s.take(me, "s", 10, #"{"t":"sync","op":"delete_conversation","conversation_id":"@eva","through_seq":8}"#)
        }
        try script("deleting asked by another account") { s in try s.take(ben, "a", 1, text("one")); try s.take(ben, "s", 2, #"{"t":"sync","op":"delete_conversation","conversation_id":"@eva","through_seq":8}"#) }
        try script("a message deleted here does not come back") { s in try s.take(ben, "a", 1, text("one")); s.delete("a", by: ben); try s.take(ben, "a", 1, text("one")); try s.take(ben, "e", 2, edit("a", "two")) }
        try script("a placeholder and its resend") { s in _ = s.id("a"); s.fail(ben, "a", 1); try s.take(ben, "e", 2, at: 1, edit("a", "two")); try s.resend(ben, "x", 3, of: "a", text("one")); try s.resend(ben, "y", 4, of: "a", text("again")) }
        try script("a placeholder that opens later") { s in _ = s.id("a"); s.fail(ben, "a", 1); try s.take(ben, "a", 1, text("one")) }
        try script("a placeholder that was an edit") { s in try s.take(ben, "a", 1, text("one")); _ = s.id("e"); s.fail(ben, "e", 2); try s.take(ben, "e2", 3, edit("a", "three")); try s.resend(ben, "x", 4, of: "e", edit("a", "two")) }
        try script("a placeholder that was an edit and opens later") { s in try s.take(ben, "a", 1, text("one")); _ = s.id("e"); s.fail(ben, "e", 2); try s.take(ben, "e", 2, edit("a", "two")) }
        try script("resends that are refused") { s in
            _ = s.id("a"); try s.resend(ben, "x1", 1, of: "a", text("nobody asked")); s.fail(ben, "a", 2); try s.resend(eva, "x2", 3, of: "a", text("from another")); try s.resend(ben, "x3", 4, of: "a", class: "self", notify: "none", text("a class that is not theirs"))
            try s.resend(ben, "x4", 5, of: "a", #"{"t":"typing","on":true}"#); try s.resend(ben, "x5", 6, of: "a", #"{"t":"text"}"#); s.delete("a", by: ben); try s.resend(ben, "x6", 7, of: "a", text("after it was deleted"))
        }
        try script("rows that do not open and show nothing") { s in
            try s.take(ben, "a", 1, text("one")); s.fail(ben, "a", 2); s.fail(me, "b", 3, device: S.phone); _ = s.id("c"); s.fail(ben, "c", 4, now: MessagesRules.recipientMaxAgeMs + 1); _ = s.id("d", at: MessagesRules.clockSkewAheadMs + 1); s.fail(ben, "d", 5)
            _ = s.id("f", at: MessagesRules.clockSkewAheadMs); s.fail(ben, "f", 6); s.fail(ben, "f", 7); s.deleteAll(); _ = s.id("g"); s.fail(ben, "g", 7); s.fail(ben, "h", 8)
        }
        try script("sent, answered, then its own copy") { s in try s.send("a", text("one")); s.seal("a"); s.answer("a", .accepted(seq: 4)); try s.take(me, "a", 4, device: S.phone, text("one")) }
        try script("its own copy before the answer") { s in try s.send("a", text("one")); s.seal("a"); try s.take(me, "a", 4, device: S.phone, text("one")); s.answer("a", .accepted(seq: 4)) }
        try script("the answer says the id is used") { s in try s.send("a", text("one")); s.seal("a"); s.answer("a", .idReused(seq: 7)) }
        try script("refused, then sent again") { s in try s.send("a", text("one")); s.seal("a"); s.answer("a", .refused); s.retry("a", as: "b", at: 5); s.answer("b", .accepted(seq: 2)); s.retry("b", as: "c", at: 6) }
        try script("expired, and one to seal again") { s in try s.send("a", text("one")); s.answer("a", .expired); try s.send("b", text("two")); s.seal("b"); s.answer("b", .reseal) }
        try script("unsent before it was sealed") { s in try s.send("a", text("one")); s.unsend("u", "a") }
        try script("unsent while it was on its way") { s in try s.send("a", text("one")); s.seal("a"); s.unsend("u", "a"); s.answer("a", .reseal) }
        try script("unsent on its way, then accepted and its copy") { s in try s.send("a", text("one")); s.seal("a"); s.unsend("u", "a"); s.answer("a", .accepted(seq: 3)); try s.take(me, "a", 3, device: S.phone, text("one")); s.answer("u", .accepted(seq: 4)); try s.take(me, "u", 4, device: S.phone, unsend("a", 3)) }
        try script("own edit and reaction wait for their copies") { s in
            try s.send("a", text("one")); s.answer("a", .accepted(seq: 1)); s.effect("e", .edit, on: "a"); s.effect("r", .reaction, on: "a"); s.effect("o", .other, on: "a"); s.answer("e", .accepted(seq: 2)); s.answer("r", .refused); s.answer("o", .accepted(seq: 3)); try s.take(me, "e", 2, device: S.phone, edit("a", "two"))
        }
        try script("effects on what is not there") { s in s.effect("e", .edit, on: "a"); _ = s.id("b"); s.fail(ben, "b", 1); s.effect("r", .reaction, on: "b", by: ben); s.unsend("u", "a") }
        try script("accepted at or below the cleared seq") { s in try s.take(ben, "a", 5, text("one")); s.deleteAll(); try s.send("b", text("two")); s.answer("b", .accepted(seq: 5)) }
        try script("receipts, profiles and kinds that draw nothing") { s in try s.take(ben, "a", 1, #"{"t":"receipt","state":"read","targets":["@eva"]}"#); try s.take(ben, "b", 2, #"{"t":"profile","name":"Ben"}"#); try s.take(ben, "c", 3, #"{"t":"later","x":1}"#) }

        try Contract.write("messages/ledger.json", [
            "_note": """
                Scripts for the pinned ConversationLedger, the reference for what a phone keeps of a conversation (docs/messages-protocol.md of iOS, 9 to 12). Each step has its outcome, where the call has one; \
                'end' is all the ledger holds after the last. Messages have short names, with their ids in 'ids'. A message in 'end' is 'author name'; replay is 'account device message'; a reaction is 'who emoji seq', - when taken \
                back; parked effects are 'name seq' in the order they came; an outbox row is 'name: kind state on target'. A card is 'address | title | text', a file 'name | text'. The order inside a list is by its text.
                """,
            "people": .object(S.people.map { ($0.0, .string($0.1.uuidString)) }), "devices": .object(S.devices.map { ($0.0, .string($0.1.uuidString)) }), "own_account": "me", "own_device": "phone", "scripts": .array(scripts),
        ])
    }
}
