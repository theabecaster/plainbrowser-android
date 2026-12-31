// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
@testable import FeatureUI
import Foundation
import Testing

/// `messages/report-notes.json` and `messages/report-selection.json`, by the pinned Swift.
@Suite struct PlainContractExportReports {
    private func points(_ s: String) -> ContractValue { .string(s.unicodeScalars.map { String($0.value, radix: 16) }.joined(separator: " ")) }

    @Test func notes() throws {
        let spaces = (0...0x10FFFF).compactMap(Unicode.Scalar.init).filter(\.properties.isWhitespace), gone = (0...0x10FFFF).compactMap(Unicode.Scalar.init).filter(ReportNote.escaped)
        try Contract.require(spaces.count == 25 && gone.count > 40, "\(spaces.count) spaces, \(gone.count) characters that go")
        let runs: [ClosedRange<UInt32>] = gone.reduce(into: []) { out, s in if let l = out.last, l.upperBound + 1 == s.value { out[out.count - 1] = l.lowerBound...s.value } else { out.append(s.value...s.value) } }
        var texts = ["", " ", "a", " a ", "a\nb", "a\r\nb", "a\tb", "a\u{85}b", "\n\na\n", "a\u{2028}b\u{2029}c", "\u{2028}a\u{2029}", "a\u{200B}b", "a\u{200D}b", "e\u{301}", "\u{E9}", "\u{202E}a\u{202C}", "\u{FEFF}a", " \u{200E} a \u{200F} ", "a  b"]
        texts += spaces.map { "\($0)a\($0)b\($0)" }
        texts += runs.flatMap { [$0.lowerBound == 0 ? 0 : $0.lowerBound - 1, $0.lowerBound, $0.upperBound, $0.upperBound + 1] }.filter { $0 < 0x11_0000 }.compactMap(Unicode.Scalar.init).map { "a\($0)b" }
        // The cuts, each a character so many times: 280 scalars, and 1,120 bytes are 280 of four bytes.
        let long: [(String, String)] = [
            ("280", String(repeating: "a", count: 280)), ("281", String(repeating: "a", count: 281)), ("280 of four bytes", String(repeating: "\u{1F600}", count: 280)), ("281 of four bytes", String(repeating: "\u{1F600}", count: 281)), ("a space at the cut", String(repeating: "a", count: 279) + " b"),
            ("spaces before, then 280", "   " + String(repeating: "a", count: 280) + "b"), ("characters that go, then 280", "\u{202E}\u{7}" + String(repeating: "a", count: 280)), ("a mark after the cut", String(repeating: "a", count: 279) + "e\u{301}"),
        ]
        try Contract.write("messages/report-notes.json", [
            "_note": "The note of a report in its normal form, which the phone signs (docs/messages-moderation.md of iOS, 5.1). Texts are code points in hex. goes: every range of characters that is left out; of these a line feed, a carriage return, a tab and U+0085 become a space. white_space: what is cut at both ends. The limits are \(FixedChoices.messagesReportNoteScalars) scalars and \(FixedChoices.messagesReportNoteBytes) bytes.".contractText,
            "limit_scalars": ContractValue(FixedChoices.messagesReportNoteScalars), "limit_bytes": ContractValue(FixedChoices.messagesReportNoteBytes),
            "goes": .array(runs.map { .string(String($0.lowerBound, radix: 16) + "-" + String($0.upperBound, radix: 16)) }), "white_space": .array(spaces.map { .string(String($0.value, radix: 16)) }),
            "cases": .array(texts.map { ["note": points($0), "is": points(ReportNote.normalize($0))] }), "long": .array(long.map { ["name": .string($0.0), "note": points($0.1), "is": points(ReportNote.normalize($0.1))] }),
        ])
    }

    @Test func selection() throws {
        /// `all`: "a", or "a*3" for a message of three items; its sender is given by `from`.
        func one(_ name: String, _ all: [String], from: (Int) -> String = { _ in "ben" }, at: (Int) -> Int = { $0 }, keepsOne: Bool = true, chosen: [String], _ toggles: [String] = []) -> ContractValue {
            let candidates = all.enumerated().map { i, text in
                let p = text.split(separator: "*")
                return ReportCandidate(id: String(p[0]), senderID: from(i), sentAt: Date(timeIntervalSince1970: Double(at(i))), items: p.count > 1 ? Int(p[1])! : 1)
            }
            var s = ReportSelection(candidates: candidates, chosen: chosen, keepsOne: keepsOne)
            func state() -> [(String, ContractValue)] { [("chosen", .array(s.chosen.map { .string($0) })), ("reported", .array(s.reportedAccountIDs.map { .string($0) })), ("context", .array(s.context.map { .string($0) })), ("sent", .array(s.sent.map { .string($0) }))] }
            var steps: [ContractValue] = [.object([("toggle", .null), ("refusal", .null)] + state())]
            for id in toggles {
                let refusal = s.toggle(id)
                steps.append(.object([("toggle", .string(id)), ("refusal", refusal.map { .string("\($0)") } ?? .null)] + state()))
            }
            return ["name": .string(name), "keeps_one": .bool(keepsOne), "messages": .array(candidates.map { ["id": .string($0.id), "sender": .string($0.senderID), "at": ContractValue(Int($0.sentAt.timeIntervalSince1970)), "items": ContractValue($0.items)] }), "chosen": .array(chosen.map { .string($0) }), "steps": .array(steps)]
        }
        func m(_ n: Int, items: Int = 1) -> [String] { (0..<n).map { String(format: "m%03d", $0) + (items > 1 ? "*\(items)" : "") } }
        let people = { (i: Int) in "p\(i % 7)" }
        try Contract.write("messages/report-selection.json", [
            "_note": "Which messages a report sends (docs/messages-moderation.md of iOS, 5.1), with the rules' own calls: the messages one could report, those chosen at the start (one after the other; one that is refused is left out), and then taps. After each: the refusal, the chosen ones, whom the report names, the messages around them that go along, and all that is sent in its order. items is how many a message counts for: itself and its edits.",
            "chosen_max": ContractValue(FixedChoices.messagesReportChosenMax), "people_max": ContractValue(FixedChoices.messagesReportAccountsMax), "context_max": ContractValue(FixedChoices.messagesReportContextMax), "context_each_side": ContractValue(FixedChoices.messagesReportContextEachSide),
            "cases": .array([
                one("one in the middle", m(40), chosen: ["m020"]), one("the first", m(40), chosen: ["m000"]), one("the last", m(40), chosen: ["m039"]), one("alone", m(1), chosen: ["m000"], ["m000"]), one("the last chosen stays", m(3), chosen: ["m001"], ["m001", "m002", "m001", "m002"]),
                one("with a profile none is needed", m(3), keepsOne: false, chosen: ["m001"], ["m001", "m000"]), one("none chosen, with a profile", m(3), keepsOne: false, chosen: []), one("one that is not there", m(3), chosen: ["m001", "x"], ["y"]), one("one twice at the start", m(3), chosen: ["m001", "m001"]), one("two of three, one twice", m(3), chosen: ["m001", "m002", "m001"]),
                one("ten, then an eleventh", m(30), chosen: Array(m(10)), ["m010", "m009", "m010"]), one("ten far apart: 40 around them", m(200), chosen: (0..<10).map { m(200)[$0 * 20 + 5] }), one("two near each other", m(40), chosen: ["m010", "m013"]), one("three far apart", m(100), chosen: ["m010", "m050", "m090"]),
                one("five people, then a sixth", m(14), from: people, chosen: Array(m(5)), ["m005", "m007", "m000", "m005", "m007", "m005"]), one("chosen out of order", m(9), from: { ["leo", "ana", "ben"][$0 % 3] }, chosen: ["m007", "m002", "m004"]),
                one("edits count: chosen", m(6, items: 4), chosen: ["m000", "m001"], ["m002", "m000", "m002"]), one("edits count: 11 at once", ["a*11", "b"], chosen: ["b"], ["a"]), one("edits count: 10 at once", ["a*10", "b"], chosen: ["b"], ["a"]), one("edits count: around", m(21, items: 3), chosen: ["m010"]),
                one("a large one around is left out, later ones fit", (0..<21).map { $0 == 9 ? "m009*39" : $0 == 11 ? "m011*2" : m(21)[$0] }, chosen: ["m010"]), one("times that are equal go by id", ["d", "b", "c", "a"], at: { _ in 5 }, chosen: ["c"]), one("given from new to old", m(5), at: { 100 - $0 }, chosen: ["m001"]), one("items below one count as one", ["a*0", "b*-3", "c"], chosen: ["a"], ["b"]),
            ]),
        ])
    }
}

private extension String {
    var contractText: ContractValue { .string(self) }
}
