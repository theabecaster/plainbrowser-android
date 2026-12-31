// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import DesignSystem
@testable import FeatureUI
import Foundation
import Testing
import UIKit

/// `messages/comment-ages.json` and `messages/avatar-wash.json`, by the pinned Swift.
@MainActor
@Suite struct PlainContractExportSmallWords {
    @Test func ages() throws {
        let now = Date(timeIntervalSinceReferenceDate: 820_000_000), day = 86_400
        let seconds: [Int] = [-30, 0, 59, 60, 119, 120, 3_599, 3_600, 86_399, day, 29 * day, 30 * day - 1, 30 * day, 59 * day, 60 * day, 364 * day, 365 * day - 1, 365 * day, 730 * day - 1, 730 * day]
        func age(_ s: Int) -> ContractValue {
            let text: String = SiteCommentsWording.age(of: now.addingTimeInterval(-Double(s)), now: now)
            return .object([("seconds", .string(String(s))), ("text", .string(text))])
        }
        func wait(_ s: Int) -> ContractValue { .object([("seconds", ContractValue(s)), ("text", .string(SiteCommentsWording.wait(s)))]) }
        let ages: [ContractValue] = seconds.map { age($0) }, waits: [ContractValue] = [0, 1, 59, 60, 61, 3_599, 3_600, 3_601].map { wait($0) }
        try Contract.write("messages/comment-ages.json", [
            "_note": "A comment's age beside its author, and the wait after too many comments, in English. A number below zero is a server clock that is ahead.",
            "ages": .array(ages),
            "waits": .array(waits),
        ])
    }

    @Test func washes() throws {
        func hex(_ c: UIColor, _ style: UIUserInterfaceStyle) -> String {
            var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
            c.resolvedColor(with: UITraitCollection(userInterfaceStyle: style)).getRed(&r, green: &g, blue: &b, alpha: &a)
            return String(format: "%02X%02X%02X", Int((r * 255).rounded()), Int((g * 255).rounded()), Int((b * 255).rounded()))
        }
        let washes = Palette.avatarWashes, values = washes.map { hex($0, .light) }
        try Contract.require(Set(values).count == washes.count, "two washes are the same")
        var accounts: [String] = []
        for n in 0..<24 {
            let id: uuid_t = Contract.testID("wash \(n)").withUnsafeBytes { $0.loadUnaligned(as: uuid_t.self) }
            accounts.append(UUID(uuid: id).uuidString)
        }
        accounts += ["00000000-0000-0000-0000-000000000000", "FFFFFFFF-FFFF-FFFF-FFFF-FFFFFFFFFFFF", "ffffffff-ffff-ffff-ffff-ffffffffffff", "x", ""]
        func entry(_ id: String) -> ContractValue {
            let tint: UIColor? = MessagesDesign.avatarTint(forAccount: id)
            var index: ContractValue = .null
            if let tint, let place = values.firstIndex(of: hex(tint, .light)) { index = ContractValue(place) }
            return .object([("account", .string(id)), ("index", index)])
        }
        let both: [ContractValue] = washes.map { .object([("light", .string(hex($0, .light))), ("dark", .string(hex($0, .dark)))]) }
        try Contract.write("messages/avatar-wash.json", [
            "_note": "The color behind the letter of a person without a picture. index points into washes, null for an account that is no id. iOS adds the bytes 7, 14 and 15 of the id, counted from 0, and takes the rest by the number of washes.",
            "washes": .array(both),
            "cases": .array(accounts.map { entry($0) }),
        ])
    }
}
