#if canImport(UIKit)
// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
@testable import FeatureUI
import Foundation
@testable import Messages
@testable import ShellUI
import Testing

/// `messages/comment-errors.json`: what a refused Site Comments call means and says, by the pinned Swift.
@MainActor @Suite struct PlainContractExportCommentErrors {
    @Test func write() throws {
        let codes = ["comments_off", "read_only", "blocked_text", "malformed", "too_large", "links_not_allowed", "too_many_links", "blocked_link", "duplicate", "rate_limited", "host_busy", "account_banned", "not_found", "session_invalid", "device_required", "handle_required", "internal", "something_new"]
        var given: [(Int, String)] = codes.map { (400, #"{"error":"\#($0)","message":""}"#) }
        given += [(429, #"{"error":"rate_limited","retry_after_s":90}"#), (429, #"{"error":"rate_limited","retry_after_s":0}"#), (429, #"{"error":"rate_limited","retry_after_s":-5}"#), (429, #"{"error":"rate_limited","retry_after_s":"90"}"#), (429, #"{"error":"rate_limited","retry_after_s":null}"#), (503, #"{"error":"host_busy","retry_after_s":3}"#)]
        given += [(404, ""), (404, "<html>"), (404, #"{"error":"something_new"}"#), (404, #"{"error":"duplicate"}"#), (500, ""), (500, "{}"), (401, ""), (429, ""), (200, #"{"error":5}"#), (403, #"{"error":"read_only","mode":"read_only"}"#)]
        func words(_ c: SiteCommentsChange?) -> ContractValue { c.map { .string("\($0)") } ?? .null }
        func entry(_ error: CommentsError) -> [(String, ContractValue)] {
            let post = LiveSiteCommentsClient.postFailure(error), read: ContractValue = switch LiveSiteCommentsClient.readError(error) {
            case .off(let off): .string(SiteCommentsWording.message(off))
            case .failed(let failure): .string(SiteCommentsWording.message(failure))
            }
            let act: ContractValue = .string("\(LiveSiteCommentsClient.actionError(error))")
            var all: [(String, ContractValue)] = [("means", .string("\(error)")), ("change", words(LiveSiteCommentsClient.change(error)))]
            all.append(("post_says", .string(SiteCommentsWording.message(post))))
            all.append(("post_can_retry", .bool(post.canRetry)))
            all.append(("read_says", read))
            all.append(("like_or_delete", act))
            return all
        }
        var answers: [ContractValue] = []
        for (status, body) in given {
            var all: [(String, ContractValue)] = [("status", ContractValue(status)), ("body", .string(body))]
            all.append(contentsOf: entry(CommentsWire.error(status: status, body: Data(body.utf8))))
            answers.append(.object(all))
        }
        func wait(_ s: Int) -> ContractValue {
            let seconds: ContractValue = s < 0 ? .string("\(s)") : ContractValue(s)
            return ["seconds": seconds, "wait": .string(SiteCommentsWording.wait(s)), "says": .string(SiteCommentsWording.message(SiteCommentsPostFailure.limited(seconds: s)))]
        }
        let others: [CommentsError] = [.offline, .off(.off), .off(.optedOut), .off(.globalOff), .off(.readOnly)]
        let waits = [-1, 0, 1, 59, 60, 61, 119, 120, 121, 3_599, 3_600, 3_601, 7_200, 7_201, 86_400]
        let end = Date(timeIntervalSince1970: 1_800_000_000)
        func line(_ left: Int) -> ContractValue {
            let now = end.addingTimeInterval(-Double(left) / 1000)
            return .object([("left_ms", ContractValue(left)), ("says", .string(SiteCommentsWording.limitLine(until: end, now: now)))])
        }
        let lines: [ContractValue] = [0, 1, 999, 1_000, 1_001, 59_000, 59_001, 60_000, 60_001].map { line($0) }
        let rest: [ContractValue] = others.map { .object(entry($0)) }
        try Contract.write("messages/comment-errors.json", [
            "_note": "A Site Comments answer that is no success: what it means to the app, and the sentence that it says, by the pinned Swift. An empty sentence: the place of the composer shows the new state (change). read_says is for the list, post_says for a post, like_or_delete for a like, a delete and a report. others: the same for what no answer names. waits: a limit's sentence; line: the same while it counts down, by the milliseconds that are left. The words are iOS's English.",
            "answers": .array(answers), "others": .array(rest),
            "waits": .array(waits.map { wait($0) }),
            "line": .array(lines),
        ])
    }
}
#endif
