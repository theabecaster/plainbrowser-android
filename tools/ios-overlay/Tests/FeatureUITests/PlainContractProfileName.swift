// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
@testable import FeatureUI
import Foundation
import Messages
import Testing

/// `messages/profile-name.json`: a name as typed, what the field of the sign-up keeps of it, and what Profile saves, by the pinned Passport.
@MainActor
@Suite struct PlainContractExportProfileName {
    @Test func names() async throws {
        let family = "\u{1F468}\u{200D}\u{1F469}\u{200D}\u{1F467}\u{200D}\u{1F466}", most = FixedChoices.profileNameMax
        func x(_ count: Int) -> String { String(repeating: "x", count: count) }
        let typed: [String] = [
            "Ana", "", " ", "\n\t ", "  Abe G  ", "Ana\n", "\u{A0}Ana\u{A0}", "\u{200B}Ana\u{200B}", "\u{2028}Ana\u{3000}", "\u{85}Ana\u{B}", "\u{FEFF}Ana", "\u{0}Ana", "Ana  B", "Ana\nB",
            x(most - 1), x(most), x(most + 1), " " + x(most), x(most) + " ", x(most - 1) + " x", x(most - 1) + " ", "   " + x(most + 1),
            x(most - 1) + "e\u{301}", x(most) + "\u{301}", x(most - 1) + "e\u{301}y", x(most - 1) + family, x(most) + family, x(most - 1) + family + "y",
            x(most - 1) + "\u{1F1E9}\u{1F1EA}", x(most - 1) + "\r\n", String(repeating: family, count: most + 1), String(repeating: "\u{65E5}", count: most + 1),
        ]
        let service = PassportFixtureService.signedIn()
        let home = PassportHomeModel(service: service, authorizer: ScriptedAuthorizer(), environment: .dev, isOnline: { true })
        var cases: [ContractValue] = []
        for name in typed {
            let flow = PassportFlow(service: PassportFixtureService(), authorizer: ScriptedAuthorizer(), environment: .dev, isOnline: { true }, defaults: .passportTest())
            flow.setNameText(name)
            let saved = await home.saveProfile(name: name, photoJPEG: nil)
            try Contract.require(saved, "the name was not saved")
            cases.append(.object([("typed", .string(name)), ("field", .string(flow.nameText)), ("saved", .string(service.profile.name))]))
        }
        try Contract.write("messages/profile-name.json", [
            "_note": "A profile's name as typed. field: what the name field of the sign-up holds then (at most `most` characters as a reader counts them, nothing taken off). saved: what Save in Profile sends (the white space at both ends goes first, then the cut).",
            "most": ContractValue(most),
            "cases": .array(cases),
        ])
    }
}
