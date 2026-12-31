// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import Foundation
@testable import MessagesCore
import Testing

/// Group M1 of docs/plan/05: strict-json, wire-values, ids-more, bundle-hash and rules in contract/vectors/messages/.
@Suite struct PlainContractExportWireRules {
    static func id(_ name: String) -> ID16 { ID16(Contract.testID(name))! }
    static func key(_ name: String) -> Bytes32 { Bytes32(Contract.testKey(name))! }

    // MARK: strict-json

    /// The value with its type: Kotlin compares the tree, and `int` is not `other_number`.
    static func tree(_ v: JSONValue) -> ContractValue {
        switch v {
        case .object(let members): ["object": .array(members.map { ["name": .string($0.name), "value": tree($0.value)] })]
        case .array(let items): ["array": .array(items.map(tree))]
        case .string(let s): ["string": .string(s)]
        case .int(let n): ["int": .int(n)]
        case .otherNumber(let text): ["other_number": .string(text)]
        case .bool(let b): ["bool": .bool(b)]
        case .null: .null
        }
    }

    @Test func strictJSON() throws {
        func bytes(_ s: String) -> Data { Data(s.utf8) }
        func nested(_ n: Int) -> Data { bytes(String(repeating: "[", count: n) + String(repeating: "]", count: n)) }
        func nestedObjects(_ n: Int) -> Data { bytes(String(repeating: "{\"a\":", count: n) + "1" + String(repeating: "}", count: n)) }
        let many = (0..<13).map { "\"m\($0)\":\($0)" }.joined(separator: ",")
        let cases: [(String, Data)] = [
            ("an object", bytes(#"{"a":1,"b":[true,false,null],"c":"x"}"#)), ("empty object", bytes("{}")), ("empty array", bytes("[]")), ("a string alone", bytes(#""x""#)), ("a number alone", bytes("7")),
            ("space around", bytes(" \t\r\n{ \"a\" : 1 , \"b\" : [ 1 , 2 ] } \n")), ("member order is kept", bytes(#"{"b":1,"a":2}"#)), ("an empty name", bytes(#"{"":1}"#)),
            ("every escape", bytes(#""\"\\\/\b\f\n\r\t\u0041\u00e9""#)), ("upper-case hex in an escape", bytes(#""\u00E9""#)), ("an escaped pair", bytes(#""\ud83d\ude00""#)), ("NUL as an escape", bytes(#""\u0000""#)),
            ("DEL, raw", bytes("\"\u{7F}\"")), ("two, three and four bytes", bytes("\"\u{E9}\u{20AC}\u{1F600}\"")), ("the last scalar before the surrogates", bytes("\"\u{D7FF}\"")), ("U+E000", bytes("\"\u{E000}\"")),
            ("0", bytes("0")), ("2^53 - 1", bytes("9007199254740991")), ("2^53", bytes("9007199254740992")), ("16 digits", bytes("1000000000000000")), ("17 digits", bytes("10000000000000000")),
            ("a very long number", bytes("1" + String(repeating: "0", count: 40))), ("-0", bytes("-0")), ("-1", bytes("-1")), ("1.0", bytes("1.0")), ("0.5", bytes("0.5")), ("1e3", bytes("1e3")), ("1E+3", bytes("1E+3")), ("1e-3", bytes("1e-3")),
            ("a fraction inside", bytes(#"{"a":[{"b":0.5}]}"#)),
            ("names alike after normalization", bytes("{\"\u{E9}\":1,\"e\u{301}\":2}")), ("depth 32", nested(32)), ("depth 32, objects", nestedObjects(31)),
            ("a leading zero", bytes("01")), ("a leading zero after minus", bytes("-01")), ("+1", bytes("+1")), (".5", bytes(".5")), ("1.", bytes("1.")), ("1e", bytes("1e")), ("1e+", bytes("1e+")), ("-", bytes("-")), ("0x10", bytes("0x10")), ("NaN", bytes("NaN")),
            ("nothing", Data()), ("only space", bytes("  ")), ("bytes after the end", bytes("{} x")), ("two values", bytes("1 2")), ("NUL after the end", bytes("{}\u{0}")),
            ("a comma at the end of an object", bytes(#"{"a":1,}"#)), ("a comma at the end of an array", bytes("[1,]")), ("no comma", bytes("[1 2]")), ("no colon", bytes(#"{"a" 1}"#)), ("a name without quotes", bytes("{a:1}")), ("single quotes", bytes("{'a':1}")),
            ("an open object", bytes(#"{"a":1"#)), ("an open array", bytes("[1")), ("an open string", bytes(#""abc"#)), ("a comment", bytes("/**/1")), ("tru", bytes("tru")), ("True", bytes("True")), ("nul", bytes("nul")),
            ("form feed as space", bytes("\u{0C}1")), ("no-break space as space", bytes("\u{A0}1")), ("a raw line feed in a string", bytes("\"a\nb\"")), ("a raw tab in a string", bytes("\"a\tb\"")), ("a raw NUL in a string", bytes("\"a\u{0}b\"")),
            ("an unknown escape", bytes(#""\x""#)), ("an escape cut short", bytes(#""\u12""#)), ("an escape that is no hex", bytes(#""\u12G4""#)), ("a string that ends in a backslash", bytes("\"a\\")),
            ("a duplicate name", bytes(#"{"a":1,"a":2}"#)), ("a duplicate name through an escape", bytes(#"{"a":1,"\u0061":2}"#)), ("a duplicate name, deep", bytes(#"[{"a":{"b":1,"b":1}}]"#)),
            ("a duplicate among 14", bytes("{\(many),\"m0\":1}")), ("13 names", bytes("{\(many)}")), ("one name in two objects", bytes(#"[{"a":1},{"a":1}]"#)), ("one name inside itself", bytes(#"{"a":{"a":1}}"#)),
            ("depth 33", nested(33)), ("depth 33, objects", nestedObjects(32)), ("a number inside 32 arrays", bytes(String(repeating: "[", count: 32) + "1" + String(repeating: "]", count: 32))),
            ("33 objects", nestedObjects(33)), ("33 objects, the last one empty", bytes(String(repeating: "{\"a\":", count: 32) + "{}" + String(repeating: "}", count: 32))),
            ("a byte order mark", Data([0xEF, 0xBB, 0xBF]) + bytes("{}")), ("a lone continuation byte", Data([0x22, 0x80, 0x22])), ("an overlong slash", Data([0x22, 0xC0, 0xAF, 0x22])), ("overlong, three bytes", Data([0x22, 0xE0, 0x80, 0xAF, 0x22])),
            ("a surrogate in UTF-8", Data([0x22, 0xED, 0xA0, 0x80, 0x22])), ("above U+10FFFF", Data([0x22, 0xF4, 0x90, 0x80, 0x80, 0x22])), ("byte 0xFF", Data([0x22, 0xFF, 0x22])), ("two bytes cut short", Data([0x22, 0xC3])),
            ("four bytes cut short", Data([0x22, 0xF0, 0x9F, 0x98])), ("bad bytes after the end", bytes("{}") + Data([0xFF])),
            ("a lone high surrogate", bytes(#""\ud83d""#)), ("a lone low surrogate", bytes(#""\ude00""#)), ("two high surrogates", bytes(#""\ud83d\ud83d""#)), ("a high surrogate and a letter", bytes(#""\ud83dA""#)),
            ("U+FFFE, raw", Data([0x22, 0xEF, 0xBF, 0xBE, 0x22])), ("U+FFFF as an escape", bytes(#""\uffff""#)), ("U+FDD0, raw", Data([0x22, 0xEF, 0xB7, 0x90, 0x22])), ("U+FDEF as an escape", bytes(#""\ufdef""#)), ("U+1FFFE, raw", Data([0x22, 0xF0, 0x9F, 0xBF, 0xBE, 0x22])),
            ("U+10FFFF as an escape", bytes(#""\udbff\udfff""#)), ("a noncharacter in a name", bytes("{\"") + Data([0xEF, 0xBF, 0xBF]) + bytes("\":1}")), ("U+FDCF", Data([0x22, 0xEF, 0xB7, 0x8F, 0x22])), ("U+FFFD", bytes("\"\u{FFFD}\"")),
        ]
        // Where the server's reader (httpx.CheckJSON) gives another verdict than this one: its test in tools/ios-overlay/server/ requires that it does.
        let server = ["depth 33, objects": true, "a number inside 32 arrays": true]
        try Contract.require(Set(server.keys).isSubset(of: cases.map(\.0)), "a verdict of the server without its case")
        var refused = Set<String>()
        let all: [ContractValue] = try cases.map { name, data in
            var out: [(String, ContractValue)] = [("name", .string(name)), ("bytes", ContractValue(data))]
            do {
                let value = try StrictJSON.parse(data)
                try Contract.require(StrictJSON.parse(value.serialized()) == value, "\(name): not the same when written and read")
                // As a wire value or a body, a number that is no integer in 0 to 2^53 - 1 is refused.
                var allowed = true
                do { try StrictJSON.validate(data) } catch is DecodingError { allowed = false }
                try Contract.require(allowed == !value.hasOtherNumber, "\(name): the parser and the validator disagree")
                out += [("value", Self.tree(value)), ("only_integers", .bool(allowed)), ("written", ContractValue(value.serialized()))]
            } catch let error as JSONError {
                #expect(throws: error) { try StrictJSON.validate(data) }
                refused.insert("\(error)")
                out.append(("refused", .string("\(error)")))
            }
            if let accepts = server[name] { out.append(("server_accepts", .bool(accepts))) }
            return .object(out)
        }
        try Contract.require(refused.count == 4, "not every reason is there: \(refused.sorted())")
        let scores = ["0", "1", "0.5", "1.0", "1e-1", "-0", "2", "1.5", "-0.5", "\"1\"", "null"].map { #"{"aps":{"relevance-score":\#($0)}}"# }
            + [#"{"aps":{"other":0.5}}"#, #"{"relevance-score":0.5}"#, #"{"aps":{"x":{"relevance-score":0.5}}}"#, #"{"aps":[{"relevance-score":0.5}]}"#, #"{"x":{"relevance-score":0.5}}"#]
        try Contract.write("messages/strict-json.json", [
            "_note": """
                Every Messages parser reads JSON by these rules (docs/messages-protocol.md of iOS, 9). bytes and written are hex. 'value' is the tree with each \
                type; other_number is a number outside 0 to 2^53 - 1 or with a sign, a point or an exponent, as its text, and 'only_integers' false says that the wire and \
                body readers refuse it. 'written' is how the value is written again. 'relevance_score' is a push payload read with the one exception. \
                'server_accepts' stands only where the server's own reader decides otherwise: the phone counts a value inside 32 arrays or objects as level 33, the server \
                counts only the arrays and objects. Android does what the phone does.
                """,
            "cases": .array(all),
            "relevance_score": .array(scores.map { text in
                ["json": .string(text), "accepted": .bool((try? StrictJSON.validate(Data(text.utf8), allowRelevanceScore: true)) != nil),
                 "accepted_without_the_exception": .bool((try? StrictJSON.validate(Data(text.utf8))) != nil)]
            }),
        ])
    }

    // MARK: wire-values

    @Test func wireValues() throws {
        let urls = ["", "AA", "AAA", "AAAA", "-_-_", "__8", "_-8", "A", "AAAAA", "AA==", "AAA=", "+/+/", "AB", "AAB", "_9", "AA A", "AA\n", "\u{C4}A", "A.AA", "q83vEjRWeJCrze8SNFZ4kA"]
        let uuids = ["0a0b0c0d-1112-2314-8516-1718191a1b1c", "0A0B0C0D-1112-2314-8516-1718191A1B1C", "{0a0b0c0d-1112-2314-8516-1718191a1b1c}", "0a0b0c0d111223148516" + "1718191a1b1c", "0a0b0c0d-1112-2314-85161-718191a1b1c",
                     "0a0b0c0d-1112-2314-8516-1718191a1b1", "0a0b0c0d-1112-2314-8516-1718191a1b1c ", "0g0b0c0d-1112-2314-8516-1718191a1b1c", "00000000-0000-0000-0000-000000000000", "urn:uuid:0a0b0c0d-1112-2314-8516-1718191a1b1c", ""]
        let uuid = uuids[0], key = Base64URL.encode(Self.key("wire value").raw)
        let member: [(String, String)] = [
            ("string", #""x""#), ("string", "1"), ("string", "null"), ("int", "0"), ("int", "9007199254740991"), ("int", "9007199254740992"), ("int", "-1"), ("int", "1.0"), ("int", #""1""#), ("int", "null"),
            ("bool", "true"), ("bool", "0"), ("bool", #""true""#), ("id", "\"\(uuid)\""), ("id", "\"\(uuid.uppercased())\""), ("data", #""AAA""#), ("data", #""AAA=""#), ("data", #""""#), ("bytes32", "\"\(key)\""),
            ("bytes32", #""AAAA""#), ("bytes32", "\"\(key)=\""), ("array", "[]"), ("array", "{}"), ("ids", "[\"\(uuid)\"]"), ("ids", "[\"\(uuid)\",1]"), ("ids", "[]"), ("object", "{}"), ("object", "[]"), ("object", "null"),
        ]
        func holds(_ r: JSONObjectReader, _ type: String) throws {
            switch type {
            case "string": _ = try r.string("m")
            case "int": _ = try r.int("m")
            case "bool": _ = try r.bool("m")
            case "id": _ = try r.id("m")
            case "data": _ = try r.data("m")
            case "bytes32": _ = try r.bytes32("m")
            case "array": _ = try r.array("m")
            case "ids": _ = try r.ids("m")
            default: _ = try r.object("m")
            }
        }
        struct Standard: Codable { let v: Wire.StdB64 }
        struct Nullable: Codable { @Wire.Nullable var v: UInt64? }
        let standard = ["", "AAAA", "AA==", "AAA=", "AA", "AAA", "+/+/", "-_-_", "AB==", "AAB=", "AAAA\n", "AA= ="]
        try Contract.write("messages/wire-values.json", [
            "_note": """
                base64url: unpadded, one spelling for each byte string; bytes is hex, null when refused. base64: the standard alphabet with its padding, as the \
                wire carries sha256 of an upload. uuid: the one text form of an id. members: a member m of an object with that JSON, read as that type; optional_members \
                say what a missing or null one is, and nullable a member of the wire that is always there and may be null.
                """,
            "base64url": .array(urls.map { ["text": .string($0), "bytes": Base64URL.decode($0).map { ContractValue($0) } ?? .null] }),
            "base64": .array(standard.map { text in
                let json = try! JSONSerialization.data(withJSONObject: ["v": text])
                return ["text": .string(text), "bytes": (try? Wire.decode(Standard.self, from: json)).map { ContractValue($0.v.data) } ?? .null]
            }),
            "uuid": .array(uuids.map { ["text": .string($0), "id": ID16(uuidString: $0).map { ContractValue($0.bytes) } ?? .null] }),
            "members": .array(try member.map { type, json in
                let reader = try JSONObjectReader(StrictJSON.parse(Data("{\"m\":\(json)}".utf8)))
                return ["as": .string(type), "json": .string(json), "accepted": .bool((try? holds(reader, type)) != nil)]
            }),
            "nullable": .array(["{}", #"{"v":null}"#, #"{"v":1}"#, #"{"v":"1"}"#].map { json in
                let `is`: String
                do { `is` = try Wire.decode(Nullable.self, from: Data(json.utf8)).v.map { "\($0)" } ?? "null" } catch { `is` = "refused" }
                return ["json": .string(json), "is": .string(`is`)]
            }),
            "optional_members": .array(try ["{}", #"{"m":null}"#, #"{"m":1}"#, #"{"m":"x"}"#].flatMap { json in
                try [false, true].map { nullIsAbsent in
                    let reader = try JSONObjectReader(StrictJSON.parse(Data(json.utf8)))
                    let answer: String
                    do { answer = try reader.optional("m", nullIsAbsent: nullIsAbsent, reader.int).map { "\($0)" } ?? "absent" } catch { answer = "refused" }
                    return ["json": .string(json), "as": "int", "null_is_absent": .bool(nullIsAbsent), "is": .string(answer)]
                }
            }),
        ])
    }

    // MARK: ids-more

    @Test func ids() throws {
        let made: [(UInt64, UInt16, UInt64)] = [(0, 0, 0), (1_798_365_471_000, 0x0ABC, 0x0123_4567_89AB_CDEF), (0xFFFF_FFFF_FFFF, 0xFFFF, .max), (0x1_0000_0000_0000, 0xF000, 0xC000_0000_0000_0000), (1, 1, 1)]
        let v7 = Identifiers.clientID(timestampMs: 1_798_365_471_000, randomA: 5, randomB: 6)
        let read: [(String, ID16)] = [
            ("version 7", v7), ("version 4", ID16(hi: v7.hi & ~0xF000 | 0x4000, lo: v7.lo)), ("version 8", ID16(hi: v7.hi & ~0xF000 | 0x8000, lo: v7.lo)), ("variant 00", ID16(hi: v7.hi, lo: v7.lo & 0x3FFF_FFFF_FFFF_FFFF)),
            ("variant 11", ID16(hi: v7.hi, lo: v7.lo | 0xC000_0000_0000_0000)), ("zero", .zero), ("the last time", Identifiers.clientID(timestampMs: 0xFFFF_FFFF_FFFF, randomA: 0, randomB: 0)),
        ]
        let people = [Self.id("person a"), Self.id("person b"), ID16(hi: 0, lo: 1), ID16(hi: .max, lo: .max), ID16(hi: 0x7FFF_FFFF_FFFF_FFFF, lo: 0), ID16(hi: 0x8000_0000_0000_0000, lo: 0)]
        try Contract.write("messages/ids-more.json", [
            "_note": "Ids are 16 bytes as hex. time_ms is as text, since it goes above 2^53. random_a and random_b are the whole random values that clientID is given; it keeps 12 and 62 bits of them. Ids are ordered as unsigned bytes.",
            "client_ids": .array(made.map { t, a, b in
                ["time_ms": .string("\(t)"), "random_a": .string(String(format: "%04x", a)), "random_b": .string(String(format: "%016llx", b)), "id": ContractValue(Identifiers.clientID(timestampMs: t, randomA: a, randomB: b).bytes)]
            }),
            "client_id_times": .array(read.map { ["name": .string($0.0), "id": ContractValue($0.1.bytes), "time_ms": Identifiers.clientIDTimestamp($0.1).map { .string("\($0)") } ?? .null] }),
            "dm_ids": .array(zip(people, people.dropFirst() + people.prefix(1)).flatMap { a, b in
                [(a, b), (b, a)].map { x, y in ["a": ContractValue(x.bytes), "b": ContractValue(y.bytes), "conversation": ContractValue(Identifiers.dmConversationID(x, y).bytes)] }
            }),
            "prekey_ids": .array(["prekey one", "prekey two"].map { ["prekey_pub": ContractValue(Self.key($0).raw), "prekey_id": ContractValue(Identifiers.prekeyID(Self.key($0)).bytes)] }),
            "sorted": ContractValue(people.sorted().map(\.hex)),
        ])
    }

    // MARK: bundle-hash

    @Test func bundleHash() throws {
        func envelope(_ n: Int, _ c: EnvelopeClass = .message, _ notify: Notify = .normal) -> BundleHashInput.Envelope {
            .init(deviceID: Self.id("bundle device \(n)"), prekeyID: Self.id("bundle prekey \(n)"), envelopeClass: c, notify: notify, enc: Self.key("bundle enc \(n)"), ct: Contract.testKey("bundle ct \(n)").prefix(n % 5 + 16))
        }
        let excluded = (0..<256).map { Self.id("left out \($0)") }
        let cases: [(String, UInt64?, [ID16], [BundleHashInput.Envelope])] = [
            ("one envelope", nil, [], [envelope(1)]), ("the same with retract_seq 0", 0, [], [envelope(1)]), ("retract_seq", 41, [], [envelope(1, .control, .retract)]),
            ("two exclusions", nil, [excluded[0], excluded[1]], [envelope(1), envelope(2)]), ("the exclusions in the other order", nil, [excluded[1], excluded[0]], [envelope(1), envelope(2)]),
            ("envelopes in the other order", nil, [excluded[0], excluded[1]], [envelope(2), envelope(1)]), ("every class", nil, [], [envelope(1), envelope(2, .control, .none), envelope(3, .selfCopy, .none), envelope(4, .ephemeral, .none)]),
            ("every notify", nil, [], [envelope(1, .message, .ping), envelope(2, .message, .quiet), envelope(3, .message, .none)]), ("160 envelopes", nil, [], (0..<160).map { envelope($0) }), ("255 exclusions", nil, Array(excluded.prefix(255)), [envelope(1)]),
            ("no envelope", nil, [], []), ("161 envelopes", nil, [], (0..<161).map { envelope($0) }), ("two for one device", nil, [], [envelope(1), envelope(2), envelope(1)]), ("an exclusion twice", nil, [excluded[0], excluded[0]], [envelope(1)]),
            ("256 exclusions", nil, excluded, [envelope(1)]),
        ]
        try Contract.write("messages/bundle-hash.json", [
            "_note": "The hash of a bundle (docs/messages-api.md of iOS, 5). Bytes are hex; class and notify are the wire's numbers. The envelopes and exclusions are in the order given, and the hash sorts them.",
            "cases": .array(cases.map { name, retract, excluded, envelopes in
                let input = BundleHashInput(clientID: Self.id("bundle client"), conversationID: Self.id("bundle conversation"), membershipVersion: 7, membershipHash: Self.key("bundle membership"),
                                            retractSeq: retract, excluded: excluded, envelopes: envelopes)
                var out: [(String, ContractValue)] = [
                    ("name", .string(name)), ("client_id", ContractValue(input.clientID.bytes)), ("conversation_id", ContractValue(input.conversationID.bytes)), ("membership_version", 7),
                    ("membership_hash", ContractValue(input.membershipHash.raw)), ("retract_seq", retract.map { .int($0) } ?? .null), ("excluded", ContractValue(excluded.map(\.hex))),
                    ("envelopes", .array(envelopes.map { e in
                        // One line for each: device, prekey, class, notify, enc, ct.
                        .string([e.deviceID.hex, e.prekeyID.hex, "\(e.envelopeClass.rawValue)", "\(e.notify.rawValue)", e.enc.hex, Hex.encode(e.ct)].joined(separator: " "))
                    })),
                ]
                do { out.append(("hash", ContractValue(try input.hash().raw))) } catch { out.append(("refused", .string("\(error)"))) }
                return .object(out)
            }),
        ])
    }

    // MARK: rules

    @Test func rules() throws {
        typealias R = MessagesRules
        let numbers: [(String, UInt64)] = [
            ("protocolVersion", UInt64(R.protocolVersion)), ("maxDevicesPerAccount", UInt64(R.maxDevicesPerAccount)), ("maxGroupMembers", UInt64(R.maxGroupMembers)), ("maxEnvelopesPerBundle", UInt64(R.maxEnvelopesPerBundle)),
            ("resendBucket", UInt64(R.resendBucket)), ("ephemeralBucket", UInt64(R.ephemeralBucket)), ("maxBodyBytes", UInt64(R.maxBodyBytes)), ("maxResendBodyBytes", UInt64(R.maxResendBodyBytes)), ("maxTextScalars", UInt64(R.maxTextScalars)),
            ("prekeyWindowMs", R.prekeyWindowMs), ("prekeyClockAllowanceMs", R.prekeyClockAllowanceMs), ("prekeyWindowsAhead", UInt64(R.prekeyWindowsAhead)), ("prekeyGraceMs", R.prekeyGraceMs), ("maxPrekeyUpload", UInt64(R.maxPrekeyUpload)),
            ("prekeyHardDeleteMs", R.prekeyHardDeleteMs), ("clockSkewAheadMs", R.clockSkewAheadMs), ("submitMaxAgeMs", R.submitMaxAgeMs), ("queueTTLMs", R.queueTTLMs), ("recipientMaxAgeMs", R.recipientMaxAgeMs), ("replayRecordTTLMs", R.replayRecordTTLMs),
            ("pendingVerificationTTLMs", R.pendingVerificationTTLMs), ("pendingRemovalFinalMs", R.pendingRemovalFinalMs), ("resendRequestsPerMessage", UInt64(R.resendRequestsPerMessage)), ("resendRequestSpacingMs", R.resendRequestSpacingMs),
            ("resendRequestWindowMs", R.resendRequestWindowMs), ("resendAnswersPerDevice", UInt64(R.resendAnswersPerDevice)), ("sentAudienceTTLMs", R.sentAudienceTTLMs), ("editWindowMs", R.editWindowMs), ("maxEdits", UInt64(R.maxEdits)),
            ("cardDataWindowMs", R.cardDataWindowMs), ("unsendWindowMs", R.unsendWindowMs), ("unsendAcceptWindowMs", R.unsendAcceptWindowMs), ("maxFileNameScalars", UInt64(R.maxFileNameScalars)), ("maxMimeTypeBytes", UInt64(R.maxMimeTypeBytes)),
            ("typingMaxAgeMs", R.typingMaxAgeMs), ("nseMaxAgeMs", R.nseMaxAgeMs), ("snapshotMaxBytes", UInt64(R.snapshotMaxBytes)), ("snapshotAvatarMaxBytes", UInt64(R.snapshotAvatarMaxBytes)), ("profilePhotoMaxBytes", UInt64(R.profilePhotoMaxBytes)),
            ("attachmentChunkBytes", UInt64(R.attachmentChunkBytes)), ("attachmentTagBytes", UInt64(R.attachmentTagBytes)), ("profileBlobMaxBytes", UInt64(R.profileBlobMaxBytes)), ("profilePadding", UInt64(R.profilePadding)), ("hourMs", R.hourMs), ("dayMs", R.dayMs),
        ]
        // The source says which there are; a new one stops the run.
        let path = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().appendingPathComponent("Sources/MessagesCore/MessagesRules.swift")
        let there = Set(try String(contentsOf: path, encoding: .utf8).matches(of: #/public static let (\w+)/#).map { String($0.1) }), here = Set(numbers.map(\.0) + ["paddingBuckets"])
        try Contract.require(there == here, "other rules than here: \(there.symmetricDifference(here).sorted())")
        try Contract.write("messages/rules.json", [
            "_note": "Every constant of MessagesRules by its name (docs/messages-protocol.md of iOS, 16). FixedChoices values are not here: tools/parity/fixed-choices.py compares those.",
            "rules": .object(numbers.map { ($0.0, .int($0.1)) }), "padding_buckets": .array(R.paddingBuckets.map { ContractValue($0) }),
        ])
    }
}
