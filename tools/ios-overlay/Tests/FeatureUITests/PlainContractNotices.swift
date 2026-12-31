// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
@testable import FeatureUI
import Foundation
import Messages
import Testing

/// `messages/messages-notices.json`: the sentence of each line that a group's chat says itself, in English, by the pinned NoticeLine.swift.
@Suite struct PlainContractExportNotices {
    private typealias Who = MessageItem.Sender
    private static let me = Who(accountID: "me", handle: "me", name: "Me", isMe: true)
    private static let ana = Who(accountID: "ana", handle: "ana", name: "Ana", isMe: false)
    private static let ben = Who(accountID: "ben", handle: "ben", name: nil, isMe: false)
    private static let cy = Who(accountID: "cy", handle: "plain.cy", name: "  ", isMe: false)

    private static func value(_ who: Who) -> ContractValue {
        .object([("name", ContractValue(who.name)), ("handle", ContractValue(who.handle)), ("me", .bool(who.isMe))])
    }

    private static func row(_ kind: String, _ notice: MessageItem.Notice, _ more: [(String, ContractValue)] = []) -> [ContractValue] {
        var rows: [ContractValue] = []
        for actor in [me, ana, cy] {
            var row: [(String, ContractValue)] = [("kind", .string(kind)), ("by", value(actor))]
            row += more
            row.append(("is", .string(notice.line(by: actor))))
            rows.append(.object(row))
        }
        return rows
    }

    @Test func sentences() throws {
        try Contract.require(ListFormatter.localizedString(byJoining: ["a", "b", "c"]) == "a, b, and c", "this Mac does not join lists as English does")
        var cases: [ContractValue] = []
        cases += Self.row("created", .created)
        let lists: [[Who]] = [[Self.ben], [Self.me], [Self.ben, Self.cy], [Self.ben, Self.me], [Self.me, Self.ben, Self.cy], [Self.ben, Self.me, Self.cy], [Self.ana, Self.ben, Self.cy]]
        for people in lists {
            let said: [(String, ContractValue)] = [("people", .array(people.map(Self.value)))]
            cases += Self.row("added", .added(people), said)
            cases += Self.row("removed", .removed(people), said)
        }
        cases += Self.row("left", .left)
        for name in ["Trip", "“Trip”", " "] { cases += Self.row("renamed", .renamed(name), [("name", .string(name))]) }
        cases += Self.row("renamed", .renamed(nil), [("name", .null)])
        for removed in [false, true] { cases += Self.row("photo", .photoChanged(removed: removed), [("removed", .bool(removed))]) }
        for pending in [false, true] {
            for devices in [false, true] {
                for quiet in [false, true] {
                    let change = MessageItem.KeyChange(isPending: pending, isDevicesOnly: devices, isQuiet: quiet)
                    cases += Self.row("key", .keyChanged(change), [("pending", .bool(pending)), ("devices_only", .bool(devices)), ("quiet", .bool(quiet))])
                }
            }
        }
        try Contract.write("messages/messages-notices.json", [
            "_note": "The sentence of a line that a chat says itself, in English, by the pinned NoticeLine.swift; by: who did it. The other languages are in contract/strings. An unsent message and a message this build does not know have fixed sentences in MessagesService+UI.swift (You unsent a message. / <name> unsent a message. / Update Plain to see this message.), which no function gives out alone, so they are not here.",
            "cases": .array(cases),
        ])
    }
}
