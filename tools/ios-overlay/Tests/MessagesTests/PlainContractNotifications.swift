// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import Foundation
@testable import Messages
@testable import MessagesCore
import Testing

/// `messages/notification-content.json`, `messages/notification-unsend.json` and `messages/push-more.json`, by the pinned Swift.
@Suite struct PlainContractExportNotifications {
    private static let now: UInt64 = 1_798_365_471_000
    private static func id(_ s: String) -> ID16 { ID16(Contract.testID("notification \(s)"))! }

    /// What a case changes; the rest is a text of Ana's in the chat of two.
    private struct Case {
        var name: String, body: String, k = "m", n: UInt64 = 1, w: UInt64 = 0, notify = Notify.normal, group = false, reply: String?, sound = true, passive = false
        var muted: UInt64?, blocked = false, hidesMedia = false, marked = false, request = false, sender = "ana", known = true, groupName: String? = "Trip", previews = true
        init(_ name: String, _ body: String = #"{"t":"text","text":"hi"}"#, _ set: (inout Case) -> Void = { _ in }) { self.name = name; self.body = body; set(&self) }
    }

    private static var cases: [Case] {
        let me = id("me").uuidString, ana = id("ana").uuidString, ben = id("ben").uuidString, target = id("target").uuidString
        let a = Base64URL.encode(Contract.testKey("notification hash"))
        func ref(_ type: String, _ size: Int = 1040) -> String { #"{"expires_at":1800000000000,"h":480,"id":"\#(target)","key":"\#(a)","sha256":"\#(a)","size":\#(size),"type":"\#(type)","w":640\#(type == "video/mp4" ? #","duration_ms":900"# : "")}"# }
        func media(_ items: [String], _ more: String = "") -> String { #"{"t":"media","items":[\#(items.joined(separator: ","))]\#(more)}"# }
        let photo = ref("image/jpeg"), video = ref("video/mp4"), file = #"{"expires_at":1800000000000,"id":"\#(target)","key":"\#(a)","name":"Plan.pdf","sha256":"\#(a)","size":1040,"type":"application/pdf"}"#
        func text(_ s: String, _ more: String = "") -> String { #"{"t":"text","text":"\#(s)"\#(more)}"# }
        func reaction(_ author: String, _ remove: Bool = false) -> String { #"{"t":"reaction","target":"\#(target)","target_author":"\#(author)","emoji":"\#u{2764}\#u{FE0F}","remove":\#(remove)}"# }
        let ping = text("hi @ana.me", #","mentions":["\#(me)"]"#), comment = Identifiers.clientID(timestampMs: now - 60_000, randomA: 1, randomB: 2).uuidString, old = Identifiers.clientID(timestampMs: now - UInt64(FixedChoices.commentMentionWindow * 1000) - 1, randomA: 1, randomB: 2).uuidString
        func mention(_ comment: String, _ more: String = "") -> String { #"{"t":"card","url":"https://plainbrowser.com/c#nytimes.com/\#(comment)","title":"nytimes.com","mention":{"page":"https://www.nytimes.com/a"}\#(more)}"# }
        return [
            Case("a text"), Case("a text in a group") { $0.group = true }, Case("a group with no name") { $0.group = true; $0.groupName = nil }, Case("from one with no name") { $0.group = true; $0.sender = "ben" }, Case("lines and controls", text("a\\nb\\u0000\\u202ec")), Case("300", text(String(repeating: "a", count: 300))),
            Case("301", text(String(repeating: "a", count: 301))), Case("301 of four bytes", text(String(repeating: "\u{1F600}", count: 301))), Case("a card", #"{"t":"card","url":"https://example.com/a","title":"T"}"#), Case("a card with a text", #"{"t":"card","url":"https://example.com/a","title":"T","text":"\nsee this\nnow"}"#),
            Case("a photo", media([photo])), Case("a photo with a text", media([photo], #","text":"us""#)), Case("two photos", media([photo, photo])), Case("a video", media([video])), Case("two videos", media([video, video])), Case("photos and videos", media([photo, video, photo])), Case("a photo above the size of a picture", media([ref("image/jpeg", (4 << 20) + 1)])),
            Case("a photo of just that size", media([ref("image/jpeg", 4 << 20)])), Case("a video first", media([video, photo])), Case("a file", #"{"t":"file","file":\#(file)}"#), Case("a file with a text", #"{"t":"file","file":\#(file),"text":"the plan"}"#),
            Case("a reaction to mine", reaction(me)), Case("a reaction to another's", reaction(ben)) { $0.group = true }, Case("a reaction taken back", reaction(me, true)), Case("an edit", #"{"t":"edit","target":"\#(target)","mode":"text","text":"new"}"#), Case("a kind of a later version", #"{"t":"poll","q":"?"}"#),
            Case("4 new") { $0.n = 4 }, Case("9 new of two people") { $0.group = true; $0.n = 9; $0.w = 1 }, Case("9 new of four people") { $0.group = true; $0.n = 9; $0.w = 3 }, Case("others, in a chat of two") { $0.n = 9; $0.w = 3 }, Case("one new, others") { $0.group = true; $0.w = 3 },
            Case("a ping that stands", ping) { $0.group = true; $0.k = "p"; $0.notify = .ping }, Case("two pings", ping) { $0.group = true; $0.k = "p"; $0.notify = .ping; $0.n = 2 }, Case("a ping that does not stand") { $0.group = true; $0.k = "p" }, Case("a ping that does not stand, in a chat of two") { $0.k = "p" },
            Case("a reply to mine") { $0.group = true; $0.k = "p"; $0.notify = .ping; $0.reply = "me" }, Case("a reply to another's") { $0.group = true; $0.k = "p"; $0.notify = .ping; $0.reply = "ben" }, Case("a mention, and the row says m", ping) { $0.group = true; $0.notify = .ping },
            Case("muted") { $0.muted = now + 1 }, Case("muted until now") { $0.muted = now }, Case("a muted group") { $0.group = true; $0.muted = .max }, Case("a muted group, a ping that stands", ping) { $0.group = true; $0.muted = .max; $0.k = "p"; $0.notify = .ping }, Case("muted, a ping in a chat of two", ping) { $0.muted = .max; $0.k = "p"; $0.notify = .ping },
            Case("the server says quiet") { $0.sound = false; $0.passive = true }, Case("the server says silent") { $0.sound = false }, Case("from one who is not known") { $0.known = false }, Case("in a chat that is not known") { $0.sender = "nobody's chat" }, Case("from one who is blocked") { $0.blocked = true }, Case("a request") { $0.request = true },
            Case("Hide Media: a text") { $0.hidesMedia = true }, Case("Hide Media: a card", #"{"t":"card","url":"https://example.com/a","text":"see"}"#) { $0.hidesMedia = true }, Case("Hide Media: photos and videos", media([photo, video], #","text":"us""#)) { $0.hidesMedia = true }, Case("Hide Media: a video", media([video])) { $0.hidesMedia = true },
            Case("Hide Media: a file", #"{"t":"file","file":\#(file)}"#) { $0.hidesMedia = true }, Case("a hidden message") { $0.marked = true }, Case("a hidden photo in a group", media([photo])) { $0.marked = true; $0.group = true },
            Case("a mention under a page", mention(comment, #","caption":"look\nhere""#)), Case("a mention without a caption", mention(comment)), Case("a mention that is late", mention(old, #","caption":"look""#)), Case("a mention, previews hidden", mention(comment, #","caption":"look""#)) { $0.previews = false }, Case("a mention in a group", mention(comment, #","caption":"look""#)) { $0.group = true },
            Case("a mention in a request", mention(comment)) { $0.request = true }, Case("a mention, Hide Media", mention(old)) { $0.hidesMedia = true }, Case("a mention from one who is blocked", mention(comment)) { $0.blocked = true },
            Case("a countdown", text("in 10\\nTen minutes", #","countdown":{"duration_s":600,"line":2}"#)), Case("a countdown in a request", text("in 10", #","countdown":{"duration_s":600}"#)) { $0.request = true }, Case("a countdown, hidden", text("in 10", #","countdown":{"duration_s":600}"#)) { $0.marked = true },
            Case("5 more minutes", text("+5", #","countdown_change":{"add_s":300,"target":"\#(target)"}"#)) { $0.reply = "ana" }, Case("called off", text("off", #","countdown_change":{"cancel":true,"target":"\#(target)"}"#)) { $0.reply = "ana" }, Case("called off, no reply to it", text("off", #","countdown_change":{"cancel":true,"target":"\#(target)"}"#)),
            Case("a mention with a range", text("hi @Ben Ortiz!", #","mentions":["\#(ben)"],"mention_ranges":[{"a":"\#(ben)","s":3,"l":10}]"#)) { $0.group = true }, Case("a range of a name he has no more", text("hi @ben!", #","mentions":["\#(ben)"],"mention_ranges":[{"a":"\#(ben)","s":3,"l":4}]"#)) { $0.group = true }, Case("ana's own", text("x", #","mentions":["\#(ana)"]"#)) { $0.group = true },
        ]
    }

    private static func trust(_ who: String) throws -> ContactTrust {
        let key = try AccountKey(seed: Contract.testKey("notification account \(who)")), device = try DeviceKey(seed: Contract.testKey("notification device \(who)"))
        return try ContactTrust(firstContact: SignedDeviceList(signing: DeviceListBuilder.first(account: id(who), accountKey: key.publicKey, device: (id("phone of \(who)"), device.publicKey), nowMs: 1), with: key))
    }

    @Test func content() throws {
        typealias S = PlainContractExportNotifications
        let me = S.id("me"), hash = Bytes32(Contract.testKey("notification membership"))!, client = Identifiers.clientID(timestampMs: S.now, randomA: 7, randomB: 7), own = try S.trust("me")
        let ana = try S.trust("ana"), ben = try S.trust("ben")
        var bodies = 0
        let all: [ContractValue] = try S.cases.map { c in
            let chat = S.id(c.group ? "group" : "dm"), sender = c.sender == "nobody's chat" ? "ana" : c.sender
            var contacts = [TrustSnapshot.Contact(ana, handle: "ana", name: "Ana", avatar: nil, blocked: c.blocked), .init(ben, handle: "ben.o", name: "", avatar: "b.jpg", blocked: false)]
            if !c.known { contacts.removeFirst() }
            let members = (c.group ? ["me", "ana", "ben"] : ["me", "ana"]).map { Member(account: S.id($0), role: $0 == "me" || !c.group ? .admin : .member) }
            var conversations = [TrustSnapshot.Conversation(id: chat, kind: c.group ? .group : .dm, name: c.group ? c.groupName : nil, avatar: nil, membershipVersion: 1, membershipHash: hash, members: members, state: c.request ? .request : .accepted, mutedUntil: c.muted, hidesMedia: c.hidesMedia, hiddenMessages: c.marked ? [client] : [])]
            if c.sender == "nobody's chat" { conversations = [] }
            let snapshot = TrustSnapshot(generation: 1, generatedAt: S.now, accountID: me, deviceID: S.id("phone of me"), selfHandle: "ana.me", contacts: contacts, conversations: conversations, selfList: own.head)
            let body = Data(c.body.utf8), h = EnvelopeHeader(envelopeClass: .message, notify: c.notify, conversationID: chat, membershipVersion: 1, membershipHash: hash, senderAccount: S.id(sender), senderDevice: S.id("phone of \(sender)"), recipientAccount: me, recipientDevice: S.id("phone of me"),
                                                             prekeyID: S.id("prekey"), clientID: client, senderTs: S.now, reply: c.reply.map { ReplyTarget(clientID: S.id("target"), senderAccount: S.id($0)) }, bodyLen: UInt32(body.count), bodyHash: Crypto.sha256(body))
            let info = try JSONDecoder().decode(Wire.PushPayload.Info.self, from: Data(#"{"k":"\#(c.k)","r":"x","s":42,"rs":41,"n":\#(c.n),"w":\#(c.w),"f":7}"#.utf8)), parsed = try Body.parse(body)
            bodies += 1
            let plan = NotificationComposer.plan(info: info, presentation: .init(sound: c.sound, passive: c.passive), outcome: .show(OpenedEnvelope(plaintext: EnvelopePlaintext(header: h, headerBytes: h.encoded(), body: body, sig: Data(count: 64), bucket: 512), body: parsed, notify: c.notify)), snapshot: snapshot, nowMs: S.now)
            let route = NotificationComposer.route(for: plan, previewsShown: c.previews)
            let countdown: ContractValue = switch plan.countdown {
            case .countdown(let key, let duration, let ts, _, let seq): ["is": "countdown", "key": .string(key), "duration_s": .int(duration), "sender_ts": .int(ts), "seq": .int(seq)]
            case .change(let key, _, let seq, let off): ["is": off ? "called off" : "5 more minutes", "key": .string(key), "seq": .int(seq)]
            case nil: .null
            }
            return [
                "name": .string(c.name), "body": .string(c.body), "k": .string(c.k), "n": .int(c.n), "w": .int(c.w), "notify": .string("\(c.notify)"), "reply_to": ContractValue(c.reply), "sender": .string(sender), "sender_known": .bool(c.known), "sender_blocked": .bool(c.blocked), "chat": conversations.isEmpty ? "unknown" : c.group ? "group" : "dm",
                "group_name": c.group ? ContractValue(c.groupName) : .null, "request": .bool(c.request), "muted_until": c.muted.map { .int($0) } ?? .null, "hides_media": .bool(c.hidesMedia), "message_hidden": .bool(c.marked), "server_sound": .bool(c.sound), "server_passive": .bool(c.passive), "previews_shown": .bool(c.previews),
                "is": [
                    "generic": .bool(plan == .generic), "title": .string(plan.title), "body": .string(NotificationComposer.shownBody(for: plan, previewsShown: c.previews)), "subtitle": ContractValue(plan.subtitle), "sound": .bool(plan.sound), "passive": .bool(plan.passive), "category": .string(route.category), "route": .array(route.userInfo.sorted { $0.key < $1.key }.map { .string("\($0.key)=\($0.value)") }),
                    "sender_name": ContractValue(plan.sender?.name), "group_others": plan.group.map { .array($0.members.map { .string($0.name) }) } ?? .null, "mentions_me": .bool(plan.mentionsMe), "reply_to_me": .bool(plan.replyToMe), "picture": .bool(plan.picture != nil), "carries_media": .bool(plan.carriesMedia), "made_hiding_media": .bool(plan.madeHidingMedia), "made_hidden": .bool(plan.madeHidden),
                    "is_message": .bool(plan.isMessage), "countdown": countdown, "countdown_words": ContractValue(plan.countdownWords),
                ],
            ]
        }
        try Contract.require(bodies == S.cases.count, "not every case was opened")
        let refs = ["one", "two"].map { S.id($0) }
        try Contract.write("messages/notification-content.json", [
            "_note": "What a row says for a message that was opened and checked (docs/research/messages-notifications.md of iOS, 5 to 8), by the pinned NotificationComposer. notify is the envelope's after the check of a ping. The account is ana.me; Ana is ana; Ben has no name and is ben.o. title, body and subtitle are iOS's English words: those of a string come from the catalog and are compared as such. An empty title is the app's name.",
            "now": .int(S.now), "client_id": .string(client.uuidString), "accounts": .object(["me", "ana", "ben", "target"].map { ($0, .string(S.id($0).uuidString)) }), "conversations": .object(["dm", "group"].map { ($0, .string(S.id($0).uuidString)) }), "membership_hash": ContractValue(hash.raw),
            "body_limit": ContractValue(NotificationChoices.maxBodyScalars), "picture_limit": ContractValue(NotificationChoices.pictureMaxBytes), "cases": .array(all),
            "requests": .array([(nil, "ben.o"), ("", "ben.o"), (" ", "ben.o"), ("Ben", "ben.o"), ("ben.o", "ben.o"), ("\u{202E}Ben", "ben.o")].map { (name: String?, handle: String) in ["name": ContractValue(name), "handle": .string(handle), "is": .string(NotificationChoices.requestBody(name: name, handle: handle))] }),
            "refs": .array(refs.map { ["conversation": .string($0.uuidString), "push_secret": ContractValue(Contract.testKey("notification push secret")), "ref": .string(PushRef.ref(pushSecret: Contract.testKey("notification push secret"), conversation: $0))] }),
        ])
    }

    @Test func unsend() throws {
        typealias S = PlainContractExportNotifications
        let ana = try S.trust("ana"), own = try S.trust("me"), hash = Bytes32(Contract.testKey("notification membership"))!, one = S.id("message one"), two = S.id("message two")
        // Rows on screen, and which of them go.
        let rows: [DeliveredRow] = [.init(identifier: "a", thread: "t1", seq: 5), .init(identifier: "b", thread: "t1", seq: 7), .init(identifier: "c", thread: "t2", seq: 7), .init(identifier: "d", thread: "t1", seq: nil), .init(identifier: "e", thread: "t1", seq: 7), .init(identifier: "f", thread: "t1", seq: 8)]
        let asks: [ContractValue] = [("t1", 7), ("t1", 6), ("t1", 0), ("t2", 7), ("t3", 7), ("t1", .max)].map { (thread: String, seq: UInt64) in
            ["thread": .string(thread), "seq": .int(seq), "unsent": .array(NotificationRows.showing(rows, thread: thread, seq: seq).map { .string($0) }), "read": .array(NotificationRows.read(rows, thread: thread, through: seq).map { .string($0) })]
        }
        // The row made again from the message before.
        var again: [ContractValue] = []
        for (name, text) in [("a text", "before"), ("empty", ""), ("lines", "a\nb"), ("301", String(repeating: "a", count: 301))] {
            for (what, group, hides, hidden, known) in [("dm", false, false, false, true), ("group", true, false, false, true), ("dm that hides media", false, true, false, true), ("dm with a hidden message", false, false, true, true), ("dm of a person nobody knows", false, false, false, false)] {
                let chat = S.id(group ? "group" : "dm"), snapshot = TrustSnapshot(
                    generation: 1, generatedAt: S.now, accountID: S.id("me"), deviceID: S.id("phone of me"), selfHandle: "ana.me", contacts: known ? [.init(ana, handle: "ana", name: "Ana", avatar: nil, blocked: false)] : [],
                    conversations: [.init(id: chat, kind: group ? .group : .dm, name: group ? "Trip" : nil, avatar: nil, membershipVersion: 1, membershipHash: hash, members: [], state: .accepted, mutedUntil: nil, hidesMedia: hides, hasHidden: hidden)], selfList: own.head)
                let body = try Body.parse(Data(#"{"t":"unsend","target":"\#(one.uuidString)","target_seq":9,"previous":{"seq":8,"sender":"\#(S.id("ana").uuidString)","text":\#(String(decoding: try JSONEncoder().encode(text), as: UTF8.self))}}"#.utf8))
                guard case .unsend(_, _, let previous?) = body else { throw Contract.Failure("no previous message") }
                let plan = NotificationComposer.rebuilt(previous: previous, conversation: chat, snapshot: snapshot)
                again.append(["name": .string(name), "text": .string(text), "chat": .string(what), "is": plan.map { ["title": .string($0.title), "body": .string($0.body), "sound": .bool($0.sound), "passive": .bool($0.passive), "seq": $0.shownSeq.map { .int($0) } ?? .null] } ?? .null])
            }
        }
        // A row, and what its chat hides now.
        var hiding: [ContractValue] = []
        for (chat, now) in [("nothing", NotificationRows.Hiding(media: false, marks: [])), ("media", .init(media: true, marks: [])), ("message one", .init(media: false, marks: [one])), ("a message it cannot name", .init(media: false, marks: [], marked: true)), ("media and message one", .init(media: true, marks: [one]))] {
            hiding.append(["chat_hides": .string(chat), "row": .null, "goes": .bool(NotificationRows.reveals(nil, under: now))])
            for (name, id) in [("one", one), ("two", two), ("none", nil)] as [(String, ID16?)] {
                for bits in 0..<16 {
                    let made = NotificationRows.Made(messageID: id, carriesMedia: bits & 1 != 0, hidingMedia: bits & 2 != 0, hidden: bits & 4 != 0, rebuilt: bits & 8 != 0)
                    hiding.append(["chat_hides": .string(chat), "row": ["message": .string(name), "carries_media": .bool(made.carriesMedia), "made_hiding_media": .bool(made.hidingMedia), "made_hidden": .bool(made.hidden), "rebuilt": .bool(made.rebuilt)], "goes": .bool(NotificationRows.reveals(made, under: now))])
                }
            }
        }
        try Contract.write("messages/notification-unsend.json", [
            "_note": "Which rows go, and what one becomes, by the pinned NotificationRows and NotificationComposer. rows and asks: the rows on screen (seq null: it says none), those that go when the message at seq is unsent, and when the chat is read up to it. rebuilt: the row made from the message before the unsent one, null when the row only goes. hiding: whether a row goes because of what its chat hides now; row null is one that says nothing of itself. requests: whether the row of a friend request goes, by who still waits.",
            "rows": .array(rows.map { ["id": .string($0.identifier), "thread": .string($0.thread), "seq": $0.seq.map { .int($0) } ?? .null] }), "asks": .array(asks), "rebuilt": .array(again), "hiding": .array(hiding),
            "requests": .array([(nil, []), (nil, ["b"]), ("a", []), ("a", ["a"]), ("A", ["a"]), ("a", ["b"])].map { (who: String?, waiting: [String]) in ["asker": ContractValue(who), "waiting": .array(waiting.map { .string($0) }), "goes": .bool(NotificationRows.requestAnswered(requester: who, asking: Set(waiting)))] }),
        ])
    }

    @Test func pushes() throws {
        typealias S = PlainContractExportNotifications
        let prekey = S.id("prekey").bytes, enc = Contract.testKey("notification enc"), ct = Data(repeating: 9, count: 272)
        let e = Base64URL.encode(prekey + enc + ct), h = Base64URL.encode(Data(repeating: 3, count: 60)), start = #""r":"x","s":42,"rs":41"#
        let infos: [(String, String)] = [
            ("m with e", #"{"k":"m",\#(start),"n":1,"w":0,"e":"\#(e)"}"#), ("m with f", #"{"k":"m",\#(start),"n":1,"w":0,"f":7}"#), ("m with both", #"{"k":"m",\#(start),"n":1,"w":0,"e":"\#(e)","f":7}"#), ("m with neither", #"{"k":"m",\#(start),"n":1,"w":0}"#), ("m without n", #"{"k":"m",\#(start),"w":0,"f":7}"#), ("m without w", #"{"k":"m",\#(start),"n":1,"f":7}"#),
            ("m with h", #"{"k":"m",\#(start),"n":1,"w":0,"f":7,"h":"\#(h)"}"#), ("p with f", #"{"k":"p",\#(start),"n":2,"w":1,"f":7}"#), ("x with e", #"{"k":"x",\#(start),"e":"\#(e)"}"#), ("x with f", #"{"k":"x",\#(start),"f":7}"#), ("x with neither", #"{"k":"x",\#(start)}"#), ("x with n", #"{"k":"x",\#(start),"n":1,"f":7}"#),
            ("c", #"{"k":"c",\#(start)}"#), ("c with f", #"{"k":"c",\#(start),"f":7}"#), ("c with n", #"{"k":"c",\#(start),"n":1}"#), ("r", #"{"k":"r",\#(start),"h":"\#(h)"}"#), ("r without h", #"{"k":"r",\#(start)}"#), ("r with n", #"{"k":"r",\#(start),"n":1,"h":"\#(h)"}"#), ("r with f", #"{"k":"r",\#(start),"f":7,"h":"\#(h)"}"#),
            ("another kind", #"{"k":"z",\#(start)}"#), ("a member nobody knows", #"{"k":"c",\#(start),"y":1}"#), ("s below zero", #"{"k":"c","r":"x","s":-1,"rs":0}"#), ("s as a text", #"{"k":"c","r":"x","s":"1","rs":0}"#), ("no r", #"{"k":"c","s":1,"rs":0}"#), ("no rs", #"{"k":"c","r":"x","s":1}"#), ("n null", #"{"k":"m",\#(start),"n":null,"w":0,"f":7}"#),
            ("e of 48 bytes", #"{"k":"x",\#(start),"e":"\#(Base64URL.encode(prekey + enc))"}"#), ("e of 49 bytes", #"{"k":"x",\#(start),"e":"\#(Base64URL.encode(prekey + enc + Data([1])))"}"#), ("e that is padded", #"{"k":"x",\#(start),"e":"\#(e)="}"#), ("e that is empty", #"{"k":"x",\#(start),"e":""}"#),
        ]
        try Contract.write("messages/push-more.json", [
            "_note": "The member p of a push (docs/messages-api.md of iOS, 13), read by the pinned Swift. read: whether it is one at all; envelope: the parts of e in hex, 'refused' when it is too short, null when there is no e.",
            "cases": .array(infos.map { name, text in
                guard let info = try? JSONDecoder().decode(Wire.PushPayload.Info.self, from: Data(text.utf8)) else { return ["name": .string(name), "p": .string(text), "read": false] }
                let envelope: ContractValue
                do { envelope = try info.envelope().map { ["prekey_id": ContractValue($0.prekeyID.bytes), "enc": ContractValue($0.sealed.enc.raw), "ct": ContractValue($0.sealed.ct)] } ?? .null } catch { envelope = "refused" }
                return ["name": .string(name), "p": .string(text), "read": true, "kind": .string("\(info.k)"), "envelope": envelope]
            }),
        ])
    }
}
