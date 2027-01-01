// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import Foundation
@testable import Messages
@testable import MessagesCore
import PlainSQLite
import Testing

/// `messages/waiting-rooms.json`: which envelopes of a conversation that is not here are kept, by the pinned engine.
@Suite(.serialized) struct PlainContractExportWaitingRooms {
    private enum Who: String, Sendable { case stranger, friend, accepted, blocked }

    /// Rows that wait already: `count` of them, over `senders` accounts and as many conversations, or all in the group of the case.
    private struct Fill: Sendable {
        var count: Int, who: Who, senders = 1, inGroup = false, byAna = false, isHeader = false
    }

    private struct Case: Sendable { var name: String, ana: Who, fills: [Fill], isName = false }

    private func know(_ phone: WaitingPhone, _ account: String, _ who: Who) async throws {
        switch who {
        case .stranger: break
        case .friend: try await phone.execute("INSERT INTO friend (account_id, handle) VALUES ('\(account)', '\(account.prefix(8))')")
        case .accepted: try await phone.execute("INSERT INTO contact (account_id, state, updated_at) VALUES ('\(account)', 1, 1)")
        case .blocked:
            try await phone.execute("INSERT INTO friend (account_id, handle) VALUES ('\(account)', '\(account.prefix(8))')")
            try await phone.execute("INSERT INTO block (account_id, blocked_at) VALUES ('\(account)', 1)")
        }
    }

    private func one(_ c: Case) async throws -> ContractValue {
        let phone = try await WaitingPhone.make()
        var group = try await WaitingGroup(phone)
        try await know(phone, group.ana.uuidString, c.ana)
        for (i, fill) in c.fills.enumerated() where fill.count > 0 {
            if !fill.byAna { for n in 0..<fill.senders { try await know(phone, "s\(i)-\(n)", fill.who) } }
            let sender = fill.byAna ? "'\(group.ana.uuidString)'" : "'s\(i)-' || (n % \(fill.senders))"
            try await phone.execute("""
                WITH RECURSIVE k(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM k WHERE n < \(fill.count))
                INSERT INTO held_envelope (queue_number, seq, conversation_server_id, sender_account, sender_device, client_id, reason, plaintext, received_at)
                SELECT 1, 1, \(fill.inGroup ? "'\(group.text)'" : "'c\(i)-' || (n / 500)"), \(sender), 'd', CAST('\(i)-' || n AS BLOB), \(fill.isHeader ? 4 : 3), x'00', \(phone.clock.now) FROM k
                """)
        }
        let row = c.isName ? try group.named("Trip", by: group.first) : try group.said("hello", by: group.first)
        await phone.give(row)
        try Contract.require(await phone.engine.drainQueue(), "\(c.name): the queue")
        let filter = "FROM held_envelope WHERE conversation_server_id = ? AND sender_device != 'd'"
        let reason = try await phone.int("SELECT reason \(filter)", [group.text]), failures = try await group.failures()
        let hasWords = try await phone.int("SELECT instr(plaintext, CAST('hello' AS BLOB)) > 0 \(filter)", [group.text])
        // The made rows cannot be opened, so they go before the group begins.
        try await phone.execute("DELETE FROM held_envelope WHERE sender_device = 'd'")
        await phone.give(group.invitation)
        try Contract.require(await phone.engine.drainQueue(), "\(c.name): the invitation")
        let missing = try await phone.int("SELECT count(*) FROM receive_failure f JOIN message m ON m.id = f.message_id WHERE f.conversation_server_id = ? AND m.kind = 4", [group.text]) ?? 0
        let shown = await group.said(), title = try await group.title()
        let results = ["undecryptable", "malformed", "forged", "stale", "not_member", "membership_fork"]
        let kept: String = switch reason { case 3: "whole"; case 4: "header"; case nil: "nothing"; default: "reason \(reason!)" }
        let after = try await group.failures()
        await phone.stop()
        return [
            "name": .string(c.name), "sender": .string(c.ana.rawValue), "sends": .string(c.isName ? "name" : "text"),
            "waiting": .array(c.fills.map { [
                "count": ContractValue($0.count), "of": .string($0.byAna ? "the sender" : $0.who.rawValue), "senders": ContractValue($0.senders), "in_the_same_group": .bool($0.inGroup), "headers": .bool($0.isHeader),
            ] }),
            "kept": .string(kept), "has_words": .bool(hasWords == 1), "failures": ContractValue(failures.map { results[Int($0)] }),
            "once_the_group_is_here": ["texts": ContractValue(shown), "title": ContractValue(title), "missing": ContractValue(Int(missing)), "failures": ContractValue(after.map { results[Int($0)] })],
        ]
    }

    @Test func write() async throws {
        let perChat = FixedChoices.messagesHeldEnvelopesPerConversation, perSender = FixedChoices.messagesHeldEnvelopesPerSender
        let all = FixedChoices.messagesHeldEnvelopesOfAbsentGroups, marks = FixedChoices.messagesHeldMarksOfFriends
        func full(_ who: Who, _ count: Int? = nil) -> Fill { Fill(count: count ?? all, who: who, senders: 10) }
        let cases: [Case] = [
            Case(name: "nothing waits, a stranger", ana: .stranger, fills: []), Case(name: "nothing waits, a friend", ana: .friend, fills: []),
            Case(name: "strangers fill their room, a stranger", ana: .stranger, fills: [full(.stranger)]), Case(name: "strangers leave one place, a stranger", ana: .stranger, fills: [full(.stranger, all - 1)]),
            Case(name: "strangers fill their room, a friend", ana: .friend, fills: [full(.stranger)]), Case(name: "strangers fill their room, an accepted one", ana: .accepted, fills: [full(.stranger)]),
            Case(name: "strangers fill their room, a blocked friend", ana: .blocked, fills: [full(.stranger)]),
            Case(name: "friends fill their room, a stranger", ana: .stranger, fills: [full(.friend)]), Case(name: "friends fill their room, a blocked friend", ana: .blocked, fills: [full(.friend)]),
            Case(name: "friends fill their room, a friend", ana: .friend, fills: [full(.friend)]), Case(name: "friends leave one place, a friend", ana: .friend, fills: [full(.friend, all - 1)]),
            Case(name: "accepted ones fill it too", ana: .friend, fills: [full(.accepted)]),
            Case(name: "a friend at their own limit", ana: .friend, fills: [Fill(count: perSender, who: .friend, byAna: true)]), Case(name: "a friend one below it", ana: .friend, fills: [Fill(count: perSender - 1, who: .friend, byAna: true)]),
            Case(name: "a stranger at their own limit", ana: .stranger, fills: [Fill(count: perSender, who: .stranger, byAna: true)]),
            Case(name: "strangers fill the group, a friend", ana: .friend, fills: [Fill(count: perChat, who: .stranger, senders: 10, inGroup: true)]), Case(name: "friends fill the group, a friend", ana: .friend, fills: [Fill(count: perChat, who: .friend, senders: 10, inGroup: true)]),
            Case(name: "friends fill the group, a stranger", ana: .stranger, fills: [Fill(count: perChat, who: .friend, senders: 10, inGroup: true)]),
            Case(name: "one header more", ana: .friend, fills: [full(.friend), Fill(count: marks - 1, who: .friend, senders: 10, isHeader: true)]), Case(name: "the headers are full too", ana: .friend, fills: [full(.friend), Fill(count: marks, who: .friend, senders: 10, isHeader: true)]),
            Case(name: "headers take no room of whole ones", ana: .friend, fills: [Fill(count: marks, who: .friend, senders: 10, isHeader: true)]),
            Case(name: "friends fill their room, a name of the group", ana: .friend, fills: [full(.friend)], isName: true), Case(name: "nothing waits, a name of the group", ana: .friend, fills: [], isName: true),
        ]
        var out = [ContractValue]()
        for c in cases { out.append(try await one(c)) }
        try Contract.write("messages/waiting-rooms.json", [
            "_note": "An envelope comes for a group that this phone does not hold, while others wait already (waiting). friend: on the account's list of friends; accepted: accepted on this phone; blocked: a friend who is blocked. kept says what is stored: all of it, its header alone, or nothing. once_the_group_is_here: the same after the group's first commit came; missing counts the places that say a message is missing. The rows of waiting are taken away before that.",
            "limits": ["of a conversation": ContractValue(perChat), "of a sender": ContractValue(perSender), "of a room": ContractValue(all), "headers of friends": ContractValue(marks)],
            "cases": .array(out),
        ])
    }
}
