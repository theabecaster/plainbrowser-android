// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import Foundation
@testable import MessagesCore
import Testing

/// contract/vectors/messages/bodies.json, attachment-more.json and safety-more.json (docs/plan/05, group M1).
@Suite struct PlainContractExportBodies {
    private static let a = ID16(Contract.testID("body a"))!.uuidString, b = ID16(Contract.testID("body b"))!.uuidString
    private static let k = Base64URL.encode(Contract.testKey("body key")), h = Base64URL.encode(Contract.testKey("body hash"))
    private static let time: UInt64 = 1_798_365_471_000
    private static let made = Identifiers.clientID(timestampMs: time, randomA: 1, randomB: 2).uuidString

    private static func ref(_ change: [String: String?] = [:]) -> String {
        join(["id": "\"\(a)\"", "key": "\"\(k)\"", "sha256": "\"\(h)\"", "size": "1040", "type": "\"image/jpeg\"", "w": "640", "h": "480", "expires_at": "1800000000000"], change)
    }
    private static func file(_ change: [String: String?] = [:]) -> String {
        join(["id": "\"\(a)\"", "key": "\"\(k)\"", "sha256": "\"\(h)\"", "size": "1040", "type": "\"application/pdf\"", "name": "\"Plan.pdf\"", "expires_at": "1800000000000"], change)
    }
    private static func original(_ change: [String: String?] = [:]) -> String {
        join(["client_id": "\"\(made)\"", "sender_ts": "\(time)", "membership_version": "3", "class": "\"message\"", "notify": "\"normal\"", "body_b64": "\"e30\""], change)
    }
    /// Members in the order of their names; a change to nil takes one away.
    private static func join(_ members: [String: String], _ change: [String: String?]) -> String {
        var all = members
        for (name, value) in change { all[name] = value }
        return "{" + all.sorted { $0.key < $1.key }.map { "\"\($0.key)\":\($0.value)" }.joined(separator: ",") + "}"
    }

    private static func text(_ s: String) -> String { "\"\(s)\"" }
    private static func ids(_ n: Int) -> String { "[" + (0..<n).map { "\"\(ID16(hi: 1, lo: UInt64($0)).uuidString)\"" }.joined(separator: ",") + "]" }

    private var bodies: [String] {
        typealias S = PlainContractExportBodies
        let a = S.a, b = S.b, h = S.h, ref = S.ref(), file = S.file()
        func text(_ n: Int, _ s: String = "a") -> String { String(repeating: s, count: n) }
        var all: [String] = []
        // text
        all += [#"{"t":"text","text":"Hola"}"#, #"{"t":"text","text":"Hola","mentions":["\#(a)","\#(b)"]}"#, #"{"t":"text","text":"Hola","mentions":[]}"#, #"{"t":"text","text":"a\u0000b\u202ec"}"#, #"{"t":"text","text":"e\u0301"}"#,
                #"{"t":"text","text":""}"#, #"{"t":"text","text":"\u200e"}"#, #"{"t":"text"}"#, #"{"t":"text","text":1}"#, #"{"t":"text","text":null}"#, #"{"t":"text","text":"x","mentions":null}"#, #"{"t":"text","text":"x","mentions":["\#(a)","\#(a)"]}"#,
                #"{"t":"text","text":"x","mentions":["\#(a.uppercased())"]}"#, #"{"t":"text","text":"x","mentions":\#(S.ids(32))}"#, #"{"t":"text","text":"x","mentions":\#(S.ids(33))}"#, #"{"t":"text","text":"x","later":{"n":1}}"#,
                #"{"t":"text","text":"x","later":0.5}"#, #"{"t":"text","text":"x","later":[{"n":1e3}]}"#, #"{"t":"text","text":"x","later":-1}"#, #"{"t":"text","text":"x","later":null}"#,
                #"{"t":"text","text":"\#(text(4000))"}"#, #"{"t":"text","text":"\#(text(4001))"}"#, #"{"t":"text","text":"\#(text(4000, "\u{1F600}"))"}"#, #"{"t":"text","text":"\#(text(4001, "\u{1F600}"))"}"#, #"{"t":"text","text":"x","t":"text"}"#]
        // not a body, and kinds that are not known
        all += ["[]", "\"text\"", "{}", #"{"t":1}"#, #"{"t":null}"#, #"{"t":"poll","x":1}"#, #"{"t":"met","n":"AAAA"}"#, #"{"t":"Text","text":"x"}"#, #"{"t":"poll","x":0.5}"#, #"{"t":""}"#]
        // card
        let card = #""t":"card","url":"https://example.com/a""#
        all += ["{\(card)}", #"{\#(card),"text":"see","title":"T","caption":"C","author":"A","handle":"@h","image":\#(ref),"video":true,"duration_ms":1200,"pages":3}"#, #"{\#(card),"title":"","text":""}"#, #"{\#(card),"mention":{"page":"https://example.com/p"}}"#,
                #"{\#(card),"mention":{}}"#, #"{\#(card),"mention":{"page":1}}"#, #"{\#(card),"mention":1}"#, #"{\#(card),"mention":null}"#, #"{\#(card),"title":null}"#, #"{\#(card),"video":"true"}"#, #"{\#(card),"image":{}}"#, #"{\#(card),"pages":"3"}"#,
                #"{\#(card),"title":"\#(text(300))"}"#, #"{\#(card),"title":"\#(text(301))"}"#, #"{\#(card),"caption":"\#(text(1000))"}"#, #"{\#(card),"caption":"\#(text(1001))"}"#, #"{\#(card),"author":"\#(text(100))"}"#, #"{\#(card),"author":"\#(text(101))"}"#,
                #"{\#(card),"handle":"\#(text(100))"}"#, #"{\#(card),"handle":"\#(text(101))"}"#, #"{"t":"card"}"#]
        all += ["http://example.com/", "https://", "https:///a", "HTTPS://example.com/", "https://example.com", "https://user@example.com/", "https://example.com:8443/a?b=c#d", "https://b\u{FC}cher.example/", "https://example.com/a b", "https://example.com/%zz", "https://[2001:db8::1]/",
                "https://?a", "https://#a", "javascript:alert(1)", "", " https://example.com/", "https://example.com/" + text(2028), "https://example.com/" + text(2029)].map { #"{"t":"card","url":"\#($0)"}"# }
        // What joins the last slash of the scheme, so that the address no longer begins with the characters of "https://".
        let joined = [#"https://\u0301user@example.com"#, #"https://\u200dexample.com"#, #"https://\ufe0fexample.com/a"#, #"https://example.com\u0301/"#, #"https:/\u0301/example.com"#]
        all += joined.map { #"{"t":"card","url":"\#($0)"}"# } + joined.map { #"{"t":"edit","target":"\#(a)","mode":"card_data","url":"\#($0)"}"# }
        // A character that Unicode keeps for no use, which no strict reader takes.
        all += [#"{"t":"text","text":"Hi\ufdd0"}"#, #"{"t":"text","text":"Hi\ud83f\udffe"}"#]
        // attachment refs, through media
        func media(_ items: [String], _ more: String = "") -> String { #"{"t":"media","items":[\#(items.joined(separator: ","))]\#(more)}"# }
        let thumb = Data(repeating: 1, count: 2048).base64EncodedString(), over = Data(repeating: 1, count: 2049).base64EncodedString()
        all += [media([ref]), media([ref, ref], #","text":"two""#), media(Array(repeating: ref, count: 10)), media(Array(repeating: ref, count: 11)), media([]), media(["1"]), #"{"t":"media"}"#,
                media([S.ref(["type": "\"video/mp4\"", "duration_ms": "900"])]), media([S.ref(["type": "\"video/mp4\""])]), media([S.ref(["duration_ms": "900"])]), media([S.ref(["duration_ms": "\"900\""])]), media([S.ref(["type": "\"image/gif\""])]), media([S.ref(["type": "\"image/heic\""])]),
                media([S.ref(["type": "\"image/png\""])]), media([S.ref(["thumb": "\"\(thumb)\""])]), media([S.ref(["thumb": "\"\(over)\""])]), media([S.ref(["thumb": "\"\""])]), media([S.ref(["thumb": "\"AA==\""])]), media([S.ref(["thumb": "\"AA\""])]), media([S.ref(["thumb": "\"-_-_\""])]),
                media([S.ref(["thumb": "\"+/+/\""])]), media([S.ref(["thumb": "\"AB==\""])]), media([S.ref(["thumb": "null"])]), media([S.ref(["sha256": "\"\(Contract.testKey("body hash").base64EncodedString())\""])]), media([S.ref(["key": "\"AAAA\""])]), media([S.ref(["id": "\"\(a.uppercased())\""])]),
                media([S.ref(["size": "1.0"])]), media([S.ref(["w": nil])]), media([S.ref(["h": nil])]), media([S.ref(["expires_at": nil])]), media([S.ref(["size": nil])]), media([S.ref(["later": "\"x\""])])]
        // The thumb's base64, as the system of the pin takes it: padding too much, too little and in the middle, and what is no base64.
        let thumbs: [String] = ["A", "AAA", "AAAA", "AA=", "AA===", "AA====", "AA=====", "AA======", "AA========", "AAA=", "AAA==", "AAA===", "AAA====", "AAA=====", "AAAA=", "AAAA==", "AAAA===", "AAAA====", "A===", "=", "==", "===", "====", "========",
                "=AAA", "A=AA", "AA=A", "AA==AA==", "AA==AAAA", "AAA=AAA=", "AA==A", "AA==AA", "AAAAAA======", "AAB=", "AA ==", "AA= =", "AA== ", " AA==", "AAAA ", #"AA==\n"#, #"AAAA\r\n"#, #"AA\nAA"#, "\u{E9}AAA", "AA==\u{E9}", #"AA\u0000A"#, "_w==", "AAAAA",
                "QR=/", "/w=/", "Q/=A", "//=/", "AAAAQR=/", "AAAAQR=/====", "=AA=", "AA=A=", "AAAA====A", "QQ==Q===", String(repeating: "QUJD", count: 20) + "QQ=====", String(repeating: "QUJD", count: 20) + "QR=/",
                "QUI=" + String(repeating: "QUJD", count: 20)]
        all += thumbs.map { media([S.ref(["thumb": S.text($0)])]) }
        // file
        func fileWith(_ change: [String: String?]) -> String { #"{"t":"file","file":\#(S.file(change))}"# }
        all += [#"{"t":"file","file":\#(file)}"#, #"{"t":"file","file":\#(file),"text":"the plan"}"#, #"{"t":"file"}"#, #"{"t":"file","file":[]}"#]
        all += ["application/PDF", "application/pdf/x", "application", "/pdf", "application/", "a/b", "application/vnd.a+b-c_d.e", "text/plain; charset=utf-8", "", "a/" + text(125), "a/" + text(126), "image/\u{E9}"].map { fileWith(["type": S.text($0)]) }
        all += [".hidden", "a:b", "a/b", #"a\\b"#, "a\\nb", "", " a", "a ", "a.b.c", "\u{202E}fdp.exe", "e\u{301}.txt", "a\\tb", text(255), text(256), "\u{A0}a", "..", "a\u{200E}", #"a/\u0301b"#, #"a\\\u0301b"#, #"a:\u0301b"#, #".\u0301a"#, #"a\n\u0301b"#, #" \u0301a"#].map { fileWith(["name": S.text($0)]) }
        all += [fileWith(["key": nil]), fileWith(["name": nil]), fileWith(["w": "1"])]
        // reaction
        func reaction(_ emoji: String, _ more: String = #""remove":false"#) -> String { #"{"t":"reaction","target":"\#(a)","target_author":"\#(b)","emoji":"\#(emoji)",\#(more)}"# }
        all += ["\u{2764}\u{FE0F}", "\u{1F44D}", "\u{1F44D}\u{1F44D}", "\u{1F44D}a", "a", "1", "", "\u{1F468}\u{200D}\u{1F469}\u{200D}\u{1F467}\u{200D}\u{1F466}", "\u{1F469}\u{1F3FD}\u{200D}\u{2764}\u{FE0F}\u{200D}\u{1F48B}\u{200D}\u{1F468}\u{1F3FD}"].map { reaction($0) }
        all += [reaction("\u{1F44D}", #""remove":true"#), reaction("\u{1F44D}", #""remove":0"#), #"{"t":"reaction","target":"\#(a)","emoji":"\#u{1F44D}","remove":false}"#, #"{"t":"reaction","target":"\#(a)","target_author":"\#(b)","emoji":"\#u{1F44D}"}"#]
        // edit, unsend, receipt
        all += [#"{"t":"edit","target":"\#(a)","mode":"text","text":"new"}"#, #"{"t":"edit","target":"\#(a)","mode":"text","text":""}"#, #"{"t":"edit","target":"\#(a)","mode":"card_data","url":"https://example.com/a","title":"T"}"#, #"{"t":"edit","target":"\#(a)","mode":"card_data"}"#,
                #"{"t":"edit","target":"\#(a)","mode":"other","text":"x"}"#, #"{"t":"edit","target":"\#(a)","text":"x"}"#, #"{"t":"edit","mode":"text","text":"x"}"#]
        func previous(_ s: String) -> String { #"{"t":"unsend","target":"\#(a)","target_seq":9,"previous":{"seq":8,"sender":"\#(b)","text":"\#(s)"}}"# }
        all += [#"{"t":"unsend","target":"\#(a)","target_seq":9}"#, previous("before"), previous(""), previous(text(500)), previous(text(501)), previous(text(250, "\u{E9}")), previous(text(250, "\u{E9}") + "a"), #"{"t":"unsend","target":"\#(a)"}"#,
                #"{"t":"unsend","target":"\#(a)","target_seq":9,"previous":null}"#, #"{"t":"unsend","target":"\#(a)","target_seq":9,"previous":{}}"#, #"{"t":"unsend","target":"\#(a)","target_seq":0}"#]
        func receipt(_ state: String, _ targets: String, _ more: String = "") -> String { #"{"t":"receipt","state":"\#(state)","targets":\#(targets)\#(more)}"# }
        all += [receipt("delivered", S.ids(1)), receipt("read", S.ids(100)), receipt("read", S.ids(101)), receipt("read", "[]"), receipt("read", S.ids(1), #","seq":5"#), receipt("read", S.ids(1), #","seq":0"#), receipt("delivered", S.ids(1), #","seq":5"#), receipt("seen", S.ids(1)),
                receipt("read", #"["\#(a)","\#(a)"]"#), receipt("read", S.ids(1), #","seq":null"#)]
        // group_meta, profile
        func meta(_ more: String) -> String { #"{"t":"group_meta","commit":"\#(h)"\#(more)}"# }
        all += [meta(#","name":"Trip""#), meta(#","name":"""#), meta(#","name":"\#(text(64))""#), meta(#","name":"\#(text(65))""#), meta(#","name":"Trip","of":4"#), meta(#","name":"Trip","of":0"#), meta(#","photo":\#(ref),"photo_hash":"\#(h)""#), meta(#","photo":\#(ref),"photo_hash":"\#(h)","of":4"#),
                meta(#","photo":\#(ref)"#), meta(#","photo":{}"#), meta(#","name":"Trip","photo":{}"#), meta(#","name":"Trip","photo":\#(ref)"#), meta(#","no_photo":true"#), meta(#","no_photo":true,"of":4"#), meta(#","no_photo":false"#), meta(#","want_photo":true"#), meta(""), meta(#","name":null"#),
                // Of two changes the first counts, and what is not asked for may be anything.
                meta(#","name":"Trip","no_photo":null"#), meta(#","no_photo":null"#), meta(#","name":"Trip","want_photo":1"#), meta(#","want_photo":1"#), meta(#","no_photo":true,"want_photo":1"#), meta(#","no_photo":1,"want_photo":true"#), meta(#","no_photo":false,"want_photo":true"#),
                meta(#","name":"Trip","photo":\#(ref),"photo_hash":1"#), meta(#","name":1,"no_photo":true"#), meta(#","name":"Trip","photo":null"#), meta(#","name":"Trip","of":null"#), meta(#","no_photo":true,"photo":{}"#), meta(#","no_photo":true,"photo":\#(ref)"#), meta(#","want_photo":true,"photo":\#(ref),"photo_hash":"\#(h)""#),
                #"{"t":"group_meta","name":"Trip"}"#]
        all += [#"{"t":"profile","name":"Ana"}"#, #"{"t":"profile","name":"Ana","avatar":\#(ref)}"#, #"{"t":"profile","name":"Ana","no_avatar":true}"#, #"{"t":"profile","name":"Ana","no_avatar":false}"#, #"{"t":"profile","name":"Ana","avatar":\#(ref),"no_avatar":true}"#, #"{"t":"profile","name":""}"#,
                #"{"t":"profile","name":"\#(text(64))"}"#, #"{"t":"profile","name":"\#(text(65))"}"#, #"{"t":"profile"}"#, #"{"t":"profile","name":"Ana","avatar":null}"#, #"{"t":"profile","name":"Ana","avatar":\#(ref),"no_avatar":"wrong"}"#, #"{"t":"profile","name":"Ana","no_avatar":"wrong"}"#, #"{"t":"profile","name":"Ana","avatar":{},"no_avatar":true}"#, #"{"t":"profile","name":"Ana","no_avatar":null}"#]
        // resend_request, resend
        all += [#"{"t":"resend_request","targets":\#(S.ids(1))}"#, #"{"t":"resend_request","targets":\#(S.ids(20))}"#, #"{"t":"resend_request","targets":\#(S.ids(21))}"#, #"{"t":"resend_request","targets":[]}"#]
        let reply = #"{"client_id":"\#(a)","sender_account":"\#(b)"}"#, full = Base64URL.encode(Data(repeating: 0x61, count: 15000)), above = Base64URL.encode(Data(repeating: 0x61, count: 15001))
        all += [S.original(), S.original(["reply": reply]), S.original(["reply": "null"]), S.original(["reply": "{}"]), S.original(["class": "\"self\"", "notify": "\"none\""]), S.original(["class": "\"other\""]), S.original(["notify": "\"loud\""]), S.original(["body_b64": "\"\""]), S.original(["body_b64": "\"e30=\""]),
                S.original(["body_b64": "\"\(full)\""]), S.original(["body_b64": "\"\(above)\""]), S.original(["sender_ts": "\(S.time + 1)"]), S.original(["client_id": "\"\(a)\""]), S.original(["membership_version": nil])].map { #"{"t":"resend","original":\#($0)}"# }
        // sync, typing
        all += [#"{"t":"sync","op":"delete_conversation","conversation_id":"\#(a)","through_seq":12}"#, #"{"t":"sync","op":"delete_conversation","conversation_id":"\#(a)","through_seq":12,"delete_id":"\#(b)"}"#, #"{"t":"sync","op":"delete_conversation","conversation_id":"\#(a)","through_seq":12,"delete_id":null}"#,
                #"{"t":"sync","op":"delete_conversation","conversation_id":"\#(a)"}"#, #"{"t":"sync","op":"mark_unread","conversation_id":"\#(a)","unread":true}"#, #"{"t":"sync","op":"mark_unread","conversation_id":"\#(a)","unread":1}"#, #"{"t":"sync","op":"prefs","read_receipts":false}"#, #"{"t":"sync","op":"other"}"#, #"{"t":"sync"}"#,
                #"{"t":"typing","on":true}"#, #"{"t":"typing","on":false}"#, #"{"t":"typing"}"#, #"{"t":"typing","on":"true"}"#]
        return all
    }

    // MARK: What a body holds, in the names of the body's own members

    private func value(_ r: AttachmentRef) -> ContractValue {
        ["id": .string(r.id.uuidString), "key": ContractValue(r.key), "sha256": ContractValue(r.sha256.raw), "size": .int(r.size), "type": .string(r.type.rawValue), "w": .int(r.w), "h": .int(r.h), "duration_ms": r.durationMs.map { .int($0) } ?? .null,
         "expires_at": .int(r.expiresAt), "thumb_sha256": r.thumb.map { ContractValue(Crypto.sha256($0).raw) } ?? .null, "thumb_bytes": r.thumb.map { ContractValue($0.count) } ?? .null]
    }

    private func value(_ c: CardData) -> [(String, ContractValue)] {
        [("url", .string(c.url)), ("title", ContractValue(c.title)), ("caption", ContractValue(c.caption)), ("author", ContractValue(c.author)), ("handle", ContractValue(c.handle)), ("image", c.image.map(value) ?? .null), ("video", c.video.map { .bool($0) } ?? .null),
         ("duration_ms", c.durationMs.map { .int($0) } ?? .null), ("pages", c.pages.map { .int($0) } ?? .null), ("mention", c.mention.map { ["page": ContractValue($0.page)] } ?? .null), ("is_only_url", .bool(c.isOnlyURL))]
    }

    private func value(_ body: Body) -> ContractValue {
        func number(_ n: UInt64?) -> ContractValue { n.map { .int($0) } ?? .null }
        func list(_ ids: [ID16]) -> ContractValue { ContractValue(ids.map(\.uuidString)) }
        let is_: [(String, ContractValue)] = switch body {
        case .text(let text, let mentions): [("kind", "text"), ("text", .string(text)), ("mentions", list(mentions))]
        case .card(let card, let text): [("kind", "card"), ("text", ContractValue(text))] + value(card)
        case .media(let items, let text): [("kind", "media"), ("items", .array(items.map(value))), ("text", ContractValue(text))]
        case .file(let f, let text): [("kind", "file"), ("id", .string(f.id.uuidString)), ("key", ContractValue(f.key)), ("sha256", ContractValue(f.sha256.raw)), ("size", .int(f.size)), ("type", .string(f.type)), ("name", .string(f.name)), ("expires_at", .int(f.expiresAt)), ("text", ContractValue(text))]
        case .reaction(let target, let author, let emoji, let remove): [("kind", "reaction"), ("target", .string(target.uuidString)), ("target_author", .string(author.uuidString)), ("emoji", .string(emoji)), ("remove", .bool(remove))]
        case .editText(let target, let text): [("kind", "edit text"), ("target", .string(target.uuidString)), ("text", .string(text))]
        case .editCard(let target, let card): [("kind", "edit card"), ("target", .string(target.uuidString))] + value(card)
        case .unsend(let target, let seq, let p): [("kind", "unsend"), ("target", .string(target.uuidString)), ("target_seq", .int(seq)), ("previous", p.map { ["seq": .int($0.seq), "sender": .string($0.sender.uuidString), "text": .string($0.text)] } ?? .null)]
        case .receipt(let state, let targets, let seq): [("kind", "receipt"), ("state", .string(state.rawValue)), ("targets", list(targets)), ("seq", number(seq))]
        case .groupMeta(let commit, let change): [("kind", "group_meta"), ("commit", ContractValue(commit.raw))] + { switch change {
            case .name(let name, let of): [("change", "name"), ("name", .string(name)), ("of", number(of))]
            case .photo(let ref, let hash, let of): [("change", "photo"), ("photo", value(ref)), ("photo_hash", ContractValue(hash.raw)), ("of", number(of))]
            case .noPhoto(let of): [("change", "no photo"), ("of", number(of))]
            case .wantPhoto: [("change", "want photo")]
            } }()
        case .profile(let name, let photo): [("kind", "profile"), ("name", .string(name))] + { switch photo {
            case .photo(let ref): [("change", "photo"), ("photo", value(ref))]
            case .none: [("change", "none")]
            case .unchanged: [("change", "unchanged")]
            } }()
        case .resendRequest(let targets): [("kind", "resend_request"), ("targets", list(targets))]
        case .resend(let o): [("kind", "resend"), ("client_id", .string(o.clientID.uuidString)), ("sender_ts", .int(o.senderTs)), ("membership_version", .int(o.membershipVersion)), ("class", .string(o.envelopeClass.wireName)), ("notify", .string(o.notify.wireName)),
                              ("reply", o.reply.map { ["client_id": .string($0.clientID.uuidString), "sender_account": .string($0.senderAccount.uuidString)] } ?? .null), ("body_bytes", ContractValue(o.body.count)), ("body_sha256", ContractValue(Crypto.sha256(o.body).raw))]
        case .sync(.deleteConversation(let conversation, let seq, let id)): [("kind", "sync"), ("op", "delete_conversation"), ("conversation_id", .string(conversation.uuidString)), ("through_seq", .int(seq)), ("delete_id", ContractValue(id?.uuidString))]
        case .sync(.markUnread(let conversation, let unread)): [("kind", "sync"), ("op", "mark_unread"), ("conversation_id", .string(conversation.uuidString)), ("unread", .bool(unread))]
        case .sync(.prefs(let receipts)): [("kind", "sync"), ("op", "prefs"), ("read_receipts", .bool(receipts))]
        case .typing(let on): [("kind", "typing"), ("on", .bool(on))]
        case .unknown(let kind): [("kind", "unknown"), ("t", .string(kind))]
        }
        return .object(is_)
    }

    @Test func write() throws {
        let all = bodies
        try Contract.require(Set(all).count == all.count, "a body is there twice")
        var kinds = Set<BodyKind>(), refused = 0
        let cases: [ContractValue] = all.map { text in
            guard let body = try? Body.parse(Data(text.utf8)) else { refused += 1; return ["body": .string(text), "is": "malformed"] }
            if let kind = body.kind { kinds.insert(kind) }
            return ["body": .string(text), "is": value(body)]
        }
        try Contract.require(kinds == Set(BodyKind.allCases) && refused > 80, "a kind has no body that is right, or too few are refused (\(refused))")
        let ranks: [BodyKind?] = BodyKind.allCases + [nil]
        try Contract.write("messages/bodies.json", [
            "_note": """
                Bodies of messages as text (docs/messages-protocol.md of iOS, 9) and what the pinned Swift reads: their members by the names they have there, bytes as \
                hex, null for one that is not there, or malformed. A thumb and a resent body are given by their length and SHA-256. 'matrix' has a line for each kind and class \
                (8): the notify values that are allowed; unknown is a kind this version does not know. 'server' is what the server lets through. 'card_urls' says of each \
                address whether a card with it is read. 'file_name_edges' are the characters a file's name may not begin with, and 'file_name_ends' those it may not end with, in hex, \
                as first-last; 'file_name_parts' those that may stand nowhere in it. 'team_sent' are the bodies to Plain Team as they go, \
                'team_marks' and 'team_answers' what is read of its own, null for nothing.
                """,
            "cases": .array(cases),
            "matrix": .object(ranks.flatMap { kind in EnvelopeClass.allCases.map { c in
                ("\(kind?.rawValue ?? "unknown") \(c.wireName)", ContractValue(Notify.allCases.filter { EnvelopeMatrix.allows(kind: kind, envelopeClass: c, notify: $0) }.map(\.wireName)))
            } }),
            "server": .object(EnvelopeClass.allCases.map { c in (c.wireName, ContractValue(Notify.allCases.filter { EnvelopeMatrix.serverAllows(envelopeClass: c, notify: $0) }.map(\.wireName))) }),
            "effective_notify": .array(notifies()),
            "team_sent": .array(teamSent.map { ["name": .string($0.0), "body": .string(String(decoding: $0.1, as: UTF8.self))] }),
            "team_marks": .array(teamMarks.map { ["body": .string($0), "is": mark(TeamMark.of(textBody: Data($0.utf8)))] }),
            "team_answers": .array(teamAnswers.map { ["body": .string($0), "is": answer(TeamAnswer.parse(Data($0.utf8)))] }),
            "file_name_edges": ContractValue(PlainContractExportTextRules.spans { !FileRef.isFileName("\($0)a") }),
            "file_name_ends": ContractValue(PlainContractExportTextRules.spans { !FileRef.isFileName("a\($0)") }),
            "file_name_parts": ContractValue(PlainContractExportTextRules.spans { !FileRef.isFileName("a\($0)a") }),
            "card_urls": .array(try addresses.map { url in
                let body = try JSONSerialization.data(withJSONObject: ["t": "card", "url": url])
                return ["url": .string(url), "is": .bool((try? Body.parse(body)) != nil)]
            }),
        ])
    }

    // MARK: Plain Team

    private var teamSent: [(String, Data)] {
        let report = TeamReport(id: "r1", subject: "Blank\u{7} page/e\u{301}", words: String(repeating: "w", count: 12), version: "1.0", build: 2_612_091_530, ios: "27.2", device: "phone-large", lang: "en")
        return [
            ("report", TeamBodies.report(report, subjectMax: 12, wordsMax: 10)),
            ("question", TeamBodies.question(id: "q1", text: "how do I", build: 5, lang: "en", provider: "openai", epoch: 2, expires: 100, max: 500)),
            ("question, all", TeamBodies.question(id: "q1", text: "how do I", build: 5, lang: "es", provider: "openai", epoch: 2, expires: 100, max: 3, log: true, can: ["consent", "x"])),
            ("log", TeamBodies.log(id: "q1", question: "how do I", answer: "like this", place: nil, at: 9, questionMax: 3, answerMax: 4)),
            ("log, all", TeamBodies.log(id: "q1", question: "how", answer: "so", place: "settings.autofill", at: 9, questionMax: 3, answerMax: 4, ai: true)),
            ("declined", TeamBodies.deviceDeclined(inReplyTo: "q1")), ("forget", TeamBodies.forget()),
            ("consent yes", TeamBodies.consent(provider: "openai", cardVersion: 1, state: .yes, epoch: 3)), ("consent no", TeamBodies.consent(provider: "openai", cardVersion: 1, state: .no, epoch: 3)),
            ("consent off", TeamBodies.consent(provider: "openai", cardVersion: 1, state: .off, epoch: 3)), ("consent ask", TeamBodies.consent(provider: "openai", cardVersion: 1, state: .ask, epoch: 3)),
        ]
    }

    private var teamMarks: [String] {
        func text(_ team: String, _ t: String = "text") -> String { #"{"t":"\#(t)","text":"Hi","team":\#(team)}"# }
        func with(_ more: String) -> String { text(#"{"v":1,"by":"owner","kind":"reply",\#(more)}"#) }
        let long = String(repeating: "a", count: 64)
        return ["welcome", "answer", "reply", "fixed", "notice", "chat", "other"].map { text(#"{"v":1,"by":"assistant","kind":"\#($0)"}"#) }
            + [text(#""x""#), text("null"), text("[]"), text(#"{"v":2,"by":"owner","kind":"reply"}"#), text(#"{"by":"owner","kind":"reply"}"#), text(#"{"v":1,"by":"someone","kind":"reply"}"#), text(#"{"v":1,"by":"owner"}"#), text(#"{"v":1,"by":"owner","kind":"reply"}"#, "card"), #"{"t":"text","text":"Hi"}"#]
            + [#""place":"settings.autofill","in_reply_to":"r1","fixed_in":7,"offer":"report","notice":2"#, #""place":"","in_reply_to":"","offer":"""#, #""place":"\#(long)","in_reply_to":"\#(long)a""#, #""in_reply_to":"\#(long)","place":"\#(long)a""#,
               #""offer":"aaaaaaaaaaaaaaaa""#, #""offer":"aaaaaaaaaaaaaaaaa""#, #""notice":1000"#, #""notice":1001"#, #""notice":"2""#, #""fixed_in":"7""#, #""fixed_in":9007199254740991"#, #""place":1"#, #""place":"a\u200eb""#].map(with)
    }

    private var teamAnswers: [String] {
        func body(_ kind: String, _ text: String, _ more: String = "") -> String { #"{"t":"team_a","v":1,"in_reply_to":"q1","kind":"\#(kind)","text":"\#(text)"\#(more)}"# }
        let long = String(repeating: "a", count: 1000)
        var all = [body("answer", "x"), body("answer", ""), body("answer", "\u{200E}"), body("answer", long), body("answer", long + "a"), body("answer", long + "\u{200E}"), body("", "x"), body("aaaaaaaaaaaaaaaa", "x"), body("aaaaaaaaaaaaaaaaa", "x")]
        all += [#","ai":true"#, #","ai":false"#, #","ai":"true""#, #","ai":1"#, #","place":"settings.autofill","offer":"report""#, #","reason":"version""#, #","epoch":4"#].map { body("answer", "x", $0) }
        all += [#","reason":"version""#, #","reason":"screen""#, #","reason":"problem""#, #","reason":"imei""#, #","reason":1"#, ""].map { body("device", "x", $0) }
        all += ["yes", "no", "none", "off", "Yes"].map { body("consent", $0, #","epoch":4"#) } + [body("consent", "yes"), body("consent", "yes", #","epoch":"4""#)]
        all += [#"{"t":"text","v":1,"in_reply_to":"q1","kind":"answer","text":"x"}"#, #"{"t":"team_a","v":2,"in_reply_to":"q1","kind":"answer","text":"x"}"#, #"{"t":"team_a","v":1,"kind":"answer","text":"x"}"#, #"{"t":"team_a","v":1,"in_reply_to":"q1","kind":"answer"}"#, "[]", ""]
        return all
    }

    private func mark(_ m: TeamMark?) -> ContractValue {
        guard let m else { return .null }
        func number(_ n: Int?) -> ContractValue { n.map { ContractValue($0) } ?? .null }
        return ["by": .string(m.by.rawValue), "kind": .string(m.kind.rawValue), "place": ContractValue(m.place), "in_reply_to": ContractValue(m.inReplyTo), "fixed_in": number(m.fixedIn), "offer": ContractValue(m.offer), "notice": number(m.notice)]
    }

    private func answer(_ a: TeamAnswer?) -> ContractValue {
        guard let a else { return .null }
        return ["in_reply_to": .string(a.inReplyTo), "kind": .string(a.kind), "text": .string(a.text), "place": ContractValue(a.place), "offer": ContractValue(a.offer), "ai": .bool(a.ai), "reason": ContractValue(a.reason?.rawValue), "epoch": a.epoch.map { ContractValue($0) } ?? .null]
    }

    /// What Foundation's parser takes and refuses as the address of a card, part by part.
    private var addresses: [String] {
        let hosts: [String] = ["a", "a.b", "a..b", ".a", "a.", ".", "..", "-a-", "a_b", "a%62", "a%zz", "a%", "%", "a b", "a\tb", "a\nb", "a<b", "a>b", "a\"b", "a|b", "a^b", "a`b", "a{b}", "a\\b", "a!$&'()*+,;=b", "1.2.3.4", "999.1.1.1", "xn--a", "xn--bcher-kva",
                     "b\u{FC}cher", "\u{1F600}", "\u{5341}.jp", "\u{200B}", "\u{AD}", "a\u{200D}b", "e\u{301}", "\u{FF41}", "\u{3002}", "a\u{3002}b", "[::1]", "[::1", "::1]", "[]", "[a]", "[::g]", "[1.2.3.4]", "[::1]a", "[fe80::1%25en0]", "[v1.a]", "a[b]", "a]b"]
        let ports: [String] = [":", ":0", ":80", ":65535", ":65536", ":99999999999999999999", ":-1", ":a", ":8a", ": 80", ":80:80", ":+80", ":%38"]
        let users: [String] = ["@", "u@", ":@", "u:p@", "u:@", "u@v@", "u%40@", "u%@", "u v@", "\u{FC}@", "[@", "u:p:q@"]
        let rests: [String] = ["/", "//", "/[", "/]", "/%", "/%z", "/%41", "/\\", "/<>", "/\u{FC}", "/a\u{7F}", "/a\tb", "/a\nb", "?", "??", "?[]", "?%", "?a#", "#", "##", "#a#b", "#%", "?\u{FC}", "/{|}^`\"", "/a:b@c", "\\", "\\@a"]
        var all: [String] = []
        for h in hosts { all += ["https://\(h)", "https://\(h)/a"] }
        for p in ports { all += ["https://a.b\(p)", "https://a.b\(p)/", "https://[::1]\(p)"] }
        for u in users { all += ["https://\(u)a.b/", "https://\(u)", "https://\(u)/"] }
        for r in rests { all.append("https://a.b\(r)") }
        all += ["https:/a.b", "https:a.b", "https://https://a.b", "https:///", "https:////a", "https://:80", "https://:80/", "Https://a.b", "https ://a.b", "https://a.b ", "https:// a.b", "\u{FEFF}https://a.b", "https://a.b\u{0}"]
        return all
    }

    private func notifies() -> [ContractValue] {
        let me = ID16(Contract.testID("body a"))!, other = ID16(Contract.testID("body b"))!, third = ID16(Contract.testID("body c"))!
        typealias Case = (name: String, notify: Notify, reply: ID16?, sender: ID16, text: String, mentions: [ID16], ranges: [MentionRange], handle: String?, ownName: String?, group: Bool)
        let cases: [Case] = [
            ("a normal message stays normal", .normal, me, other, "x", [], [], "ana", "Ana", true), ("ping for a reply to me", .ping, me, other, "x", [], [], "ana", "Ana", true), ("ping for a reply to another", .ping, third, other, "x", [], [], "ana", "Ana", true),
            ("ping for my handle", .ping, nil, other, "hi @ana", [me], [], "ana", "Ana", true), ("my handle in other case", .ping, nil, other, "hi @ANA!", [me], [], "ana", "Ana", true), ("my handle, not listed", .ping, nil, other, "hi @ana", [], [], "ana", "Ana", true),
            ("listed, no handle in the text", .ping, nil, other, "hi", [me], [], "ana", "Ana", true), ("a longer handle", .ping, nil, other, "hi @anabel", [me], [], "ana", "Ana", true), ("my handle in an address", .ping, nil, other, "https://example.com/@ana", [me], [], "ana", "Ana", true),
            ("my handle in a chat of two", .ping, nil, other, "hi @ana", [me], [], "ana", "Ana", false), ("a reply to me in a chat of two", .ping, me, other, "x", [], [], "ana", "Ana", false), ("I have no handle", .ping, nil, other, "hi @ana", [me], [], nil, "Ana", true),
            ("a range with my name", .ping, nil, other, "hi Ana", [], [.init(account: me, start: 3, length: 3)], "ana", "Ana", true), ("a range with other words", .ping, nil, other, "hi you", [], [.init(account: me, start: 3, length: 3)], "ana", "Ana", true),
            ("a range that names another over my handle", .ping, nil, other, "hi @ana", [me], [.init(account: third, start: 3, length: 4)], "ana", "Ana", true), ("my own message", .ping, nil, me, "hi @ana", [me], [], "ana", "Ana", true),
            ("quiet stays quiet", .quiet, me, other, "x", [], [], "ana", "Ana", true),
        ]
        return cases.map { c in
            let header = EnvelopeHeader(envelopeClass: .message, notify: c.notify, conversationID: third, membershipVersion: 1, membershipHash: .zero, senderAccount: c.sender, senderDevice: third, recipientAccount: me, recipientDevice: third, prekeyID: third,
                                        clientID: Identifiers.clientID(timestampMs: 1, randomA: 1, randomB: 1), senderTs: 1, reply: c.reply.map { ReplyTarget(clientID: third, senderAccount: $0) }, bodyLen: 1, bodyHash: .zero)
            let is_ = EnvelopeMatrix.effectiveNotify(c.notify, header: header, body: .text(text: c.text, mentions: c.mentions), ownAccount: me, ownHandle: c.handle, ownName: c.ownName, mentionRanges: c.ranges, isGroup: c.group)
            func who(_ id: ID16?) -> ContractValue { ContractValue(id.map { $0 == me ? "me" : $0 == other ? "other" : "third" }) }
            return ["name": .string(c.name), "notify": .string(c.notify.wireName), "sender": who(c.sender), "reply_to": who(c.reply), "text": .string(c.text), "mentions": .array(c.mentions.map(who)),
                    "ranges": .array(c.ranges.map { ["account": who($0.account), "start": ContractValue($0.start), "length": ContractValue($0.length)] }), "own_handle": ContractValue(c.handle), "own_name": ContractValue(c.ownName), "is_group": .bool(c.group),
                    "is": .string(is_.wireName)]
        }
    }

    // MARK: attachment-more

    @Test func attachments() throws {
        let key = Contract.testKey("attachment"), chunk = MessagesRules.attachmentChunkBytes, sealed = chunk + MessagesRules.attachmentTagBytes
        /// Byte i is i mod 251, so that no two chunks are the same.
        func plain(_ n: Int) -> Data { Data((0..<n).map { UInt8($0 % 251) }) }
        func open(_ object: Data, size: Int? = nil, hash: Bytes32? = nil, key: Data = key) -> String {
            do { return "opens to \(try AttachmentCipher.open(object, key: key, expectedSize: size ?? object.count, expectedSHA256: hash ?? Crypto.sha256(object)).count) bytes" } catch { return "\(error)" }
        }
        let made: [ContractValue] = try [0, 1, 15, 16, chunk - 1, chunk, chunk + 1, 2 * chunk, 2 * chunk + 1].map { n in
            let object = try AttachmentCipher.seal(plain(n), key: key)
            try Contract.require(AttachmentCipher.open(object, key: key, expectedSize: object.count, expectedSHA256: Crypto.sha256(object)) == plain(n) && object.count == AttachmentCipher.sealedLength(plaintextLength: n), "\(n) bytes do not come back")
            return ["plaintext_length": ContractValue(n), "chunks": ContractValue(AttachmentCipher.chunkCount(plaintextLength: n)), "object_length": ContractValue(object.count), "object_sha256": ContractValue(Crypto.sha256(object).raw),
                    "first_bytes": ContractValue(object.prefix(32)), "last_bytes": ContractValue(object.suffix(32))]
        }
        let two = try AttachmentCipher.seal(plain(2 * chunk), key: key), one = try AttachmentCipher.seal(plain(chunk), key: key), small = try AttachmentCipher.seal(plain(100), key: key)
        let finalFirst = try AttachmentCipher.sealChunk(plain(chunk), index: 0, final: true, key: key), swapped = Data(two.suffix(sealed) + two.prefix(sealed))
        var flipped = small
        flipped[3] ^= 1
        let empty = try AttachmentCipher.sealChunk(Data(), index: 0, final: true, key: key)
        let cases: [(String, Data, String)] = [
            ("cut at the end of the first chunk", Data(two.prefix(sealed)), open(Data(two.prefix(sealed)))), ("the two chunks swapped", swapped, open(swapped)), ("the last flag on the first of two chunks", Data(finalFirst + two.suffix(sealed)), open(Data(finalFirst + two.suffix(sealed)))),
            ("a chunk more than there were", Data(one + empty), open(Data(one + empty))), ("15 bytes", Data(small.prefix(15)), open(Data(small.prefix(15)))), ("nothing", Data(), open(Data())), ("a last chunk of 15 bytes", Data(one + small.prefix(15)), open(Data(one + small.prefix(15)))),
            ("one bit changed", flipped, open(flipped)), ("the last byte cut off", Data(small.dropLast()), open(Data(small.dropLast()))),
        ]
        try Contract.require(!cases.contains { $0.2.hasPrefix("opens") }, "a wrong object opens")
        try Contract.write("messages/attachment-more.json", [
            "_note": """
                Attachments (docs/messages-protocol.md of iOS, 11). The key is a test key. Byte i of a plaintext is i mod 251. The nonces come from the chunk's index, so an object is the same each \
                time. 'refused' says how each is made from the objects of 2 x 65536 (two), 65536 (one) and 100 bytes (small); length and SHA-256 given to open are right for the changed object.
                """,
            "key": ContractValue(key), "made": .array(made), "refused": .array(cases.map { ["name": .string($0.0), "object_length": ContractValue($0.1.count), "object_sha256": ContractValue(Crypto.sha256($0.1).raw), "error": .string($0.2)] }),
            "refused_otherwise": .array([
                ["name": "another size than expected", "error": .string(open(small, size: small.count + 1))], ["name": "another hash than expected", "error": .string(open(small, hash: .zero))],
                ["name": "another key", "error": .string(open(small, key: Contract.testKey("another attachment")))], ["name": "a key of 31 bytes", "error": .string(open(small, key: key.dropLast()))],
            ]),
            "plaintext_lengths": .array([0, 15, 16, 17, sealed, sealed + 1, sealed + 15, sealed + 16, 2 * sealed].map { ["object_length": ContractValue($0), "plaintext_length": AttachmentCipher.plaintextLength(objectLength: $0).map { ContractValue($0) } ?? .null] }),
            "chunks": .array([0, 1, 0xFFFF_FFFF].flatMap { (i: UInt64) in [false, true].map { final in
                ["index": .int(i), "final": .bool(final), "nonce": ContractValue(AttachmentCipher.nonce(i)), "aad": ContractValue(AttachmentCipher.aad(i, final: final))]
            } }),
        ])
    }

    // MARK: safety-more

    @Test func safety() throws {
        // Keys are tried in turn until one group of five digits begins with zeros.
        let found = (0..<4000).map { (ID16(Contract.testID("safety \($0)"))!, Bytes32(Contract.testKey("safety key \($0)"))!) }
        func groups(_ s: String) -> [String] { stride(from: 0, to: 30, by: 5).map { String(Array(s)[$0..<$0 + 5]) } }
        guard let zeros = found.first(where: { p in groups(SafetyNumber.fingerprint(account: p.0, accountKey: p.1)).contains { $0.hasPrefix("00") } }) else { throw Contract.Failure("no group begins with zeros") }
        let pairs = [(found[0], found[1]), (found[1], found[0]), (zeros, found[2]), (found[2], zeros), (found[3], found[3])]
        try Contract.write("messages/safety-more.json", [
            "_note": "Safety numbers and the k of a Passport link (docs/messages-protocol.md of iOS, 13). Ids and keys are hex. The two sides are ordered by account id, so both see one number; a group keeps its zeros.",
            "cases": .array(pairs.map { a, b in
                ["account_a": ContractValue(a.0.bytes), "key_a": ContractValue(a.1.raw), "account_b": ContractValue(b.0.bytes), "key_b": ContractValue(b.1.raw),
                 "fingerprint_a": .string(SafetyNumber.fingerprint(account: a.0, accountKey: a.1)), "fingerprint_b": .string(SafetyNumber.fingerprint(account: b.0, accountKey: b.1)),
                 "number": .string(SafetyNumber.number((a.0, a.1), (b.0, b.1))), "k_a": .string(SafetyNumber.codeFingerprint(accountKey: a.1))]
            }),
        ])
    }
}
