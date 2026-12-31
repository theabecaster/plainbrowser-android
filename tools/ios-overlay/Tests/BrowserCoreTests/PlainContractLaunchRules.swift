// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
@testable import BrowserCore
import Foundation
import Testing

/// contract/vectors/browser/launch-rules.json: what a launch, a return and New Tab open, when the remembered picture goes, what is remembered.
@Suite struct PlainContractExportLaunchRules {
    @Test func write() throws {
        let away: [Double] = [-3600, 0, 60, FixedChoices.freshSearchAfter - 0.5, FixedChoices.freshSearchAfter, FixedChoices.freshSearchAfter + 0.5, 864_000]
        let left = Date(timeIntervalSinceReferenceDate: 800_000_000), flags = [false, true]
        let hint = LaunchHint(tabID: UUID(), windowID: UUID(), url: URL(string: "https://example.com/")!, leftAt: left)
        func name(_ screen: OpeningScreen?) -> ContractValue { ContractValue(screen?.name) }

        try Contract.write("browser/launch-rules.json", [
            "_note": """
                LaunchRules, LaunchHoldRules, LaunchSaveRules and NewTabRule of iOS. Times are seconds, as text. A state of 'hold' is one line: a time \
                that is not there is null, a flag that is not there is false. Its answer is the step (hold, start load, or drop and the reason), and \
                'eased' when the picture is pale then.
                """,
            "opening": .array([["away": .null, "opens": name(LaunchRules.opening(hint: nil, now: left))]]
                + away.map { ["away": .string("\($0)"), "opens": name(LaunchRules.opening(hint: hint, now: left + $0))] }),
            "on_return": .array(away.flatMap { t in flags.flatMap { page in flags.map { busy in
                ["away": .string("\(t)"), "shows_page": .bool(page), "is_occupied": .bool(busy),
                 "opens": name(LaunchRules.onReturn(awayFrom: left, now: left + t, showsPage: page, isOccupied: busy))]
            } } }),
            "is_long_away": .array(away.map { ["away": .string("\($0)"), "is": .bool(LaunchRules.isLongAway(since: left, now: left + $0))] }),
            "hold": .object(holds()),
            "save": .array(flags.flatMap { shows in flags.flatMap { painted in flags.flatMap { up in flags.map { same in
                ["shows": .bool(shows), "painted": .bool(painted), "hold_up": .bool(up), "same_as_remembered": .bool(same),
                 "remembers": .string("\(LaunchSaveRules.choose(shows: shows, painted: painted, holdUp: up, sameAsRemembered: same))")]
            } } } }),
            "new_tab": .array(flags.flatMap { isPrivate in [nil, false, true].map { (fallback: Bool?) in
                let does = switch NewTabRule.newTab(isPrivate: isPrivate, fallbackOnScreenIsPrivate: fallback) {
                case .takeFallback: "take fallback"
                case .addTab(let drops): drops ? "add tab, drop fallback" : "add tab"
                }
                return ["private": .bool(isPrivate), "fallback_on_screen_is_private": fallback.map { .bool($0) } ?? .null, "does": .string(does)]
            } }),
        ])
    }

    private func holds() throws -> [(String, ContractValue)] {
        let pale = FixedChoices.launchPictureMaxHold.components, eased = Double(pale.seconds) + Double(pale.attoseconds) / 1e18
        let never = FixedChoices.launchHoldNeverStarted, start = FixedChoices.launchHoldStartAfter, after = FixedChoices.launchHoldAfterLoad
        /// Nothing yet, just before a limit, at it, after it, and long after it.
        func times(_ limits: Double...) -> [Double] { [0] + limits.flatMap { [$0 - 0.25, $0, $0 + 0.25] } + [3600] }
        func maybe(_ list: [Double]) -> [Double?] { [nil] + list.map(Optional.init) }
        let begun = [(false, false), (true, false), (false, true), (true, true)], none = [(false, false, false)]
        let flags = none + [(true, false, false), (false, true, false), (false, false, true), (true, true, false), (true, false, true), (false, true, true), (true, true, true)]
        var states: [LaunchHoldRules.State] = []
        func add(held: [Double], restored: [Double?], asked: [Double?], ended: [Double?], flags: [(Bool, Bool, Bool)]) {
            for h in held { for r in restored { for a in asked { for e in ended { for b in begun { for f in flags {
                states.append(.init(held: h, restoredFor: r, hasBegun: b.0, isLoading: b.1, hasPainted: f.1, failed: f.0, stopped: f.2, askedFor: a, loadEndedFor: e))
            } } } } } }
        }
        add(held: times(eased, never), restored: [nil, 0, start], asked: [nil, never], ended: [nil, after], flags: none)
        add(held: [0, never], restored: maybe(times(start)), asked: maybe(times(never)), ended: maybe(times(after)), flags: none)
        // The flags decide before the times do: each of them, and each two, where the times say something else.
        add(held: [0, eased, never], restored: [nil, 0, start, 3600], asked: [nil, never], ended: [nil, after], flags: flags)
        var known = Set<String>()
        states = states.filter { known.insert("\($0)").inserted }
        var seen = Set<String>()
        let all: [(String, ContractValue)] = states.map { s in
            func time(_ name: String, _ value: Double?) -> String? { value.map { "\(name)=\($0)" } }
            func flag(_ name: String, _ value: Bool) -> String? { value ? name : nil }
            let state = [time("held", s.held), time("restored_for", s.restoredFor), time("asked_for", s.askedFor), time("load_ended_for", s.loadEndedFor), flag("has_begun", s.hasBegun),
                         flag("is_loading", s.isLoading), flag("has_painted", s.hasPainted), flag("failed", s.failed), flag("stopped", s.stopped)].compactMap { $0 }
            let step = switch LaunchHoldRules.step(s) {
            case .hold: "hold"
            case .startLoad: "start load"
            case .drop(let reason): "drop \(reason.rawValue)"
            }
            seen.insert(step)
            return (state.joined(separator: " "), .string(step + (LaunchHoldRules.isEased(s) ? ", eased" : "")))
        }
        // The two others are the browser's own: a touch, and a limit that a card's picture has.
        try Contract.require(seen == ["hold", "start load", "drop painted", "drop failed", "drop neverStarted", "drop loaded"], "not every step is in it: \(seen.sorted())")
        return all
    }
}
