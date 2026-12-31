// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import Foundation
@testable import Messages
import MessagesCore
import Testing

/// contract/vectors/messages/trust-check.json (docs/plan/05, MS-152): what a scanned or typed code says of a person, by the pinned engine.
@Suite(.serialized, .timeLimit(.minutes(2))) struct PlainContractExportTrustCheck {
    @Test func write() async throws {
        var cases: [ContractValue] = []
        let other = SafetyNumber.codeFingerprint(accountKey: Bytes32(Contract.testKey("trust check another key"))!)
        /// The keys are new in every run, so a code is named by the key it shows.
        func check(_ who: TestDevice, _ knows: String, keys: [(String, Bytes32)]) async throws {
            for (shown, k) in [("none", nil)] + keys.map({ ($0.0, SafetyNumber.codeFingerprint(accountKey: $0.1)) }) + [("another key", other), ("empty", "")] as [(String, String?)] {
                for scanned in [false, true] {
                    let c = try await who.engine.check(handle: "ben", k: k, scanned: scanned)
                    cases.append(["knows": .string(knows), "code_shows": .string(shown), "scanned": .bool(scanned), "is": .string("\(c.state)"), "verified": .bool(c.verified)])
                }
            }
        }
        func serverKey(_ d: TestDevice) async throws -> Bytes32 {
            let id = await d.accountID
            guard let key = try d.secrets.accountKey(ID16(uuidString: id)!) else { throw Contract.Failure("no account key") }
            return key.publicKey
        }
        let pair = try await Pair.make(), clock = pair.clock
        let first = try await serverKey(pair.ben)
        let cat = await TestDevice.make(transport: pair.server, baseURL: Pair.base, secret: "x", sleep: pair.sleep, now: { clock.now })
        try await cat.signUp(name: "cat", handle: "cat")
        try await check(cat, "nothing", keys: [("their key", first)])
        try await check(pair.ana, "their key, not verified", keys: [("their key", first)])
        let seal = try await pair.ana.engine.check(handle: "ben", k: SafetyNumber.codeFingerprint(accountKey: first), scanned: true)
        _ = try await pair.ana.engine.add(seal, n: nil)
        try await check(pair.ana, "their key, verified", keys: [("their key", first)])
        let phone = try await pair.replaceKey(of: "ben"), second = try await serverKey(phone)
        try await check(pair.ana, "their first key; they have a new one", keys: [("their first key", first), ("their new key", second)])
        let accept = try await pair.ana.engine.check(handle: "ben", k: SafetyNumber.codeFingerprint(accountKey: second), scanned: false)
        _ = try await pair.ana.engine.add(accept, n: nil)
        try await check(pair.ana, "their new key, accepted from a typed code", keys: [("their first key", first), ("their new key", second)])
        await phone.engine.setActive(false)
        await phone.probe.stop()
        await cat.probe.stop()
        await pair.stop()
        try Contract.write("messages/trust-check.json", [
            "_note": """
                What the pinned engine says of a person when their code is checked (docs/plan/05, MS-152), run against the test server of the iOS tests. 'knows' is the pin before the check. code_shows names the key whose fingerprint is the k of \
                the code; empty is a k without letters. verified is the seal the screen shows. No case here: a person who is blocked or has no keys (always blocked and notReady, not verified), and the same key with another device list.
                """,
            "cases": .array(cases),
        ])
    }
}
