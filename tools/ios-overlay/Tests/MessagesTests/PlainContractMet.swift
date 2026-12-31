// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import Foundation
@testable import Messages
@testable import MessagesCore
import PlainSQLite
import Testing

/// `messages/met.json`: the `met` body, and when one that comes says that a code was scanned, by the pinned engine.
@Suite(.serialized) struct PlainContractExportMet {
    private struct Case {
        var name: String, shown: [(String, Double)] = [], nearby: [(String, Double)] = [], comes: [String], chat = "dm", blocked = false, request = false, from = "ben"
    }

    @Test func write() async throws {
        let a = Base64URL.encode(Contract.testID("met one")), b = Base64URL.encode(Contract.testID("met two")), life = FixedChoices.messagesCodeLife, near = FixedChoices.nearbyCodeLife
        let bodies = [
            String(decoding: BodyEncoder.met(n: a), as: UTF8.self), "{\"n\":\"\(a)\",\"t\":\"met\"}", "{\"n\":\"\(a)\",\"t\":\"met\",\"x\":1}", "{\"n\":\"\(a.dropLast())\",\"t\":\"met\"}", "{\"n\":\"\(a)A\",\"t\":\"met\"}", #"{"n":"!!!!!!!!!!!!!!!!!!!!!!","t":"met"}"#, #"{"n":"ééééééééééé","t":"met"}"#,
            #"{"n":5,"t":"met"}"#, #"{"t":"met"}"#, "{\"n\":\"\(a)\",\"t\":\"meet\"}", "{\"n\":\"\(a)\"}", "[]", "",
        ]
        let cases: [Case] = [
            Case(name: "a code that is on show", shown: [("a", 0)], comes: ["a"]), Case(name: "the same code twice: once only", shown: [("a", 0)], comes: ["a", "a"]), Case(name: "a nearby code twice: it stays", nearby: [("a", 0)], comes: ["a", "a"]), Case(name: "both: the code on show first", shown: [("a", 0)], nearby: [("a", 0)], comes: ["a", "a"]),
            Case(name: "one of two codes on show", shown: [("a", 0), ("b", 0)], comes: ["b", "a"]), Case(name: "a code from just before its end", shown: [("a", life - 5)], comes: ["a"]), Case(name: "a code past its end", shown: [("a", life + 1)], comes: ["a"]), Case(name: "a nearby code just before its end", nearby: [("a", near - 5)], comes: ["a"]),
            Case(name: "a nearby code past its end", nearby: [("a", near + 1)], comes: ["a"]), Case(name: "a code nobody showed", shown: [("a", 0)], comes: ["b"]), Case(name: "in a group", shown: [("a", 0)], comes: ["a"], chat: "group"), Case(name: "a nearby code in a group", nearby: [("a", 0)], comes: ["a"], chat: "group"),
            Case(name: "from one who is blocked", shown: [("a", 0)], comes: ["a"], blocked: true), Case(name: "from one who asks", shown: [("a", 0)], comes: ["a"], request: true), Case(name: "from one who asks, nearby", nearby: [("a", 0)], comes: ["a"], request: true),
        ]
        let server = FakeServer(), base = URL(string: "https://fake.invalid")!
        let ana = await TestDevice.make(transport: server, baseURL: base, secret: "x"), ben = await TestDevice.make(transport: server, baseURL: base, secret: "x")
        for (d, handle) in [(ana, "ana"), (ben, "ben")] {
            try await d.signUp(name: handle, handle: handle)
            await d.engine.setActive(true)
            try await eventually("connected", seconds: 30) { await d.probe.connection == .connected }
        }
        let dm = try await ana.engine.add(try await ana.engine.check(handle: "ben", k: nil, scanned: false), n: nil), store = try #require(await ana.engine.store)
        let benID = try #require(ID16(uuidString: await ben.accountID)), group = ID16(Contract.testID("met group"))!
        var out: [ContractValue] = []
        for c in cases {
            try await ana.engine.setBlocked(c.blocked, accountID: benID.uuidString)
            try await store.write { db in try db.execute(sql: "UPDATE conversation SET state = \(c.request ? 1 : 0) WHERE server_id = ?", arguments: [dm]) }
            await ana.engine.plainContractCodes(shown: c.shown.map { ($0.0 == "a" ? a : b, $0.1) }, nearby: c.nearby.map { ($0.0 == "a" ? a : b, $0.1) })
            let chat = c.chat == "group" ? group : ID16(uuidString: dm)!
            var steps: [ContractValue] = []
            for code in c.comes {
                let n = code == "a" ? a : b, scans = ana.engine.scans()
                await ana.engine.noteScan(n: n, from: benID, conversation: chat)
                await ana.engine.plainContractEndScans()
                var told: [ContractValue] = []
                for await scan in scans { told.append(["n": .string(scan.n), "by": .string(scan.via == .code ? "code" : "nearby"), "request": .bool(scan.requestID != nil)]) }
                try Contract.require(told.count < 2, "told twice")
                let left = await ana.engine.plainContractCodesLeft()
                func names(_ list: [String]) -> ContractValue { .array(list.map { .string($0 == a ? "a" : "b") }) }
                steps.append(["comes": .string(code), "told": told.first ?? .null, "still_on_show": names(left.0), "still_nearby": names(left.1)])
            }
            func ages(_ list: [(String, Double)]) -> ContractValue { .array(list.map { ["code": .string($0.0), "age_s": ContractValue(Int($0.1))] }) }
            out.append(["name": .string(c.name), "on_show": ages(c.shown), "nearby": ages(c.nearby), "chat": .string(c.chat), "sender_blocked": .bool(c.blocked), "chat_is_a_request": .bool(c.request), "steps": .array(steps)])
        }
        for d in [ana, ben] {
            await d.engine.setActive(false)
            await d.probe.stop()
        }
        try Contract.write("messages/met.json", [
            "_note": "'met' says that its sender scanned a code of this phone. encoded: the body for n. bodies: what each body gives as n, null for none. cases: codes that this phone showed as its code or to people nearby, their age when the body comes, and whether the person is told; a code on show counts once. It is never shown as a message, and one from the account's history or from its own other phone tells nobody (MessagesEngine+Apply.swift).",
            "n": .string(a), "encoded": .string(String(decoding: BodyEncoder.met(n: a), as: UTF8.self)), "code_life_s": ContractValue(Int(life)), "nearby_code_life_s": ContractValue(Int(near)), "codes_at_most": ContractValue(FixedChoices.messagesCodesMax),
            "bodies": .array(bodies.map { ["body": .string($0), "n": ContractValue(BodyEncoder.metNonce(Data($0.utf8)))] }), "cases": .array(out),
        ])
    }
}

extension MessagesEngine {
    fileprivate func plainContractCodes(shown: [(String, Double)], nearby: [(String, Double)]) {
        let now = ContinuousClock.now
        liveCodes = shown.map { (n: $0.0, issued: now - .seconds($0.1)) }
        nearbyCodes = nearby.map { (n: $0.0, issued: now - .seconds($0.1)) }
    }
    fileprivate func plainContractCodesLeft() -> ([String], [String]) { (liveCodes.map(\.n), nearbyCodes.map(\.n)) }
    fileprivate func plainContractEndScans() { for c in listeners.withLock({ $0.scans.values.map { $0 } }) { c.finish() } }
}
