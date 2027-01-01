// The questions of motion.py to the pinned Motion and SpringDriver. It fills in the names and builds this with the pinned files.
import SwiftUI
import UIKit

/// Mac Catalyst has no UIUpdateLink. The driver's frames come from `stepForTesting`, so this one only has to be there.
final class UIUpdateLink {
    struct Info { var modelTime: TimeInterval }
    var preferredFrameRateRange = CAFrameRateRange.default, requiresContinuousUpdates = false, isEnabled = false
    init(view: UIView) {}
    func addAction(_ action: @escaping (UIUpdateLink, Info) -> Void) {}
}

/// The driver's clock stands still in place of the Mac's. That one counts from the last restart and keeps fewer digits the longer it runs, and a
/// late frame moves the driver's start by a step that is not a part of 2^20: the last digits would change from run to run.
func CACurrentMediaTime() -> CFTimeInterval { 0 }

/// A view that says it is in a window: SpringDriver asks no more of it, and a program without an app has none to show.
final class Shown: UIView {
    /// Never set up, for that needs an app, never used and never freed.
    static let anyWindow = class_createInstance(UIWindow.self, 0) as! UIWindow
    override var window: UIWindow? { Self.anyWindow }
}

@main struct Answers {
    static var tokens: [[String: Any]] = []

    static func spring(_ name: String, _ spring: Spring, delay: Double = 0) {
        tokens.append(["name": name, "is": "spring", "duration": spring.duration, "bounce": spring.bounce, "delay": delay])
    }

    static func say(_ name: String, _ value: Any) {
        switch value {
        case let value as Spring: spring(name, value)
        case let value as CGFloat: tokens.append(["name": name, "is": "CGFloat", "value": Double(value)])
        case let value as TimeInterval: tokens.append(["name": name, "is": "TimeInterval", "value": value])
        case let value as (CGFloat, CGFloat, CGFloat, CGFloat): tokens.append(["name": name, "is": "curve", "curve": [value.0, value.1, value.2, value.3].map(Double.init)])
        case let value as Animation: animation(name, value)
        default: tokens.append(["name": name, "is": "unknown"])
        }
    }

    /// An `Animation` hides its numbers but says whether it is the same as another.
    static func animation(_ name: String, _ value: Animation) {
        if value == .interactiveSpring { return spring(name, Spring(response: 0.15, dampingRatio: 0.86)) }
        for hundredths in 1 ... 200 {
            let duration = Double(hundredths) / 100
            for bounce in stride(from: 0, through: 50, by: 1) {
                let same = Spring(duration: duration, bounce: Double(bounce) / 100)
                if value == .spring(same) || value == .spring(duration: duration, bounce: Double(bounce) / 100) { return spring(name, same) }
                for delay in [Motion.galleryChromeArriveDelay, Motion.galleryBackdropLeaveDelay] where value == Animation.spring(same).delay(delay) {
                    return spring(name, same, delay: delay)
                }
            }
            if value == .snappy(duration: duration) { return spring(name, .snappy(duration: duration)) }
            if value == .smooth(duration: duration) { return spring(name, .smooth(duration: duration)) }
            for (ease, points) in [(Animation.easeInOut(duration: duration), [0.42, 0, 0.58, 1]), (.easeOut(duration: duration), [0, 0, 0.58, 1])] where value == ease {
                return tokens.append(["name": name, "is": "ease", "curve": points, "duration": duration])
            }
        }
        tokens.append(["name": name, "is": "unknown"])
    }

    struct Move {
        var name: String, spring: Spring, to: Double, rest: Double?, hz = 120, speed = 0.0
        var turn: (after: Int, to: Double, speed: Double?)?, lateAt: Int?, whole = false
    }

    /// The drivers of the app with their springs and rest distances: in points, or as a part of the whole.
    static var moves: [Move] {
        let drivers: [(String, Spring, Double, Double?)] = [
            ("tab swipe", Motion.tabSwitchSpring, 402, 0.5), ("card drag", Motion.cardReturnSpring, 180, 0.5),
            ("side pane", Motion.sidebarSettleSpring(flicked: false), 320, 0.5), ("side pane, flicked", Motion.sidebarSettleSpring(flicked: true), 320, 0.5),
            ("divider, flicked", Motion.sidePaneSettle(flicked: true), 240, 0.5), ("Messages", Motion.surfaceArriveSpring, 1, 0.0005),
            ("top bar strip", Motion.stripRelease, 1, 0.001), ("search sheet", Motion.searchSheet, 1, 0.001),
            ("bar snap, no rest distance", Motion.toolbarSnap, 1, nil), ("a celebration, no rest distance", Motion.celebrateSpring, 1, nil),
            ("a bounce of a half", Spring(duration: 0.3, bounce: 0.5), 1, 0.002), ("a flat one, no rest distance", Spring(duration: 0.3, bounce: -0.3), 1, nil),
        ]
        var moves: [Move] = []
        for (name, spring, to, rest) in drivers {
            for hz in [60, 90, 120] { moves.append(Move(name: "\(name), \(hz) Hz", spring: spring, to: to, rest: rest, hz: hz)) }
            moves += [
                Move(name: name + ", back", spring: spring, to: -to, rest: rest), Move(name: name + ", with speed", spring: spring, to: to, rest: rest, hz: 90, speed: to * 8),
                Move(name: name + ", turned with a speed of its own", spring: spring, to: to, rest: rest, hz: 60, turn: (6, to * 2, -to * 3)),
            ]
            // Of a flat spring the speed that SwiftUI gives is not that of its curve, so it is not compared. The app has no such spring.
            if spring.bounce >= 0 { moves.append(Move(name: name + ", turned", spring: spring, to: to, rest: rest, turn: (10, 0, nil))) }
        }
        let one = Motion.sidebarSettleSpring(flicked: false)
        return moves + [
            Move(name: "only a speed", spring: one, to: 0, rest: 0.5, speed: 900), Move(name: "near the end with a flick", spring: one, to: 0.4, rest: 0.5, speed: 1500),
            Move(name: "near the end at rest", spring: one, to: 0.4, rest: 0.5), Move(name: "a late frame", spring: one, to: 320, rest: 0.5, lateAt: 6),
            Move(name: "from its first frame", spring: one, to: 320, rest: 0.5, whole: true),
            Move(name: "from its first frame, with a late one", spring: one, to: 320, rest: 0.5, lateAt: 6, whole: true),
        ]
    }

    static func trace(_ move: Move, in view: UIView) -> [String: Any] {
        // Whole parts of 2^20 of a second, as `at` in the file.
        func tick(_ frame: Int) -> Int { Int((Double(frame) / Double(move.hz) * 1_048_576).rounded()) + (move.lateAt.map { frame >= $0 } == true ? 131_072 : 0) }
        let driver = SpringDriver(spring: move.spring, restDistance: move.rest.map { CGFloat($0) })
        var shown = 0.0, ended = 0, frame = 0, at: [Int] = [], values: [Double] = []
        driver.animate(to: move.to, velocity: move.speed, fromFirstFrame: move.whole, in: view, onFrame: { shown = Double($0) }, completion: { ended += 1 })
        var turned: Any = NSNull()
        while driver.isRunning, frame < 2000 {
            if let turn = move.turn, turn.after == frame {
                let speed = turn.speed ?? Double(driver.velocity)
                turned = ["after": frame, "to": turn.to, "speed": turn.speed as Any? ?? NSNull(), "speed_was": speed] as [String: Any]
                driver.animate(to: turn.to, velocity: speed, in: view, onFrame: { shown = Double($0) }, completion: { ended += 1 })
            }
            frame += 1
            driver.stepForTesting(by: Double(tick(frame) - tick(frame - 1)) / 1_048_576)
            at.append(tick(frame))
            values.append(shown)
        }
        precondition(ended == 1, "\(move.name) ended \(ended) times")
        return [
            "name": move.name, "spring_ns": Int((move.spring.duration * 1e9).rounded()), "bounce": move.spring.bounce, "rest": move.rest as Any? ?? NSNull(), "hz": move.hz,
            "to": move.to, "speed": move.speed, "whole": move.whole, "turn": turned, "at": at, "values": values,
        ]
    }

    /// When a spring is over: SwiftUI's answer, which ends a motion without a rest distance and is the last end of every other.
    static var settling: [[Double]] {
        var rows: [[Double]] = []
        func ask(_ duration: Double, _ bounce: Double, _ target: Double, _ speed: Double) {
            let spring = Spring(duration: duration, bounce: bounce)
            rows.append([duration, bounce, target, speed, spring.settlingDuration(target: target, initialVelocity: speed, epsilon: 0.001)])
        }
        for (duration, bounce) in [(0.1, 0.0), (0.15, 0.15), (0.28, 0.08), (0.3, 0.0), (0.3, 0.1), (0.35, 0.12), (0.5, 0.15), (0.3, 0.5), (0.3, -0.3), (0.85, 0.0)] {
            for (target, speed) in [(1.0, 0.0), (1, 8), (1, -3), (1, 40), (402, 0), (402, 3000), (-240, 900), (0, 900), (0.4, 1500)] {
                ask(duration, bounce, target, speed)
            }
        }
        // Thrown so hard that they pass the target 0.1, 0.2 and 0.3 s later; and two that have hardly a way to go.
        for passes in [0.1, 0.2, 0.3] { ask(0.3, 0, 1, 2 * .pi / 0.3 + 1 / passes) }
        ask(0.05, 0, 0.0005, 90)
        ask(0.3, 0.3, 0, 0.0005)
        return rows
    }

    static func main() throws {
        precondition(!Motion.prefersCrossfade, "this Mac reduces motion, so nothing moves")
        /* tokens */
        let view = Shown()
        let answer: [String: Any] = ["tokens": tokens, "settling": settling, "traces": moves.map { trace($0, in: view) }]
        FileHandle.standardOutput.write(try JSONSerialization.data(withJSONObject: answer))
    }
}
