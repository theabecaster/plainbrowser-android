// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
@testable import FeatureUI
import Foundation
import Testing

/// `messages/timeline.json`: the rows a thread's messages make, by the pinned ChatTimeline.
@Suite struct PlainContractExportTimeline {
    /// One message: who ("me", or a person), seconds after the list's start, and what differs from a text that arrived.
    private struct M {
        var who: String, at: Int, kind = ChatMessage.Kind.message, delivery: ChatDelivery?, media: [ChatMedia.State] = [], file = false, covered = false, missing: [String] = [], byline: ChatTeamMark.Byline?
        init(_ who: String, _ at: Int, _ delivery: ChatDelivery? = nil, _ set: (inout M) -> Void = { _ in }) { self.who = who; self.at = at; self.delivery = delivery; set(&self) }
    }
    /// A list, and what the screen says about it. `start` is the day before now and the time of day; now is 15:00.
    private struct List {
        var name: String, messages: [M], group = false, daysAgo = 0, hour = 9, retrying: Set<Int> = [], failedAgain: Set<Int> = [], takesRetries = true, uploadAhead = false, keepsRow: Set<Int> = [], waited: Set<Int> = []
        init(_ name: String, _ messages: [M], _ set: (inout List) -> Void = { _ in }) { self.name = name; self.messages = messages; set(&self) }
    }

    private static let gap = Int(FixedChoices.messagesGroupingSeconds), pause = Int(FixedChoices.messagesTimeBreakSeconds)

    private static var lists: [List] {
        let day = 86_400
        func notice(_ m: inout M) { m.kind = .notice }
        func key(_ m: inout M) { m.kind = .keyChange }
        func waiting(_ m: inout M) { m.kind = .waiting }
        return [
            List("none", []), List("one", [M("ana", 0)]), List("a run, up to the gap", [M("ana", 0), M("ana", gap - 1), M("ana", 2 * gap - 1), M("ana", 2 * gap)]) { $0.group = true }, List("two people", [M("ana", 0), M("ben", 1), M("ben", 2), M("ana", 3)]) { $0.group = true }, List("two people, in a chat of two", [M("ana", 0), M("ana", 1), M("me", 2, .delivered), M("ana", 3)]),
            List("a pause, one second short of it, and one of it", [M("ana", 0), M("ana", pause - 1), M("ana", 2 * pause - 1)]) { $0.group = true }, List("over midnight", [M("ana", 0), M("ana", 1)]) { $0.group = true; $0.daysAgo = 1; $0.hour = 24 }, List("a message from before the one above it", [M("ana", 100), M("ana", 0)]) { $0.group = true },
            List("days", [0, 1, 2, 3, 5, 6, 7, 8].map { M("ana", $0 * day) }) { $0.daysAgo = 8 }, List("last year and this", [M("ana", 0), M("ana", 200 * day), M("ana", 330 * day)]) { $0.daysAgo = 400 }, List("tomorrow", [M("ana", 0)]) { $0.daysAgo = -1 },
            List("a line of the chat between", [M("ana", 0), M("ana", 1, nil, notice), M("ana", 2)]) { $0.group = true }, List("a changed key between", [M("ana", 0), M("ana", 1, nil, key), M("ana", 2)]) { $0.group = true }, List("one that waits for a key", [M("ana", 0), M("ana", 1, nil, waiting), M("ana", 2)]) { $0.group = true },
            List("only the last says how far it is", [M("me", 0, .read), M("me", 1, .delivered), M("me", 2, .sent)]), List("the last of mine is above another's", [M("me", 0, .read), M("ana", 1)]), List("read, in a group", [M("me", 0, .read)]) { $0.group = true }, List("delivered, in a group", [M("me", 0, .delivered)]) { $0.group = true },
            List("a line of the chat of mine is not the last", [M("me", 0, .sent), M("me", 1, nil, notice)]), List("failed, and one after it", [M("me", 0, .failed), M("me", 1, .sent)]), List("failed, tried again", [M("me", 0, .failed), M("me", 1, .sending), M("me", 2, .sent)]) { $0.retrying = [0, 1, 2] }, List("failed again", [M("me", 0, .failed), M("me", 1, .failed)]) { $0.failedAgain = [0]; $0.retrying = [1] },
            List("failed, where nothing is taken", [M("me", 0, .failed)]) { $0.takesRetries = false; $0.retrying = [0] }, List("not to all", [M("me", 0, .sent) { $0.missing = ["Ben"] }, M("me", 1, .delivered)]) { $0.group = true }, List("waits for the friend's yes", [M("me", 0, .waitingForAccept), M("me", 1, .waitingForAccept), M("me", 2, .sending)]),
            List("photos go up, a text waits", [M("me", 0, .sending) { $0.media = [.ready] }, M("me", 1, .sending)]), List("photos go up, photos and a text wait", [M("me", 0, .sending) { $0.media = [.ready, .ready] }, M("me", 1, .sending) { $0.file = true }, M("me", 2, .sending)]), List("a photo goes up, covered", [M("me", 0, .sending) { $0.media = [.ready]; $0.covered = true }, M("me", 1, .sending)]),
            List("one goes up above the list", [M("me", 0, .sending) { $0.media = [.ready] }]) { $0.uploadAhead = true }, List("a text above the list waits", [M("me", 0, .sending)]) { $0.uploadAhead = true }, List("it said that it waits", [M("me", 0, .sending)]) { $0.waited = [0] }, List("it said that it waits, and was sent", [M("me", 0, .sent)]) { $0.waited = [0] },
            List("the bar's place stays", [M("me", 0, .sent) { $0.media = [.ready] }, M("me", 1, .sent)]) { $0.keepsRow = [0, 1] }, List("theirs load", [M("ana", 0) { $0.media = [.ready, .loading, .remote] }]), List("theirs are to be loaded", [M("ana", 0) { $0.media = [.ready, .remote] }]), List("theirs are here", [M("ana", 0) { $0.media = [.ready] }, M("ana", 1) { $0.media = [.ready] }]) { $0.keepsRow = [1] },
            List("theirs are gone", [M("ana", 0) { $0.media = [.unavailable] }]), List("theirs load, covered", [M("ana", 0) { $0.media = [.loading]; $0.covered = true }]), List("two kinds of answer", [M("team", 0) { $0.byline = .ai }, M("team", 1) { $0.byline = .ai }, M("team", 2), M("team", 3) { $0.byline = .automatic }]),
        ]
    }

    /// Which words a day gets, without the words: those are the phone's language.
    private static func day(_ date: Date, _ now: Date) -> String {
        let text = MessagesDates.day(date, now: now)
        if text == MessagesWording.today { return "today" }
        if text == MessagesWording.yesterday { return "yesterday" }
        guard text.contains(where: \.isNumber) else { return "weekday" }
        return text.contains(String(Calendar.current.component(.year, from: date))) ? "date with year" : "date"
    }

    private static func words(_ status: ChatTimeline.Status?) -> ContractValue {
        switch status {
        case nil: .null
        case .delivery(let d): .string("\(d)")
        case .failed: "not sent, retry"
        case .retrying: "sending again"
        case .failedAgain: "could not send again"
        case .refused: "not sent, no retry"
        case .notDelivered(let who): .string("not delivered to " + who.joined(separator: ", "))
        case .waitingForAccept(let name, let line): .string(line ? "sends when \(name ?? "?") accepts" : "clock")
        case .uploading: "bar"
        case .waitingTurn: "waiting to send"
        case .keptRow: "empty row"
        case .receiving(let loads): loads ? "bar, loading" : "empty bar"
        }
    }

    @Test func rows() throws {
        typealias S = PlainContractExportTimeline
        let calendar = Calendar.current
        // Not near a change of the clock or a turn of the year, in any time zone.
        let now = try #require(calendar.date(from: DateComponents(year: 2027, month: 1, day: 27, hour: 15)))
        var made = 0
        let all: [ContractValue] = try S.lists.map { list in
            let first = try #require(calendar.date(byAdding: .day, value: -list.daysAgo, to: calendar.startOfDay(for: now)))
            // Hour 24 is one second before midnight.
            let start = list.hour == 24 ? first.addingTimeInterval(86_399) : first.addingTimeInterval(Double(list.hour) * 3600)
            let ids = list.messages.indices.map { UUID(uuidString: String(format: "00000000-0000-4000-8000-%012d", $0))! }
            let messages = zip(list.messages, ids).map { m, id in
                let sender = ChatPerson(id: UUID(uuidString: ["me": "00000000-0000-4000-9000-000000000001", "ana": "00000000-0000-4000-9000-000000000002", "ben": "00000000-0000-4000-9000-000000000003"][m.who] ?? "00000000-0000-4000-9000-000000000004")!, name: m.who, handle: m.who)
                // A whole day is a day of the calendar, not 24 hours.
                let date = m.at % 86_400 == 0 ? calendar.date(byAdding: .day, value: m.at / 86_400, to: start)! : start.addingTimeInterval(Double(m.at))
                var message = ChatMessage(id: id, kind: m.kind, sender: sender, isOwn: m.who == "me", text: "x", date: date, delivery: m.delivery)
                message.media = m.media.enumerated().map { ChatMedia(id: ChatMedia.id(of: id, index: $0.offset), index: $0.offset, kind: .photo, aspect: 1, state: $0.element) }
                if m.file { message.file = ChatFile(name: "a.pdf", mimeType: "application/pdf", byteSize: 1) }
                message.isCovered = m.covered
                message.notDeliveredTo = m.missing
                if m.who == "team" { message.team = ChatTeamMark(byline: m.byline, isLocal: false) }
                return message
            }
            func set(_ which: Set<Int>) -> Set<UUID> { Set(which.map { ids[$0] }) }
            let timeline = ChatTimeline(messages: messages, isGroup: list.group, now: now, retrying: set(list.retrying), failedAgain: set(list.failedAgain), acceptName: "Ana", takesRetries: list.takesRetries, uploadAhead: list.uploadAhead, keepsRow: set(list.keepsRow), waited: set(list.waited))
            let rows: [ContractValue] = timeline.rows.map { row in
                let index = ids.firstIndex(of: row.id.message)!
                made += 1
                switch row {
                case .separator: return ["row": "separator", "message": ContractValue(index), "day": .string(S.day(messages[index].date, now))]
                case .notice: return ["row": "notice", "message": ContractValue(index)]
                case .keyChange: return ["row": "key change", "message": ContractValue(index)]
                case .bubble(_, let b): return ["row": "bubble", "message": ContractValue(index), "starts_run": .bool(b.startsRun), "ends_run": .bool(b.endsRun), "shows_name": .bool(b.showsName), "shows_avatar": .bool(b.showsAvatar), "status": S.words(b.status)]
                }
            }
            func numbers(_ s: Set<Int>) -> ContractValue { .array(s.sorted().map { ContractValue($0) }) }
            let given: [ContractValue] = list.messages.map { m in
                ["who": .string(m.who), "at": m.at < 0 ? .null : ContractValue(m.at), "kind": .string("\(m.kind)"), "delivery": ContractValue(m.delivery?.rawValue), "media": .array(m.media.map { .string("\($0)") }), "file": .bool(m.file), "covered": .bool(m.covered), "not_delivered_to": ContractValue(m.missing), "byline": ContractValue(m.byline.map { "\($0)" })]
            }
            let start_: ContractValue = list.daysAgo < 0 ? "tomorrow" : ContractValue(list.daysAgo)
            let said: ContractValue = ["group": .bool(list.group), "days_ago": start_, "hour": ContractValue(list.hour), "retrying": numbers(list.retrying), "failed_again": numbers(list.failedAgain), "takes_retries": .bool(list.takesRetries), "upload_ahead": .bool(list.uploadAhead), "keeps_row": numbers(list.keepsRow), "waited": numbers(list.waited)]
            return ["name": .string(list.name), "given": said, "messages": .array(given), "rows": .array(rows)]
        }
        try Contract.require(made > 100, "\(made) rows")
        try Contract.write("messages/timeline.json", [
            "_note": "The rows a chat's messages make, by the pinned ChatTimeline. Now is 27 January 2027, 15:00, in the phone's own time zone; a list starts days_ago days before, at hour (24: 23:59:59), and at is seconds after that, a multiple of 86,400 whole days of the calendar. message is the place in the list; day is which words the separator says, before the time. The other person is Ana. empty row and empty bar keep the height of the bar and show nothing.",
            "run_gap_s": ContractValue(S.gap), "pause_s": ContractValue(S.pause), "lists": .array(all),
        ])
    }
}
