// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import Foundation
@testable import Messages
@testable import MessagesCore
@testable import PlainShared
import Testing

/// `messages/countdown-reminder.json` and `messages/countdown-card.json`: what a countdown does on a phone, by the pinned decision core
/// (CountdownEffects.swift) and the card's own record (PlainShared's CountdownActivity.swift).
@Suite struct PlainContractExportCountdownPhone {
    private typealias S = PlainContractExportCountdownPhone
    private static let me = "acctA", now: UInt64 = 1_798_365_471_000, wall: UInt64 = 1_798_365_468_000, end: UInt64 = now + 600_000, cfg = CountdownEffectsConfig.default
    private static let sender = ID16(Contract.testID("countdown sender"))!.uuidString.lowercased()

    private struct Case {
        var name: String, input: CountdownKeyInput, ctx: CountdownPhoneContext, inBudget = true, liveElsewhere = 0
    }

    private static func fold(_ key: String = "k1", end: UInt64 = S.end, state: CountdownFoldSnapshot.State = .running, held: Bool = true, answer: CountdownAnswer? = .going, suppressed: Bool = false) -> CountdownFoldSnapshot {
        CountdownFoldSnapshot(key: key, conversationID: "c1", messageID: "m-" + key, thread: "t1", title: "Ana", senderName: "Ana", senderAccountID: S.sender, isGroup: false, label: "I'm on", seq: 7, startServerMs: S.now - 60_000, endServerMs: end, state: state, held: held, void: false, member: true, deleted: false, isMine: false, provisional: false, senderLeft: false, goingNames: ["Leo"], isHidden: false, isMuted: false, senderBlocked: false, historyIncomplete: false, orderState: .synthetic(held: held, state: state, endServerMs: end, answer: answer, suppressed: suppressed))
    }

    private static func context() -> CountdownPhoneContext {
        CountdownPhoneContext(signedInAccountTag: me, signOutOpenForAccountTag: nil, serverNowMs: now, wallNowMs: wall, bootSession: 1, isForeground: true, unlocked: true, notifAuth: true, laAuth: true, showPreviewsAlways: true, startRefused: false, readLc: 0, fullReadLc: 0, nextLc: 1, openConversationID: nil)
    }

    private static func one(_ name: String, _ f: CountdownFoldSnapshot? = fold(), inBudget: Bool = true, live: Int = 0, _ change: (inout CountdownKeyInput, inout CountdownPhoneContext) -> Void = { _, _ in }) -> Case {
        var input = CountdownKeyInput(key: "k1", fold: f), ctx = context()
        change(&input, &ctx)
        return Case(name: name, input: input, ctx: ctx, inBudget: inBudget, liveElsewhere: live)
    }

    /// A request as iOS holds it for `end`, its fire moment on this phone's clock.
    private static func request(end: UInt64 = S.end, off: Int64 = 0, tag: String? = me, redacted: Bool = false, title: String = "Ana", subtitle: String = CountdownWords.now, body: String = "I'm on") -> CountdownRequestSnapshot {
        CountdownRequestSnapshot(id: tag.map { CountdownEffects.reminderID(accountTag: $0, key: "k1") } ?? "countdown.k1", key: "k1", accountTag: tag, fireWallMs: UInt64(Int64(end - (now - wall)) + off), endServerMs: end, redacted: redacted, dueOpen: false, title: title, subtitle: subtitle, body: body)
    }

    private static func row(end: UInt64 = S.end, tag: String? = me, words: CountdownWordsVisibility = .full, body: String = "I'm on") -> CountdownDeliveredRowSnapshot {
        CountdownDeliveredRowSnapshot(id: tag.map { CountdownEffects.reminderID(accountTag: $0, key: "k1") } ?? "countdown.k1", key: "k1", accountTag: tag, words: words, endServerMs: end, body: body)
    }

    private static func card(_ id: String = "card-1", key: String = "k1", tag: String? = me, pushed: Bool = false, end: UInt64 = S.end, zero: Bool = false) -> CountdownCardSnapshot {
        CountdownCardSnapshot(id: id, key: key, accountTag: tag, isPushed: pushed, content: CountdownCardContent(endServerMs: end, zero: zero, stamp: 1_798_365_400), appliedStamp: 1_798_365_400, staleWallMs: end - (now - wall))
    }

    // MARK: Values as JSON

    private static func number(_ v: Int64) -> ContractValue { v < 0 ? .string("\(v)") : .int(UInt64(v)) }
    private static func number(_ v: UInt64?) -> ContractValue { v.map { .int($0) } ?? .null }
    private static func words(_ v: CountdownWordsVisibility) -> ContractValue { .string("\(v)") }

    private static func json(_ f: CountdownFoldSnapshot) -> ContractValue {
        var all: [(String, ContractValue)] = [("held", .bool(f.held)), ("state", .string("\(f.state)")), ("start", .int(f.startServerMs)), ("end", .int(f.endServerMs)), ("title", .string(f.title)), ("sender", .string(f.senderName)), ("group", .bool(f.isGroup)), ("label", .string(f.label)), ("short_label", ContractValue(f.shortLabel))]
        all.append(contentsOf: [("mine", .bool(f.isMine)), ("provisional", .bool(f.provisional)), ("sender_left", .bool(f.senderLeft)), ("going", ContractValue(f.goingNames)), ("hidden", .bool(f.isHidden)), ("muted", .bool(f.isMuted)), ("sender_blocked", .bool(f.senderBlocked)), ("void", .bool(f.void)), ("member", .bool(f.member)), ("deleted", .bool(f.deleted)), ("history_incomplete", .bool(f.historyIncomplete))])
        all.append(contentsOf: [("answer", ContractValue(CountdownEffects.resolvedEffectiveAnswer(f)?.rawValue)), ("left_or_blocked_since", .bool(!CountdownEffects.resolvedLifted(f))), ("replaced_by", ContractValue(f.replacedByKey)), ("photo", ContractValue(f.senderPhoto?.id))])
        return .object(all)
    }

    private static func json(_ c: CountdownPhoneContext) -> ContractValue {
        ["signed_in": ContractValue(c.signedInAccountTag), "signing_out": ContractValue(c.signOutOpenForAccountTag), "server_now": number(c.serverNowMs), "wall_now": .int(c.wallNowMs), "foreground": .bool(c.isForeground), "unlocked": .bool(c.unlocked), "notifications_allowed": .bool(c.notifAuth), "cards_allowed": .bool(c.laAuth), "previews_always": .bool(c.showPreviewsAlways), "previews_when_unlocked": .bool(c.showPreviewsWhenUnlocked), "start_refused": .bool(c.startRefused), "full_read": number(c.fullReadLc), "open_chat": ContractValue(c.openConversationID)]
    }

    private static func json(_ r: CountdownRequestSnapshot?) -> ContractValue {
        guard let r else { return .null }
        return ["id": .string(r.id), "account": ContractValue(r.accountTag), "fires_at_wall": .int(r.fireWallMs), "end": .int(r.endServerMs), "redacted": .bool(r.redacted), "title": .string(r.title), "subtitle": .string(r.subtitle), "body": .string(r.body)]
    }

    private static func json(_ l: CountdownLocalState) -> ContractValue {
        var state = "\(l.rem)"
        if case .arming = l.rem { state = "arming" }
        if case .removing = l.rem { state = "removing" }
        return ["reminder": .string(state), "stopped": .bool(l.stopMark), "removed_by_push": .bool(l.nseMark), "chat_opened": .bool(l.chatOpened), "row_answered_nothing": .bool(l.rowAnsweredNothing), "card_gone_this_boot": .bool(l.goneBoot == 1), "verified_cards": ContractValue(l.verifiedCardIDs)]
    }

    private static func json(_ c: CountdownCardSnapshot) -> ContractValue {
        ["id": .string(c.id), "key": .string(c.key), "account": ContractValue(c.accountTag), "pushed": .bool(c.isPushed), "end": .int(c.content.endServerMs), "zero": .bool(c.content.zero), "stale_at_wall": number(c.staleWallMs)]
    }

    private static func json(_ r: CountdownRecordContent?) -> ContractValue {
        guard let r else { return .null }
        var all: [(String, ContractValue)] = [("rev", ContractValue(r.rev)), ("account", .string(r.accountTag)), ("key", .string(r.key)), ("words", words(r.words)), ("label", ContractValue(r.label)), ("short_label", ContractValue(r.shortLabel)), ("sender", ContractValue(r.senderName)), ("start", .int(r.startServerMs)), ("answer", ContractValue(r.selection?.rawValue)), ("buttons", .bool(r.buttons))]
        all.append(contentsOf: [("server_minus_wall", number(r.serverMinusWallMs)), ("going", ContractValue(r.goingNames)), ("mine", .bool(r.isMine)), ("shown_end", number(r.shownEndServerMs)), ("over", number(r.overServerMs)), ("sender_id", ContractValue(r.senderID))])
        if let f = r.face {
            all.append(("face", ["photo": ContractValue(f.photo?.id), "initial": .string(f.initial), "wash": ContractValue(f.wash), "group": ContractValue(f.group), "only_while_unlocked": .bool(f.sensitive)]))
        } else {
            all.append(("face", .null))
        }
        return .object(all)
    }

    private static func json(_ p: CountdownReminderPayload?) -> ContractValue {
        guard let p else { return .null }
        return ["id": .string(p.id), "fires_at": .int(p.fireServerMs), "in_seconds": .string("\(p.intervalSeconds)"), "end": .int(p.endServerMs), "redacted": .bool(p.redacted), "title": .string(p.title), "subtitle": .string(p.subtitle), "body": .string(p.body), "thread": ContractValue(p.thread)]
    }

    private static func json(_ w: CountdownWork?) -> ContractValue {
        guard let w else { return .null }
        switch w {
        case .now(let a): return ["do": "remove at once", "why": .string("\(a.why)"), "request": .bool(a.request), "row": .bool(a.row)]
        case .writeRecord(_, let content): return ["do": "write the record", "record": json(content)]
        case .deleteRecord: return ["do": "delete the record"]
        case .begin(let op, let rule):
            switch op {
            case .remAdd(let p): return ["do": "add", "rule": .string(rule), "reminder": json(p)]
            case .remRemove(_, let id, _, _, let delivered, let then): return ["do": then == nil ? "remove" : "replace", "rule": .string(rule), "id": .string(id), "row_too": .bool(delivered), "reminder": json(then)]
            case .rowRemove(_, let id): return ["do": "remove the row", "rule": .string(rule), "id": .string(id)]
            case .cardEnd(_, let id, _): return ["do": "end the card", "rule": .string(rule), "id": .string(id)]
            case .cardStart(_, let end, let stale, let stamp): return ["do": "start a card", "rule": .string(rule), "end": .int(end), "stale_at_wall": .int(stale), "stamp": number(stamp)]
            case .cardRedraw(_, let id, let content, let stamp, let stale): return ["do": "draw the card again", "rule": .string(rule), "id": .string(id), "end": .int(content.endServerMs), "zero": .bool(content.zero), "stamp": number(stamp), "stale_at_wall": .int(stale)]
            case .cardRetarget(_, let from, let id): return ["do": "move the card here", "rule": .string(rule), "from": .string(from), "id": .string(id)]
            }
        }
    }

    // MARK: The reminder

    private static func reminders() -> [Case] {
        let hour: UInt64 = 3_600_000
        var out: [Case] = [
            one("In"), one("Late", fold(answer: .late)), one("Can't", fold(answer: .out)), one("no answer", fold(answer: nil)), one("the sender's own", fold(answer: nil)) { i, _ in i.fold!.isMine = true }, one("the sender's own, not taken by the server yet", fold(answer: nil)) { i, _ in i.fold!.isMine = true; i.fold!.provisional = true },
            one("the sender's own, nobody in", fold(answer: nil)) { i, _ in i.fold!.isMine = true; i.fold!.goingNames = [] }, one("the sender's own, many in", fold(answer: nil)) { i, _ in i.fold!.isMine = true; i.fold!.goingNames = ["Leo", "Mia", "Tom", "Zoe"] }, one("the sender's own, the sender left", fold(answer: nil)) { i, _ in i.fold!.isMine = true; i.fold!.senderLeft = true },
            one("in a group") { i, _ in i.fold!.isGroup = true; i.fold!.title = "Game night" }, one("not held", fold(held: false)), one("nothing known", nil), one("cancelled", fold(state: .cancelled)), one("replaced", fold(state: .replaced)), one("unsent", fold(state: .unsent)),
            one("5 seconds left", fold(end: now + 5_000)), one("under 5 seconds left", fold(end: now + 4_999)), one("an hour left", fold(end: now + hour)), one("at the end", fold(end: now)), one("no clock yet") { _, c in c.serverNowMs = nil }, one("notifications off") { _, c in c.notifAuth = false }, one("signed out") { _, c in c.signedInAccountTag = nil }, one("signing out") { _, c in c.signOutOpenForAccountTag = me },
            one("left the group") { i, _ in i.fold!.member = false }, one("sender blocked") { i, _ in i.fold!.senderBlocked = true }, one("message deleted") { i, _ in i.fold!.deleted = true }, one("void") { i, _ in i.fold!.void = true }, one("a gap in the history") { i, _ in i.fold!.historyIncomplete = true }, one("answered before leaving or blocking", fold(suppressed: true)), one("the chat was deleted") { i, _ in i.conversationDeleted = true },
            one("muted") { i, _ in i.fold!.isMuted = true }, one("a hidden message") { i, _ in i.fold!.isHidden = true }, one("previews only when unlocked") { _, c in c.showPreviewsAlways = false; c.showPreviewsWhenUnlocked = true }, one("previews never") { _, c in c.showPreviewsAlways = false }, one("previews never, a group") { i, c in i.fold!.isGroup = true; i.fold!.title = "Game night"; c.showPreviewsAlways = false }, one("previews never, the sender's own", fold(answer: nil)) { i, c in i.fold!.isMine = true; c.showPreviewsAlways = false },
            one("stopped by Can't on this phone") { i, _ in i.local.stopMark = true }, one("removed by a push") { i, _ in i.local.nseMark = true }, one("rang already") { i, _ in i.local.rem = .consumed }, one("over the budget", inBudget: false),
        ]
        // One is set already.
        func set(_ name: String, _ f: CountdownFoldSnapshot? = fold(), _ r: CountdownRequestSnapshot = request(), inBudget: Bool = true, _ change: (inout CountdownKeyInput, inout CountdownPhoneContext) -> Void = { _, _ in }) {
            out.append(one("set, " + name, f, inBudget: inBudget) { i, c in i.pendingRequest = r; i.local.rem = .armed; change(&i, &c) })
        }
        set("nothing changed"); set("fires 2 seconds off", fold(), request(off: 2_000)); set("fires more than 2 seconds off", fold(), request(off: 2_001)); set("5 minutes more", fold(end: end + 300_000)); set("words changed") { i, _ in i.fold!.label = "I'm on now" }; set("the title changed") { i, _ in i.fold!.title = "Anna" }
        set("hidden since") { i, _ in i.fold!.isHidden = true }; set("previews never since") { _, c in c.showPreviewsAlways = false }; set("previews never and due", fold(end: now + 1_500), request(end: now + 1_500)) { _, c in c.showPreviewsAlways = false }; set("Can't", fold(answer: .out)); set("no answer any more", fold(answer: nil)); set("cancelled", fold(state: .cancelled)); set("replaced", fold(state: .replaced)); set("unsent", fold(state: .unsent)); set("not held any more", fold(held: false)); set("nothing known", nil)
        set("signed out") { _, c in c.signedInAccountTag = nil }; set("signing out") { _, c in c.signOutOpenForAccountTag = me }; set("another account's", fold(), request(tag: "acctB")); set("of a version without the account", fold(), request(tag: nil)); set("no clock yet") { _, c in c.serverNowMs = nil }; set("no clock yet and hidden") { i, c in c.serverNowMs = nil; i.fold!.isHidden = true }; set("over the budget", inBudget: false); set("over the budget but due", fold(end: now + 1_500), request(end: now + 1_500), inBudget: false)
        set("late, fires in a minute", fold(end: now - 10_000), request(end: now - 10_000, off: 70_000)); set("late, fires at once", fold(end: now - 10_000), request(end: now - 10_000, off: 11_000)); set("late, a second before the grace ends", fold(end: now - 59_000), request(end: now - 59_000, off: 90_000)); set("a minute late", fold(end: now - 60_000), request(end: now - 60_000, off: 90_000)); set("notifications off since") { _, c in c.notifAuth = false }; set("stopped on this phone") { i, _ in i.local.stopMark = true }
        // It rang: its row is in the notification list.
        func rang(_ name: String, _ f: CountdownFoldSnapshot? = fold(end: now - 5_000), _ r: CountdownDeliveredRowSnapshot = row(end: now - 5_000), _ change: (inout CountdownKeyInput, inout CountdownPhoneContext) -> Void = { _, _ in }) {
            out.append(one("rang, " + name, f) { i, c in i.deliveredRow = r; i.local.rem = .consumed; change(&i, &c) })
        }
        rang("nothing since"); rang("the chat is open") { _, c in c.openConversationID = "c1" }; rang("the chat was opened") { i, _ in i.local.chatOpened = true }; rang("another chat is open") { _, c in c.openConversationID = "c2" }; rang("the words changed") { i, _ in i.fold!.label = "I'm on now" }; rang("hidden since") { i, _ in i.fold!.isHidden = true }; rang("hidden since, a row without words", fold(end: now - 5_000), row(end: now - 5_000, words: .redacted)) { i, _ in i.fold!.isHidden = true }
        rang("Can't", fold(end: now - 5_000, answer: .out)); rang("5 minutes more", fold(end: now + 295_000)); rang("15 minutes ago", fold(end: now - 900_000), row(end: now - 900_000)); rang("a moment under 15 minutes ago", fold(end: now - 899_999), row(end: now - 899_999)); rang("another account's row", fold(end: now - 5_000), row(end: now - 5_000, tag: "acctB")); rang("cancelled", fold(end: now - 5_000, state: .cancelled))
        return out
    }

    @Test func reminder() throws {
        let cases: [ContractValue] = S.reminders().map { c in
            let d = CountdownEffects.desired(c.input, c.ctx, totalLiveCards: 0, S.cfg, cards: false, inReminderBudget: c.inBudget)
            let wanted: ContractValue = switch d.request {
            case .none(let why, let atOnce): ["reminder": "none", "why": .string("\(why)"), "at_once": .bool(atOnce)]
            case .ring(let redacted, let late): ["reminder": "ring", "redacted": .bool(redacted), "late": .bool(late)]
            case .unknown(let redacted): ["reminder": "wait for the clock", "redacted": .bool(redacted)]
            }
            let row: ContractValue = c.input.deliveredRow.map { ["id": .string($0.id), "account": ContractValue($0.accountTag), "words": S.words($0.words), "end": .int($0.endServerMs), "body": .string($0.body)] } ?? .null
            let step = CountdownEffects.reminderStep(c.input, d, c.ctx, S.cfg, inReminderBudget: c.inBudget), now = CountdownEffects.owedAtOnce(c.input, c.ctx, S.cfg, reach: .pending)
            return ["name": .string(c.name), "countdown": c.input.fold.map { S.json($0) } ?? .null, "phone": S.json(c.ctx), "here": S.json(c.input.local), "chat_deleted": .bool(c.input.conversationDeleted), "in_budget": .bool(c.inBudget), "set": S.json(c.input.pendingRequest), "row": row, "wanted": wanted, "step": S.json(step), "at_once": S.json(now.map { .now($0) })]
        }
        // Who is armed when more ask than fit.
        let many: [CountdownKeyInput] = (0..<25).map { n in
            let key = String(format: "k%02d", (n * 7) % 25), end = S.now + 60_000 * UInt64(1 + n / 2)
            var i = CountdownKeyInput(key: key, fold: S.fold(key, end: end))
            if n == 24 { i.pendingRequest = CountdownRequestSnapshot(id: CountdownEffects.reminderID(accountTag: S.me, key: key), key: key, accountTag: S.me, fireWallMs: S.wall + 1_000, endServerMs: end) }
            if n == 3 { i = CountdownKeyInput(key: key, fold: S.fold(key, end: end, answer: .out)) }
            return i
        }
        let armed = CountdownEffects.reminderBudgetAllowedKeys(many, S.context(), S.cfg)
        try Contract.require(armed.count == S.cfg.reminderBudget, "the budget is not full")
        let ids = ["countdown.acctA.k1", "countdown.k1", "countdown.", "countdown.a.b.c", "countdown..k1", "countdown.a.", "other.k1", ""]
        try Contract.write("messages/countdown-reminder.json", [
            "_note": "Who gets a countdown's reminder, when, with which words, and what takes it away, by the pinned decision core. A pass does one step at a time: step is the next one of the serial pass, at_once what a running app does first, without waiting for it. Times are server ms; *_wall is this phone's clock. set: the reminder that the system holds; row: the one that rang and is still in the list. rule names are iOS's own, for reading only. A negative number is a string.",
            "account": .string(S.me), "key": "k1", "chat": "c1", "sender_id": .string(S.sender),
            "bounds": ["least_lead_ms": .int(S.cfg.minLeadReminderMs), "late_grace_ms": .int(S.cfg.lateReminderGraceMs), "due_window_ms": .int(S.cfg.dueWindowMs), "settle_after_ms": .int(S.cfg.settleAfterMs), "late_step_ms": .int(S.cfg.lateGraceStepMs), "most_reminders": ContractValue(S.cfg.reminderBudget)],
            "cases": .array(cases),
            "many": ["_note": "25 countdowns, answered In but for the one with Can't; one has a reminder that fires within the due window. armed: those that may hold a reminder.", "countdowns": .array(many.map { ["key": .string($0.key), "end": .int($0.fold!.endServerMs), "answer": ContractValue(CountdownEffects.resolvedEffectiveAnswer($0.fold!)?.rawValue), "fires_at_wall": S.number($0.pendingRequest?.fireWallMs)] }), "armed": ContractValue(armed.sorted())],
            "ids": .array(ids.map { id in CountdownEffects.parseReminderID(id).map { ["id": .string(id), "account": ContractValue($0.accountTag), "key": .string($0.key)] } ?? ["id": .string(id), "key": .null] }),
        ])
    }

    // MARK: The card

    private static func cards() -> [Case] {
        var out: [Case] = [
            one("In"), one("Late", fold(answer: .late)), one("Can't", fold(answer: .out)), one("no answer", fold(answer: nil)), one("the sender's own", fold(answer: nil)) { i, _ in i.fold!.isMine = true }, one("the sender's own, not taken by the server yet", fold(answer: nil)) { i, _ in i.fold!.isMine = true; i.fold!.provisional = true },
            one("30 seconds left", fold(end: now + 30_000)), one("under 30 seconds left", fold(end: now + 29_999)), one("in the background") { _, c in c.isForeground = false }, one("cards off") { _, c in c.laAuth = false }, one("iOS refused one") { _, c in c.startRefused = true }, one("two cards on the phone", live: 2), one("one card on the phone", live: 1), one("no clock yet") { _, c in c.serverNowMs = nil }, one("the person took the card away") { i, _ in i.local.goneBoot = 1 }, one("left the chat") { i, _ in i.conversationLeft = true },
        ]
        func live(_ name: String, _ f: CountdownFoldSnapshot? = fold(), _ cards: [CountdownCardSnapshot] = [card()], record: Bool = true, _ change: (inout CountdownKeyInput, inout CountdownPhoneContext) -> Void = { _, _ in }) {
            out.append(one("live, " + name, f, live: cards.count) { i, c in
                i.liveCards = cards
                i.local.verifiedCardIDs = cards.filter { !$0.isPushed }.map(\.id)
                if record, i.fold != nil {
                    i.record = CountdownEffects.recordContent(i, c, rev: 1)
                    for n in i.liveCards.indices { i.liveCards[n].drawn = CountdownEffects.renderCard(record: i.record, unlocked: true, wallNowMs: c.wallNowMs, staleWallMs: i.liveCards[n].staleWallMs) }
                }
                change(&i, &c)
            })
        }
        let pushed = card("push-1", pushed: true)
        live("nothing changed"); live("no record yet", record: false); live("5 minutes more", fold(end: end + 300_000)); live("at the end", fold(end: now), [card(end: now)]); live("a moment under 15 minutes past the end", fold(end: now - 899_999), [card(end: now - 899_999, zero: true)]); live("15 minutes past the end", fold(end: now - 900_000), [card(end: now - 900_000, zero: true)])
        live("Can't", fold(answer: .out)); live("no answer any more", fold(answer: nil)); live("cancelled", fold(state: .cancelled)); live("unsent", fold(state: .unsent)); live("Can't on this phone") { i, _ in i.local.stopMark = true }; live("signed out") { _, c in c.signedInAccountTag = nil }; live("another account's card", fold(), [card(tag: "acctB")]); live("not verified") { i, _ in i.local.verifiedCardIDs = [] }; live("two of ours", fold(), [card(), card("card-2")])
        live("pushed, no answer", fold(answer: nil), [pushed]); live("pushed, no answer, muted", fold(answer: nil), [pushed]) { i, _ in i.fold!.isMuted = true }; live("pushed and ours", fold(), [card(), pushed]); live("two pushed", fold(), [pushed, card("push-2", pushed: true)]); live("pushed with another end", fold(end: end + 300_000), [pushed]); live("pushed, the message is not here yet", nil, [pushed]) { i, _ in i.local.seenLcByCardID = ["push-1": 3] }; live("pushed, everything is read and the message is not here", nil, [pushed]) { i, c in i.local.seenLcByCardID = ["push-1": 3]; c.fullReadLc = 3 }; live("pushed, sender blocked", nil, [pushed]) { i, _ in i.senderBlocked = true }
        live("the words changed") { i, _ in i.fold!.label = "I'm on now" }; live("previews never since") { _, c in c.showPreviewsAlways = false }; live("hidden since") { i, _ in i.fold!.isHidden = true }; live("the clock moved 3 seconds") { _, c in c.wallNowMs -= 3_000 }; live("the clock moved 2 seconds") { _, c in c.wallNowMs -= 2_000 }; live("replaced, its card waits for the next one", fold(state: .replaced)) { i, _ in i.fold!.replacedByKey = "k2"; i.handoffCardID = "card-1"; i.recordFold = fold("k2", end: end + 60_000) }
        out.append(one("takes the card of the one it replaced") { i, _ in i.inheritedCard = card("card-0", key: "k0"); i.record = CountdownEffects.recordContent(i, context(), rev: 1) }); out.append(one("the card is gone, its record is left") { i, c in i.record = CountdownEffects.recordContent(i, c, rev: 1); i.local.goneBoot = 1 })
        // What happened to the sender, the message or this person, before there is a card, with one of ours, and with one the server started.
        let since: [(String, CountdownFoldSnapshot, (inout CountdownKeyInput) -> Void)] = [
            ("the sender left", fold(), { $0.fold!.senderLeft = true }), ("the sender left, no answer", fold(answer: nil), { $0.fold!.senderLeft = true }), ("the sender's own, the sender left", fold(answer: nil), { $0.fold!.isMine = true; $0.fold!.senderLeft = true }),
            ("the sender is blocked", fold(), { $0.fold!.senderBlocked = true; $0.senderBlocked = true }), ("the sender is blocked, by the message alone", fold(), { $0.fold!.senderBlocked = true }), ("the sender is blocked, by the push alone", fold(), { $0.senderBlocked = true }), ("the sender is blocked, no answer", fold(answer: nil), { $0.fold!.senderBlocked = true; $0.senderBlocked = true }),
            ("void", fold(), { $0.fold!.void = true }), ("void, no answer", fold(answer: nil), { $0.fold!.void = true }), ("the sender's own, void", fold(answer: nil), { $0.fold!.isMine = true; $0.fold!.void = true }),
            ("not a member any more", fold(), { $0.fold!.member = false }), ("the message is deleted", fold(), { $0.fold!.deleted = true }), ("a gap in the history", fold(), { $0.fold!.historyIncomplete = true }), ("answered before leaving or blocking", fold(suppressed: true), { _ in }),
        ]
        for (name, f, happen) in since {
            out.append(one(name, f) { i, _ in happen(&i) })
            live(name, f) { i, _ in happen(&i) }
            live("pushed, " + name, f, [pushed]) { i, _ in happen(&i) }
        }
        return out
    }

    /// What the card is told, by who sent it, where, and what may be shown.
    private static func faces() -> [Case] {
        let long = "Meet at the north gate by the old clock tower in ten minutes please"
        return [
            one("always"), one("when unlocked") { _, c in c.showPreviewsAlways = false; c.showPreviewsWhenUnlocked = true }, one("never") { _, c in c.showPreviewsAlways = false }, one("a hidden message") { i, _ in i.fold!.isHidden = true }, one("a group") { i, _ in i.fold!.isGroup = true; i.fold!.title = "Game night" }, one("a group without a name of its own") { i, _ in i.fold!.isGroup = true }, one("a group, never") { i, c in i.fold!.isGroup = true; i.fold!.title = "Game night"; c.showPreviewsAlways = false },
            one("with a photo") { i, _ in i.fold!.senderPhoto = CountdownPhotoRef(id: String(repeating: "ab", count: 32), source: "/not/recorded") }, one("long words") { i, _ in i.fold!.label = long; i.fold!.shortLabel = CountdownCardLabel.truncate(long) }, one("long words, never") { i, c in i.fold!.label = long; i.fold!.shortLabel = CountdownCardLabel.truncate(long); c.showPreviewsAlways = false }, one("the sender's own", fold(answer: nil)) { i, _ in i.fold!.isMine = true }, one("no name") { i, _ in i.fold!.senderName = "" }, one("a name with an accent") { i, _ in i.fold!.senderName = "\u{E9}lodie" }, one("no answer", fold(answer: nil)), one("Can't", fold(answer: .out)), one("ended", fold(end: now)), one("cancelled", fold(state: .cancelled)), one("no clock yet") { _, c in c.serverNowMs = nil },
            one("the sender left") { i, _ in i.fold!.senderLeft = true }, one("the sender is blocked") { i, _ in i.fold!.senderBlocked = true; i.senderBlocked = true }, one("void") { i, _ in i.fold!.void = true }, one("the sender's own, void", fold(answer: nil)) { i, _ in i.fold!.isMine = true; i.fold!.void = true },
        ]
    }

    @Test func card() throws {
        let steps: [ContractValue] = S.cards().map { c in
            let d = CountdownEffects.desired(c.input, c.ctx, totalLiveCards: c.liveElsewhere, S.cfg)
            let wanted: ContractValue = ["start": .bool(d.start), "record": .bool(d.needRecord), "take_over": ContractValue(d.retarget?.id), "ends": .array(d.ends.map { ["id": .string($0.id), "rule": .string($0.rule)] })]
            var all: [(String, ContractValue)] = [("name", .string(c.name)), ("countdown", c.input.fold.map { S.json($0) } ?? .null), ("phone", S.json(c.ctx)), ("here", S.json(c.input.local)), ("cards_on_the_phone", ContractValue(c.liveElsewhere)), ("cards", .array(c.input.liveCards.map { S.json($0) })), ("record", S.json(c.input.record))]
            all.append(contentsOf: [("chat_left", .bool(c.input.conversationLeft)), ("sender_blocked", .bool(c.input.senderBlocked)), ("waits_for", c.input.recordFold.map { S.json($0) } ?? .null), ("handed_on", ContractValue(c.input.handoffCardID)), ("card_of_the_one_before", c.input.inheritedCard.map { S.json($0) } ?? .null)])
            all.append(contentsOf: [("wanted", wanted), ("step", S.json(CountdownEffects.cardStep(c.input, d, c.ctx, S.cfg)))])
            return .object(all)
        }
        let records: [ContractValue] = S.faces().map { c in ["name": .string(c.name), "countdown": S.json(c.input.fold!), "phone": S.json(c.ctx), "record": S.json(CountdownEffects.recordContent(c.input, c.ctx, rev: 1))] }

        // What the card draws from its state and its record, by its own code.
        typealias State = CountdownActivityAttributes.ContentState
        let e = Double(S.end / 1_000), attributes = CountdownActivityAttributes(c: "k1", a: S.me, o: "p"), at = Date(timeIntervalSince1970: Double(S.now / 1_000))
        func record(_ key: String = "k1", offset: Double = 0, end: Double? = nil) -> CountdownActivityRecord { CountdownActivityRecord(key: key, conversationID: "c1", messageID: "m1", label: "I'm on", sender: "Ana", start: e - 660, canAnswer: true, answer: "in", rev: 1, offset: offset, accountTag: S.me, end: end) }
        let drawings: [(String, State, CountdownActivityRecord?, Date)] = [
            ("running", State(e: e, z: 0), record(), at), ("the server's clock is ahead", State(e: e, z: 0), record(offset: 3), at), ("the server's clock is behind", State(e: e, z: 0), record(offset: -3), at), ("Now", State(e: e, z: 1), record(), at.addingTimeInterval(601)), ("the last second of Now", State(e: e, z: 1), record(), at.addingTimeInterval(600 + 899)), ("over", State(e: e, z: 1), record(), at.addingTimeInterval(600 + 900)),
            ("no record, started by the server", State(e: e, z: 0, w: Int64(e) - 660), nil, at), ("no record, a stamp ahead", State(e: e, z: 0, w: Int64(e) - 590), nil, at), ("no record, no stamp", State(e: e, z: 0), nil, at), ("replaced, waits for its move", State(e: e, z: 1), record("k2", end: e + 60), at), ("moved", State(e: e + 60, z: 0, k: "k2"), record("k2", end: e + 60), at),
        ]
        let drawn: [ContractValue] = drawings.map { name, state, r, date in
            let shown = r?.drawnState(state, attributes: attributes) ?? state
            func seconds(_ d: Double) -> ContractValue { .string("\(d)") }
            return ["name": .string(name), "state": ["e": seconds(state.e), "z": ContractValue(state.z ?? 0), "w": state.w.map { S.number($0) } ?? .null, "k": ContractValue(state.k)], "record": r.map { ["key": .string($0.key), "start": seconds($0.start), "offset": seconds($0.offset), "end": $0.end.map(seconds) ?? .null] } ?? .null, "now": seconds(date.timeIntervalSince1970),
                    "shows": .string(state.key(for: attributes)), "end": seconds(shown.e), "zero": .bool(shown.z == 1), "end_wall": seconds(shown.wallEnd(for: r).timeIntervalSince1970), "ring_from": seconds(state.ringStart(for: r, now: date).timeIntervalSince1970), "over": r.map { .bool($0.isOver(state, attributes: attributes, now: date)) } ?? .null]
        }
        let labels = ["I'm on", "", "  I'm on  ", "Meet at the north gate by the old clock tower in ten minutes please", String(repeating: "a", count: 200), "ab " + String(repeating: "c", count: 200), String(repeating: "\u{1F468}\u{200D}\u{1F469}\u{200D}\u{1F467}", count: 60), String(repeating: "e\u{301} ", count: 60), String(repeating: "\u{4F1A}", count: 60)]
        let answers: [String?] = [nil, "", "  North gate, 10 min  ", "\"North gate\"", "\u{201C}\u{2018}North gate\u{2019}\u{201D}", "\u{AB}North gate\u{BB}", "\"\"", "two\nlines", String(repeating: "a", count: CountdownCardLabel.max), String(repeating: "a", count: CountdownCardLabel.max + 1), "the long words"]
        // The cards a phone has room for.
        func room(_ list: [CountdownKeyInput]) -> ContractValue {
            let gone = CountdownEffects.cardRoomEviction(list, S.context(), S.cfg)
            return ["countdowns": .array(list.map { i in ["key": .string(i.key), "end": .int(i.fold!.endServerMs), "cards": .array(i.liveCards.map { S.json($0) })] }), "ends_first": ContractValue(gone?.cardID), "starts": ContractValue(CountdownEffects.cardStartOrder(list, S.context(), S.cfg))]
        }
        func waiting(_ key: String, _ end: UInt64, _ cards: [CountdownCardSnapshot] = []) -> CountdownKeyInput { var i = CountdownKeyInput(key: key, fold: S.fold(key, end: end)); i.liveCards = cards; i.local.verifiedCardIDs = cards.map(\.id); return i }
        let ka = waiting("a", S.end, [S.card("ca", key: "a")]), kb = waiting("b", S.end + 1_000, [S.card("cb", key: "b")]), kc = waiting("c", S.end + 2_000, [S.card("cc", key: "c", pushed: true)]), kd = waiting("d", S.end - 1_000), ke = waiting("e", S.end - 2_000), kf = waiting("f", S.end - 2_000)
        try Contract.write("messages/countdown-card.json", [
            "_note": "A countdown's card, by the pinned decision core and the card's own code. steps: what the phone should have (wanted) and the next step of the serial pass. records: what the card is told, by who sent it and what may be shown; with previews never, and for a hidden message, no words, name or picture. drawings: what the card draws of its state and record (seconds). Times are server ms; *_wall is this phone's clock. rule names are iOS's own, for reading only. A negative number is a string.",
            "account": .string(S.me), "key": "k1", "sender_id": .string(S.sender),
            "bounds": ["least_lead_ms": .int(S.cfg.minLeadCardMs), "settle_after_ms": .int(S.cfg.settleAfterMs), "due_window_ms": .int(S.cfg.dueWindowMs), "most_cards": ContractValue(S.cfg.maxActivities), "handoff_wait_ms": .int(CountdownChoices.handoffWaitMs), "stamp_margin_seconds": S.number(S.cfg.stampMarginSeconds), "label_max": ContractValue(CountdownCardLabel.max)],
            "steps": .array(steps), "records": .array(records), "drawings": .array(drawn),
            "labels": .array(labels.map { ["label": .string($0), "too_long": .bool(CountdownCardLabel.needsShortening($0)), "cut": .string(CountdownCardLabel.truncate($0))] }), "short_answers": .array(answers.map { ["label": "the long words", "answer": ContractValue($0), "kept": ContractValue(CountdownCardLabel.validated($0, for: "the long words"))] }),
            "room": .array([room([ka, kb, kc]), room([ka, kc, kd]), room([ka, kd, ke, kf]), room([kd, ke, kf]), room([ka])]),
            "washes": .array(["", "x", S.sender, S.sender.uppercased(), ID16(Contract.testID("countdown wash 1"))!.uuidString, ID16(Contract.testID("countdown wash 2"))!.uuidString, ID16(Contract.testID("countdown wash 3"))!.uuidString].map { ["account": .string($0), "wash": ContractValue(CountdownCardFace.wash(forAccount: $0))] }),
        ])
    }
}
