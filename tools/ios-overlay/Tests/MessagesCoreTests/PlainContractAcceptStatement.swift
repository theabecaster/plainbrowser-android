// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import Foundation
@testable import MessagesCore
import Testing

/// contract/vectors/messages/accept/accept-statement.json: when a statement answers a request, to the millisecond, and what a proof on the
/// wire reads as. The statement is the one of accept-proof.json, as in the pinned AcceptStatementTests.
@Suite struct PlainContractExportAcceptStatement {
    private let f = try! Fixtures.json("accept-proof.json")

    @Test func write() throws {
        let create = try SignedCommit(c: f["create", "c"].hex, sig: f["create", "sig"].hex)
        let own = f["requester", "account"].id, peer = f["acceptor", "account"].id, third = ID16(Contract.testID("accept third account"))!
        let key = Bytes32(f["acceptor", "device_key"].hex)!, now = f["now_ms"].num
        let fixture = try SignedAccept(ap: f["accept", "ap"].hex, sig: f["accept", "sig"].hex), s = fixture.statement, skew = MessagesRules.clockSkewAheadMs
        func with(at: UInt64? = nil, conversation: ID16? = nil, request: Bytes32? = nil, from: ID16? = nil, by: ID16? = nil, device: ID16? = nil) -> AcceptStatement {
            AcceptStatement(conversationID: conversation ?? s.conversationID, requestHash: request ?? s.requestHash, requesterAccount: from ?? s.requesterAccount, acceptorAccount: by ?? s.acceptorAccount,
                            acceptorDevice: device ?? s.acceptorDevice, issuedAt: at ?? s.issuedAt)
        }
        func who(_ id: ID16) -> String { id == own ? "requester" : id == peer ? "acceptor" : "third" }
        // The checker looks at the bytes of a statement here, never at its signature: the fixture's stands in for each.
        var answers: [ContractValue] = [], yes = 0
        func ask(_ why: String, _ statement: AcceptStatement, own o: ID16? = nil, peer p: ID16? = nil, now n: UInt64? = nil) throws {
            let signed = try SignedAccept(ap: statement.encoded(), sig: fixture.sig), o = o ?? own, p = p ?? peer, n = n ?? now
            let holds = signed.answers(create, own: o, peer: p, nowMs: n)
            yes += holds ? 1 : 0
            answers.append(["why": .string(why), "ap": ContractValue(signed.ap), "own": .string(who(o)), "peer": .string(who(p)), "now_ms": .int(n), "answers": .bool(holds)])
        }
        let asked = create.commit.issuedAt
        try ask("the fixture", s)
        try ask("ten minutes ahead of this clock", s, now: s.issuedAt - skew)
        try ask("one millisecond more than ten minutes ahead", s, now: s.issuedAt - skew - 1)
        try ask("much later", s, now: s.issuedAt + 365 * 86_400_000)
        try ask("made with the request", with(at: asked))
        try ask("ten minutes before the request", with(at: asked - skew))
        try ask("one millisecond more than ten minutes before the request", with(at: asked - skew - 1))
        try ask("made at zero", with(at: 0))
        try ask("asked by the acceptor", s, own: peer, peer: own)
        try ask("another peer", s, peer: third)
        try ask("another account asks", s, own: third)
        try ask("one account on both sides", s, peer: own)
        try ask("another chat", with(conversation: third))
        try ask("another request", with(request: Bytes32(Contract.testKey("accept another request"))!))
        try ask("names another requester", with(from: third))
        try ask("names another acceptor", with(by: third))
        try ask("the two accounts changed over", with(from: peer, by: own))
        try ask("another device: its key is looked up later", with(device: third))
        try Contract.require(yes == 6, "\(yes) statements answer the request")

        var bent = fixture.sig
        bent[bent.startIndex] ^= 1
        // Any key but the acceptor's.
        let otherKey = try DeviceKey(seed: Contract.testKey("accept another device")).publicKey
        let ap = Base64URL.encode(fixture.ap), sig = Base64URL.encode(fixture.sig)
        let signatures: [(String, Data, Data, Bytes32)] = [("the fixture", fixture.ap, fixture.sig, key), ("a changed signature", fixture.ap, bent, key), ("another key", fixture.ap, fixture.sig, otherKey), ("another statement", with(at: s.issuedAt + 1).encoded(), fixture.sig, key)]
        func bytes(_ why: String, _ ap: Data, _ sig: Data) -> ContractValue {
            let error: String? = { do { _ = try SignedAccept(ap: ap, sig: sig); return nil } catch { return "\(error)" } }()
            return ["why": .string(why), "ap": ContractValue(ap), "sig": ContractValue(sig), "error": ContractValue(error)]
        }
        var label = fixture.ap
        label[label.startIndex] ^= 1

        // A row, a member and a request with a proof that does not read: never "no proof".
        let c = "00000000-0000-4000-8000-000000000001", a = "00000000-0000-4000-8000-000000000002"
        let proofs = ["", #","proof":null"#, #","proof":{"ap":"\#(ap)","sig":"\#(sig)"}"#, #","proof":{"sig":"\#(sig)","ap":"\#(ap)","more":1}"#, #","proof":7"#, #","proof":"x""#, #","proof":[]"#, #","proof":true"#, #","proof":{}"#, #","proof":{"ap":"eA","sig":"eA"}"#, #","proof":{"ap":"!","sig":"!"}"#,
                      #","proof":{"ap":"\#(ap)"}"#, #","proof":{"ap":"\#(ap)","sig":null}"#, #","proof":{"ap":"\#(ap)","sig":"eA"}"#, #","proof":{"ap":"eA","sig":"\#(sig)"}"#, #","proof":{"ap":"\#(ap)=","sig":"\#(sig)"}"#]
        let rows: [ContractValue] = proofs.map { proof in
            let json = #"{"kind":"request_accepted","q":1,"at":1,"conversation_id":"\#(c)","account_id":"\#(a)"\#(proof)}"#
            let reads: String = {
                do {
                    switch try Wire.decode(Wire.RequestAcceptedRow.self, from: Data(json.utf8)).proof {
                    case nil: return "none"
                    case .signed(let signed)?: return signed == fixture ? "signed" : "another"
                    case .unreadable?: return "unreadable"
                    }
                } catch { return "the row is refused" }
            }()
            return ["row": .string(json), "proof": .string(reads)]
        }
        try Contract.write("messages/accept/accept-statement.json", [
            "_note": .string("""
                AcceptStatement.swift of iOS (protocol 10A), beside messages-fixtures/accept-proof.json, which has the request, the accounts, the acceptor's key and the statement that holds. 'answers' is SignedAccept.answers for these statements: \
                rules 2, 3 and 5, not the signature. 'signatures' is isSigned(by:), 'bytes' what the two parts read as, and 'rows' what a request_accepted row says of its proof: 'unreadable' is not 'none'.
                """),
            "encoded_length": ContractValue(AcceptStatement.encodedLength), "clock_skew_ms": .int(skew), "request_issued_at": .int(asked), "third": ContractValue(third.bytes),
            "answers": .array(answers),
            "signatures": .array(signatures.map { why, ap, sig, key in ["why": .string(why), "ap": ContractValue(ap), "sig": ContractValue(sig), "key": ContractValue(key.raw), "holds": .bool((try? SignedAccept(ap: ap, sig: sig))?.isSigned(by: key) == true)] }),
            "bytes": .array([
                bytes("whole", fixture.ap, fixture.sig), bytes("one byte short", fixture.ap.dropLast(), fixture.sig), bytes("one byte more", fixture.ap + [0], fixture.sig), bytes("another label", label, fixture.sig), bytes("nothing", Data(), fixture.sig),
                bytes("a short signature", fixture.ap, fixture.sig.dropLast()), bytes("a long signature", fixture.ap, fixture.sig + [0]), bytes("no signature", fixture.ap, Data()),
            ]),
            "rows": .array(rows),
        ])
    }
}
