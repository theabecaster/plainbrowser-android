// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import CryptoKit
import Foundation
@testable import MessagesCore
import Testing

/// Envelopes that Kotlin sealed, in the shape of `messages/hpke-seal.json`: the pinned Swift opens each one, and refuses it
/// after any change. What each should say comes from the exporter here, never from the file.
@Suite struct PlainContractImportSeal {
    @Test func envelopes() throws {
        let file = "messages/hpke-seal.json", truth = try PlainContractExportSeal()
        let given = try Contract.received(file)
        try given.requireSuite("base")
        let info = Envelope.info(recipientAccount: truth.ben, recipientDevice: truth.benDevice, prekeyID: truth.prekey.prekeyID)
        let fixed = truth.samples.map { ($0.name, $0, true) }
        let cases = fixed + truth.samples.prefix(3).map { ($0.name + ", sealed by the app's own code", $0, false) }
        let envelopes = try given.cases("envelopes", required: cases.map(\.0))
        var refused = 0
        for (name, s, isFixed) in cases {
            let e = envelopes[name]!
            let sealed = SealedEnvelope(enc: try Bytes32(e.bytes("enc")) ?? { throw Contract.Failure("\(name): enc is not 32 bytes") }(), ct: try e.bytes("ct"))
            let (parsed, p) = try e.named { try truth.opened(sealed, s.h, s.body) }
            try e.same("h", parsed.headerBytes)
            try e.same("sig", parsed.sig)
            try e.same("p_sha256", Crypto.sha256(p).raw)
            try e.sameNumber("bucket", parsed.bucket)
            try e.require(e.members["resend"] as? Bool == s.resend, "resend is another one")
            try e.require(parsed.bucket == Envelope.plaintext(header: s.h.encoded(), body: s.body, sig: parsed.sig, resend: s.resend, ephemeral: s.h.envelopeClass == .ephemeral).count, "not the smallest bucket")
            if let filler = s.filler {
                let body = e.members["body"] as? [String: Any]
                try e.require(body?["byte"] as? Int == Int(filler) && body?["count"] as? Int == s.body.count, "body is another one")
            } else {
                try e.same("body", s.body)
            }
            if isFixed {
                let ephemeral = Contract.testKey("ephemeral key of \(name)")
                try e.same("ephemeral_private", ephemeral)
                let again = try FixedHPKE(sealing: p, to: truth.prekey.publicKey, info: info, ephemeral: ephemeral)
                try e.require(again.enc == sealed.enc && again.ct == sealed.ct, "sealing again gives other bytes")
            } else {
                try e.require(e.members["ephemeral_private"] == nil, "a random seal has no ephemeral_private")
            }

            func flipped(_ d: Data, _ i: Int) -> Data { var b = [UInt8](d); b[i] ^= 1; return Data(b) }
            let changed: [(String, SealedEnvelope, ID16, ID16)] = [
                ("the first byte of ct", .init(enc: sealed.enc, ct: flipped(sealed.ct, 0)), truth.ben, truth.benDevice),
                ("a byte in the middle of ct", .init(enc: sealed.enc, ct: flipped(sealed.ct, sealed.ct.count / 2)), truth.ben, truth.benDevice),
                ("the last byte of ct", .init(enc: sealed.enc, ct: flipped(sealed.ct, sealed.ct.count - 1)), truth.ben, truth.benDevice),
                ("ct one byte short", .init(enc: sealed.enc, ct: Data(sealed.ct.dropLast())), truth.ben, truth.benDevice),
                ("enc", .init(enc: Bytes32(flipped(sealed.enc.raw, 0))!, ct: sealed.ct), truth.ben, truth.benDevice),
                ("the account", sealed, truth.ana, truth.benDevice), ("the device", sealed, truth.ben, truth.anaDevice),
            ]
            for (what, seal, account, device) in changed {
                var failure: DecryptFailure?
                do { _ = try Envelope.decrypt(seal, prekey: truth.prekey, recipientAccount: account, recipientDevice: device) } catch { failure = error as? DecryptFailure }
                try e.require(failure == .undecryptable, "\(what) changed, and it is not refused")
                refused += 1
            }
        }
        try given.receipt(opened: cases.count, refused: refused)
    }
}
