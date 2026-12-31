// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import Foundation
@testable import Messages
import Testing

/// contract/vectors/messages/typing-rules.json: when a typing signal goes. (messages/typing.json is what a signal is made of.)
@Suite struct PlainContractExportTypingRules {
    @Test func write() throws {
        let gap = FixedChoices.messagesTypingMinGap, refresh = FixedChoices.messagesTypingRefresh, timeout = FixedChoices.messagesTypingTimeout
        var rows: [ContractValue] = [], kinds = Set<String>()
        for wants in [true, false] {
            for sent in [true, false] {
                for since in [nil, 0, 1, gap - 0.125, gap, gap + 0.125, refresh - 0.125, refresh, refresh + 0.125, timeout - 0.125, timeout, timeout + 0.125, 3600] as [Double?] {
                    let (step, wait): (String, Double?) = switch TypingRules.next(wantsOn: wants, sentOn: sent, sinceSent: since) {
                    case .nothing: ("nothing", nil)
                    case .send(true): ("send on", nil)
                    case .send(false): ("send off", nil)
                    case .wait(let s): ("wait", s)
                    case .forget: ("forget", nil)
                    }
                    kinds.insert(step)
                    rows.append(["wants_on": .bool(wants), "sent_on": .bool(sent), "since_sent_ms": since.map { ContractValue(Int($0 * 1000)) } ?? .null, "step": .string(step), "wait_ms": wait.map { ContractValue(Int($0 * 1000)) } ?? .null])
                }
            }
        }
        try Contract.require(kinds.count == 5, "only \(kinds.sorted())")
        try Contract.write("messages/typing-rules.json", [
            "_note": "TypingRules.next of iOS. since_sent_ms is null when nothing was sent yet. 'forget': the other side has let the bubble go by itself, so nothing is sent.",
            "min_gap_ms": ContractValue(Int(gap * 1000)), "refresh_ms": ContractValue(Int(refresh * 1000)), "timeout_ms": ContractValue(Int(timeout * 1000)), "steps": .array(rows),
        ])
    }
}
