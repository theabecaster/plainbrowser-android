// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import CryptoKit
import Foundation
@testable import MessagesCore
import Testing

/// Codes and answers of Use Another Device that Kotlin made, in the shape of `messages/device-join.json`.
@Suite struct PlainContractImportJoin {
    @Test func codesAndAnswers() throws {
        let file = "messages/device-join.json", truth = try PlainContractExportJoin()
        let given = try Contract.received(file)
        try given.requireSuite("psk")
        try given.same("psk_id", DeviceJoin.pskID)

        let codes = [("fixtureTextAndCommit", truth.fixture), ("the code of the answer by Go", truth.goCode), ("a tablet", truth.padCode)]
        let givenCodes = try given.cases("codes", required: codes.map(\.0))
        for (name, code) in codes {
            let c = givenCodes[name]!
            try c.require(DeviceJoin.Code(text: c.text("text")) == code, "the pinned Swift reads another code, or none")
            for (member, bytes) in [
                ("account_id", code.account.bytes), ("join_id", code.join.bytes), ("secret", code.secret.raw), ("recipient", code.recipient.raw),
                ("device_key", code.deviceKey.raw), ("commit", code.commit.raw), ("info", code.info),
            ] { try c.same(member, bytes) }
            try c.sameNumber("kind", Int(code.kind.rawValue))
        }

        typealias Answer = (name: String, code: DeviceJoin.Code, key: PlainContractExportJoin.Key, payload: DeviceJoin.Payload, ephemeral: Data?)
        let answers: [Answer] = [
            ("fixed ephemeral key, phone", truth.goCode, truth.goKey, truth.goPayload, Contract.testKey("ephemeral key of the join, phone")),
            ("fixed ephemeral key, tablet", truth.padCode, truth.padKey, truth.padPayload, Contract.testKey("ephemeral key of the join, tablet")),
            ("sealed by the app's own code", truth.padCode, truth.padKey, truth.padPayload, nil),
        ]
        // The answer that Go sealed is nobody's here: it may be in the file, and proves nothing.
        let givenAnswers = try given.cases("answers", required: answers.map(\.name), allowed: ["opensAnIndependentlySealedFixture"])
        var refused = 0
        for answer in answers {
            let a = givenAnswers[answer.name]!
            let enc = try Bytes32(a.bytes("enc")) ?? { throw Contract.Failure("\(answer.name): enc is not 32 bytes") }(), blob = try a.bytes("blob")
            let payload = try a.named { try DeviceJoin.open(.init(enc: enc, blob: blob), code: answer.code, privateKey: answer.key) }
            try a.require(payload == answer.payload, "it opens to another payload")
            try a.require(a.text("code") == answer.code.text, "code is another one")
            try a.same("recipient_private", answer.key.rawRepresentation)
            try a.same("plaintext", answer.payload.encoded)
            if let ephemeral = answer.ephemeral {
                try a.same("ephemeral_private", ephemeral)
                let again = try FixedHPKE(sealing: payload.encoded, to: answer.code.recipient, info: answer.code.info, psk: (answer.code.secret.raw, DeviceJoin.pskID), ephemeral: ephemeral)
                try a.require(again.enc == enc && again.ct == blob, "sealing again gives other bytes")
            } else {
                try a.require(a.members["ephemeral_private"] == nil, "a random seal has no ephemeral_private")
            }

            func flipped(_ d: Data, _ i: Int) -> Data { var b = [UInt8](d); b[i] ^= 1; return Data(b) }
            func other(_ change: (inout PlainContractExportJoin.Parts) -> Void) -> DeviceJoin.Code { var p = PlainContractExportJoin.Parts(answer.code); change(&p); return p.code }
            let stranger = Contract.testKey("a stranger")
            let changed: [(String, DeviceJoin.Code, Bytes32, Data)] = [
                ("the first byte of blob", answer.code, enc, flipped(blob, 0)), ("the last byte of blob", answer.code, enc, flipped(blob, blob.count - 1)),
                ("blob one byte short", answer.code, enc, Data(blob.dropLast())), ("enc", answer.code, Bytes32(flipped(enc.raw, 0))!, blob),
                ("the secret in the code", other { $0.secret = Bytes32(stranger)! }, enc, blob), ("the account in the code", other { $0.account = ID16(stranger.prefix(16))! }, enc, blob),
                ("the join id in the code", other { $0.join = ID16(stranger.prefix(16))! }, enc, blob), ("the device key in the code", other { $0.deviceKey = Bytes32(stranger)! }, enc, blob),
            ]
            for (what, code, enc, blob) in changed {
                var failure: DeviceJoin.Failure?
                do { _ = try DeviceJoin.open(.init(enc: enc, blob: blob), code: code, privateKey: answer.key) } catch { failure = error as? DeviceJoin.Failure }
                try a.require(failure == .open, "\(what) changed, and it is not refused")
                refused += 1
            }
        }
        try given.receipt(opened: answers.count + codes.count, refused: refused)
    }
}
