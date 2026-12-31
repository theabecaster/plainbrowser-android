// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import Foundation
@testable import MessagesCore
import Testing

/// contract/vectors/messages/typing.json (docs/plan/05, MS-050): two typing signals, on and off, from the body to the stream event.
@Suite struct PlainContractExportTyping {
    @Test func write() throws {
        let file = "messages/typing.json", seal = try PlainContractExportSeal(), signer = try ContractSigner(file)
        let cases: [ContractValue] = try [true, false].map { on in
            let body = Data(#"{"on":\#(on),"t":"typing"}"#.utf8), h = seal.header(body, "typing signal \(on)", class: .ephemeral, notify: .none), encoded = h.encoded(), signed = Envelope.signedBytes(header: encoded)
            let sig = try signer.sign(signed, seal.deviceKey.signing), p = try Envelope.plaintext(header: encoded, body: body, sig: sig, resend: false, ephemeral: true)
            let info = Envelope.info(recipientAccount: seal.ben, recipientDevice: seal.benDevice, prekeyID: seal.prekey.prekeyID), ephemeral = Contract.testKey("ephemeral key of a typing signal \(on)")
            let fixed = try FixedHPKE(sealing: p, to: seal.prekey.publicKey, info: info, ephemeral: ephemeral), sealed = SealedEnvelope(enc: fixed.enc, ct: fixed.ct)
            let (parsed, plaintext) = try seal.opened(sealed, h, body)
            try Contract.require(plaintext == p && parsed.bucket == 512 && sealed.ct.count == 528, "not the sizes of a typing envelope")
            let request = try Wire.encode(Wire.TypingRequest(membershipVersion: h.membershipVersion, envelopes: [Wire.BundleEnvelope(deviceID: seal.benDevice, prekeyID: seal.prekey.prekeyID, envelopeClass: .ephemeral, notify: .none, sealed: sealed)]))
            let event = Data(#"{"conversation_id":"\#(h.conversationID.uuidString)","sender_account":"\#(seal.ana.uuidString)","sender_device":"\#(seal.anaDevice.uuidString)","prekey_id":"\#(Base64URL.encode(seal.prekey.prekeyID.bytes))","enc":"\#(Base64URL.encode(sealed.enc.raw))","ct":"\#(Base64URL.encode(sealed.ct))"}"#.utf8)
            let read = try Wire.decode(Wire.TypingEvent.self, from: event)
            try Contract.require(read.sealed() == sealed && read.conversationID == h.conversationID, "the event is not read as it was written")
            return [
                "on": .bool(on), "h": ContractValue(encoded), "body": ContractValue(body), "sig": ContractValue(sig), "p": ContractValue(p), "ephemeral_private": ContractValue(ephemeral), "enc": ContractValue(sealed.enc.raw), "ct": ContractValue(sealed.ct),
                "request": .string(String(decoding: request, as: UTF8.self)), "event": .string(String(decoding: event, as: UTF8.self)),
            ]
        }
        try Contract.write(file, [
            "_note": "Typing signals from Ana to Ben (docs/messages-protocol.md of iOS, 9; docs/messages-api.md, 5 and 10), with the keys of hpke-seal.json. Bytes are hex; sig is random. request is the body of POST /v1/conversations/{id}/typing as the pinned Swift writes it, and event the data of the stream event `typing` as the server's document gives it, read by the pinned Swift.",
            "conversation_id": .string(seal.header(Data(), "typing signal true", class: .ephemeral, notify: .none).conversationID.uuidString), "recipient_prekey_private": ContractValue(seal.prekey.raw), "sender_device_key": ContractValue(seal.deviceKey.publicKey.raw),
            "cases": .array(cases), "signatures": signer.signatures,
        ])
    }
}
