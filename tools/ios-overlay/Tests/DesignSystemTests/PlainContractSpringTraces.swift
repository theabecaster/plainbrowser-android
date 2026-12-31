// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
#if canImport(UIKit)
@_spi(Testing) @testable import DesignSystem
import Foundation
import PerfSignposts
import SwiftUI
import Testing
import UIKit

/// contract/vectors/browser/spring-traces.json: where SpringDriver stands at each frame, and when it stops.
@MainActor @Suite struct PlainContractExportSpringTraces {
    struct Move { var name: String, spring: Spring, to: CGFloat, rest: CGFloat?, hz: Double = 120, speed: CGFloat = 0, turn: (after: Int, to: CGFloat, speed: CGFloat?)? = nil, lateAt: Int? = nil, whole = false }

    @Test func write() throws {
        try Contract.require(!Motion.prefersCrossfade, "this simulator has Reduce Motion on, so nothing moves")
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 100, height: 100)), view = UIView(frame: window.bounds)
        window.addSubview(view)
        window.isHidden = false
        defer { window.isHidden = true }

        // The seven drivers of the app with their springs and rest distances: points, or a part of the whole.
        let settle = CGFloat(Signposts.visualSettle)
        let drivers: [(String, Spring, CGFloat, CGFloat?)] = [
            ("tab swipe", Motion.tabSwitchSpring, 402, settle), ("card drag", Motion.cardReturnSpring, 180, settle), ("side pane", Motion.sidebarSettleSpring(flicked: false), 320, 0.5), ("side pane, flicked", Motion.sidebarSettleSpring(flicked: true), 320, 0.5),
            ("divider", Motion.sidePaneSettle(flicked: false), 240, 0.5), ("divider, flicked", Motion.sidePaneSettle(flicked: true), 240, 0.5), ("Messages", Motion.surfaceArriveSpring, 1, 0.0005), ("top bar strip", Motion.stripRelease, 1, 0.001),
            ("search sheet", Motion.searchSheet, 1, 0.001), ("bar snap, no rest distance", Motion.toolbarSnap, 1, nil), ("a bounce of a half", Spring(duration: 0.3, bounce: 0.5), 1, 0.002), ("a flat one", Spring(duration: 0.3, bounce: -0.3), 1, 0.002),
        ]
        var moves: [Move] = []
        for (name, spring, to, rest) in drivers {
            moves += [Move(name: name, spring: spring, to: to, rest: rest), Move(name: name + ", 60 Hz", spring: spring, to: to, rest: rest, hz: 60), Move(name: name + ", back", spring: spring, to: -to, rest: rest), Move(name: name + ", with speed", spring: spring, to: to, rest: rest, speed: to * 8),
                      Move(name: name + ", turned", spring: spring, to: to, rest: rest, turn: (10, 0, nil)), Move(name: name + ", turned with a speed of its own", spring: spring, to: to, rest: rest, hz: 60, turn: (6, to * 2, -to * 3))]
        }
        let one = Motion.sidebarSettleSpring(flicked: false)
        moves += [Move(name: "only a speed", spring: one, to: 0, rest: 0.5, speed: 900), Move(name: "near the end with a flick", spring: one, to: 0.4, rest: 0.5, speed: 1500), Move(name: "near the end at rest", spring: one, to: 0.4, rest: 0.5), Move(name: "nowhere to go", spring: one, to: 0, rest: 0.5),
                  Move(name: "a late frame", spring: one, to: 320, rest: 0.5, lateAt: 6), Move(name: "from its first frame", spring: one, to: 320, rest: 0.5, whole: true), Move(name: "from its first frame, with a late one", spring: one, to: 320, rest: 0.5, lateAt: 6, whole: true)]

        // Whole parts of 2^20 of a second: the driver's clock is the Mac's, and only such steps come out of it the same in every run.
        func at(_ frame: Int, _ hz: Double) -> Double { (Double(frame) / hz * 1_048_576).rounded() / 1_048_576 }
        var traces: [ContractValue] = []
        for m in moves {
            let driver = SpringDriver(spring: m.spring, restDistance: m.rest)
            var shown: [CGFloat] = [], ended = 0, now = 0.0, frames: [ContractValue] = [], frame = 0
            driver.animate(to: m.to, velocity: m.speed, fromFirstFrame: m.whole, in: view, onFrame: { shown.append($0) }, completion: { ended += 1 })
            let ranAtOnce = driver.isRunning
            var turned: ContractValue = .null
            while driver.isRunning {
                if let t = m.turn, t.after == frame {
                    let speed = t.speed ?? driver.velocity
                    turned = ["after_frame": ContractValue(frame), "to": ContractValue(Double(t.to)), "speed": ContractValue(Double(speed)), "speed_is": .string(t.speed == nil ? "the spring's own at that frame" : "given")]
                    driver.animate(to: t.to, velocity: speed, in: view, onFrame: { shown.append($0) }, completion: { ended += 1 })
                }
                frame += 1
                let next = at(frame, m.hz) + (m.lateAt.map { frame >= $0 } == true ? 0.125 : 0)
                driver.stepForTesting(by: next - now)
                now = next
                try Contract.require(shown.count == frame, "\(m.name): frame \(frame) showed \(shown.count) values")
                frames.append(["at": ContractValue(now), "value": ContractValue(Double(shown.last!))])
                try Contract.require(frame < 2000, "\(m.name) never rests")
            }
            try Contract.require(ended == 1, "\(m.name) ended \(ended) times")
            traces.append([
                "name": .string(m.name), "duration": ContractValue(m.spring.duration), "bounce": ContractValue(m.spring.bounce), "rest_distance": m.rest.map { ContractValue(Double($0)) } ?? .null, "hz": ContractValue(Int(m.hz)), "to": ContractValue(Double(m.to)), "speed": ContractValue(Double(m.speed)),
                "from_first_frame": .bool(m.whole), "turn": turned, "ran": .bool(ranAtOnce), "frames": .array(frames),
            ])
        }
        try Contract.write("browser/spring-traces.json", [
            "_note": """
                SpringDriver of iOS, frame by frame, from 0. 'at' is the time of the frame in seconds since the call, in whole parts of 2^20; value is what is on the screen; the last frame is the target and the end. duration and bounce are SwiftUI's Spring, speed is per second. \
                'turn' is a second call after that frame, whose time starts again there. iOS reads the speed of a spring that is under way by the clock at the call; here it is the one of the last frame. A Double stands with its bits: allow 1e-6 of the distance.
                """,
            "traces": .array(traces),
        ])
    }
}
#endif
